package com.shivarghya.physics;

import android.content.ContentResolver;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.os.Build;
import android.graphics.ImageDecoder;
import android.media.ExifInterface;
import android.net.Uri;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;

/** Makes a photo small enough to send quickly, but sharp enough to read printed or handwritten text. */
final class Photos {
    private Photos() {}

    static final int MAX_SIDE = 2000, THUMB_SIDE = 480;

    /**
     * Reads, turns upright and shrinks the photo. Writes the photo and its thumbnail; returns the thumbnail as JPEG.
     */
    static byte[] prepare(ContentResolver cr, Uri uri, File photoOut, File thumbOut) throws IOException {
        File tmp = fetch(cr, uri, photoOut.getParentFile());
        try {
            Bitmap big = decodeUpright(tmp);
            if (big == null) throw new IOException("Could not read the photo.");
            write(big, photoOut, 88);
            Bitmap small = scale(big, THUMB_SIDE, 0);
            byte[] t = jpeg(small, 72);
            try (FileOutputStream out = new FileOutputStream(thumbOut)) {
                out.write(t);
            }
            if (small != big) small.recycle();
            big.recycle();
            return t;
        } finally {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }

    /**
     * After the camera: the first of the places the camera may have put the photo that holds a readable photo.
     * Each place is tried for a few seconds, because some camera apps (e.g. on Oppo / ColorOS) hand the photo
     * back before they have finished saving it.
     */
    static Uri firstReadable(ContentResolver cr, List<Uri> candidates, File tmpDir) throws IOException {
        IOException last = new IOException("The camera did not return a photo. Try again, or pick it from the gallery.");
        for (Uri u : candidates) {
            try {
                File f = fetch(cr, u, tmpDir);
                //noinspection ResultOfMethodCallIgnored
                f.delete();
                return u;
            } catch (IOException e) {
                last = e;
            }
        }
        throw last;
    }

    /** Copies the photo into tmpDir and checks it can be read; tries a few times. The caller deletes the file. */
    private static File fetch(ContentResolver cr, Uri uri, File tmpDir) throws IOException {
        File tmp = new File(tmpDir, "incoming_" + System.nanoTime() + ".tmp");
        IOException last = new IOException("Could not read the photo.");
        for (int attempt = 0; attempt < 5; attempt++) {
            if (attempt > 0) {
                try {
                    Thread.sleep(700);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            long size;
            try {
                size = copy(cr, uri, tmp);
            } catch (FileNotFoundException | SecurityException e) {
                last = new IOException("Could not open the photo. Try again, or pick it from the gallery.");
                continue;
            } catch (IOException e) {
                last = e;
                continue;
            }
            if (size <= 0) { last = new IOException("The camera did not save the photo. Take it again."); continue; }
            if (readable(tmp)) return tmp;
            String why = whyNotAPhoto(tmp, size);
            last = new IOException(why);
            if (why.startsWith("That is a")) break;   // a PDF or a video: not a timing problem
        }
        //noinspection ResultOfMethodCallIgnored
        tmp.delete();
        throw last;
    }

    private static boolean readable(File f) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getAbsolutePath(), bounds);
        if (bounds.outWidth > 0 && bounds.outHeight > 0) return true;
        if (Build.VERSION.SDK_INT >= 28) {
            try {
                final boolean[] ok = {false};
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(f), (dec, info, src) -> {
                    ok[0] = info.getSize().getWidth() > 0;
                    dec.setTargetSize(1, 1);   // only checking: decode a tiny version
                });
                return ok[0];
            } catch (IOException | RuntimeException ignored) {
                // not readable
            }
        }
        return false;
    }

    private static long copy(ContentResolver cr, Uri uri, File dest) throws IOException {
        long n = 0;
        try (InputStream in = cr.openInputStream(uri); FileOutputStream out = new FileOutputStream(dest)) {
            if (in == null) throw new FileNotFoundException();
            byte[] buf = new byte[256 * 1024];
            int r;
            while ((r = in.read(buf)) > 0) {
                out.write(buf, 0, r);
                n += r;
            }
        }
        return n;
    }

    /** The photo, upright, longer side at most MAX_SIDE; null if it can't be read (yet). */
    private static Bitmap decodeUpright(File f) {
        String path = f.getAbsolutePath();
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(path, bounds);
        if (bounds.outWidth > 0 && bounds.outHeight > 0) {
            int sample = 1;
            while (Math.max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2;
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = sample;
            Bitmap b = BitmapFactory.decodeFile(path, o);
            if (b != null) {
                int rotate = 0;
                try {
                    int or = new ExifInterface(path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
                    rotate = or == ExifInterface.ORIENTATION_ROTATE_90 ? 90
                            : or == ExifInterface.ORIENTATION_ROTATE_180 ? 180
                            : or == ExifInterface.ORIENTATION_ROTATE_270 ? 270 : 0;
                } catch (IOException | RuntimeException ignored) {
                    // no EXIF: keep as is
                }
                Bitmap big = scale(b, MAX_SIDE, rotate);
                if (big != b) b.recycle();
                return big;
            }
        }
        // HEIF / AVIF and other formats the old decoder can't read (ImageDecoder also turns the photo upright)
        if (Build.VERSION.SDK_INT >= 28) {
            try {
                return ImageDecoder.decodeBitmap(ImageDecoder.createSource(f), (dec, info, src) -> {
                    int w = info.getSize().getWidth(), h = info.getSize().getHeight();
                    float s = Math.min(1f, MAX_SIDE / (float) Math.max(1, Math.max(w, h)));
                    if (s < 1f) dec.setTargetSize(Math.max(1, Math.round(w * s)), Math.max(1, Math.round(h * s)));
                    dec.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                });
            } catch (IOException | RuntimeException ignored) {
                // not readable (yet)
            }
        }
        return null;
    }

    private static String whyNotAPhoto(File f, long size) {
        byte[] h = new byte[16];
        int n = 0;
        try (InputStream in = new FileInputStream(f)) {
            n = Math.max(0, in.read(h));
        } catch (IOException ignored) {
            // fall through
        }
        String head = new String(h, 0, n, java.nio.charset.StandardCharsets.ISO_8859_1);
        if (head.startsWith("%PDF")) return "That is a PDF, not a photo. Use 📄 Upload a PDF instead.";
        if (size < 4096) return "The camera saved an empty photo (" + size + " bytes). Take it again.";
        if (head.length() >= 12 && head.startsWith("ftyp", 4) && !head.substring(8, 12).matches("hei.|hev.|mif1|msf1|avi.")) {
            return "That is a video, not a photo.";
        }
        if (head.length() >= 12 && head.startsWith("ftyp", 4)) {
            return "This photo is in HEIF format, which this phone could not open. In the Camera settings turn off "
                    + "\"High-efficiency photos\" (HEIF), or pick the photo from the gallery.";
        }
        return "Could not read that photo (" + Math.max(1, size / 1024) + " KB). Take it again, or pick it from the gallery.";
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
}
