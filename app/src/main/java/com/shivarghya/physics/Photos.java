package com.shivarghya.physics;

import android.content.ContentResolver;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.pdf.PdfRenderer;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/** Makes a photo small enough to send quickly, but sharp enough to read printed or handwritten text. */
final class Photos {
    private Photos() {}

    static final int MAX_SIDE = 2000, THUMB_SIDE = 480;

    /** Reads, turns upright and shrinks the photo. Writes the photo and its thumbnail; returns the thumbnail as JPEG. */
    static byte[] prepare(ContentResolver cr, Uri uri, File photoOut, File thumbOut) throws IOException {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream in = cr.openInputStream(uri)) {
            if (in == null) throw new IOException("Could not open the photo.");
            BitmapFactory.decodeStream(in, null, bounds);
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw new IOException("That file is not a photo.");

        int sample = 1;
        while (Math.max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2;
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inSampleSize = sample;
        Bitmap b;
        try (InputStream in = cr.openInputStream(uri)) {
            b = BitmapFactory.decodeStream(in, null, o);
        }
        if (b == null) throw new IOException("Could not read the photo.");

        int rotate = 0;
        try (InputStream in = cr.openInputStream(uri)) {
            if (in != null) {
                int or = new ExifInterface(in).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
                rotate = or == ExifInterface.ORIENTATION_ROTATE_90 ? 90
                        : or == ExifInterface.ORIENTATION_ROTATE_180 ? 180
                        : or == ExifInterface.ORIENTATION_ROTATE_270 ? 270 : 0;
            }
        } catch (IOException | RuntimeException ignored) {
            // no EXIF: keep as is
        }

        Bitmap big = scale(b, MAX_SIDE, rotate);
        write(big, photoOut, 88);
        Bitmap small = scale(big, THUMB_SIDE, 0);
        byte[] t = jpeg(small, 72);
        try (FileOutputStream out = new FileOutputStream(thumbOut)) {
            out.write(t);
        }
        if (small != big) small.recycle();
        if (big != b) big.recycle();
        b.recycle();
        return t;
    }

    private static Bitmap scale(Bitmap b, int maxSide, int rotate) {
        int w = b.getWidth(), h = b.getHeight();
        float s = Math.min(1f, maxSide / (float) Math.max(w, h));
        if (s >= 1f && rotate == 0) return b;
        Matrix m = new Matrix();
        m.postScale(s, s);
        if (rotate != 0) m.postRotate(rotate);
        return Bitmap.createBitmap(b, 0, 0, w, h, m, true);
    }

    private static void write(Bitmap b, File f, int q) throws IOException {
        try (FileOutputStream out = new FileOutputStream(f)) {
            if (!b.compress(Bitmap.CompressFormat.JPEG, q, out)) throw new IOException("Could not save the photo.");
        }
    }

    private static byte[] jpeg(Bitmap b, int q) {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.JPEG, q, bo);
        return bo.toByteArray();
    }

    static final long MAX_PDF = 1024L * 1024 * 1024;   // 1 GB

    interface Progress { void on(int percent); }

    /** Copies a PDF (up to 1 GB) into the app with progress, so it can be read page by page. */
    static File copyPdf(ContentResolver cr, Uri uri, File dest, Progress p) throws IOException {
        long size = -1;
        try (android.database.Cursor c = cr.query(uri, new String[]{android.provider.OpenableColumns.SIZE}, null, null, null)) {
            if (c != null && c.moveToFirst() && !c.isNull(0)) size = c.getLong(0);
        } catch (RuntimeException ignored) {
            // size unknown
        }
        if (size > MAX_PDF) throw new IOException("This PDF is bigger than 1 GB. Choose a smaller file.");
        if (size > 0 && dest.getParentFile().getUsableSpace() < size + 100L * 1024 * 1024) {
            throw new IOException("Not enough free space on the phone to open this PDF.");
        }
        long done = 0;
        int last = -1;
        try (InputStream in = cr.openInputStream(uri); OutputStream out = new FileOutputStream(dest)) {
            if (in == null) throw new IOException("Could not open the PDF.");
            byte[] buf = new byte[1 << 20];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                done += n;
                if (done > MAX_PDF) throw new IOException("This PDF is bigger than 1 GB. Choose a smaller file.");
                int pct = size > 0 ? (int) (done * 100 / size) : -1;
                if (pct != last) { last = pct; p.on(pct); }
            }
        } catch (IOException e) {
            //noinspection ResultOfMethodCallIgnored
            dest.delete();
            throw e;
        }
        return dest;
    }

    static int pageCount(File pdf) throws IOException {
        try (ParcelFileDescriptor fd = ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY);
             PdfRenderer r = new PdfRenderer(fd)) {
            return r.getPageCount();
        } catch (SecurityException e) {
            throw new IOException("This PDF is password-protected. Remove the password and try again.");
        } catch (IOException e) {
            throw new IOException("This file is not a readable PDF.");
        }
    }

    /**
     * Turns PDF pages first..first+names.size()-1 (0-based) into photos and thumbnails, so both AIs can read
     * them and the red pen can mark them. Returns how many pages were made.
     */
    static int pdfPages(File pdf, File dir, List<String> names, int first, Progress p) throws IOException {
        int made = 0;
        try (ParcelFileDescriptor fd = ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY);
             PdfRenderer r = new PdfRenderer(fd)) {
            int end = Math.min(r.getPageCount(), first + names.size());
            for (int i = first; i < end; i++) {
                String name = names.get(i - first);
                try (PdfRenderer.Page pg = r.openPage(i)) {
                    float scale = 1800f / Math.max(pg.getWidth(), pg.getHeight());
                    int w = Math.max(1, Math.round(pg.getWidth() * scale)), h = Math.max(1, Math.round(pg.getHeight() * scale));
                    Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                    new Canvas(b).drawColor(Color.WHITE);
                    pg.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                    write(b, new File(dir, name + ".jpg"), 85);
                    Bitmap small = scale(b, THUMB_SIDE, 0);
                    try (FileOutputStream out = new FileOutputStream(new File(dir, name + "_t.jpg"))) {
                        out.write(jpeg(small, 70));
                    }
                    if (small != b) small.recycle();
                    b.recycle();
                    made++;
                }
                p.on((i - first + 1) * 100 / Math.max(1, end - first));
            }
        } catch (SecurityException e) {
            throw new IOException("This PDF is password-protected. Remove the password and try again.");
        }
        return made;
    }

    /** A smaller copy of a saved page, used when many pages go in one question (keeps the request under the AIs' size limits). */
    static byte[] shrink(File f, int maxSide, int quality) throws IOException {
        Bitmap b = BitmapFactory.decodeFile(f.getAbsolutePath());
        if (b == null) throw new IOException("Could not read a page.");
        Bitmap s = scale(b, maxSide, 0);
        byte[] out = jpeg(s, quality);
        if (s != b) s.recycle();
        b.recycle();
        return out;
    }
}
