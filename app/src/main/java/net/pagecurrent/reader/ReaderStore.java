package net.pagecurrent.reader;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;

final class ReaderStore {
    enum Interaction { OPEN, READ, METADATA }
    private static final String ACTIVITY = "recommendation_activity";
    private static final long ACTIVITY_RETENTION = TimeUnit.DAYS.toMillis(30);
    record Book(String id, String title, List<String> tags, String author, List<String> works, List<String> characters) {
        Book(String id, String title, List<String> tags) { this(id, title, tags, ""); }
        Book(String id, String title, List<String> tags, String author) {
            this(id, title, tags, author, Collections.emptyList(), Collections.emptyList());
        }

        static Book read(JSONObject data) throws JSONException {
            String id = data.getString("id");
            if (!id.matches("[0-9]+")) throw new JSONException("Invalid book ID");
            return new Book(id, data.getString("title"), strings(data.optJSONArray("tags")), data.optString("author"),
                    strings(data.optJSONArray("works")), strings(data.optJSONArray("characters")));
        }

        JSONObject json() throws JSONException {
            JSONObject result = new JSONObject().put("id", id).put("title", title)
                    .put("tags", new JSONArray(tags)).put("author", author);
            if (!works.isEmpty()) result.put("works", new JSONArray(works));
            if (!characters.isEmpty()) result.put("characters", new JSONArray(characters));
            return result;
        }

        Book fillMissing(Book saved) {
            return new Book(id, title, tags.isEmpty() ? saved.tags : tags, author.isEmpty() ? saved.author : author,
                    works.isEmpty() ? saved.works : works, characters.isEmpty() ? saved.characters : characters);
        }
    }

    record Query(String text, String mode, String order, String period, SearchFilters filters) {
        Query(String text, String mode, String order, String period) {
            this(text, mode, order, period, SearchFilters.NONE);
        }

        boolean isHome() { return text.isEmpty() && !filters.active(); }
        String label() { return text.isEmpty() ? filters.summary() : text; }

        // A keyword narrows the source first. Without one, query tags directly so an
        // OR search can also find books carrying only the second or later tag.
        List<Query> sources() {
            if (!text.isEmpty() || !filters.hasSearchTerm()) return Collections.singletonList(this);
            List<Query> sources = new ArrayList<>();
            for (String tag : filters.include()) {
                sources.add(new Query(tag, "tag", order, period));
                if (filters.all()) break;
            }
            if (sources.isEmpty()) {
                boolean byAuthor = !filters.author().isEmpty();
                sources.add(new Query(byAuthor ? filters.author() : filters.title(), byAuthor ? "author" : "title",
                        order, period));
            }
            return sources;
        }

        static final Query HOME = new Query("", "all", "tf", "a");
        static final String PERSONAL = "personal";

        static Query recommendation(String order, String period) {
            return new Query("", "all", order, order.equals("mv") ? period : "a");
        }

        JSONObject json() throws JSONException {
            JSONObject data = new JSONObject().put("text", text).put("mode", mode).put("order", order).put("period", period);
            if (filters.active()) data.put("filters", filters.json());
            return data;
        }

        static Query read(JSONObject data) {
            return new Query(data.optString("text"), data.optString("mode", "all"),
                    data.optString("order", "tf"), data.optString("period", "a"),
                    SearchFilters.read(data.optJSONObject("filters")));
        }
    }

    record Progress(Book book, int page, int total, int offset, String chapterId, int chapterPage, float fraction) {
        Progress(Book book, int page, int total, int offset) { this(book, page, total, offset, "", -1, -1f); }
    }
    private final SharedPreferences prefs;

    ReaderUi.Appearance appearance() {
        String name = prefs.getString("appearance", ReaderUi.Appearance.DARK.name());
        for (ReaderUi.Appearance choice : ReaderUi.Appearance.values()) {
            if (choice.name().equals(name)) return choice;
        }
        return ReaderUi.Appearance.DARK;
    }

    void appearance(ReaderUi.Appearance choice) {
        prefs.edit().putString("appearance", choice.name()).apply();
    }

    ReaderStore(Context context) { prefs = context.getSharedPreferences("pagecurrent", Context.MODE_PRIVATE); }

    boolean accepted() { return prefs.getBoolean("accepted", false); }
    boolean noticeAccepted() { return prefs.getBoolean("mit_notice_v1", false); }
    void acceptNotice() { prefs.edit().putBoolean("accepted", true).putBoolean("mit_notice_v1", true).apply(); }
    Query recommendation() {
        return Query.recommendation(prefs.getString("recommendation_order", Query.HOME.order()),
                prefs.getString("recommendation_period", Query.HOME.period()));
    }
    void recommendation(Query query) {
        prefs.edit().putString("recommendation_order", query.order())
                .putString("recommendation_period", query.period()).apply();
    }

    boolean learnRecommendations() { return prefs.getBoolean("learn_recommendations", true); }
    void learnRecommendations(boolean enabled) { prefs.edit().putBoolean("learn_recommendations", enabled).apply(); }

    String recommendationActivity() {
        return learnRecommendations() ? array(ACTIVITY).toString() : "[]";
    }

    boolean rememberInteraction(Book book, Interaction interaction, long now) {
        if (!learnRecommendations()) return false;
        JSONArray previous = array(ACTIVITY);
        JSONArray remaining = new JSONArray();
        long opened = 0;
        long engaged = 0;
        JSONObject existing = null;
        for (int index = 0; index < previous.length(); index++) {
            JSONObject row = previous.optJSONObject(index);
            if (row == null || now - Math.max(row.optLong("opened"), row.optLong("engaged")) >= ACTIVITY_RETENTION) continue;
            if (book.id().equals(row.optString("id"))) {
                existing = row;
                opened = row.optLong("opened");
                engaged = row.optLong("engaged");
            } else if (remaining.length() < 31) {
                remaining.put(row);
            }
        }
        if (interaction == Interaction.METADATA && existing == null) return false;
        try {
            if (interaction == Interaction.OPEN) {
                if (opened != 0 && now - opened < TimeUnit.MINUTES.toMillis(10)) return false;
                opened = now;
                // Retain richer catalogue metadata when opening a sparse search result.
                if (existing != null) book = Book.read(existing).fillMissing(book);
            }
            if (interaction == Interaction.READ) {
                if (engaged != 0 && now - engaged < TimeUnit.MINUTES.toMillis(30)) return false;
                engaged = now;
            }
            if (existing != null && interaction != Interaction.OPEN) book = book.fillMissing(Book.read(existing));
            JSONObject updated = book.json().put("opened", opened).put("engaged", engaged);
            if (existing != null && updated.toString().equals(existing.toString())) return false;
            JSONArray activity = new JSONArray().put(updated);
            for (int index = 0; index < remaining.length(); index++) activity.put(remaining.getJSONObject(index));
            write(ACTIVITY, activity);
            return true;
        } catch (JSONException ignored) { return false; }
    }

    void clearRecommendationActivity() { clear(ACTIVITY); }

    void forgetRecommendationActivity(String id) {
        JSONArray previous = array(ACTIVITY);
        JSONArray activity = new JSONArray();
        for (int index = 0; index < previous.length(); index++) {
            JSONObject row = previous.optJSONObject(index);
            if (row != null && !id.equals(row.optString("id"))) activity.put(row);
        }
        if (activity.length() != previous.length()) write(ACTIVITY, activity);
    }
    boolean previews() { return prefs.getBoolean("previews", true); }
    void previews(boolean value) { prefs.edit().putBoolean("previews", value).apply(); }
    int workers() { return prefs.getInt("workers", 3); }
    void workers(int value) { prefs.edit().putInt("workers", value).apply(); }
    int autoWorkers() { return Math.min(workers(), prefs.getInt("auto_workers", 2)); }
    void autoWorkers(int value) { prefs.edit().putInt("auto_workers", value).apply(); }
    int columns() { return prefs.getInt("columns", 2); }
    void columns(int value) { prefs.edit().putInt("columns", value).apply(); }
    int previewRows() { return prefs.getInt("preview_rows", 1); }
    void previewRows(int value) { prefs.edit().putInt("preview_rows", value).apply(); }
    int readerAhead() { return prefs.getInt("reader_ahead", -1); }
    void readerAhead(int value) { prefs.edit().putInt("reader_ahead", value).apply(); }
    int cacheDays() { return prefs.getInt("cache_days", 30); }
    void cacheDays(int value) { prefs.edit().putInt("cache_days", value).apply(); }

    List<Query> searches() {
        List<Query> items = new ArrayList<>();
        JSONArray array = array("queries");
        for (int index = 0; index < array.length(); index++) {
            JSONObject item = array.optJSONObject(index);
            if (item != null) items.add(Query.read(item));
        }
        return items;
    }

    void remember(Query query) {
        if (query.text().trim().isEmpty() && !query.filters().active()) return;
        List<Query> items = searches();
        items.remove(query);
        items.add(0, query);
        writeSearches(items);
    }

    void forget(Query query) {
        List<Query> items = searches();
        if (items.remove(query)) writeSearches(items);
    }

    private void writeSearches(List<Query> items) {
        JSONArray array = new JSONArray();
        try {
            for (Query item : items.subList(0, Math.min(60, items.size()))) array.put(item.json());
            write("queries", array);
        } catch (JSONException ignored) {}
    }

    List<Progress> reading() {
        List<Progress> items = new ArrayList<>();
        JSONArray array = array("reading");
        for (int index = 0; index < array.length(); index++) {
            try {
                JSONObject item = array.getJSONObject(index);
                items.add(new Progress(Book.read(item), item.optInt("page"), item.optInt("total"),
                        item.optInt("offset"), item.optString("chapterId"), item.optInt("chapterPage", -1),
                        (float) item.optDouble("fraction", -1)));
            } catch (JSONException ignored) {}
        }
        return items;
    }

    Progress progress(String id) {
        for (Progress item : reading()) if (item.book().id().equals(id)) return item;
        return null;
    }

    void remember(Progress value) {
        List<Progress> items = reading();
        items.removeIf(item -> item.book().id().equals(value.book().id()));
        items.add(0, value);
        writeReading(items);
    }

    void forget(Progress value) {
        List<Progress> items = reading();
        if (items.removeIf(item -> item.book().id().equals(value.book().id()))) writeReading(items);
    }

    private void writeReading(List<Progress> items) {
        JSONArray array = new JSONArray();
        try {
            for (Progress item : items.subList(0, Math.min(150, items.size()))) {
                array.put(item.book().json().put("page", item.page()).put("total", item.total())
                        .put("offset", item.offset()).put("chapterId", item.chapterId())
                        .put("chapterPage", item.chapterPage()).put("fraction", item.fraction()));
            }
            write("reading", array);
        } catch (JSONException ignored) {}
    }

    List<Book> favorites() {
        List<Book> items = new ArrayList<>();
        JSONArray array = array("favorites");
        for (int index = 0; index < array.length(); index++) {
            try { items.add(Book.read(array.getJSONObject(index))); } catch (JSONException ignored) {}
        }
        return items;
    }

    boolean favorite(String id) {
        for (Book item : favorites()) if (item.id().equals(id)) return true;
        return false;
    }

    enum OfflineStatus { QUEUED, PAUSED, READY, FAILED, LOW_SPACE }
    record Offline(Book book, OfflineStatus status) {}

    List<Offline> offline() {
        List<Offline> result = new ArrayList<>();
        JSONArray items = array("offline");
        for (int index = 0; index < items.length(); index++) {
            try {
                JSONObject item = items.getJSONObject(index);
                result.add(new Offline(Book.read(item), OfflineStatus.valueOf(item.getString("status"))));
            } catch (JSONException | IllegalArgumentException ignored) {}
        }
        return result;
    }

    void offline(Book book, OfflineStatus status) {
        List<Offline> items = offline();
        int position = 0;
        while (position < items.size() && !items.get(position).book().id().equals(book.id())) position++;
        if (position < items.size()) items.remove(position);
        if (status != null) items.add(position, new Offline(book, status));
        JSONArray data = new JSONArray();
        try {
            for (Offline item : items) data.put(item.book().json().put("status", item.status().name()));
            write("offline", data);
        } catch (JSONException ignored) {}
    }

    void flushOffline() { prefs.edit().commit(); }

    void toggle(Book book) {
        List<Book> items = favorites();
        if (!items.removeIf(item -> item.id().equals(book.id()))) items.add(0, book);
        saveFavorites(items);
    }

    boolean refreshFavorite(Book book) {
        List<Book> items = favorites();
        for (int index = 0; index < items.size(); index++) {
            Book saved = items.get(index);
            if (!saved.id().equals(book.id())) continue;
            Book updated = book.fillMissing(saved);
            if (saved.equals(updated)) return false;
            items.set(index, updated);
            saveFavorites(items);
            return true;
        }
        return false;
    }

    private void saveFavorites(List<Book> items) {
        JSONArray array = new JSONArray();
        try {
            for (Book item : items) array.put(item.json());
            write("favorites", array);
        } catch (JSONException ignored) {}
    }

    void clear(String key) { prefs.edit().remove(key).apply(); }

    private JSONArray array(String key) {
        try { return new JSONArray(prefs.getString(key, "[]")); }
        catch (JSONException ignored) { return new JSONArray(); }
    }

    private void write(String key, JSONArray value) { prefs.edit().putString(key, value.toString()).apply(); }

    static List<String> strings(JSONArray data) {
        List<String> items = new ArrayList<>();
        if (data != null) {
            for (int index = 0; index < data.length(); index++) items.add(data.optString(index));
        }
        return items;
    }
}
