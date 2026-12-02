package com.shivarghya.physics;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * A tiny PDF writer where every page is one JPEG picture. Pages are written as they come, so a 50-page marked
 * script never has to be in memory at once, and JPEG keeps the file small (Android's PdfDocument stores pictures
 * uncompressed-ish and makes huge files).
 */
final class JpegPdf {
    private final OutputStream out;
    private final int pages;
    private final List<Long> offsets = new ArrayList<>();
    private long pos;
    private int added;

    JpegPdf(OutputStream out, int pageCount) throws IOException {
        this.out = out;
        this.pages = pageCount;
        write("%PDF-1.4\n%âãÏÓ\n");
        obj(1, "<< /Type /Catalog /Pages 2 0 R >>");
        StringBuilder kids = new StringBuilder();
        for (int i = 0; i < pageCount; i++) kids.append(3 + i * 3).append(" 0 R ");
        obj(2, "<< /Type /Pages /Kids [" + kids.toString().trim() + "] /Count " + pageCount + " >>");
    }

    /** Adds a page showing this JPEG (w x h pixels), sized to A4 width. */
    void addPage(byte[] jpeg, int w, int h) throws IOException {
        if (added >= pages) throw new IOException("too many pages");
        int base = 3 + added * 3;
        float pw = 595.28f, ph = pw * h / (float) w;
        String size = String.format(Locale.US, "%.2f %.2f", pw, ph);
        obj(base, "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 " + size + "] /Resources << /XObject << /Im0 "
                + (base + 1) + " 0 R >> >> /Contents " + (base + 2) + " 0 R >>");

        mark(base + 1);
        write((base + 1) + " 0 obj\n<< /Type /XObject /Subtype /Image /Width " + w + " /Height " + h
                + " /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length " + jpeg.length + " >>\nstream\n");
        out.write(jpeg);
        pos += jpeg.length;
        write("\nendstream\nendobj\n");

        String draw = "q " + String.format(Locale.US, "%.2f 0 0 %.2f 0 0", pw, ph) + " cm /Im0 Do Q";
        mark(base + 2);
        write((base + 2) + " 0 obj\n<< /Length " + draw.length() + " >>\nstream\n" + draw + "\nendstream\nendobj\n");
        added++;
    }

    void finish() throws IOException {
        if (added != pages) throw new IOException("missing pages");
        long xref = pos;
        int count = 3 + pages * 3;
        StringBuilder x = new StringBuilder("xref\n0 " + count + "\n0000000000 65535 f \n");
        for (int i = 1; i < count; i++) x.append(String.format(Locale.US, "%010d 00000 n \n", offsets.get(i - 1)));
        x.append("trailer\n<< /Size ").append(count).append(" /Root 1 0 R >>\nstartxref\n").append(xref).append("\n%%EOF\n");
        write(x.toString());
        out.flush();
    }

    private void obj(int n, String body) throws IOException {
        mark(n);
        write(n + " 0 obj\n" + body + "\nendobj\n");
    }

    private void mark(int n) {
        while (offsets.size() < n - 1) offsets.add(0L);
        if (offsets.size() == n - 1) offsets.add(pos); else offsets.set(n - 1, pos);
    }

    private void write(String s) throws IOException {
        byte[] b = s.getBytes(StandardCharsets.ISO_8859_1);
        out.write(b);
        pos += b.length;
    }
}
