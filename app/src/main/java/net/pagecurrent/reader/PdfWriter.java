package net.pagecurrent.reader;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

final class PdfWriter {
    private final OutputStream out;
    private final long[] offsets;
    private final int count;
    private long position;
    private int written;

    PdfWriter(OutputStream output, int count) throws IOException {
        if (count < 1 || count > 100_000) throw new IllegalArgumentException("Page count");
        this.out = output;
        this.count = count;
        offsets = new long[3 + 3 * count];
        text("%PDF-1.4\n");
        bytes(new byte[] {37, (byte) 226, (byte) 227, (byte) 207, (byte) 211, 10});
        object(1, "<< /Type /Catalog /Pages 2 0 R >>");
        begin(2);
        text("<< /Type /Pages /Count " + count + " /Kids [");
        for (int index = 0; index < count; index++) text((3 + index * 3) + " 0 R ");
        text("] >>\nendobj\n");
    }

    void page(int pixelsWide, int pixelsHigh, byte[] jpeg) throws IOException {
        if (written >= count || pixelsWide < 1 || pixelsHigh < 1 || jpeg.length < 4) {
            throw new IOException("Invalid page");
        }
        double scale = 900.0 / Math.max(pixelsWide, pixelsHigh);
        String width = String.format(Locale.ROOT, "%.3f", pixelsWide * scale);
        String height = String.format(Locale.ROOT, "%.3f", pixelsHigh * scale);
        int page = 3 + 3 * written++;
        int image = page + 1;
        int content = page + 2;
        object(page, "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 " + width + " " + height
                + "] /Resources << /XObject << /Artwork " + image + " 0 R >> >> /Contents " + content + " 0 R >>");
        stream(image, " /Type /XObject /Subtype /Image /Width " + pixelsWide + " /Height " + pixelsHigh
                + " /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode", jpeg);
        stream(content, "", ("q\n" + width + " 0 0 " + height + " 0 0 cm\n/Artwork Do\nQ\n")
                .getBytes(StandardCharsets.US_ASCII));
    }

    void finish() throws IOException {
        if (written != count || position > 9_999_999_999L) throw new IOException("Incomplete or oversized PDF");
        long xref = position;
        text("xref\n0 " + offsets.length + "\n0000000000 65535 f \n");
        for (int index = 1; index < offsets.length; index++) {
            text(String.format(Locale.ROOT, "%010d 00000 n \n", offsets[index]));
        }
        text("trailer\n<< /Size " + offsets.length + " /Root 1 0 R >>\nstartxref\n" + xref + "\n%%EOF\n");
    }

    private void object(int id, String content) throws IOException {
        begin(id);
        text(content + "\nendobj\n");
    }

    private void stream(int id, String attributes, byte[] data) throws IOException {
        begin(id);
        text("<< /Length " + data.length + attributes + " >>\nstream\n");
        bytes(data);
        text("\nendstream\nendobj\n");
    }

    private void begin(int id) throws IOException {
        offsets[id] = position;
        text(id + " 0 obj\n");
    }

    private void text(String value) throws IOException { bytes(value.getBytes(StandardCharsets.US_ASCII)); }

    private void bytes(byte[] value) throws IOException {
        out.write(value);
        position += value.length;
    }
}
