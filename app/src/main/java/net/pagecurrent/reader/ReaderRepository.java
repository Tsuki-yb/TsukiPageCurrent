package net.pagecurrent.reader;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapRegionDecoder;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import com.chaquo.python.PyObject;
import com.chaquo.python.Python;
import com.chaquo.python.android.AndroidPlatform;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

final class ReaderRepository {
    static final float COVER_ASPECT = 1.46f;
    record SearchPage(List<ReaderStore.Book> items, int next, boolean fallback) {}
    record Media(String key, String albumId, String url, int scramble) {
        Media {
            if (!key.matches("[acp]-[0-9]+(-[0-9]+)?")) throw new IllegalArgumentException("Invalid image key");
        }
        static Media preview(String albumId) { return new Media("c-" + albumId, albumId, null, 0); }
    }
    record Page(Media media, String chapterId, int inChapter) {}
    record Chapter(int index, String title, int start) {}
    record Plan(ReaderStore.Book book, String author, List<String> parts) {}
    record ChapterPages(String title, List<Page> pages) {}
    record Album(ReaderStore.Book book, String author, List<Page> pages, List<Chapter> chapters) {}
    private record RecommendationInput(String seeds, String activity, boolean personal, String legacyKey) {}
    interface Ticket { void cancel(); default void promote(int priority) {} }

    private record StagedImage(File file, String url, int scramble, long revision) {
        boolean needsDecode() { return url != null; }
        void discard() { if (needsDecode()) file.delete(); }
    }

    private static final Comparator<Job<?>> JOB_ORDER =
            Comparator.<Job<?>>comparingInt(job -> job.priority).thenComparingLong(job -> job.sequence);
    private static final int DECODE_WORKERS = Runtime.getRuntime().maxMemory() >= 256L * 1024 * 1024
            && Runtime.getRuntime().availableProcessors() >= 4 ? 2 : 1;

    private final Context context;
    final BookCache cache;
    final ResultCache resultCache;
    final StorageSpace storage;
    final PageBitmaps bitmaps = new PageBitmaps();
    private final Map<String, ReaderStore.Book> knownBooks = new ConcurrentHashMap<>();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService workers = Executors.newFixedThreadPool(8);
    private final ExecutorService disk = Executors.newFixedThreadPool(2);
    private final ExecutorService imageDecoders = Executors.newFixedThreadPool(DECODE_WORKERS);
    private final PriorityQueue<Job<?>> waiting = new PriorityQueue<>(JOB_ORDER);
    private final PriorityQueue<DecodeTask> toDecode = new PriorityQueue<>(
            Comparator.<DecodeTask>comparingInt(task -> task.flight.priority()).thenComparingLong(task -> task.sequence));
    private final Map<String, Flight> flights = new HashMap<>();
    private int limit;
    private int autoLimit;
    private int active;
    private int autoActive;
    private int foregroundLists;
    private int imagesInPipeline;
    private int decoding;
    private boolean keepListSlot;
    private boolean pauseBackground;
    private long nextSequence;
    private boolean closed;
    private volatile PyObject bridge;

    ReaderRepository(Context context, int limit, int autoLimit, int cacheDays) {
        this(context, limit, autoLimit, cacheDays, new StorageSpace(context.getFilesDir()::getUsableSpace));
    }

    ReaderRepository(Context context, int limit, int autoLimit, int cacheDays, StorageSpace storage) {
        this.context = context.getApplicationContext();
        cache = BookCache.open(new File(context.getFilesDir(), "book-cache"), new File(context.getCacheDir(), "pages"), cacheDays);
        resultCache = ResultCache.open(new File(context.getCacheDir(), "result-pages"));
        this.limit = limit;
        this.autoLimit = autoLimit;
        this.storage = storage;
    }

    void setLimits(int limit, int autoLimit) { this.limit = limit; this.autoLimit = autoLimit; pump(); }

    void keepListSlot(boolean enabled) { keepListSlot = enabled; pump(); }

    void pauseBackground(boolean paused) { pauseBackground = paused; pump(); }

    void noteBook(ReaderStore.Book book) { knownBooks.put(book.id(), book); }

    private PyObject bridge() {
        PyObject ready = bridge;
        if (ready != null) return ready;
        synchronized (ReaderRepository.class) {
            if (!Python.isStarted()) Python.start(new AndroidPlatform(context));
            if (bridge == null) bridge = Python.getInstance().getModule("jm_bridge");
            return bridge;
        }
    }

    Ticket search(ReaderStore.Query query, int page, List<ReaderStore.Book> favorites, boolean force,
                  Consumer<SearchPage> cached, BiConsumer<SearchPage, Exception> done) {
        return search(query, page, favorites, "[]", force, cached, done);
    }

    Ticket search(ReaderStore.Query query, int page, List<ReaderStore.Book> favorites, String activity, boolean force,
                  Consumer<SearchPage> cached, BiConsumer<SearchPage, Exception> done) {
        boolean personal = query.order().equals(ReaderStore.Query.PERSONAL);
        String seeds = personal ? seeds(favorites) : "";
        String queryKey = new JSONArray(java.util.Arrays.asList(query.text(), query.mode(), query.order(), query.period(), seeds)).toString();
        String key = page == 1 ? queryKey : page + ":" + queryKey;
        Consumer<SearchPage> snapshot = page == 1 ? cached : null;
        if (personal) {
            return recommendations(0, "personal:" + page, page, force, snapshot, done,
                    new RecommendationInput(seeds, activity, true, key));
        }
        return result(0, key, force, snapshot,
                () -> bridge().callAttr("search", query.text(), query.mode(), query.order(), query.period(), page).toString(),
                done, null);
    }

    Ticket related(ReaderStore.Book book, String activity, BiConsumer<SearchPage, Exception> done) {
        String seeds = seeds(java.util.Collections.singletonList(book));
        return recommendations(8, "related-profile:" + seeds, 1, false, null, done,
                new RecommendationInput(seeds, activity, false, "related:" + seeds));
    }

    private Ticket recommendations(int priority, String key, int page, boolean force, Consumer<SearchPage> cached,
                                  BiConsumer<SearchPage, Exception> done, RecommendationInput input) {
        return result(priority, key, force, cached,
                () -> bridge().callAttr("recommend", input.seeds(), page, input.personal(), input.activity()).toString(),
                done, input);
    }

    private static String seeds(List<ReaderStore.Book> books) {
        JSONArray seeds = new JSONArray();
        for (ReaderStore.Book book : books) {
            try { seeds.put(book.json()); } catch (org.json.JSONException ignored) {}
        }
        return seeds.toString();
    }

    private Ticket result(int priority, String key, boolean force, Consumer<SearchPage> cached,
                          Callable<String> fetch, BiConsumer<SearchPage, Exception> done, RecommendationInput input) {
        Deferred request = new Deferred();
        disk.execute(() -> {
            ResultCache.Snapshot snapshot = resultCache.read(key);
            if (snapshot == null && input != null) snapshot = resultCache.read(input.legacyKey());
            SearchPage available = null;
            boolean fresh = false;
            if (snapshot != null) {
                try {
                    JSONObject page = new JSONObject(input == null ? snapshot.json()
                            : bridge().callAttr("rerank_recommendations", input.seeds(), input.activity(),
                                    input.personal(), snapshot.json()).toString());
                    available = parseSearch(page);
                    fresh = snapshot.fresh() && page.optBoolean("current", true);
                } catch (Exception ignored) {}
            }
            SearchPage saved = available;
            boolean current = fresh;
            ui.post(() -> {
                if (closed || request.cancelled) return;
                if (saved != null && !force && current) {
                    done.accept(saved, null);
                    return;
                }
                if (saved != null && cached != null && !saved.items().isEmpty()) cached.accept(saved);
                request.delegate = submit(priority, () -> {
                    long revision = resultCache.generation();
                    String payload = fetch.call();
                    SearchPage value = parseSearch(new JSONObject(payload));
                    if (input != null && request.cancelled) return value;
                    if (!value.items().isEmpty()) resultCache.write(key, payload, revision);
                    else resultCache.remove(key, revision);
                    return value;
                }, (value, error) -> {
                    if (error != null && saved != null && cached == null) done.accept(saved, null);
                    else done.accept(value, error);
                });
            });
        });
        return request;
    }

    private SearchPage parseSearch(JSONObject json) throws Exception {
        JSONArray rows = json.getJSONArray("items");
        List<ReaderStore.Book> books = new ArrayList<>();
        for (int position = 0; position < rows.length(); position++) {
            ReaderStore.Book book = ReaderStore.Book.read(rows.getJSONObject(position));
            noteBook(book);
            books.add(book);
        }
        return new SearchPage(books, json.getInt("next"), json.optBoolean("fallback"));
    }

    Ticket albumIndex(String id, boolean refresh, BiConsumer<Plan, Exception> done) {
        return albumIndex(id, refresh, 0, done);
    }

    Ticket albumIndex(String id, boolean refresh, int priority, BiConsumer<Plan, Exception> done) {
        return submit(priority, () -> {
            long revision = cache.epoch();
            JSONObject json = refresh ? null : cache.json(id, "index.json");
            if (json != null) {
                try {
                    Plan cached = parsePlan(id, json);
                    if (!cached.parts().isEmpty()) return cached;
                } catch (Exception ignored) {}
            }
            json = new JSONObject(bridge().callAttr("album_index", id, refresh).toString());
            Plan result = parsePlan(id, json);
            noteBook(result.book());
            if (!result.parts().isEmpty()) cache.saveJson(id, "index.json", json, result.book(), revision);
            return result;
        }, done);
    }

    private static Plan parsePlan(String id, JSONObject json) throws Exception {
        ReaderStore.Book book = ReaderStore.Book.read(json.getJSONObject("book"));
        if (!id.equals(book.id())) throw new IOException("Catalogue returned another work");
        String author = json.optString("author", book.author());
        if (book.author().isEmpty() && !author.isEmpty()) {
            book = new ReaderStore.Book(book.id(), book.title(), book.tags(), author, book.works(), book.characters());
        }
        return new Plan(book, author, ReaderStore.strings(json.getJSONArray("parts")));
    }

    Ticket chapter(String albumId, String id, int priority, BiConsumer<ChapterPages, Exception> done) {
        return submit(priority, () -> {
            if (!id.matches("[0-9]+")) throw new IOException("Invalid chapter ID");
            String name = id + ".json";
            long revision = cache.epoch();
            JSONObject group = cache.json(albumId, name);
            if (group != null) {
                try {
                    ChapterPages cached = parseChapter(albumId, id, group);
                    if (!cached.pages().isEmpty()) return cached;
                } catch (Exception ignored) {}
            }
            group = new JSONObject(bridge().callAttr("pages_for_chapter", id).toString());
            ChapterPages result = parseChapter(albumId, id, group);
            if (!result.pages().isEmpty()) cache.saveJson(albumId, name, group, knownBooks.get(albumId), revision);
            return result;
        }, done);
    }

    private static ChapterPages parseChapter(String albumId, String id, JSONObject group) throws Exception {
        String name = group.getString("title");
        JSONArray items = group.getJSONArray("pages");
        List<Page> pages = new ArrayList<>();
        for (int page = 0; page < items.length(); page++) {
            JSONObject row = items.getJSONObject(page);
            pages.add(new Page(new Media(row.getString("key"), albumId, row.getString("url"),
                    row.getInt("scramble")), id, page));
        }
        return new ChapterPages(name, pages);
    }

    static Page readerPage(int chapterIndex, Page page) {
        if (chapterIndex != 0 || page.inChapter() != 0) return page;
        Media media = page.media();
        return new Page(new Media("a-" + media.albumId(), media.albumId(), media.url(), media.scramble()),
                page.chapterId(), page.inChapter());
    }

    record OfflineState(int cached, int total, boolean complete) {}

    OfflineState inspectOffline(String id) {
        int cached = 0;
        int total = 0;
        boolean complete = true;
        try {
            Plan plan = parsePlan(id, cache.peekJson(id, "index.json"));
            for (int index = 0; index < plan.parts().size(); index++) {
                String chapterId = plan.parts().get(index);
                JSONObject manifest = cache.peekJson(id, chapterId + ".json");
                if (manifest == null) { complete = false; continue; }
                ChapterPages chapter = parseChapter(id, chapterId, manifest);
                if (chapter.pages().isEmpty()) complete = false;
                for (Page page : chapter.pages()) {
                    total++;
                    if (cache.hasImage(id, readerPage(index, page).media().key() + ".png")) cached++;
                }
            }
        } catch (Exception invalid) { complete = false; }
        return new OfflineState(cached, total, complete && total > 0 && cached == total);
    }

    Ticket image(Media media, int priority, BiConsumer<File, Exception> done) {
        BookCache.Kind kind = media.url() == null ? BookCache.Kind.COVER : BookCache.Kind.PAGES;
        String key = media.albumId() + "/" + kind + "/" + media.key();
        Flight flight = flights.get(key);
        boolean fresh = flight == null;
        if (flight == null) {
            flight = new Flight();
            flights.put(key, flight);
        }
        Subscription subscription = new Subscription(key, flight, priority, done);
        flight.listeners.add(subscription);
        if (fresh) findLocalImage(key, flight, media, kind);
        else subscription.promote(priority);
        return subscription;
    }

    Ticket coverThumbnail(String id, int width, boolean allowNetwork, Consumer<Bitmap> done) {
        Media media = Media.preview(id);
        int targetWidth = Math.min(width, 960);
        PageBitmaps.Key key = PageBitmaps.key(media, targetWidth, Math.max(256, Math.round(targetWidth * COVER_ASPECT)));
        Deferred request = new Deferred();
        disk.execute(() -> {
            if (request.cancelled) return;
            Bitmap cached = localCover(id, key);
            ui.post(() -> {
                if (closed || request.cancelled) return;
                if (cached != null || !allowNetwork) {
                    done.accept(cached);
                    return;
                }
                request.delegate = image(media, 16, (file, error) -> {
                    if (error != null || file == null) { done.accept(null); return; }
                    disk.execute(() -> {
                        if (request.cancelled) return;
                        Bitmap downloaded = bitmaps.decode(key, file);
                        ui.post(() -> { if (!closed && !request.cancelled) done.accept(downloaded); });
                    });
                });
            });
        });
        return request;
    }

    private Bitmap localCover(String id, PageBitmaps.Key key) {
        String name = key.image() + ".png";
        File cover = cache.image(id, BookCache.Kind.COVER, name);
        if (cover != null) {
            Bitmap cropped = bitmaps.decode(key, cover);
            if (cropped != null) return cropped;
            cache.discardImage(id, BookCache.Kind.COVER, name, cover);
        }
        File first = cache.image(id, BookCache.Kind.PAGES, "a-" + id + ".png");
        if (first == null) return null;
        PageBitmaps.Key slice = PageBitmaps.firstPageCover(key);
        return bitmaps.decode(slice, () -> {
            try { return decodeTopCover(first, slice.width()); }
            catch (IOException | RuntimeException unreadable) { return null; }
        });
    }

    private void findLocalImage(String key, Flight flight, Media media, BookCache.Kind kind) {
        disk.execute(() -> {
            File file = cache.image(media.albumId(), kind, media.key() + ".png");
            ui.post(() -> {
                if (closed || flights.get(key) != flight) return;
                if (file != null) finishImage(key, flight, file, null);
                else fetchImage(key, flight, media, kind);
            });
        });
    }

    private void fetchImage(String key, Flight flight, Media media, BookCache.Kind kind) {
        flight.job = submit(flight.priority(), true, () -> transfer(media, kind),
                (staged, error) -> enqueueDecode(key, flight, media, kind, staged, error), StagedImage::discard);
    }

    private void enqueueDecode(String key, Flight flight, Media media, BookCache.Kind kind,
                               StagedImage staged, Exception error) {
        if (error != null || !staged.needsDecode() || flight.listeners.isEmpty()) {
            imagesInPipeline--;
            File cached = staged != null && !staged.needsDecode() ? staged.file() : null;
            if (staged != null) staged.discard();
            finishImage(key, flight, cached, error);
            return;
        }
        DecodeTask task = new DecodeTask(key, flight, media, kind, staged, flight.job.sequence);
        flight.decode = task;
        toDecode.add(task);
        pumpDecoders();
    }

    private void pumpDecoders() {
        while (!closed && decoding < DECODE_WORKERS && !toDecode.isEmpty()) {
            DecodeTask task = toDecode.remove();
            decoding++;
            imageDecoders.execute(task::run);
        }
    }

    private void finishImage(String key, Flight flight, File file, Exception error) {
        flights.remove(key, flight);
        for (Subscription item : new ArrayList<>(flight.listeners)) {
            if (!item.cancelled) item.done.accept(file, error);
        }
    }

    private StagedImage transfer(Media media, BookCache.Kind kind) throws Exception {
        String name = media.key() + ".png";
        long revision = cache.epoch();
        File target = cache.image(media.albumId(), kind, name);
        if (target != null) return new StagedImage(target, null, 0, revision);
        storage.requireForNewFile();
        File source = cache.temporary(".download");
        boolean retained = false;
        try {
            String url = media.url();
            int scramble = media.scramble();
            if (kind == BookCache.Kind.COVER) {
                JSONObject preview = new JSONObject(bridge().callAttr("fetch_preview", media.albumId(),
                        source.getAbsolutePath()).toString());
                url = preview.getString("url");
                scramble = preview.getInt("scramble");
            } else bridge().callAttr("fetch_image", url, source.getAbsolutePath());
            if (source.length() == 0) throw new IOException("Empty image");
            StagedImage staged = new StagedImage(source, url, scramble, revision);
            retained = true;
            return staged;
        } finally {
            if (!retained) source.delete();
        }
    }

    private File restoreImage(StagedImage staged, Media media, BookCache.Kind kind) throws IOException {
        String name = media.key() + ".png";
        storage.requireForNewFile();
        File partial = cache.temporary(".png");
        try {
            bridge().callAttr("decode_image", staged.file().getAbsolutePath(), staged.url(), staged.scramble(),
                    partial.getAbsolutePath());
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(partial.getAbsolutePath(), bounds);
            if (bounds.outWidth < 1 || bounds.outHeight < 1) throw new IOException("Invalid image");
            if (kind == BookCache.Kind.COVER) {
                int coverHeight = Math.round(bounds.outWidth * COVER_ASPECT);
                if (bounds.outHeight > coverHeight) {
                    File cropped = cache.temporary(".png");
                    try {
                        trimCover(partial, cropped);
                        return cache.commit(media.albumId(), kind, name, cropped, knownBooks.get(media.albumId()), staged.revision());
                    } finally { cropped.delete(); }
                }
            }
            return cache.commit(media.albumId(), kind, name, partial, knownBooks.get(media.albumId()), staged.revision());
        } finally {
            partial.delete();
        }
    }

    void invalidateImage(Media media, File expected, Runnable finished) {
        BookCache.Kind kind = media.url() == null ? BookCache.Kind.COVER : BookCache.Kind.PAGES;
        disk.execute(() -> {
            cache.discardImage(media.albumId(), kind, media.key() + ".png", expected);
            ui.post(() -> { if (!closed) finished.run(); });
        });
    }

    private static void trimCover(File source, File target) throws IOException {
        Bitmap artwork = decodeTopCover(source, 1200);
        try (FileOutputStream output = new FileOutputStream(target)) {
            if (!artwork.compress(Bitmap.CompressFormat.PNG, 100, output)) throw new IOException("Cannot encode preview");
        } finally { artwork.recycle(); }
    }

    private static Bitmap decodeTopCover(File source, int maxWidth) throws IOException {
        BitmapRegionDecoder decoder = BitmapRegionDecoder.newInstance(source.getAbsolutePath(), false);
        if (decoder == null) throw new IOException("Invalid preview");
        Bitmap artwork;
        try {
            int width = decoder.getWidth();
            int height = Math.min(decoder.getHeight(), Math.max(1, Math.round(width * COVER_ASPECT)));
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = 1;
            while (width / options.inSampleSize > maxWidth) options.inSampleSize *= 2;
            artwork = decoder.decodeRegion(new Rect(0, 0, width, height), options);
        } finally { decoder.recycle(); }
        if (artwork == null) throw new IOException("Invalid preview region");
        return artwork;
    }

    static Bitmap bitmap(File file, int width, int maxEdge) {
        return bitmap(file, width, maxEdge, Long.MAX_VALUE, 2f);
    }

    static Bitmap bitmap(File file, int width, int maxEdge, long maxPixels, float scale) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
        if (bounds.outWidth < 1 || bounds.outHeight < 1) return null;
        BitmapFactory.Options decode = new BitmapFactory.Options();
        decode.inSampleSize = 1;
        while ((bounds.outWidth / decode.inSampleSize > width * scale)
                || (Math.max(bounds.outHeight, bounds.outWidth) / decode.inSampleSize > maxEdge)
                || ((long) (bounds.outWidth / decode.inSampleSize) * (bounds.outHeight / decode.inSampleSize) > maxPixels)) {
            decode.inSampleSize *= 2;
        }
        return BitmapFactory.decodeFile(file.getAbsolutePath(), decode);
    }

    void close() {
        closed = true;
        waiting.clear();
        for (DecodeTask task : toDecode) task.staged.discard();
        toDecode.clear();
        flights.clear();
        disk.shutdown();
        imageDecoders.shutdown();
        bitmaps.close();
        workers.shutdown();
    }

    private <Value> Job<Value> submit(int priority, Callable<Value> action, BiConsumer<Value, Exception> done) {
        return submit(priority, false, action, done, ignored -> {});
    }

    private <Value> Job<Value> submit(int priority, boolean transfer, Callable<Value> action,
                                      BiConsumer<Value, Exception> done, Consumer<Value> discard) {
        Job<Value> job = new Job<>(priority, nextSequence++, transfer, action, done, discard);
        if (!closed) { waiting.add(job); pump(); }
        return job;
    }

    private void pump() {
        while (!closed && active < limit && !waiting.isEmpty()) {
            Job<?> job = waiting.peek();
            if (transferBlocked(job)) {
                job = waiting.stream().filter(candidate -> !transferBlocked(candidate)).min(JOB_ORDER).orElse(null);
                if (job == null) return;
            }
            int priority = job.priority;
            if (priority >= 4 && (pauseBackground || autoActive >= autoLimit)) return;
            if (keepListSlot && limit > 1 && priority > 0 && foregroundLists == 0 && active >= limit - 1) return;
            waiting.remove(job);
            job.started = true;
            job.background = job.priority >= 4;
            if (job.background) autoActive++;
            if (priority == 0) foregroundLists++;
            if (job.transfer) imagesInPipeline++;
            active++;
            workers.execute(job::run);
        }
    }

    private boolean transferBlocked(Job<?> job) {
        int capacity = Math.max(4, limit + DECODE_WORKERS);
        return job.transfer && imagesInPipeline >= (job.priority >= 4 ? capacity - 1 : capacity);
    }

    private final class Job<Value> implements Ticket {
        int priority;
        final long sequence;
        final boolean transfer;
        final Callable<Value> action;
        final BiConsumer<Value, Exception> done;
        final Consumer<Value> discard;
        boolean started;
        boolean background;
        boolean cancelled;

        Job(int priority, long sequence, boolean transfer, Callable<Value> action, BiConsumer<Value, Exception> done,
            Consumer<Value> discard) {
            this.priority = priority;
            this.sequence = sequence;
            this.transfer = transfer;
            this.action = action;
            this.done = done;
            this.discard = discard;
        }

        @Override public void cancel() {
            cancelled = true;
            if (!started) waiting.remove(this);
        }

        @Override public void promote(int priority) { setPriority(Math.min(this.priority, priority)); }

        void setPriority(int value) {
            if (!started && !cancelled && value != priority && waiting.remove(this)) {
                priority = value;
                waiting.add(this);
            }
        }

        void run() {
            Value value = null;
            Exception error = null;
            try { value = action.call(); }
            catch (Exception problem) { error = problem; }
            Value result = value;
            Exception failure = error;
            ui.post(() -> {
                active--;
                if (background) autoActive--;
                if (priority == 0) foregroundLists--;
                try {
                    if (!cancelled && !closed) done.accept(result, failure);
                    else if (result != null) discard.accept(result);
                } finally { pump(); }
            });
        }
    }

    private final class DecodeTask {
        final String key;
        final Flight flight;
        final Media media;
        final BookCache.Kind kind;
        final StagedImage staged;
        final long sequence;

        DecodeTask(String key, Flight flight, Media media, BookCache.Kind kind, StagedImage staged, long sequence) {
            this.key = key;
            this.flight = flight;
            this.media = media;
            this.kind = kind;
            this.staged = staged;
            this.sequence = sequence;
        }

        void run() {
            File decoded = null;
            Exception failure = null;
            try { decoded = restoreImage(staged, media, kind); }
            catch (Exception error) { failure = error; }
            finally { staged.discard(); }
            File file = decoded;
            Exception error = failure;
            ui.post(() -> {
                decoding--;
                imagesInPipeline--;
                try { if (!closed) finishImage(key, flight, file, error); }
                finally { pumpDecoders(); pump(); }
            });
        }
    }

    private final class Flight {
        Job<StagedImage> job;
        DecodeTask decode;
        final List<Subscription> listeners = new ArrayList<>();
        int priority() { return listeners.stream().mapToInt(item -> item.priority).min().orElse(30); }
    }

    private static final class Deferred implements Ticket {
        private volatile boolean cancelled;
        private Ticket delegate;
        @Override public void cancel() { if (delegate != null) delegate.cancel(); cancelled = true; }
    }

    private final class Subscription implements Ticket {
        final String key;
        final Flight flight;
        final BiConsumer<File, Exception> done;
        int priority;
        boolean cancelled;

        Subscription(String key, Flight flight, int priority, BiConsumer<File, Exception> done) {
            this.key = key;
            this.flight = flight;
            this.priority = priority;
            this.done = done;
        }

        @Override public void cancel() {
            if (cancelled) return;
            cancelled = true;
            flight.listeners.remove(this);
            if (flight.listeners.isEmpty() && flight.decode != null && toDecode.remove(flight.decode)) {
                flight.decode.staged.discard();
                imagesInPipeline--;
                flights.remove(key, flight);
                pump();
            } else if (flight.listeners.isEmpty() && (flight.job == null || !flight.job.started)) {
                if (flight.job != null) flight.job.cancel();
                flights.remove(key, flight);
            } else resetPriority();
        }

        @Override public void promote(int value) { priority = value; resetPriority(); pump(); }

        private void resetPriority() {
            if (flight.job != null) flight.job.setPriority(flight.priority());
            if (flight.decode != null && toDecode.remove(flight.decode)) toDecode.add(flight.decode);
        }
    }
}
