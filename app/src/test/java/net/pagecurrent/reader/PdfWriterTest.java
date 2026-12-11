package net.pagecurrent.reader;

import org.junit.Test;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import static org.junit.Assert.assertTrue;

public class PdfWriterTest {
    @Test public void mapsCrossReferencesToObjectOffsets() throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        PdfWriter writer = new PdfWriter(output, 2);
        byte[] tiny = {(byte) 0xff, (byte) 0xd8, (byte) 0xff, (byte) 0xd9};
        writer.page(600, 900, tiny);
        writer.page(900, 600, tiny);
        writer.finish();
        String body = new String(output.toByteArray(), StandardCharsets.ISO_8859_1);
        int xref = body.indexOf("\nxref\n") + 1;
        assertTrue(body.contains("/Count 2 /Kids [3 0 R 6 0 R "));
        assertTrue(body.contains("/MediaBox [0 0 600.000 900.000]"));
        assertTrue(body.contains("/MediaBox [0 0 900.000 600.000]"));
        assertTrue(body.contains("startxref\n" + xref));
        String[] references = body.substring(xref).split("\n");
        for (int id = 1; id < 9; id++) {
            int offset = Integer.parseInt(references[id + 2].substring(0, 10));
            assertTrue(body.startsWith(id + " 0 obj\n", offset));
        }
    }

    @Test(expected = IOException.class) public void refusesToFinalizeAnIncompleteExport() throws IOException {
        new PdfWriter(new ByteArrayOutputStream(), 1).finish();
    }
}
