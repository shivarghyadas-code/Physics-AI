package com.shivarghya.physics;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Rect;
import android.util.Base64;

import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Puts the red marks on the right spot. The marking answer gives rough positions for the whole script at once;
 * here each page goes back to an AI on its own, with the coordinate grid, to find every circled word exactly and
 * a blank space for every longer note. Then on-device text recognition snaps each circle onto the handwritten
 * word it names, when it can read that word.
 */
final class Locate {
    private Locate() {}

    interface Vision {
        /** Sends one picture and a prompt to an AI and returns its text answer. */
        String ask(byte[] jpeg, String prompt) throws Exception;
    }

    static void refine(JSONObject marks, List<File> pages, Vision ai) {
        JSONArray pg = marks.optJSONArray("pages");
        if (pg == null) return;
        ExecutorService ex = Executors.newFixedThreadPool(Math.min(4, Math.max(1, pages.size())));
        for (int i = 0; i < pages.size(); i++) {
            JSONObject page = Markup.findPage(pg, i + 1);
            if (page == null) continue;
            File f = pages.get(i);
            final int n = i + 1;
            ex.submit(() -> {
                try {
                    if (ai != null) askPage(page, f, n, ai);
                } catch (Throwable ignored) {
                    // keep the first positions
                }
                try {
                    snap(page, f);
                } catch (Throwable ignored) {
                    // no on-device text recognition: keep the AI's positions
                }
            });
        }
        ex.shutdown();
        try {
            ex.awaitTermination(150, TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
        ex.shutdownNow();
    }

    // ------------------------------------------------------------------ second look, one page at a time

    private static void askPage(JSONObject page, File photo, int n, Vision ai) throws Exception {
        JSONArray items = page.optJSONArray("items");
        JSONArray ms = page.optJSONArray("marks");
        JSONArray want = new JSONArray();
        if (items != null) for (int i = 0; i < items.length(); i++) {
            JSONObject it = items.optJSONObject(i);
            if (it == null) continue;
            String kind = it.optString("kind");
            String word = it.optString("word").trim();
            String fix = it.optString("fix").trim();
            boolean needsSpace = fix.length() > 28 && ("wrong".equals(kind) || "grammar".equals(kind) || "cross".equals(kind)
                    || "missing".equals(kind));
            boolean isText = "text".equals(kind);
            if (word.isEmpty() && !needsSpace && !isText) continue;
            JSONObject w = new JSONObject().put("i", i).put("kind", kind);
            if (!word.isEmpty()) w.put("word", word);
            if (it.has("box")) w.put("box", it.get("box"));
            if (needsSpace || isText) {
                w.put("note", fix);
                w.put("space", space(fix));
            }
            want.put(w);
        }
        if (ms != null) for (int i = 0; i < ms.length(); i++) {
            JSONObject m = ms.optJSONObject(i);
            if (m == null) continue;
            String label = m.optString("label", m.optString("q")).trim();
            if (label.isEmpty()) continue;
            want.put(new JSONObject().put("i", "m" + i).put("kind", "question number").put("word", label)
                    .put("y", m.optDouble("y", 0)));
        }
        if (want.length() == 0) return;
        byte[] jpg = Markup.gridJpeg(photo, 2000);
        if (jpg == null) return;
        String prompt = "This picture is page " + n + " of a student's handwritten answer script. A faint coordinate grid is "
                + "drawn over it: numbers 0–1000 along the edges, y down from the top, x right from the left.\n"
                + "For each item below, find the exact handwriting given in \"word\" on this page (it is near \"box\" or "
                + "\"y\", which may be a little off) and return its tight bounding box [ymin, xmin, ymax, xmax] on the 0–1000 "
                + "scale. For an item with \"note\", also return \"at\": a box of EMPTY paper (no handwriting or print in it; it "
                + "may cross the ruled lines) close to the item — preferably just below it — inside the answer column, about "
                + "\"space\" = [height, width] in size, that does not overlap the other items' \"at\" boxes; for kind \"text\" "
                + "(a cover-grid entry, a correct working, a note) return in \"at\" the exact empty spot or grid cell where it "
                + "belongs. Use the grid lines to be precise. If you cannot find a word, leave its box out.\n"
                + "Items: " + want + "\n"
                + "Reply with JSON only: {\"items\":[{\"i\":0,\"box\":[ymin,xmin,ymax,xmax],\"at\":[ymin,xmin,ymax,xmax]}]}";
        String ans = ai.ask(jpg, prompt);
        JSONObject r = json(ans);
        if (r == null) return;
        JSONArray got = r.optJSONArray("items");
        if (got == null) return;
        for (int k = 0; k < got.length(); k++) {
            JSONObject g = got.optJSONObject(k);
            if (g == null) continue;
            String id = g.optString("i");
            JSONArray box = good(g.optJSONArray("box"));
            JSONArray at = good(g.optJSONArray("at"));
            if (id.startsWith("m")) {
                int mi = parseInt(id.substring(1));
                JSONObject m = ms == null || mi < 0 ? null : ms.optJSONObject(mi);
                if (m != null && box != null) m.put("y", (box.optDouble(0) + box.optDouble(2)) / 2);
                continue;
            }
            int ii = parseInt(id);
            JSONObject it = items == null || ii < 0 ? null : items.optJSONObject(ii);
            if (it == null) continue;
            if ("text".equals(it.optString("kind"))) {
                if (at != null) it.put("box", at);
                else if (box != null) it.put("box", box);
                continue;
            }
            if (box != null) it.put("box", box);
            if (at != null) it.put("at", at);
        }
    }

    /** Rough room a note needs, as [height, width] on the 0-1000 scale. */
    private static JSONArray space(String note) {
        int lines = 1;
        int longest = 0;
        for (String l : note.split("\n")) {
            longest = Math.max(longest, l.length());
            lines += l.length() / 46;
        }
        lines += note.split("\n").length - 1;
        int width = Math.min(820, Math.max(160, longest * 15));
        try {
            return new JSONArray().put(Math.min(500, lines * 26 + 6)).put(width);
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    private static JSONArray good(JSONArray b) {
        if (b == null || b.length() < 4) return null;
        for (int i = 0; i < 4; i++) {
            double v = b.optDouble(i);
            if (Double.isNaN(v) || v < -5 || v > 1005) return null;
        }
        if (Math.abs(b.optDouble(2) - b.optDouble(0)) < 2 || Math.abs(b.optDouble(3) - b.optDouble(1)) < 2) return null;
        return b;
    }

    private static int parseInt(String s) {
        try { return Integer.parseInt(s.trim()); } catch (Exception e) { return -1; }
    }

    static JSONObject json(String s) {
        if (s == null) return null;
        int a = s.indexOf('{'), b = s.lastIndexOf('}');
        if (a < 0 || b <= a) return null;
        try { return new JSONObject(s.substring(a, b + 1)); } catch (Exception e) { return null; }
    }

    // ------------------------------------------------------------------ snap onto the handwriting

    private static final class Word {
        final String t;
        final Rect r;
        Word(String t, Rect r) { this.t = t; this.r = r; }
    }

    private static void snap(JSONObject page, File photo) throws Exception {
        JSONArray items = page.optJSONArray("items");
        if (items == null || items.length() == 0) return;
        BitmapFactory.Options o = new BitmapFactory.Options();
        Bitmap b = BitmapFactory.decodeFile(photo.getAbsolutePath(), o);
        if (b == null) return;
        int w = b.getWidth(), h = b.getHeight();
        List<List<Word>> lines = new ArrayList<>();
        TextRecognizer rec = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
        try {
            Text text = Tasks.await(rec.process(InputImage.fromBitmap(b, 0)), 40, TimeUnit.SECONDS);
            for (Text.TextBlock bl : text.getTextBlocks()) {
                for (Text.Line ln : bl.getLines()) {
                    List<Word> ws = new ArrayList<>();
                    for (Text.Element el : ln.getElements()) {
                        if (el.getBoundingBox() != null) ws.add(new Word(norm(el.getText()), el.getBoundingBox()));
                    }
                    if (!ws.isEmpty()) lines.add(ws);
                }
            }
        } finally {
            rec.close();
            b.recycle();
        }
        for (int i = 0; i < items.length(); i++) {
            JSONObject it = items.optJSONObject(i);
            if (it == null) continue;
            String kind = it.optString("kind");
            if ("text".equals(kind) || "missing".equals(kind)) continue;
            String want = norm(it.optString("word"));
            if (want.length() < 3) continue;
            JSONArray box = it.optJSONArray("box");
            if (box == null || box.length() < 4) continue;
            double cy = (box.optDouble(0) + box.optDouble(2)) / 2000.0, cx = (box.optDouble(1) + box.optDouble(3)) / 2000.0;
            int parts = Math.max(1, it.optString("word").trim().split("\\s+").length);
            double best = -1;
            Rect bestR = null;
            for (List<Word> ln : lines) {
                for (int s = 0; s < ln.size(); s++) {
                    for (int n = Math.max(1, parts - 1); n <= Math.min(parts + 1, ln.size() - s); n++) {
                        StringBuilder sb = new StringBuilder();
                        Rect r = new Rect(ln.get(s).r);
                        for (int k = s; k < s + n; k++) { sb.append(ln.get(k).t); r.union(ln.get(k).r); }
                        double sim = similarity(want, sb.toString());
                        if (sim < 0.6) continue;
                        double dx = r.exactCenterX() / w - cx, dy = r.exactCenterY() / h - cy;
                        double d = Math.hypot(dx, dy * 1.6);
                        if (d > (sim >= 0.85 ? 0.18 : 0.08)) continue;
                        double score = sim - d * 2;
                        if (score > best) { best = score; bestR = r; }
                    }
                }
            }
            if (bestR != null) {
                double padY = bestR.height() * 0.08, padX = bestR.width() * 0.03;
                it.put("box", new JSONArray()
                        .put(Math.round((bestR.top - padY) * 1000.0 / h)).put(Math.round((bestR.left - padX) * 1000.0 / w))
                        .put(Math.round((bestR.bottom + padY) * 1000.0 / h)).put(Math.round((bestR.right + padX) * 1000.0 / w)));
            }
        }
    }

    private static String norm(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    /** 1 - edit distance / longer length. */
    static double similarity(String a, String b) {
        if (a.isEmpty() || b.isEmpty()) return 0;
        int[] prev = new int[b.length() + 1], cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] t = prev; prev = cur; cur = t;
        }
        return 1.0 - prev[b.length()] / (double) Math.max(a.length(), b.length());
    }

    /** Base64 helper for the AI calls. */
    static String b64(byte[] b) {
        return Base64.encodeToString(b, Base64.NO_WRAP);
    }
}
