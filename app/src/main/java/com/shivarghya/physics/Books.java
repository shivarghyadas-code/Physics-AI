package com.shivarghya.physics;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * "My Books": big PDFs (up to 1 GB) kept only on the phone. The AIs can't take a whole book at once,
 * so each page's text is read once (Android 15+) and, for every question, the best-matching pages are found
 * here and only those pages are sent.
 *
 * books/<id>/book.pdf, books/<id>/meta.json {id, name, size, pages, done, text}, books/<id>/text.json ["page 1 text", ...]
 */
final class Books {
    static final long MAX_SIZE = 1024L * 1024 * 1024;   // 1 GB
    static final int MAX_PAGES_SENT = 12, IMAGE_PAGES = 6;

    interface Progress { void on(String stage, int percent); }

    private final File root;

    Books(Context c) {
        root = new File(c.getFilesDir(), "books");
        //noinspection ResultOfMethodCallIgnored
        root.mkdirs();
    }

    static boolean validId(String id) { return id != null && id.matches("b[0-9]{6,20}"); }

    File dir(String id) { return new File(root, id); }
    File pdf(String id) { return new File(dir(id), "book.pdf"); }

    synchronized JSONObject meta(String id) {
        if (!validId(id)) return null;
        File f = new File(dir(id), "meta.json");
        if (!f.exists()) return null;
        try (InputStream in = new FileInputStream(f)) {
            return new JSONObject(Gemini.read(in));
        } catch (IOException | JSONException e) {
            return null;
        }
    }

    synchronized void saveMeta(JSONObject m) {
        try (OutputStream out = new FileOutputStream(new File(dir(m.optString("id")), "meta.json"))) {
            out.write(m.toString().getBytes(StandardCharsets.UTF_8));
        } catch (IOException ignored) {
            // best effort
        }
    }

    synchronized String list() {
        File[] ds = root.listFiles(File::isDirectory);
        List<JSONObject> out = new ArrayList<>();
        if (ds != null) for (File d : ds) {
            JSONObject m = meta(d.getName());
            if (m != null) out.add(m);
        }
        Collections.sort(out, (a, b) -> Long.compare(b.optLong("time"), a.optLong("time")));
        JSONArray a = new JSONArray();
        for (JSONObject o : out) a.put(o);
        return a.toString();
    }

    void delete(String id) {
        if (!validId(id)) return;
        File[] fs = dir(id).listFiles();
        if (fs != null) for (File f : fs) {
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
        //noinspection ResultOfMethodCallIgnored
        dir(id).delete();
        cacheId = null;
        cacheText = null;
    }

    // ------------------------------------------------------------------ adding a book

    /** Copies the PDF into the app (with progress), then reads each page's text. Returns the book id. */
    String add(ContentResolver cr, Uri uri, Progress p) throws IOException {
        String name = "Book";
        long size = -1;
        try (Cursor c = cr.query(uri, new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                if (!c.isNull(0)) name = c.getString(0);
                if (!c.isNull(1)) size = c.getLong(1);
            }
        } catch (RuntimeException ignored) {
            // some apps don't answer this
        }
        name = name.replaceAll("(?i)\\.pdf$", "").trim();
        if (size > MAX_SIZE) throw new IOException("This PDF is bigger than 1 GB. Choose a smaller file.");
        long free = root.getUsableSpace();
        if (size > 0 && free < size + 200L * 1024 * 1024) {
            throw new IOException("Not enough free space on the phone for this PDF.");
        }

        String id = "b" + System.currentTimeMillis();
        File d = dir(id);
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        File out = pdf(id);
        try {
            long copied = 0;
            int lastPct = -1;
            try (InputStream in = cr.openInputStream(uri); OutputStream os = new FileOutputStream(out)) {
                if (in == null) throw new IOException("Could not open the PDF.");
                byte[] buf = new byte[1 << 20];
                int n;
                while ((n = in.read(buf)) > 0) {
                    os.write(buf, 0, n);
                    copied += n;
                    if (copied > MAX_SIZE) throw new IOException("This PDF is bigger than 1 GB. Choose a smaller file.");
                    int pct = size > 0 ? (int) (copied * 100 / size) : -1;
                    if (pct != lastPct) { lastPct = pct; p.on("copy", pct); }
                }
            }
            JSONObject m = new JSONObject().put("id", id).put("name", name).put("size", copied)
                    .put("time", System.currentTimeMillis()).put("pages", 0).put("done", 0).put("text", false)
                    .put("indexing", true);
            try (ParcelFileDescriptor fd = ParcelFileDescriptor.open(out, ParcelFileDescriptor.MODE_READ_ONLY);
                 PdfRenderer r = new PdfRenderer(fd)) {
                m.put("pages", r.getPageCount());
            } catch (SecurityException e) {
                throw new IOException("This PDF is password-protected. Remove the password and try again.");
            } catch (IOException e) {
                throw new IOException("This file is not a readable PDF.");
            }
            saveMeta(m);
            index(id, p);
            return id;
        } catch (IOException | JSONException | RuntimeException e) {
            delete(id);
            if (e instanceof IOException) throw (IOException) e;
            throw new IOException("Could not add this PDF: " + e.getMessage());
        }
    }

    /** Reads the text of every page once, so questions can be matched to pages. Needs Android 15. */
    void index(String id, Progress p) {
        JSONObject m = meta(id);
        if (m == null) return;
        if (Build.VERSION.SDK_INT < 35) {
            try {
                m.put("text", false).put("done", m.optInt("pages")).put("note", "old-android").put("indexing", false);
            } catch (JSONException ignored) { }
            saveMeta(m);
            return;
        }
        JSONArray pages = new JSONArray();
        int withText = 0;
        try (ParcelFileDescriptor fd = ParcelFileDescriptor.open(pdf(id), ParcelFileDescriptor.MODE_READ_ONLY);
             PdfRenderer r = new PdfRenderer(fd)) {
            int n = r.getPageCount(), lastPct = -1;
            for (int i = 0; i < n; i++) {
                String t = "";
                try (PdfRenderer.Page pg = r.openPage(i)) {
                    t = Api35.text(pg);
                } catch (RuntimeException ignored) {
                    // a broken page: keep going
                }
                t = t.replaceAll("[ \\t\\x0B\\f\\r]+", " ").replaceAll("\\n{3,}", "\n\n").trim();
                if (t.length() > 40) withText++;
                pages.put(t);
                int pct = (i + 1) * 100 / Math.max(1, n);
                if (pct != lastPct) { lastPct = pct; p.on("read", pct); }
                if (i % 50 == 0) { m.put("done", i + 1); saveMeta(m); }
            }
            try (OutputStream out = new FileOutputStream(new File(dir(id), "text.json"))) {
                out.write(pages.toString().getBytes(StandardCharsets.UTF_8));
            }
            // a scanned book (photos of pages) has no text layer
            m.put("done", n).put("text", withText >= Math.max(1, n / 10)).put("indexing", false);
            saveMeta(m);
        } catch (IOException | JSONException | RuntimeException e) {
            try { m.put("text", false).put("done", m.optInt("pages")).put("indexing", false); } catch (JSONException ignored) { }
            saveMeta(m);
        }
    }

    /** Kept apart so older phones never load the Android 15 classes. */
    private static final class Api35 {
        static String text(PdfRenderer.Page pg) {
            StringBuilder sb = new StringBuilder();
            for (android.graphics.pdf.content.PdfPageTextContent c : pg.getTextContents()) {
                sb.append(c.getText()).append('\n');
            }
            return sb.toString();
        }
    }

    // ------------------------------------------------------------------ finding pages for a question

    private String cacheId;
    private List<String> cacheText;

    private synchronized List<String> text(String id) {
        if (id.equals(cacheId) && cacheText != null) return cacheText;
        List<String> out = new ArrayList<>();
        File f = new File(dir(id), "text.json");
        if (f.exists()) {
            try (InputStream in = new FileInputStream(f)) {
                JSONArray a = new JSONArray(Gemini.read(in));
                for (int i = 0; i < a.length(); i++) out.add(a.optString(i));
            } catch (IOException | JSONException ignored) {
                // no text
            }
        }
        cacheId = id;
        cacheText = out;
        return out;
    }

    private static final Pattern PAGE_REF = Pattern.compile(
            "(?i)(?:\\bpages?|\\bpg\\.?|\\bp\\.|পৃষ্ঠা|পাতা)\\s*(?:no\\.?\\s*)?(\\d{1,5})(?:\\s*(?:-|–|to|থেকে)\\s*(\\d{1,5}))?");

    /** Page numbers the student named ("page 45", "pages 45-50", "p. 12"), 1-based. */
    static List<Integer> namedPages(String q, int total) {
        TreeSet<Integer> s = new TreeSet<>();
        Matcher m = PAGE_REF.matcher(q == null ? "" : q);
        while (m.find()) {
            int a = Integer.parseInt(m.group(1));
            int b = m.group(2) == null ? a : Integer.parseInt(m.group(2));
            if (b < a) { int t = a; a = b; b = t; }
            for (int i = a; i <= Math.min(b, a + MAX_PAGES_SENT - 1); i++) if (i >= 1 && i <= total) s.add(i);
        }
        return new ArrayList<>(s);
    }

    private static final Set<String> STOP = new HashSet<>(Arrays.asList(("the a an and or of to in on at for from by with "
            + "is are was were be been being this that these those it its as what which who whom why how when where "
            + "does do did can could should would will shall may might must explain describe define derive state find "
            + "calculate show prove give write discuss me my i you your please book chapter page pages about using use "
            + "between also than then there their them into over under not no yes all any some each more most very").split(" ")));

    static List<String> terms(String s) {
        List<String> out = new ArrayList<>();
        for (String w : s.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")) {
            if (w.length() < 3 || STOP.contains(w)) continue;
            if (w.length() > 4 && w.endsWith("s") && !w.endsWith("ss")) w = w.substring(0, w.length() - 1);
            out.add(w);
        }
        return out;
    }

    /** The pages to send for this question: the ones named, otherwise the best text matches. */
    List<Integer> pagesFor(String id, String question) {
        JSONObject m = meta(id);
        int total = m == null ? 0 : m.optInt("pages");
        List<Integer> named = namedPages(question, total);
        if (!named.isEmpty() || m == null || !m.optBoolean("text")) return named;
        return search(text(id), terms(question), 6);
    }

    /** Simple tf-idf search; also scores two-word phrases higher. Returns 1-based page numbers, best first. */
    static List<Integer> search(List<String> pages, List<String> q, int k) {
        List<Integer> out = new ArrayList<>();
        if (pages.isEmpty() || q.isEmpty()) return out;
        int n = pages.size();
        List<Map<String, Integer>> tf = new ArrayList<>(n);
        Map<String, Integer> df = new HashMap<>();
        Set<String> want = new HashSet<>(q);
        List<String> lower = new ArrayList<>(n);
        for (String p : pages) {
            Map<String, Integer> c = new HashMap<>();
            for (String w : terms(p)) if (want.contains(w)) c.merge(w, 1, Integer::sum);
            for (String w : c.keySet()) df.merge(w, 1, Integer::sum);
            tf.add(c);
            lower.add(p.toLowerCase(Locale.ROOT));
        }
        double[] score = new double[n];
        for (int i = 0; i < n; i++) {
            double s = 0;
            for (String w : want) {
                Integer f = tf.get(i).get(w);
                if (f == null) continue;
                s += (1 + Math.log(f)) * Math.log(1.0 + n / (double) df.get(w));
            }
            for (int j = 0; j + 1 < q.size(); j++) {
                if (lower.get(i).contains(q.get(j) + " " + q.get(j + 1))) s += 3;
            }
            score[i] = s;
        }
        Integer[] idx = new Integer[n];
        for (int i = 0; i < n; i++) idx[i] = i;
        Arrays.sort(idx, (a, b) -> Double.compare(score[b], score[a]));
        for (int i = 0; i < Math.min(k, n); i++) if (score[idx[i]] > 0) out.add(idx[i] + 1);
        return out;
    }

    /** Page text (trimmed) for the AI. */
    String pageText(String id, int page) {
        List<String> t = text(id);
        if (page < 1 || page > t.size()) return "";
        String s = t.get(page - 1);
        return s.length() > 7000 ? s.substring(0, 7000) + " …" : s;
    }

    /** Renders pages to JPEG for the AI (equations, diagrams and scanned pages need the picture). */
    List<byte[]> images(String id, List<Integer> pages) {
        List<byte[]> out = new ArrayList<>();
        try (ParcelFileDescriptor fd = ParcelFileDescriptor.open(pdf(id), ParcelFileDescriptor.MODE_READ_ONLY);
             PdfRenderer r = new PdfRenderer(fd)) {
            for (int p : pages) {
                if (p < 1 || p > r.getPageCount()) { out.add(null); continue; }
                try (PdfRenderer.Page pg = r.openPage(p - 1)) {
                    float scale = 1500f / Math.max(pg.getWidth(), pg.getHeight());
                    int w = Math.max(1, Math.round(pg.getWidth() * scale)), h = Math.max(1, Math.round(pg.getHeight() * scale));
                    Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                    new Canvas(b).drawColor(Color.WHITE);
                    pg.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                    ByteArrayOutputStream bo = new ByteArrayOutputStream();
                    b.compress(Bitmap.CompressFormat.JPEG, 82, bo);
                    b.recycle();
                    out.add(bo.toByteArray());
                } catch (RuntimeException | OutOfMemoryError e) {
                    out.add(null);
                }
            }
        } catch (IOException | RuntimeException e) {
            // no images; the text is still sent
        }
        return out;
    }
}
