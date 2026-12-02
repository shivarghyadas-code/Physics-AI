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

    /** Copies a PDF into the app, so it can be read page by page. */
    static File copyPdf(ContentResolver cr, Uri uri, File dest) throws IOException {
        try (InputStream in = cr.openInputStream(uri); OutputStream out = new FileOutputStream(dest)) {
            if (in == null) throw new IOException("Could not open the PDF.");
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
        return dest;
    }

    /**
     * Turns each PDF page into a photo (and a thumbnail) so both AIs can read it and the red pen can mark it.
     * @param names output base names, e.g. "a3" -> a3.jpg and a3_t.jpg in dir
     * @return the thumbnails, one per page made
     */
    static List<byte[]> pdfPages(File pdf, File dir, List<String> names) throws IOException {
        List<byte[]> thumbs = new ArrayList<>();
        try (ParcelFileDescriptor fd = ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY);
             PdfRenderer r = new PdfRenderer(fd)) {
            int pages = Math.min(r.getPageCount(), names.size());
            for (int i = 0; i < pages; i++) {
                try (PdfRenderer.Page pg = r.openPage(i)) {
                    float scale = 1700f / Math.max(pg.getWidth(), pg.getHeight());
                    int w = Math.max(1, Math.round(pg.getWidth() * scale)), h = Math.max(1, Math.round(pg.getHeight() * scale));
                    Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                    new Canvas(b).drawColor(Color.WHITE);
                    pg.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                    write(b, new File(dir, names.get(i) + ".jpg"), 88);
                    Bitmap small = scale(b, THUMB_SIDE, 0);
                    byte[] t = jpeg(small, 72);
                    try (FileOutputStream out = new FileOutputStream(new File(dir, names.get(i) + "_t.jpg"))) {
                        out.write(t);
                    }
                    thumbs.add(t);
                    if (small != b) small.recycle();
                    b.recycle();
                }
            }
        } catch (SecurityException e) {
            throw new IOException("This PDF is password-protected. Remove the password and try again.");
        }
        return thumbs;
    }
}
