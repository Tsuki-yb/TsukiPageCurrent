package net.pagecurrent.reader;

import android.util.AtomicFile;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

final class ResultCache {
    private static final Map<File, ResultCache> OPEN_CACHES = new HashMap<>();

    static synchronized ResultCache open(File directory) {
        return OPEN_CACHES.computeIfAbsent(directory, ResultCache::new);
    }

    record Snapshot(String json, boolean fresh) {}
    private static final long FRESH_MS = TimeUnit.MINUTES.toMillis(2);
    private static final long RETAIN_MS = TimeUnit.DAYS.toMillis(7);
    private static final int MAX_ENTRIES = 40;
    private final File directory;
    private long generation;

    ResultCache(File directory) { this.directory = directory; }

    synchronized long generation() { return generation; }

    synchronized Snapshot read(String key) {
        File source = file(key);
        if (!source.isFile()) return null;
        long age = System.currentTimeMillis() - source.lastModified();
        if (age >= RETAIN_MS) { new AtomicFile(source).delete(); return null; }
        try {
            return new Snapshot(new String(new AtomicFile(source).readFully(), StandardCharsets.UTF_8), age < FRESH_MS);
        } catch (Exception ignored) { return null; }
    }

    synchronized void write(String key, String json, long revision) {
        if (revision != generation || (!directory.isDirectory() && !directory.mkdirs())) return;
        AtomicFile target = new AtomicFile(file(key));
        FileOutputStream stream = null;
        try {
            stream = target.startWrite();
            stream.write(json.getBytes(StandardCharsets.UTF_8));
            target.finishWrite(stream);
        } catch (Exception ignored) { if (stream != null) target.failWrite(stream); }
        File[] entries = entries();
        Arrays.sort(entries, Comparator.comparingLong(File::lastModified).reversed());
        for (int index = MAX_ENTRIES; index < entries.length; index++) new AtomicFile(entries[index]).delete();
    }

    synchronized void clear() {
        generation++;
        for (File entry : entries()) new AtomicFile(entry).delete();
    }

    synchronized void remove(String key, long revision) {
        if (revision == generation) new AtomicFile(file(key)).delete();
    }

    private File[] entries() {
        File[] files = directory.listFiles((dir, name) -> name.endsWith(".json"));
        return files == null ? new File[0] : files;
    }

    private File file(String key) {
        return new File(directory, UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)) + ".json");
    }
}
