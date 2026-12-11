package net.pagecurrent.reader;

import android.os.Handler;
import android.os.Looper;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;

final class OfflineDownloads {
    private static final int WINDOW = 4;
    private final ReaderRepository repo;
    private final ReaderStore store;
    private final Executor disk;
    private final Runnable changed;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private boolean enabled;
    private boolean closed;
    private int holds;
    private Task running;

    OfflineDownloads(ReaderRepository repo, ReaderStore store, Executor disk, Runnable changed) {
        this.repo = repo;
        this.store = store;
        this.disk = disk;
        this.changed = changed;
        syncPins();
    }

    void active(boolean active) {
        enabled = active;
        if (active) pump();
        else stop();
    }

    void close() { closed = true; active(false); ui.removeCallbacksAndMessages(null); }

    ReaderStore.Offline entry(String id) {
        for (ReaderStore.Offline item : store.offline()) if (item.book().id().equals(id)) return item;
        return null;
    }

    void set(ReaderStore.Book book, ReaderStore.OfflineStatus status) {
        if (running != null && running.book.id().equals(book.id())) stop();
        store.offline(book, status);
        syncPins();
        disk.execute(store::flushOffline);
        changed.run();
        pump();
    }

    void hold() { holds++; stop(); }
    void release() { holds = Math.max(0, holds - 1); pump(); }

    void beforeClear(String id, BookCache.Kind kind) {
        hold();
        if (kind == BookCache.Kind.COVER) return;
        for (ReaderStore.Offline item : store.offline()) {
            if (id == null || item.book().id().equals(id)) store.offline(item.book(), ReaderStore.OfflineStatus.PAUSED);
        }
    }

    String runningDetail(String id) {
        Task task = running;
        if (task == null || !task.book.id().equals(id)) return "";
        return task.plan == null ? "正在检查目录…" : "第 " + Math.min(task.part + 1, task.plan.parts().size())
                + " / " + task.plan.parts().size() + " 章 · 已验证 " + task.cached + " 页";
    }

    private void syncPins() {
        Set<String> ids = new HashSet<>();
        for (ReaderStore.Offline item : store.offline()) ids.add(item.book().id());
        repo.cache.setPinned(ids);
    }

    private void stop() {
        Task task = running;
        running = null;
        if (task != null) task.cancel();
    }

    private void pump() {
        if (!enabled || closed || holds > 0 || running != null) return;
        for (ReaderStore.Offline item : store.offline()) {
            if (item.status() != ReaderStore.OfflineStatus.QUEUED) continue;
            running = new Task(item.book());
            running.start();
            return;
        }
    }

    private final class Task {
        final ReaderStore.Book book;
        final Map<Integer, ReaderRepository.Ticket> images = new HashMap<>();
        ReaderRepository.Ticket metadata;
        ReaderRepository.Plan plan;
        List<ReaderRepository.Page> pages = new ArrayList<>();
        int part;
        int next;
        int cached;
        boolean repaired;

        Task(ReaderStore.Book book) { this.book = book; }

        void start() {
            repo.noteBook(book);
            metadata = repo.albumIndex(book.id(), false, 18, (value, error) -> {
                if (running != this) return;
                if (error != null || value.parts().isEmpty()) { fail(error); return; }
                plan = value;
                chapter();
            });
        }

        void chapter() {
            if (part >= plan.parts().size()) {
                disk.execute(() -> {
                    ReaderRepository.OfflineState state = repo.inspectOffline(book.id());
                    ui.post(() -> {
                        if (running != this) return;
                        if (state.complete()) set(book, ReaderStore.OfflineStatus.READY);
                        else if (!repaired && state.cached() < state.total()) {
                            repaired = true;
                            part = 0;
                            cached = 0;
                            chapter();
                        } else fail(null);
                    });
                });
                return;
            }
            metadata = repo.chapter(book.id(), plan.parts().get(part), 18, (value, error) -> {
                if (running != this) return;
                if (error != null || value.pages().isEmpty()) { fail(error); return; }
                pages = value.pages();
                next = 0;
                fill();
            });
        }

        void fill() {
            while (images.size() < WINDOW && next < pages.size()) {
                int index = next++;
                ReaderRepository.Media media = ReaderRepository.readerPage(part, pages.get(index)).media();
                images.put(index, repo.image(media, 22, (file, error) -> {
                    if (running != this) return;
                    images.remove(index);
                    if (error != null) { fail(error); return; }
                    cached++;
                    if (next == pages.size() && images.isEmpty()) { part++; changed.run(); chapter(); }
                    else fill();
                }));
            }
        }

        void fail(Exception error) {
            set(book, StorageSpace.isFull(error) ? ReaderStore.OfflineStatus.LOW_SPACE : ReaderStore.OfflineStatus.FAILED);
        }

        void cancel() {
            if (metadata != null) metadata.cancel();
            images.values().forEach(ReaderRepository.Ticket::cancel);
            images.clear();
        }
    }
}
