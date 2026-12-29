package net.pagecurrent.reader;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import net.pagecurrent.reader.ReaderRepository.SearchPage;
import net.pagecurrent.reader.ReaderRepository.Ticket;
import net.pagecurrent.reader.ReaderStore.Book;
import net.pagecurrent.reader.ReaderStore.Query;

/** One discovery query. Each tag reuses its own cached pages and drops out when exhausted. */
final class SearchSession {
    private final Query query;
    private final Set<String> hidden;
    private List<Query> sources;

    SearchSession(Query query, ReaderStore store) {
        this(query, query.filters().hiddenIds(store), query.sources());
    }

    private SearchSession(Query query, Set<String> hidden, List<Query> sources) {
        this.query = query;
        this.hidden = hidden;
        this.sources = sources;
    }

    SearchSession snapshot() { return new SearchSession(query, hidden, sources); }

    boolean shelfChanged(ReaderStore store) {
        return !hidden.equals(query.filters().hiddenIds(store));
    }

    private Book withSourceEvidence(Query source, Book book) {
        SearchFilters filters = query.filters();
        if (book.tags().isEmpty() && source.mode().equals("tag") && !source.text().isEmpty()
                && filters.exclude().isEmpty() && (!filters.all() || filters.include().size() <= 1)) {
            return new Book(book.id(), book.title(), Collections.singletonList(source.text()),
                    book.author(), book.works(), book.characters());
        }
        return book;
    }

    private SearchPage filterCached(Query source, SearchPage page) {
        List<Book> items = new ArrayList<>();
        for (Book row : page.items()) {
            Book book = withSourceEvidence(source, row);
            if (!hidden.contains(book.id()) && !query.filters().needsMetadata(book)
                    && query.filters().matches(book)) items.add(book);
        }
        return new SearchPage(items, page.next(), page.fallback());
    }

    Ticket load(ReaderRepository repo, int page, List<Book> favorites, String activity, boolean retry,
                Consumer<SearchPage> cached, BiConsumer<SearchPage, Exception> done) {
        if (!query.filters().active()) {
            return repo.search(sources.get(0), page, favorites, activity, retry, cached, done);
        }
        List<Query> batch = sources;
        SearchPage[] pages = new SearchPage[batch.size()];
        Batch group = new Batch();
        for (int i = 0; i < batch.size(); i++) {
            int index = i;
            Query source = batch.get(i);
            group.jobs.add(repo.search(source, page, favorites, activity, retry,
                    batch.size() == 1 ? value -> {
                        SearchPage available = filterCached(source, value);
                        if (!available.items().isEmpty()) cached.accept(available);
                    } : null, (value, error) -> {
                if (group.cancelled) return;
                if (error != null) {
                    group.cancel();
                    done.accept(null, error);
                    return;
                }
                List<Book> rows = new ArrayList<>();
                for (Book book : value.items()) {
                    Book candidate = withSourceEvidence(source, book);
                    if (!hidden.contains(candidate.id()) && query.filters().couldMatch(candidate)) rows.add(candidate);
                }
                pages[index] = new SearchPage(rows, value.next(), value.fallback());
                for (SearchPage part : pages) if (part == null) return;
                List<Query> continuing = new ArrayList<>();
                for (int j = 0; j < pages.length; j++) {
                    if (pages[j].next() != 0) continuing.add(batch.get(j));
                }
                int following = continuing.isEmpty() ? 0 : page + 1;
                checkMetadata(repo, group, interleave(pages), following, pages[0].fallback(), (result, failure) -> {
                    if (failure == null && batch.size() > 1) sources = continuing;
                    done.accept(result, failure);
                });
            }));
        }
        return group;
    }

    private void checkMetadata(ReaderRepository repo, Batch group, List<Book> rows, int next,
                               boolean fallback, BiConsumer<SearchPage, Exception> done) {
        Book[] matches = new Book[rows.size()];
        int[] remaining = {1};
        Exception[] failure = {null};
        Runnable finish = () -> {
            if (--remaining[0] != 0 || group.cancelled) return;
            List<Book> items = new ArrayList<>();
            for (Book match : matches) if (match != null) items.add(match);
            if (items.isEmpty() && failure[0] != null) done.accept(null, failure[0]);
            else done.accept(new SearchPage(items, next, fallback), null);
        };
        for (int i = 0; i < rows.size(); i++) {
            Book book = rows.get(i);
            if (!query.filters().needsMetadata(book)) {
                if (query.filters().matches(book)) matches[i] = book;
                continue;
            }
            int index = i;
            remaining[0]++;
            group.jobs.add(repo.albumIndex(book.id(), false, 4, (plan, error) -> {
                if (group.cancelled) return;
                if (error != null) failure[0] = error;
                else {
                    Book detailed = plan.book().fillMissing(book);
                    if (query.filters().matches(detailed)) matches[index] = detailed;
                }
                finish.run();
            }));
        }
        finish.run();
    }

    private static final class Batch implements Ticket {
        private final List<Ticket> jobs = new ArrayList<>();
        private boolean cancelled;

        @Override public void cancel() {
            cancelled = true;
            jobs.forEach(Ticket::cancel);
        }
    }

    // Preserve rank within each source independently of network completion order.
    static List<Book> interleave(SearchPage[] pages) {
        List<Book> merged = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        int length = 0;
        for (SearchPage page : pages) length = Math.max(length, page.items().size());
        for (int rank = 0; rank < length; rank++) {
            for (SearchPage page : pages) {
                if (rank >= page.items().size()) continue;
                Book book = page.items().get(rank);
                if (ids.add(book.id())) merged.add(book);
            }
        }
        return merged;
    }
}
