package net.pagecurrent.reader;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.Test;
import static org.junit.Assert.*;

import net.pagecurrent.reader.ReaderRepository.SearchPage;
import net.pagecurrent.reader.ReaderStore.Book;
import net.pagecurrent.reader.ReaderStore.Query;

public class SearchFiltersTest {
    private static final Book BOTH = new Book("1", "夕阳 Vol.２", Arrays.asList("校园", "Sci Fi"), "Alice");
    private static final Book SECOND = new Book("2", "雨天", Arrays.asList("ＳＣＩ　ＦＩ", "校园祭"), "Bob");
    private static final Book NONE = new Book("3", "校园", Collections.emptyList());

    private SearchFilters tags(boolean all, String included, String excluded) {
        return new SearchFilters(SearchFilters.parse(included), all, SearchFilters.parse(excluded),
                "", "", "", false, false);
    }

    @Test public void parserKeepsPhrasesAndDeduplicatesWidthAndCase() {
        assertEquals(Arrays.asList("Sci Fi", "校园", "海边", "假期"),
                SearchFilters.parse(" Sci Fi，校园、ＳＣＩ　ＦＩ;海边；,假期\n校园"));
        assertFalse(tags(true, "  ,， ", "、").active());
    }

    @Test public void anyAndAllMatchWholeTagsOnly() {
        SearchFilters any = tags(false, "校园,sci fi", "");
        SearchFilters all = tags(true, "校园,sci fi", "");
        assertTrue(any.matches(BOTH));
        assertTrue(any.matches(SECOND));
        assertTrue(all.matches(BOTH));
        assertFalse(all.matches(SECOND));
        assertFalse(all.matches(NONE));
        assertFalse(any.matches(NONE));
        assertFalse(tags(false, "校园", "").matches(SECOND));
    }

    @Test public void exclusionsVetoEitherModeAndWorkAlone() {
        for (boolean all : new boolean[] {false, true}) {
            assertFalse(tags(all, "校园", "sci fi,abc").matches(BOTH));
            assertFalse(tags(all, "", "校园").matches(BOTH));
            assertTrue(tags(all, "", "校园").matches(SECOND));
            assertTrue(tags(all, "", "校园").matches(NONE));
        }
    }

    @Test public void fieldsAreCombinedAndNormalized() {
        SearchFilters filters = new SearchFilters(Collections.singletonList("校园"), false, Collections.emptyList(),
                "vol.2", "ＡＬＩ", "草稿", false, false);
        assertTrue(filters.matches(BOTH));
        assertFalse(filters.matches(new Book("4", "vol.2 草稿", BOTH.tags(), BOTH.author())));
        assertFalse(filters.matches(new Book("4", "vol.2", BOTH.tags(), "")));
        assertFalse(filters.matches(new Book("4", "vol.1", BOTH.tags(), BOTH.author())));
    }

    @Test public void sourcesUseUnionOnlyForAnyWithoutKeyword() {
        SearchFilters any = tags(false, "校园,海边", "");
        Query union = new Query("", "all", "mr", "w", any);
        assertEquals(Arrays.asList(new Query("校园", "tag", "mr", "w"),
                new Query("海边", "tag", "mr", "w")), union.sources());
        assertFalse(union.isHome());
        assertTrue(Query.HOME.isHome());
        assertEquals(1, new Query("", "all", "tf", "a", tags(true, "校园,海边", "")).sources().size());
        Query keyword = new Query("夕阳", "title", "tf", "a", any);
        assertEquals(Collections.singletonList(keyword), keyword.sources());
    }

    @Test public void mergedPagesPreserveRankAndDeduplicateIds() {
        SearchPage first = new SearchPage(Arrays.asList(BOTH, NONE), 0, false);
        SearchPage second = new SearchPage(Arrays.asList(SECOND, BOTH, NONE), 2, false);
        assertEquals(Arrays.asList(BOTH, SECOND, NONE),
                SearchSession.interleave(new SearchPage[]{first, second}));
    }
}
