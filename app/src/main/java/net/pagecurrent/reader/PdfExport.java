package net.pagecurrent.reader;

import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

final class PdfExport {
    private final MainActivity activity;
    private final ReaderRepository repo;
    private final Executor worker;
    private final Runnable changed;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private File staged;
    private String bookId = "";
    private String name = "漫画.pdf";
    private String status = "生成 PDF";
    private boolean generating;
    private boolean copying;
    private boolean asked;
    private boolean picking;
    private boolean persisted;
    private volatile boolean closed;

    PdfExport(MainActivity activity, ReaderRepository repo, Executor worker, Runnable changed) {
        this.activity = activity;
        this.repo = repo;
        this.worker = worker;
        this.changed = changed;
    }

    boolean ready() { return staged != null && !copying; }
    boolean busy() { return generating || copying || picking; }
    boolean asked() { return asked; }
    boolean picking() { return picking; }
    String status() { return status; }
    String filename() { return name; }
    boolean belongsTo(String id) { return bookId.equals(id); }

    void start(ReaderRepository.Album album) {
        if (busy() || ready()) return;
        bookId = album.book().id();
        generating = true;
        asked = false;
        status = "生成 PDF";
        String title = album.book().title().replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", " ").trim();
        int length = title.codePointCount(0, title.length());
        if (length > 72) title = title.substring(0, title.offsetByCodePoints(0, 72)).trim();
        name = "JM " + album.book().id() + (title.isEmpty() ? "" : " - " + title) + ".pdf";
        changed.run();
        worker.execute(() -> render(album));
    }

    private void render(ReaderRepository.Album album) {
        File temporary = null;
        try {
            repo.storage.requireForNewFile();
            temporary = File.createTempFile("export-", ".pdf", activity.getCacheDir());
            try (OutputStream output = new BufferedOutputStream(new FileOutputStream(temporary))) {
                int total = album.pages().size();
                PdfWriter pdf = new PdfWriter(output, total);
                for (int index = 0; index < total; index++) {
                    if (closed) throw new IOException("Export closed");
                    repo.storage.requireForNewFile();
                    ReaderRepository.Media page = album.pages().get(index).media();
                    File image = awaitImage(page);
                    if (!repo.cache.hasImage(page.albumId(), page.key() + ".png")) {
                        image = awaitImage(page);
                        if (!repo.cache.hasImage(page.albumId(), page.key() + ".png")) throw new IOException("Invalid page");
                    }
                    Bitmap bitmap = ReaderRepository.bitmap(image, 1600, 3500, 5_000_000, 2f);
                    if (bitmap == null) throw new IOException("Unreadable page");
                    try {
                        ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
                        if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 91, jpeg)) throw new IOException("JPEG encoding failed");
                        pdf.page(bitmap.getWidth(), bitmap.getHeight(), jpeg.toByteArray());
                    } finally {
                        bitmap.recycle();
                    }
                    int completed = index + 1;
                    ui.post(() -> {
                        if (!closed) { status = "PDF " + completed + "/" + total; changed.run(); }
                    });
                }
                pdf.finish();
            }
            File finished = temporary;
            ui.post(() -> {
                if (closed) { finished.delete(); return; }
                generating = false;
                staged = finished;
                changed.run();
            });
        } catch (Exception error) {
            if (temporary != null) temporary.delete();
            ui.post(() -> {
                if (closed) return;
                generating = false;
                activity.toast(StorageSpace.isFull(error) ? "存储空间不足 · 请腾出空间后再导出 PDF"
                        : "PDF 生成失败 · 请检查图片加载与可用空间");
                changed.run();
            });
        }
    }

    private File awaitImage(ReaderRepository.Media media) throws Exception {
        CountDownLatch completed = new CountDownLatch(1);
        AtomicReference<File> file = new AtomicReference<>();
        AtomicReference<Exception> failure = new AtomicReference<>();
        AtomicReference<ReaderRepository.Ticket> ticket = new AtomicReference<>();
        ui.post(() -> {
            if (closed) { completed.countDown(); return; }
            ticket.set(repo.image(media, 2, (value, error) -> {
                file.set(value);
                failure.set(error);
                completed.countDown();
            }));
        });
        for (int wait = 0; wait < 480 && !closed; wait++) {
            if (completed.await(250, TimeUnit.MILLISECONDS)) {
                if (failure.get() != null) throw failure.get();
                if (file.get() != null) return file.get();
                break;
            }
        }
        ui.post(() -> { if (ticket.get() != null) ticket.get().cancel(); });
        throw new IOException("Image task unavailable");
    }

    void beginPicker() { picking = true; asked = true; }

    void discardReady() {
        if (busy() || !ready()) return;
        File old = staged;
        staged = null;
        persisted = false;
        worker.execute(old::delete);
        changed.run();
    }

    void endPicker(Uri target) {
        picking = false;
        if (target == null || staged == null) { changed.run(); return; }
        copying = true;
        status = "保存中";
        File source = staged;
        changed.run();
        worker.execute(() -> {
            String failure = null;
            try (FileInputStream input = new FileInputStream(source);
                 OutputStream output = activity.getContentResolver().openOutputStream(target, "w")) {
                if (output == null) throw new IOException("No output stream");
                byte[] buffer = new byte[65536];
                int size;
                while ((size = input.read(buffer)) != -1) output.write(buffer, 0, size);
                output.flush();
            } catch (Exception error) {
                failure = StorageSpace.isFull(error) ? "目标存储空间不足 · PDF 可重新选择位置"
                        : "保存失败 · 请尝试其他文件夹";
                try { DocumentsContract.deleteDocument(activity.getContentResolver(), target); }
                catch (Exception ignored) {}
            }
            String problem = failure;
            boolean saved = problem == null;
            if (saved) source.delete();
            ui.post(() -> {
                copying = false;
                if (saved) staged = null;
                if (closed) return;
                activity.toast(saved ? "PDF 已保存" : problem);
                changed.run();
            });
        });
    }

    void save(Bundle state) {
        if (staged == null || copying) return;
        state.putString("pdf_file", staged.getName());
        state.putString("pdf_name", name);
        state.putString("pdf_book", bookId);
        state.putBoolean("pdf_picking", picking);
        persisted = true;
    }

    void restore(Bundle state) {
        String saved = state.getString("pdf_file", "");
        if (!saved.matches("export-[0-9]+\\.pdf")) return;
        File candidate = new File(activity.getCacheDir(), saved);
        if (!candidate.isFile()) return;
        staged = candidate;
        name = state.getString("pdf_name", "漫画.pdf");
        bookId = state.getString("pdf_book", "");
        picking = state.getBoolean("pdf_picking");
        asked = true;
    }

    void close() {
        closed = true;
        if (!persisted && !copying && staged != null) staged.delete();
    }
}
