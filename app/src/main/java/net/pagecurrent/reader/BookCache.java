package net.pagecurrent.reader;

import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.zip.CRC32;

final class BookCache {
    private static final Map<File, BookCache> OPEN_CACHES = new HashMap<>();

    static synchronized BookCache open(File root, File legacyImages, int days) {
        BookCache cache = OPEN_CACHES.get(root);
        if (cache == null) {
            cache = new BookCache(root, legacyImages, days);
            OPEN_CACHES.put(root, cache);
        } else cache.setDays(days);
        return cache;
    }

    private record Scope(String id, Kind kind) {}
    enum Kind { COVER, CONTENTS, PAGES }
    record Entry(ReaderStore.Book book, long updated, long[] bytes, int[] counts) {
        long total() { return bytes[0] + bytes[1] + bytes[2]; }
        int count(Kind kind) { return counts[kind.ordinal()]; }
    }

    private final File root;
    private final File legacyImages;
    private int days;
    private long epoch;
    private final Map<Scope, Long> clears = new HashMap<>();
    private Set<String> pinned = java.util.Collections.emptySet();

    BookCache(File root, File legacyImages, int days) {
        this.root = root;
        this.legacyImages = legacyImages;
        this.days = days;
    }

    synchronized void setDays(int value) { days = value; }
    synchronized void setPinned(Set<String> ids) { pinned = new java.util.HashSet<>(ids); }
    synchronized long epoch() { return epoch; }

    private File bookDir(String id) {
        if (!id.matches("[0-9]+")) throw new IllegalArgumentException("Invalid book ID");
        return new File(root, id);
    }

    private File kindDir(String id, Kind kind) { return new File(bookDir(id), kind.name()); }

    private File file(String id, Kind kind, String name) {
        if (!name.matches("(?:index|[0-9]+)\\.json|[acp]-[0-9]+(?:-[0-9]+)?\\.png")) {
            throw new IllegalArgumentException("Invalid cache filename");
        }
        return new File(kindDir(id, kind), name);
    }

    private long cutoff(long now) { return days == 0 ? 0 : now - TimeUnit.DAYS.toMillis(days); }

    synchronized File hit(String id, Kind kind, String name) {
        long now = System.currentTimeMillis();
        File target = peek(id, kind, name);
        if (target != null) target.setLastModified(now);
        return target;
    }

    private File peek(String id, Kind kind, String name) {
        File target = file(id, kind, name);
        if (!target.isFile() || target.length() == 0) return null;
        return pinned.contains(id) || target.lastModified() >= cutoff(System.currentTimeMillis()) ? target : null;
    }

    JSONObject peekJson(String id, String name) {
        File target;
        synchronized (this) { target = peek(id, Kind.CONTENTS, name); }
        return target == null ? null : read(target);
    }

    boolean hasImage(String id, String name) {
        File target;
        long length;
        long modified;
        synchronized (this) {
            target = peek(id, Kind.PAGES, name);
            if (target == null) return false;
            length = target.length();
            modified = target.lastModified();
        }
        if (validPngChunks(target)) return true;
        synchronized (this) {
            if (target.length() == length && target.lastModified() == modified) target.delete();
        }
        return false;
    }

    synchronized File image(String id, Kind kind, String name) {
        File target = hit(id, kind, name);
        if (target == null || validImage(target)) return target;
        target.delete();
        return null;
    }

    synchronized void discardImage(String id, Kind kind, String name, File expected) {
        File target = file(id, kind, name);
        if (target.equals(expected)) target.delete();
    }

    private static boolean validImage(File target) {
        try (RandomAccessFile input = new RandomAccessFile(target, "r")) {
            if (input.length() < 45 || input.readLong() != 0x89504e470d0a1a0aL) return false;
            input.seek(input.length() - 12);
            return input.readInt() == 0 && input.readInt() == 0x49454e44 && input.readInt() == 0xae426082;
        } catch (IOException ignored) { return false; }
    }

    private static boolean validPngChunks(File target) {
        try (RandomAccessFile input = new RandomAccessFile(target, "r")) {
            long size = input.length();
            if (size < 45 || input.readLong() != 0x89504e470d0a1a0aL) return false;
            CRC32 crc = new CRC32();
            byte[] buffer = new byte[8192];
            boolean header = false;
            boolean data = false;
            while (size - input.getFilePointer() >= 12) {
                int bytes = input.readInt();
                input.readFully(buffer, 0, 4);
                int type = ((buffer[0] & 255) << 24) | ((buffer[1] & 255) << 16)
                        | ((buffer[2] & 255) << 8) | (buffer[3] & 255);
                if (bytes < 0 || bytes > size - input.getFilePointer() - 4) return false;
                if (!header && (type != 0x49484452 || bytes != 13)) return false;
                header = true;
                crc.reset();
                crc.update(buffer, 0, 4);
                for (int left = bytes; left > 0; ) {
                    int count = Math.min(left, buffer.length);
                    input.readFully(buffer, 0, count);
                    crc.update(buffer, 0, count);
                    left -= count;
                }
                if ((int) crc.getValue() != input.readInt()) return false;
                if (type == 0x49444154) data = true;
                if (type == 0x49454e44) return data && bytes == 0 && input.getFilePointer() == size;
            }
        } catch (IOException ignored) {}
        return false;
    }

    JSONObject json(String id, String name) {
        File target = hit(id, Kind.CONTENTS, name);
        return target == null ? null : read(target);
    }

    private static JSONObject read(File target) {
        if (!target.isFile()) return null;
        try (FileInputStream input = new FileInputStream(target); ByteArrayOutputStream data = new ByteArrayOutputStream()) {
            byte[] block = new byte[8192];
            int count;
            while ((count = input.read(block)) != -1) data.write(block, 0, count);
            return new JSONObject(new String(data.toByteArray(), StandardCharsets.UTF_8));
        } catch (Exception ignored) { return null; }
    }

    void saveJson(String id, String name, JSONObject json, ReaderStore.Book book, long revision) {
        try {
            File partial = temporary(".json");
            try {
                write(partial, json);
                commit(id, Kind.CONTENTS, name, partial, book, revision);
            } finally { partial.delete(); }
        } catch (IOException ignored) {}
    }

    private static void write(File target, JSONObject json) throws IOException {
        try (FileOutputStream output = new FileOutputStream(target)) {
            output.write(json.toString().getBytes(StandardCharsets.UTF_8));
        }
    }

    File temporary(String suffix) throws IOException {
        File staging = new File(root, "staging");
        mkdir(staging);
        return File.createTempFile("pending-", suffix, staging);
    }

    synchronized File commit(String id, Kind kind, String name, File partial, ReaderStore.Book book, long revision)
            throws IOException {
        if (clears.getOrDefault(new Scope(null, null), 0L) > revision
                || clears.getOrDefault(new Scope(null, kind), 0L) > revision
                || clears.getOrDefault(new Scope(id, null), 0L) > revision
                || clears.getOrDefault(new Scope(id, kind), 0L) > revision) {
            throw new IOException("Cache cleared during fetch");
        }
        File target = file(id, kind, name);
        mkdir(target.getParentFile());
        if (!partial.renameTo(target)) throw new IOException("Cannot store cache file");
        if (kind == Kind.COVER && name.startsWith("c-")) {
            file(id, Kind.COVER, "a-" + id + ".png").delete();
        }
        if (book != null) {
            File label = new File(bookDir(id), "book.json");
            if (!label.isFile()) {
                try { write(label, book.json()); } catch (Exception ignored) {}
            }
        }
        return target;
    }

    private static void mkdir(File dir) throws IOException {
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) throw new IOException("Cannot create cache directory");
    }

    List<Entry> list() {
        List<Entry> entries = new ArrayList<>();
        for (File dir : children(root)) {
            String id = dir.getName();
            if (!dir.isDirectory() || !id.matches("[0-9]+")) continue;
            long[] bytes = new long[Kind.values().length];
            int[] counts = new int[bytes.length];
            long updated = 0;
            for (Kind kind : Kind.values()) {
                for (File file : children(kindDir(id, kind))) {
                    if (!file.isFile() || file.length() == 0) continue;
                    updated = Math.max(updated, file.lastModified());
                    bytes[kind.ordinal()] += file.length();
                    counts[kind.ordinal()]++;
                }
            }
            if (updated == 0) continue;
            ReaderStore.Book book = null;
            try { book = ReaderStore.Book.read(read(new File(dir, "book.json"))); } catch (Exception ignored) {}
            entries.add(new Entry(book == null ? new ReaderStore.Book(id, "JM " + id, new ArrayList<>()) : book,
                    updated, bytes, counts));
        }
        entries.sort(Comparator.comparingLong(Entry::updated).reversed());
        return entries;
    }

    synchronized void prune() { sweep(null, null, cutoff(System.currentTimeMillis()), false); }
    synchronized void clear(String id, Kind kind) {
        if (id == null && kind == null) clears.clear();
        clears.put(new Scope(id, kind), ++epoch);
        sweep(id, kind, Long.MAX_VALUE, true);
    }

    private void sweep(String id, Kind selected, long deadline, boolean manual) {
        if (deadline <= 0) return;
        for (File dir : children(root)) {
            String key = dir.getName();
            if (!dir.isDirectory() || !key.matches("[0-9]+") || (id != null && !id.equals(key))) continue;
            boolean kept = false;
            for (Kind kind : Kind.values()) {
                File group = kindDir(key, kind);
                if ((manual || !pinned.contains(key)) && (selected == null || selected == kind)) {
                    for (File file : children(group)) if (file.isFile() && file.lastModified() < deadline) file.delete();
                }
                if (children(group).length == 0) group.delete(); else kept = true;
            }
            if (!kept) {
                new File(dir, "book.json").delete();
                dir.delete();
            }
        }
        for (File file : children(legacyImages)) {
            if (!file.isFile() || file.lastModified() >= deadline) continue;
            String name = file.getName();
            boolean related = id == null || name.equals("a-" + id + ".png");
            if (related && selected == null) file.delete();
        }
        if (!manual) {
            long stale = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1);
            for (File file : children(new File(root, "staging"))) {
                if (file.isFile() && file.lastModified() < stale) file.delete();
            }
        }
    }

    private static File[] children(File dir) {
        File[] files = dir.listFiles();
        return files == null ? new File[0] : files;
    }
}
