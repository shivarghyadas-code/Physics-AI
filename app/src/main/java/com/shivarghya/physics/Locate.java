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
        final int n = pages.size();
        @SuppressWarnings("unchecked") final List<List<Word>>[] read = new List[n];
        final Text[] full = new Text[n];
        ExecutorService ex = Executors.newFixedThreadPool(Math.min(4, Math.max(1, n)));
        for (int i = 0; i < n; i++) {
            final int k = i;
            final JSONObject page = Markup.findPage(pg, i + 1);
            final File f = pages.get(i);
            ex.submit(() -> {
                try {
                    if (ai != null && page != null) askPage(page, f, k + 1, ai);
                } catch (Throwable ignored) {
                    // keep the first positions
                }
                try {
                    full[k] = recognise(f);
                    read[k] = lines(full[k]);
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
        try {
            snapAll(marks, pg, read, pages);
        } catch (Throwable ignored) {
            // keep what we have
        }
        try {
            if (n > 0 && full[0] != null) coverGrid(marks, pg, full[0], pages.get(0));
        } catch (Throwable ignored) {
            // the AI's own cover entries stay
        }
        try {
            closingNote(marks, pg, n);
        } catch (Throwable ignored) {
            // no closing note
        }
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

    private static Text recognise(File photo) throws Exception {
        Bitmap b = BitmapFactory.decodeFile(photo.getAbsolutePath());
        if (b == null) return null;
        TextRecognizer rec = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
        try {
            Text t = Tasks.await(rec.process(InputImage.fromBitmap(b, 0)), 40, TimeUnit.SECONDS);
            sizes.put(photo.getAbsolutePath(), new int[]{b.getWidth(), b.getHeight()});
            return t;
        } finally {
            rec.close();
            b.recycle();
        }
    }

    private static final java.util.Map<String, int[]> sizes = new java.util.concurrent.ConcurrentHashMap<>();

    private static List<List<Word>> lines(Text text) {
        List<List<Word>> lines = new ArrayList<>();
        if (text == null) return lines;
        for (Text.TextBlock bl : text.getTextBlocks()) {
            for (Text.Line ln : bl.getLines()) {
                List<Word> ws = new ArrayList<>();
                for (Text.Element el : ln.getElements()) {
                    if (el.getBoundingBox() != null) ws.add(new Word(norm(el.getText()), el.getBoundingBox()));
                }
                if (!ws.isEmpty()) lines.add(ws);
            }
        }
        return lines;
    }

    /** Best match for a word on one page: {score, box as 0-1000 json} or null. */
    private static Object[] find(List<List<Word>> lines, int w, int h, String want, int parts, double cx, double cy, boolean anywhere) {
        double best = -1;
        Rect bestR = null;
        for (List<Word> ln : lines) {
            for (int s = 0; s < ln.size(); s++) {
                for (int n = Math.max(1, parts - 1); n <= Math.min(parts + 1, ln.size() - s); n++) {
                    StringBuilder sb = new StringBuilder();
                    Rect r = new Rect(ln.get(s).r);
                    for (int k = s; k < s + n; k++) { sb.append(ln.get(k).t); r.union(ln.get(k).r); }
                    double sim = similarity(want, sb.toString());
                    if (sim < (anywhere ? 0.8 : 0.6)) continue;
                    double d = anywhere ? 0 : Math.hypot(r.exactCenterX() / w - cx, (r.exactCenterY() / h - cy) * 1.6);
                    if (!anywhere && d > (sim >= 0.85 ? 0.18 : 0.08)) continue;
                    double score = sim - d * 2;
                    if (score > best) { best = score; bestR = r; }
                }
            }
        }
        if (bestR == null) return null;
        double padY = bestR.height() * 0.08, padX = bestR.width() * 0.03;
        JSONArray box = new JSONArray()
                .put(Math.round((bestR.top - padY) * 1000.0 / h)).put(Math.round((bestR.left - padX) * 1000.0 / w))
                .put(Math.round((bestR.bottom + padY) * 1000.0 / h)).put(Math.round((bestR.right + padX) * 1000.0 / w));
        return new Object[]{best, box};
    }

    /**
     * Snaps circles onto the handwritten words. A misspelt word that is not on the page the AI named but is clearly
     * readable on another page is moved there.
     */
    private static void snapAll(JSONObject marks, JSONArray pg, List<List<Word>>[] read, List<File> pages) throws Exception {
        for (int p = 0; p < pages.size(); p++) {
            JSONObject page = Markup.findPage(pg, p + 1);
            if (page == null || read[p] == null) continue;
            int[] wh = sizes.get(pages.get(p).getAbsolutePath());
            if (wh == null) continue;
            JSONArray items = page.optJSONArray("items");
            if (items == null) continue;
            for (int i = 0; i < items.length(); i++) {
                JSONObject it = items.optJSONObject(i);
                if (it == null) continue;
                String kind = it.optString("kind");
                if ("text".equals(kind) || "missing".equals(kind) || it.optBoolean("moved")) continue;
                String want = norm(it.optString("word"));
                if (want.length() < 3) continue;
                JSONArray box = it.optJSONArray("box");
                if (box == null || box.length() < 4) continue;
                double cy = (box.optDouble(0) + box.optDouble(2)) / 2000.0, cx = (box.optDouble(1) + box.optDouble(3)) / 2000.0;
                int parts = Math.max(1, it.optString("word").trim().split("\\s+").length);
                Object[] hit = find(read[p], wh[0], wh[1], want, parts, cx, cy, false);
                if (hit != null) { it.put("box", hit[1]); continue; }
                if (!"spelling".equals(kind) || want.length() < 5) continue;
                if (find(read[p], wh[0], wh[1], want, parts, cx, cy, true) != null) continue;   // it is on this page after all
                // look on the other pages
                for (int q = 0; q < pages.size(); q++) {
                    if (q == p || read[q] == null) continue;
                    int[] wh2 = sizes.get(pages.get(q).getAbsolutePath());
                    if (wh2 == null) continue;
                    Object[] o = find(read[q], wh2[0], wh2[1], want, parts, 0, 0, true);
                    if (o == null) continue;
                    JSONObject other = Markup.findPage(pg, q + 1);
                    if (other == null) break;
                    JSONArray oi = other.optJSONArray("items");
                    if (oi == null) { oi = new JSONArray(); other.put("items", oi); }
                    JSONObject copy = new JSONObject(it.toString()).put("box", o[1]).put("moved", true);
                    copy.remove("at");
                    oi.put(copy);
                    it.put("kind", "dropped");
                    break;
                }
            }
        }
    }

    // ------------------------------------------------------------------ the cover's marks grid

    /**
     * The practice answer script's cover has a printed grid: "Question No. | 1 | 2 | … | 10 | Total" over a
     * "Marks obtained" row, and a "Total marks (in words)" line. The printed text is easy to read on the phone, so
     * the marks are written into those boxes here instead of trusting the AI's positions.
     */
    private static void coverGrid(JSONObject marks, JSONArray pg, Text t, File photo) throws Exception {
        int[] wh = sizes.get(photo.getAbsolutePath());
        if (wh == null) return;
        int w = wh[0], h = wh[1];
        Rect qno = null, obtained = null, words = null;
        List<Text.Element> els = new ArrayList<>();
        for (Text.TextBlock bl : t.getTextBlocks()) {
            for (Text.Line ln : bl.getLines()) {
                String lt = ln.getText().toLowerCase(Locale.ROOT);
                Rect lr = ln.getBoundingBox();
                if (lr == null) continue;
                if (qno == null && lt.contains("question no")) qno = lr;
                if (obtained == null && lt.contains("marks obtained")) obtained = lr;
                if (words == null && lt.contains("in words")) words = lr;
                els.addAll(ln.getElements());
            }
        }
        if (qno == null || obtained == null) return;
        // the column numbers and "Total" on the header row, right of "Question No."
        java.util.TreeMap<Integer, Rect> cols = new java.util.TreeMap<>();
        Rect total = null;
        int rowY = qno.centerY(), tol = Math.max(qno.height(), h / 80);
        for (Text.Element el : els) {
            Rect r = el.getBoundingBox();
            if (r == null || Math.abs(r.centerY() - rowY) > tol || r.left < qno.right - 4) continue;
            String s = el.getText().trim();
            if (s.matches("\\d{1,2}")) cols.put(Integer.parseInt(s), r);
            else if (s.toLowerCase(Locale.ROOT).startsWith("total")) total = r;
        }
        if (cols.size() < 3) return;
        // column width from neighbouring numbers
        List<Rect> rs = new ArrayList<>(cols.values());
        int gap = Integer.MAX_VALUE;
        for (int i = 1; i < rs.size(); i++) gap = Math.min(gap, Math.abs(rs.get(i).centerX() - rs.get(i - 1).centerX()));
        if (gap == Integer.MAX_VALUE || gap <= 0) return;
        int cellH = Math.max(obtained.height(), (int) (gap * 0.45));
        int y0 = obtained.centerY() - cellH / 2 - 2, y1 = obtained.centerY() + cellH / 2 + 2;

        // marks per main question number
        java.util.Map<Integer, Double> got = new java.util.TreeMap<>();
        java.util.Map<Integer, Boolean> tried = new java.util.HashMap<>();
        JSONArray qs = marks.optJSONArray("questions");
        double sum = 0, max = 0;
        if (qs != null) for (int i = 0; i < qs.length(); i++) {
            JSONObject q = qs.optJSONObject(i);
            if (q == null) continue;
            java.util.regex.Matcher mt = java.util.regex.Pattern.compile("\\d+").matcher(q.optString("q"));
            if (!mt.find()) continue;
            int k = Integer.parseInt(mt.group());
            double g = q.optDouble("got", 0);
            got.put(k, got.getOrDefault(k, 0.0) + g);
            if (!q.optBoolean("na")) tried.put(k, true);
            sum += g;
            max += q.optDouble("max", 0);
        }
        JSONObject tot = marks.optJSONObject("total");
        if (tot != null) { sum = tot.optDouble("got", sum); max = tot.optDouble("max", max); }

        JSONObject page = Markup.findPage(pg, 1);
        if (page == null) return;
        JSONArray old = page.optJSONArray("items"), items = new JSONArray();
        if (old != null) for (int i = 0; i < old.length(); i++) {      // the AI's own cover entries go
            JSONObject it = old.optJSONObject(i);
            if (it != null && !"text".equals(it.optString("kind"))) items.put(it);
        }
        for (java.util.Map.Entry<Integer, Rect> e : cols.entrySet()) {
            Double g = got.get(e.getKey());
            if (g == null) continue;
            int cx = e.getValue().centerX();
            items.put(cell(cx - gap / 2 + 3, y0, cx + gap / 2 - 3, y1, w, h, Markup.num(g)));
        }
        if (total != null) {
            int cx = total.centerX();
            items.put(cell(cx - gap, y0, cx + gap, y1, w, h, Markup.num(sum)));
        }
        if (words != null) {
            int x0 = words.right + w / 60, x1 = Math.min(w - w / 20, x0 + w / 2);
            items.put(new JSONObject().put("kind", "text").put("fix", Words.of(sum) + (max > 0 ? "  (" + Markup.num(sum) + " / " + Markup.num(max) + ")" : ""))
                    .put("box", box(words.top - words.height() / 2, x0, words.bottom + words.height() / 3, x1, w, h)));
        }
        page.put("items", items);
        marks.put("grid", true);
    }

    private static JSONObject cell(int x0, int y0, int x1, int y1, int w, int h, String text) throws Exception {
        return new JSONObject().put("kind", "text").put("cell", true).put("fix", text).put("box", box(y0, x0, y1, x1, w, h));
    }

    private static JSONArray box(int y0, int x0, int y1, int x1, int w, int h) {
        return new JSONArray().put(Math.round(y0 * 1000f / h)).put(Math.round(x0 * 1000f / w))
                .put(Math.round(y1 * 1000f / h)).put(Math.round(x1 * 1000f / w));
    }

    /** "Not attempted: …  Total: 7½ / 35" after the last answer. */
    private static void closingNote(JSONObject marks, JSONArray pg, int n) throws Exception {
        JSONArray qs = marks.optJSONArray("questions");
        if (qs == null || n == 0) return;
        List<String> na = new ArrayList<>();
        double lost = 0, sum = 0, max = 0;
        for (int i = 0; i < qs.length(); i++) {
            JSONObject q = qs.optJSONObject(i);
            if (q == null) continue;
            sum += q.optDouble("got", 0);
            max += q.optDouble("max", 0);
            if (q.optBoolean("na")) { na.add("Q" + q.optString("q")); lost += q.optDouble("max", 0); }
        }
        JSONObject tot = marks.optJSONObject("total");
        if (tot != null) { sum = tot.optDouble("got", sum); max = tot.optDouble("max", max); }
        StringBuilder t = new StringBuilder();
        if (!na.isEmpty()) {
            t.append(String.join(", ", na)).append(na.size() == 1 ? " was" : " were").append(" not attempted");
            if (lost > 0) t.append(" (").append(Markup.num(lost)).append(" marks lost)");
            t.append(".\n");
        }
        t.append("Total: ").append(Markup.num(sum)).append(max > 0 ? " / " + Markup.num(max) : "");
        JSONObject last = Markup.findPage(pg, n);
        if (last == null) return;
        JSONArray items = last.optJSONArray("items");
        if (items == null) { items = new JSONArray(); last.put("items", items); }
        items.put(new JSONObject().put("kind", "text").put("auto", true).put("fix", t.toString()));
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

    /** Marks in words for the cover: 7.5 -> "Seven and a half". */
    static final class Words {
        private static final String[] ONES = {"Zero", "One", "Two", "Three", "Four", "Five", "Six", "Seven", "Eight", "Nine", "Ten",
                "Eleven", "Twelve", "Thirteen", "Fourteen", "Fifteen", "Sixteen", "Seventeen", "Eighteen", "Nineteen"};
        private static final String[] TENS = {"", "", "Twenty", "Thirty", "Forty", "Fifty", "Sixty", "Seventy", "Eighty", "Ninety"};

        static String of(double v) {
            long whole = (long) Math.floor(v + 1e-9);
            double f = v - whole;
            String w = whole(whole);
            if (Math.abs(f - 0.5) < 0.01) return whole == 0 ? "Half" : w + " and a half";
            if (Math.abs(f - 0.25) < 0.01) return w + " and a quarter";
            if (Math.abs(f - 0.75) < 0.01) return w + " and three quarters";
            return w;
        }

        private static String whole(long n) {
            if (n < 20) return ONES[(int) n];
            if (n < 100) return TENS[(int) (n / 10)] + (n % 10 == 0 ? "" : "-" + ONES[(int) (n % 10)].toLowerCase(Locale.ROOT));
            if (n < 1000) return ONES[(int) (n / 100)] + " hundred" + (n % 100 == 0 ? "" : " and " + whole(n % 100).toLowerCase(Locale.ROOT));
            return String.valueOf(n);
        }
    }
}
