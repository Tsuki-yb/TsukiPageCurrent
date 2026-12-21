package net.pagecurrent.reader;

import java.util.ArrayList;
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
        this.query = query;
        hidden = query.filters().hiddenIds(store);
        sources = query.sources();
    }

    boolean shelfChanged(ReaderStore store) {
        return !hidden.equals(query.filters().hiddenIds(store));
    }

    private SearchPage filter(SearchPage page) {
        if (!query.filters().active()) return page;
        List<Book> items = new ArrayList<>();
        for (Book book : page.items()) {
            if (!hidden.contains(book.id()) && query.filters().matches(book)) items.add(book);
        }
        return new SearchPage(items, page.next(), page.fallback());
    }

    Ticket load(ReaderRepository repo, int page, List<Book> favorites, String activity, boolean retry,
                Consumer<SearchPage> cached, BiConsumer<SearchPage, Exception> done) {
        if (sources.size() == 1) {
            return repo.search(sources.get(0), page, favorites, activity, retry, value -> cached.accept(filter(value)),
                    (value, error) -> done.accept(error == null ? filter(value) : null, error));
        }
        // Use the repository's existing bounded queue. Only commit exhausted sources
        // after the whole batch succeeds, so a failed page can be retried intact.
        List<Query> batch = sources;
        SearchPage[] pages = new SearchPage[batch.size()];
        List<Ticket> jobs = new ArrayList<>();
        Ticket group = () -> jobs.forEach(Ticket::cancel);
        for (int i = 0; i < batch.size(); i++) {
            int index = i;
            jobs.add(repo.search(batch.get(i), page, favorites, activity, retry, null, (value, error) -> {
                if (error != null) {
                    group.cancel();
                    done.accept(null, error);
                    return;
                }
                pages[index] = filter(value);
                for (SearchPage part : pages) if (part == null) return;
                List<Query> continuing = new ArrayList<>();
                for (int j = 0; j < pages.length; j++) {
                    if (pages[j].next() != 0) continuing.add(batch.get(j));
                }
                sources = continuing;
                done.accept(new SearchPage(interleave(pages), continuing.isEmpty() ? 0 : page + 1, false), null);
            }));
        }
        return group;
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
