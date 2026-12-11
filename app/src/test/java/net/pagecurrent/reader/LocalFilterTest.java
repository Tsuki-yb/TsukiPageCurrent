package net.pagecurrent.reader;

import org.junit.Test;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class LocalFilterTest {
    @Test public void matchesTermsAcrossFieldsWithNormalizedInput() {
        assertTrue(new LocalFilter(" ＪＭ　123 标 签 ").matches("示例 JM 123 标签"));
        assertTrue(new LocalFilter("ＭＡＮＡ").matches("Mana 日本語"));
        assertFalse(new LocalFilter("示例 999").matches("示例 JM 123"));
        assertTrue(new LocalFilter("  ").matches(""));
    }
}
