package net.pagecurrent.reader;

import java.text.Normalizer;
import java.util.Locale;

final class LocalFilter {
    private final String[] terms;

    LocalFilter(String query) {
        String value = normalize(query).trim();
        terms = value.isEmpty() ? new String[0] : value.split("\\s+");
    }

    private static String normalize(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
    }

    boolean matches(String value) {
        if (terms.length == 0) return true;
        String haystack = normalize(value);
        for (String term : terms) if (!haystack.contains(term)) return false;
        return true;
    }
}
