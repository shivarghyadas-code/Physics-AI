package com.shivarghya.physics;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;
import java.util.List;

/**
 * Lets the camera app write the new photo into this app, and lets the gallery viewer open a saved photo.
 * Not exported: other apps only get access to a single file, for a moment, when we hand it to them.
 *
 *   content://com.shivarghya.physics.photos/capture.jpg          (camera writes here)
 *   content://com.shivarghya.physics.photos/img/<chat>/<p123_0.jpg or m123.pdf> (read only)
 */
public final class PhotoProvider extends ContentProvider {
    static final String AUTHORITY = "com.shivarghya.physics.photos";

    static Uri captureUri() { return Uri.parse("content://" + AUTHORITY + "/capture.jpg"); }
    static Uri imageUri(String chat, String name) { return Uri.parse("content://" + AUTHORITY + "/img/" + chat + "/" + name); }
    static Uri bookUri(String id) { return Uri.parse("content://" + AUTHORITY + "/book/" + id + "/book.pdf"); }
    static File captureFile(android.content.Context c) { return new File(c.getCacheDir(), "capture.jpg"); }

    @Override public boolean onCreate() { return true; }

    private File fileFor(Uri uri) {
        List<String> seg = uri.getPathSegments();
        if (seg.size() == 1 && "capture.jpg".equals(seg.get(0))) return captureFile(getContext());
        if (seg.size() == 3 && "img".equals(seg.get(0))) return new Chats(getContext()).image(seg.get(1), seg.get(2));
        if (seg.size() == 3 && "book".equals(seg.get(0)) && Books.validId(seg.get(1)) && "book.pdf".equals(seg.get(2))) {
            File f = new Books(getContext()).pdf(seg.get(1));
            return f.exists() ? f : null;
        }
        return null;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        File f = fileFor(uri);
        if (f == null) throw new FileNotFoundException(uri.toString());
        boolean capture = f.getName().equals("capture.jpg") && uri.getPathSegments().size() == 1;
        if (mode.contains("w")) {
            if (!capture) throw new FileNotFoundException("read only");
            return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_CREATE | ParcelFileDescriptor.MODE_TRUNCATE
                    | ParcelFileDescriptor.MODE_READ_WRITE);
        }
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public String getType(Uri uri) { return uri.getPath() != null && uri.getPath().endsWith(".pdf") ? "application/pdf" : "image/jpeg"; }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sort) {
        File f = fileFor(uri);
        String[] cols = {OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        MatrixCursor c = new MatrixCursor(cols, 1);
        if (f != null) c.addRow(new Object[]{f.getName(), f.length()});
        return c;
    }

    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String s, String[] a) { return 0; }
    @Override public int update(Uri uri, ContentValues v, String s, String[] a) { return 0; }
}
