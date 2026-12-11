package net.pagecurrent.reader;

import android.graphics.Bitmap;
import android.util.LruCache;
import java.io.File;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

final class PageBitmaps {
    record Key(String albumId, String image, int width, int maxEdge, boolean preview) {}
    private final LruCache<Key, Bitmap> covers;
    private final LruCache<Key, Bitmap> pages;
    private final AtomicInteger generation = new AtomicInteger();
    private final ThreadPoolExecutor ahead = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(4), new ThreadPoolExecutor.DiscardPolicy());

    PageBitmaps() {
        int total = (int) Math.min(64L * 1024 * 1024, Runtime.getRuntime().maxMemory() / 6);
        covers = pool(Math.max(1, total / 3));
        pages = pool(Math.max(1, total - total / 3));
    }

    private static LruCache<Key, Bitmap> pool(int bytes) {
        return new LruCache<>(bytes) {
            @Override protected int sizeOf(Key key, Bitmap value) { return value.getAllocationByteCount(); }
        };
    }

    static Key key(ReaderRepository.Media media, int width, int maxEdge) {
        return new Key(media.albumId(), media.key(), widthBucket(width), maxEdge, media.url() == null);
    }

    static Key firstPageCover(Key cover) {
        return new Key(cover.albumId(), "a-" + cover.albumId(), cover.width(), cover.maxEdge(), true);
    }

    private static int widthBucket(int width) { return 128 * ((Math.max(1, width) + 127) / 128); }

    Bitmap get(Key key) { return pool(key).get(key); }

    void prepare(Key key, File file) {
        if (get(key) == null) ahead.execute(() -> decode(key, file));
    }

    Bitmap decode(Key key, File file) {
        long pixelBudget = Math.max(250_000, Math.min(2_600_000, pool(key).maxSize() / 12));
        return decode(key, () -> ReaderRepository.bitmap(file, key.width(), key.maxEdge(), pixelBudget, 1.75f));
    }

    Bitmap decode(Key key, Supplier<Bitmap> source) {
        Bitmap existing = get(key);
        if (existing != null) return existing;
        int revision = generation.get();
        Bitmap decoded = source.get();
        synchronized (this) {
            if (decoded != null && revision == generation.get()) pool(key).put(key, decoded);
        }
        return decoded;
    }

    synchronized void clear() {
        generation.incrementAndGet();
        ahead.getQueue().clear();
        covers.evictAll();
        pages.evictAll();
    }

    void close() { ahead.shutdownNow(); clear(); }

    private LruCache<Key, Bitmap> pool(Key key) { return key.preview() ? covers : pages; }
}
