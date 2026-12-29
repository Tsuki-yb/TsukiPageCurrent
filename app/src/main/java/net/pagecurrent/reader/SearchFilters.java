package net.pagecurrent.reader;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** Stored separately from the source keyword so that cached pages can be reused across filters. */
record SearchFilters(List<String> include, boolean all, List<String> exclude, String title, String author,
                     String blockedTitle, boolean hideRead, boolean hideFavorites) {
    private static final Pattern SPACES = Pattern.compile("\\s+");
    static final SearchFilters NONE = new SearchFilters(Collections.emptyList(), false, Collections.emptyList(),
            "", "", "", false, false);

    SearchFilters {
        include = distinct(include);
        exclude = distinct(exclude);
        title = title.trim();
        author = author.trim();
        blockedTitle = blockedTitle.trim();
    }

    static String key(String text) {
        return SPACES.matcher(LocalFilter.normalize(text).trim()).replaceAll(" ");
    }

    static List<String> parse(String text) {
        return distinct(Arrays.asList(text.split("[,，、;；\\n]+")));
    }

    static List<String> distinct(List<String> tags) {
        LinkedHashMap<String, String> values = new LinkedHashMap<>();
        for (String tag : tags) {
            String key = key(tag);
            if (!key.isEmpty()) values.putIfAbsent(key, tag.trim());
        }
        return Collections.unmodifiableList(new ArrayList<>(values.values()));
    }

    static boolean contains(List<String> tags, String value) {
        String target = key(value);
        for (String tag : tags) if (key(tag).equals(target)) return true;
        return false;
    }

    SearchFilters withIncluded(List<String> tags) {
        List<String> combined = new ArrayList<>(include);
        combined.addAll(tags);
        return new SearchFilters(combined, all, exclude, title, author, blockedTitle, hideRead, hideFavorites);
    }

    boolean hasSearchTerm() {
        return !include.isEmpty() || !title.isEmpty() || !author.isEmpty();
    }

    boolean active() {
        return hasSearchTerm() || !exclude.isEmpty() || !blockedTitle.isEmpty() || hideRead || hideFavorites;
    }

    Set<String> hiddenIds(ReaderStore store) {
        if (!hideRead && !hideFavorites) return Collections.emptySet();
        Set<String> ids = new HashSet<>();
        if (hideRead) for (ReaderStore.Progress entry : store.reading()) ids.add(entry.book().id());
        if (hideFavorites) for (ReaderStore.Book book : store.favorites()) ids.add(book.id());
        return ids;
    }

    boolean matches(ReaderStore.Book book) {
        return matches(book, false);
    }

    boolean couldMatch(ReaderStore.Book book) {
        return matches(book, true);
    }

    boolean needsMetadata(ReaderStore.Book book) {
        return (!author.isEmpty() && book.author().isEmpty())
                || ((!include.isEmpty() || !exclude.isEmpty()) && book.tags().isEmpty());
    }

    private boolean matches(ReaderStore.Book book, boolean allowUnknown) {
        if (!title.isEmpty() && !key(book.title()).contains(key(title))) return false;
        if (!blockedTitle.isEmpty() && key(book.title()).contains(key(blockedTitle))) return false;
        if (!author.isEmpty() && !(allowUnknown && book.author().isEmpty())
                && !key(book.author()).contains(key(author))) return false;
        if ((allowUnknown && book.tags().isEmpty()) || (include.isEmpty() && exclude.isEmpty())) return true;
        Set<String> actual = new HashSet<>();
        for (String tag : book.tags()) actual.add(key(tag));
        for (String tag : exclude) if (actual.contains(key(tag))) return false;
        for (String tag : include) {
            boolean present = actual.contains(key(tag));
            if (all && !present) return false;
            if (!all && present) return true;
        }
        return all || include.isEmpty();
    }

    String summary() {
        List<String> parts = new ArrayList<>();
        if (!include.isEmpty()) parts.add((include.size() == 1 ? "标签 " : all ? "全部含有 " : "任一即可 ")
                + android.text.TextUtils.join("、", include));
        if (!exclude.isEmpty()) parts.add("排除 " + android.text.TextUtils.join("、", exclude));
        if (!title.isEmpty()) parts.add("标题含 " + title);
        if (!author.isEmpty()) parts.add("作者含 " + author);
        if (!blockedTitle.isEmpty()) parts.add("标题不含 " + blockedTitle);
        if (hideRead) parts.add("隐藏已读");
        if (hideFavorites) parts.add("隐藏收藏");
        return android.text.TextUtils.join(" · ", parts);
    }

    JSONObject json() throws JSONException {
        return new JSONObject().put("include", new JSONArray(include)).put("all", all)
                .put("exclude", new JSONArray(exclude)).put("title", title).put("author", author)
                .put("blockedTitle", blockedTitle).put("hideRead", hideRead).put("hideFavorites", hideFavorites);
    }

    static SearchFilters read(JSONObject data) {
        if (data == null) return NONE;
        return new SearchFilters(ReaderStore.strings(data.optJSONArray("include")), data.optBoolean("all"),
                ReaderStore.strings(data.optJSONArray("exclude")), data.optString("title"), data.optString("author"),
                data.optString("blockedTitle"), data.optBoolean("hideRead"), data.optBoolean("hideFavorites"));
    }
}
