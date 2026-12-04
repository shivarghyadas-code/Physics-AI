package com.shivarghya.physics;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Marks the student's own script like an examiner with a red pen, on the pages themselves: a circle round each
 * mistake with the correction written right beside it (or in the nearest blank space, with an arrow), ticks on
 * correct steps, crosses on wrong answers, the correct working written out in red where an answer went wrong,
 * each question's marks in the MARKS column with the spelling deductions under it, and the marks grid on the
 * script's own cover filled in. Saved as a PDF.
 */
final class Markup {
    private Markup() {}

    static final int RED = 0xFFD8141B;
    private static final int PDF_WIDTH = 1240;   // ~150 dpi on A4: sharp enough, small enough

    /** The JSON the AI must add at the end of its report (same in every app). */
    static String jsonSpec() {
        return "\n\nHOW TO MARK THE PAGES (like a real examiner with a red pen, on my script itself — nothing on a separate sheet):\n"
                + "- Every picture carries a faint coordinate grid: numbers 0–1000 along the edges (y down from the top, x right from "
                + "the left). Read positions off that grid; it is not part of my script.\n"
                + "- Circle every mistake (wrong word, number, formula, step, unit) and write the correction right next to it, in "
                + "the blank space between the ruled lines; when the explanation is longer, write it in the nearest blank space "
                + "and draw an arrow to it.\n"
                + "- Circle EVERY misspelt word, each time it occurs (e.g. \"reactent\", \"cocentration\", \"temparature\", "
                + "\"transitaion\"), write the right spelling beside it and \"−½\". Go through every line of every page for this.\n"
                + "- Tick (✓) each correct key step and correct final answer; cross (✗) each wrong final answer.\n"
                + "- Where an answer went wrong, write the correct working and answer in red in the blank space after it, "
                + "short, as a teacher does (several lines are fine).\n"
                + "- Write each question's marks in the MARKS column on the right, level with the line where its answer "
                + "starts: \"text\" = the marks the answer earned BEFORE the spelling cut, \"sp\" = the spelling cut (e.g. "
                + "\"sp −1\"); the app writes the net mark. In \"questions\", \"got\" is the net mark after the cut.\n"
                + "- If page 1 is the answer-script cover with a \"FOR EXAMINER'S USE ONLY\" marks grid, fill it: each "
                + "question's marks in its box (0 for a question not attempted), the total in the Total box, the total in "
                + "words on its line, and one short line under it with the spelling cut and the questions not attempted.\n"
                + "- Count the WHOLE paper: full marks = the paper's full marks (from the question paper / booklet if known); "
                + "list every question of the paper in \"questions\" with its chapter in \"topic\" and, if marks were lost, the exact weak part in \"weak\", a question not attempted with got 0 and \"na\": true. "
                + "(The app writes the closing note of questions not attempted and the total itself.)\n"
                + "- Write only marking, corrections and solutions on the pages — never remarks about the script or about your "
                + "own work (no \"cover filled\", \"checked\", \"see report\").\n\n"
                + "FINALLY end your reply with one code block that starts with ```marks and contains only JSON in this shape:\n"
                + "{\"questions\":[{\"q\":\"1(A)\",\"topic\":\"Chemical Kinetics\",\"weak\":\"units of k\",\"got\":2,\"max\":3},{\"q\":\"6\",\"got\":0,\"max\":4,\"na\":true}],"
                + "\"total\":{\"got\":7.5,\"max\":35},\"grid\":true,"
                + "\"pages\":[{\"page\":2,"
                + "\"marks\":[{\"q\":\"2(A)\",\"label\":\"2) A)\",\"y\":120,\"text\":\"1\",\"sp\":\"sp −1\",\"net\":\"= 0\"}],"
                + "\"items\":["
                + "{\"kind\":\"spelling\",\"word\":\"reactent\",\"box\":[ymin,xmin,ymax,xmax],\"fix\":\"reactant\"},"
                + "{\"kind\":\"wrong\",\"word\":\"(mol L⁻¹)⁴\",\"box\":[…],\"fix\":\"n = 2, not 4 ⇒ unit = L mol⁻¹ s⁻¹\",\"at\":[…]},"
                + "{\"kind\":\"ok\",\"word\":\"n = 2\",\"box\":[…]},"
                + "{\"kind\":\"cross\",\"word\":\"10.11\",\"box\":[…]},"
                + "{\"kind\":\"missing\",\"box\":[…],\"fix\":\"step missing: log(5/3) = 0.2219\"},"
                + "{\"kind\":\"text\",\"box\":[…],\"fix\":\"t½ = 10 × ln 4 / ln(5/4)\\n= 62.1 min (Ans)\"}]}]}\n"
                + "JSON rules: all coordinates 0–1000 on THAT page's picture, read off the grid; \"box\" = [ymin,xmin,ymax,xmax] "
                + "tightly round the exact handwriting. \"word\" = the handwritten text inside the box copied EXACTLY as I wrote "
                + "it, mistakes included (the app uses it to find the spot). kind: spelling (circle + right spelling + −½), "
                + "wrong (circle + correction; add \"at\" = a blank area for it when it is longer than 4 words), grammar (like "
                + "wrong, with the corrected sentence), ok (tick after it), cross (✗ after it), missing (caret where something "
                + "is missing + what is missing), extra / blank (crossed out), text (red writing inside the box: the cover-grid "
                + "entries, the correct working, notes; \\n for new lines; \"circle\":true circles it). \"fix\" is plain text, "
                + "no LaTeX (use ², ⁻¹, ½, ×, →, ⇒, √). \"marks\": one per question on the page where its answer starts, "
                + "\"label\" = the question number as I wrote it, \"y\" = its height. \"grid\": true if you filled the cover "
                + "grid. List every page in order, even with no items. Valid JSON only inside the block.";
    }

    /** Finds the ```marks JSON block at the end of the AI's answer. Returns null if there is none or it is broken. */
    static JSONObject parse(String answer) {
        if (answer == null) return null;
        int a = answer.lastIndexOf("```marks");
        if (a < 0) return null;
        int s = answer.indexOf('{', a);
        int end = answer.indexOf("```", a + 8);
        int e = answer.lastIndexOf('}', end < 0 ? answer.length() : end);
        if (s < 0 || e <= s) return null;
        try {
            return new JSONObject(answer.substring(s, e + 1));
        } catch (JSONException ex) {
            return null;
        }
    }

    // ------------------------------------------------------------------ the grid the AI reads positions from

    /** A copy of the page with a faint 0–1000 coordinate grid and labels, as JPEG, for the AI to read positions. */
    static byte[] gridJpeg(File photo, int maxSide) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(photo.getAbsolutePath(), o);
        int side = Math.max(o.outWidth, o.outHeight);
        if (side <= 0) return null;
        o = new BitmapFactory.Options();
        o.inSampleSize = 1;
        while (side / (o.inSampleSize * 2) >= maxSide) o.inSampleSize *= 2;
        Bitmap src = BitmapFactory.decodeFile(photo.getAbsolutePath(), o);
        if (src == null) return null;
        float k = Math.min(1f, maxSide / (float) Math.max(src.getWidth(), src.getHeight()));
        int w = Math.round(src.getWidth() * k), h = Math.round(src.getHeight() * k);
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawBitmap(src, null, new RectF(0, 0, w, h), new Paint(Paint.FILTER_BITMAP_FLAG));
        src.recycle();
        drawGrid(c, w, h);
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.JPEG, 85, bo);
        b.recycle();
        return bo.toByteArray();
    }

    static void drawGrid(Canvas c, int w, int h) {
        Paint thin = new Paint(Paint.ANTI_ALIAS_FLAG);
        thin.setColor(0x4000A0C8);
        thin.setStrokeWidth(Math.max(1f, w / 1000f));
        Paint mid = new Paint(thin);
        mid.setColor(0x7000A0C8);
        Paint lab = new Paint(Paint.ANTI_ALIAS_FLAG);
        lab.setColor(0xFF0088B0);
        lab.setTextSize(Math.max(10f, w / 70f));
        lab.setTypeface(Typeface.DEFAULT_BOLD);
        Paint bg = new Paint();
        bg.setColor(0xCCFFFFFF);
        for (int v = 50; v < 1000; v += 50) {
            float x = v * w / 1000f, y = v * h / 1000f;
            Paint p = v % 100 == 0 ? mid : thin;
            c.drawLine(x, 0, x, h, p);
            c.drawLine(0, y, w, y, p);
        }
        for (int v = 100; v < 1000; v += 100) {
            String t = String.valueOf(v);
            float tw = lab.measureText(t), th = lab.getTextSize();
            float x = v * w / 1000f, y = v * h / 1000f;
            // along the top and bottom (x) and the left and right edges (y)
            c.drawRect(x - tw / 2 - 2, 0, x + tw / 2 + 2, th + 4, bg);
            c.drawText(t, x - tw / 2, th, lab);
            c.drawRect(x - tw / 2 - 2, h - th - 6, x + tw / 2 + 2, h, bg);
            c.drawText(t, x - tw / 2, h - 4, lab);
            c.drawRect(0, y - th / 2 - 2, tw + 6, y + th / 2 + 2, bg);
            c.drawText(t, 3, y + th / 2 - 2, lab);
            c.drawRect(w - tw - 6, y - th / 2 - 2, w, y + th / 2 + 2, bg);
            c.drawText(t, w - tw - 3, y + th / 2 - 2, lab);
        }
    }

    // ------------------------------------------------------------------ the PDF

    /** Draws on every page and writes the PDF, one page at a time. Returns false if there was nothing to draw. */
    static boolean makePdf(JSONObject marks, List<File> pages, File out, String title) throws IOException {
        if (marks == null || pages.isEmpty()) return false;
        boolean summary = !marks.optBoolean("grid", false);   // no marks grid on the script: add a marks page in front
        try (FileOutputStream os = new FileOutputStream(out)) {
            JpegPdf pdf = new JpegPdf(new java.io.BufferedOutputStream(os, 1 << 16), pages.size() + (summary ? 1 : 0));
            if (summary) addPage(pdf, cover(marks, title));
            JSONArray pg = marks.optJSONArray("pages");
            for (int i = 0; i < pages.size(); i++) {
                Bitmap b = drawPage(pages.get(i), findPage(pg, i + 1), marks);
                if (b == null) b = blank();
                addPage(pdf, b);
            }
            pdf.finish();
            return true;
        } catch (IOException | RuntimeException e) {
            //noinspection ResultOfMethodCallIgnored
            out.delete();
            throw e instanceof IOException ? (IOException) e : new IOException(e.getMessage());
        }
    }

    private static void addPage(JpegPdf pdf, Bitmap b) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.JPEG, 82, bo);
        pdf.addPage(bo.toByteArray(), b.getWidth(), b.getHeight());
        b.recycle();
    }

    private static Bitmap blank() {
        Bitmap b = Bitmap.createBitmap(PDF_WIDTH, Math.round(PDF_WIDTH * 1.414f), Bitmap.Config.ARGB_8888);
        b.eraseColor(Color.WHITE);
        return b;
    }

    static JSONObject findPage(JSONArray pages, int n) {
        if (pages == null) return null;
        for (int i = 0; i < pages.length(); i++) {
            JSONObject p = pages.optJSONObject(i);
            if (p != null && p.optInt("page", -1) == n) return p;
        }
        JSONObject p = n - 1 < pages.length() ? pages.optJSONObject(n - 1) : null;
        return p != null && !p.has("page") ? p : null;
    }

    // ------------------------------------------------------------------ pens

    private static volatile Typeface handFont;

    /** Loads the handwriting font (Kalam Bold, OFL) shipped in assets/fonts; phones differ in what "casual" is. */
    static void useFont(android.content.res.AssetManager am) {
        if (handFont != null) return;
        try {
            handFont = Typeface.createFromAsset(am, "fonts/kalam.ttf");
        } catch (RuntimeException e) {
            handFont = null;
        }
    }

    private static Typeface hand(boolean italic) {
        if (handFont != null) return handFont;
        Typeface t = Typeface.create("casual", italic ? Typeface.BOLD_ITALIC : Typeface.BOLD);
        return t != null ? t : Typeface.defaultFromStyle(italic ? Typeface.BOLD_ITALIC : Typeface.BOLD);
    }

    private static Paint pen(float width) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(RED);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(width);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        return p;
    }

    private static TextPaint ink(float size, boolean italic) {
        TextPaint t = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        t.setColor(RED);
        t.setTextSize(size);
        t.setTypeface(hand(italic));
        return t;
    }

    private static StaticLayout layout(String text, TextPaint p, int width) {
        return StaticLayout.Builder.obtain(text, 0, text.length(), p, Math.max(40, width))
                .setAlignment(Layout.Alignment.ALIGN_NORMAL).setLineSpacing(0, 1f).build();
    }

    private static float widest(StaticLayout l) {
        float tw = 0;
        for (int k = 0; k < l.getLineCount(); k++) tw = Math.max(tw, l.getLineWidth(k));
        return tw;
    }

    private static void write(Canvas c, StaticLayout l, float x, float y) {
        c.save();
        c.translate(x, y);
        l.draw(c);
        c.restore();
    }

    // ------------------------------------------------------------------ one page

    static Bitmap drawPage(File photo, JSONObject page, JSONObject marks) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        Bitmap src = BitmapFactory.decodeFile(photo.getAbsolutePath(), o);
        if (src == null) return null;
        float k = PDF_WIDTH / (float) src.getWidth();   // work at the PDF width so pens look the same on every page
        Bitmap b = Bitmap.createBitmap(PDF_WIDTH, Math.round(src.getHeight() * k), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawColor(Color.WHITE);
        c.drawBitmap(src, null, new RectF(0, 0, b.getWidth(), b.getHeight()), new Paint(Paint.FILTER_BITMAP_FLAG));
        src.recycle();
        if (page != null) draw(c, new Ink(b), b.getWidth(), b.getHeight(), page, marks);
        return b;
    }

    private static RectF rect(JSONArray box, int w, int h) {
        if (box == null || box.length() < 4) return null;
        float y1 = clamp(box.optDouble(0)) * h / 1000f, x1 = clamp(box.optDouble(1)) * w / 1000f;
        float y2 = clamp(box.optDouble(2)) * h / 1000f, x2 = clamp(box.optDouble(3)) * w / 1000f;
        if (y2 < y1) { float t = y1; y1 = y2; y2 = t; }
        if (x2 < x1) { float t = x1; x1 = x2; x2 = t; }
        if (x2 - x1 < 4 || y2 - y1 < 4) return null;
        return new RectF(x1, y1, x2, y2);
    }

    /** Draws the marks for one page onto a canvas of size w x h; ink tells where the student's writing is. */
    static void draw(Canvas c, Ink ink, int w, int h, JSONObject page, JSONObject marks) {
        float unit = w / 100f;
        // the answer column, where notes may go (left of the MARKS column, right of the Q. NO. column)
        float colL = w * 0.08f, colR = w * 0.87f;
        Paint line = pen(unit * 0.28f);
        TextPaint note = ink(unit * 2.0f, false);
        TextPaint small = ink(unit * 1.8f, false);

        JSONArray items = page.optJSONArray("items");
        if (items != null) {
            // circles and ticks first, so the notes can keep clear of them
            java.util.List<Runnable> later = new java.util.ArrayList<>();
            for (int i = 0; i < items.length(); i++) {
                JSONObject it = items.optJSONObject(i);
                if (it == null) continue;
                String kind = it.optString("kind", "wrong");
                if ("dropped".equals(kind)) continue;
                String fix0 = it.optString("fix", "").trim().replace("\\n", "\n");
                RectF at = rect(it.optJSONArray("at"), w, h);
                if (it.optBoolean("auto")) {           // the closing note: after the last writing on the page
                    if (fix0.isEmpty()) continue;
                    later.add(() -> {
                        StaticLayout l = layout(fix0, note, (int) (colR - colL - unit * 4));
                        float y0 = ink.lastInk(colL, colR) + unit * 2;
                        RectF spot = ink.blank(widest(l), l.getHeight(), colL + unit * 2, y0, colL, colR, 0.6f);
                        if (spot == null) spot = new RectF(colL + unit * 2, Math.min(y0, h - l.getHeight() - unit), colR, h);
                        write(c, l, spot.left, spot.top);
                        ink.fill(new RectF(spot.left, spot.top, spot.left + widest(l), spot.top + l.getHeight()));
                    });
                    continue;
                }
                RectF r = rect(it.optJSONArray("box"), w, h);
                if (r == null) continue;
                String fix = fix0;

                switch (kind) {
                    case "ok":
                        if (ink.share(r) < 0.004f) continue;            // nothing written there: the spot is wrong
                        tick(c, Math.min(r.right + unit * 0.8f, w - unit * 3.5f), r.centerY(), unit * 2.4f, line);
                        ink.fill(new RectF(r.right, r.top, r.right + unit * 3.5f, r.bottom));
                        if (!fix.isEmpty()) later.add(() -> besides(c, ink, fix, r, small, w, h, unit, line));
                        continue;
                    case "cross":
                        if (ink.share(r) < 0.004f) continue;
                        cross(c, Math.min(r.right + unit * 0.8f, w - unit * 3.5f), r.centerY(), unit * 1.4f, line);
                        ink.fill(new RectF(r.right, r.top, r.right + unit * 3.5f, r.bottom));
                        if (!fix.isEmpty()) later.add(() -> writeNote(c, ink, fix, r, at, note, line, w, h, unit, colL, colR));
                        continue;
                    case "blank":
                    case "extra": {
                        float pad = unit;
                        c.drawLine(r.left + pad, r.top + pad, r.right - pad, r.bottom - pad, line);
                        c.drawLine(r.right - pad, r.top + pad, r.left + pad, r.bottom - pad, line);
                        String t = fix.isEmpty() ? ("extra".equals(kind) ? "Extra — not counted" : "Left blank") : fix;
                        StaticLayout l = layout(t, note, (int) Math.max(unit * 14, r.width() * 0.6f));
                        write(c, l, r.centerX() - widest(l) / 2, r.centerY() - l.getHeight() / 2f);
                        continue;
                    }
                    case "text": {
                        if (fix.isEmpty()) continue;
                        boolean circle = it.optBoolean("circle"), cell = it.optBoolean("cell");
                        later.add(() -> drawText(c, ink, fix, r, circle, cell, unit, line, colL, colR));
                        continue;
                    }
                    case "missing": {
                        caret(c, r.centerX(), r.bottom, unit * 1.3f, line);
                        RectF from = new RectF(r.centerX() - unit, r.bottom - unit, r.centerX() + unit, r.bottom + unit);
                        if (!fix.isEmpty()) later.add(() -> writeNote(c, ink, fix, from, at, small, line, w, h, unit, colL, colR));
                        continue;
                    }
                    default: {
                        if (ink.share(r) < 0.006f) continue;            // an empty circle helps nobody: the spot is wrong
                        // circle round the mistake: an oval a little bigger than the handwriting, slightly hand-drawn
                        float px = Math.max(unit * 0.7f, r.width() * 0.06f), py = Math.max(unit * 0.6f, r.height() * 0.22f);
                        RectF oval = new RectF(r.left - px, r.top - py, r.right + px, r.bottom + py);
                        handOval(c, oval, line);
                        if ("spelling".equals(kind)) {
                            String cut = it.optString("cut", "−½");
                            if (!cut.isEmpty()) {
                                TextPaint cp = ink(unit * 1.8f, false);
                                float cw = cp.measureText(cut);
                                float cx = Math.min(oval.right + unit * 0.2f, w - cw - unit * 0.5f);
                                float cy = Math.max(oval.top + unit * 0.4f, unit * 2);
                                c.drawText(cut, cx, cy, cp);
                                ink.fill(new RectF(cx, cy - unit * 2, cx + cw, cy));
                            }
                            if (!fix.isEmpty()) later.add(() -> besides(c, ink, fix, oval, small, w, h, unit, line));
                        } else if (!fix.isEmpty()) {
                            later.add(() -> writeNote(c, ink, fix, oval, at, note, line, w, h, unit, colL, colR));
                        }
                    }
                }
            }
            for (Runnable r : later) r.run();
        }

        // marks in the MARKS column: the marks for the answer, the spelling cut under it, and the net mark
        JSONArray ms = page.optJSONArray("marks");
        if (ms != null) {
            TextPaint big = ink(unit * 3.0f, false);
            for (int i = 0; i < ms.length(); i++) {
                JSONObject m = ms.optJSONObject(i);
                if (m == null) continue;
                String[] show = markLines(m, marks);
                if (show == null) continue;
                float y = clamp(m.optDouble("y", 50)) * h / 1000f;
                float colX = m.has("x") ? clamp(m.optDouble("x")) * w / 1000f : w * 0.935f;
                float tw = big.measureText(show[0]);
                float x = Math.min(colX - tw / 2, w - tw - unit);
                float base = Math.max(unit * 3, y + unit * 1.2f);
                c.drawText(show[0], x, base, big);
                if (show[1] != null) {
                    float sw = small.measureText(show[1]);
                    c.drawText(show[1], Math.min(colX - sw / 2, w - sw - unit * 0.5f), base + unit * 2.6f, small);
                    TextPaint np = ink(unit * 2.4f, false);
                    float nw = np.measureText(show[2]);
                    float nx = Math.min(colX - nw / 2, w - nw - unit * 0.5f), ny = base + unit * 5.4f;
                    c.drawText(show[2], nx, ny, np);
                    c.drawLine(nx, ny + unit * 0.6f, nx + nw, ny + unit * 0.6f, line);
                }
            }
        }
    }

    /**
     * What goes in the MARKS column: {marks, "sp −1" or null, "= net"}. The marks are those for the answer before
     * the spelling cut; the net is worked out here so the column always adds up.
     */
    static String[] markLines(JSONObject m, JSONObject marks) {
        double gross = number(m.optString("text"));
        double cut = Math.abs(number(m.optString("sp")));
        if (Double.isNaN(gross)) {
            JSONObject q = question(marks, m.optString("q"));
            if (q == null) return null;
            gross = q.optDouble("got", 0) + (Double.isNaN(cut) ? 0 : cut);
        }
        if (Double.isNaN(cut) || cut < 0.01) return new String[]{num(gross), null, null};
        return new String[]{num(gross), "sp −" + num(cut), "= " + num(Math.max(0, gross - cut))};
    }

    static JSONObject question(JSONObject marks, String q) {
        JSONArray qs = marks == null ? null : marks.optJSONArray("questions");
        if (qs == null || q == null) return null;
        for (int i = 0; i < qs.length(); i++) {
            JSONObject o = qs.optJSONObject(i);
            if (o != null && q.equalsIgnoreCase(o.optString("q"))) return o;
        }
        return null;
    }

    /** "1½" -> 1.5, "2.0" -> 2, "sp -1" -> 1 (sign dropped by the caller), "" -> NaN */
    static double number(String s) {
        if (s == null) return Double.NaN;
        java.util.regex.Matcher mt = java.util.regex.Pattern.compile("(\\d+(?:\\.\\d+)?)?\\s*([½¼¾])?").matcher(s);
        while (mt.find()) {
            if (mt.group(1) == null && mt.group(2) == null) continue;
            double v = mt.group(1) == null ? 0 : Double.parseDouble(mt.group(1));
            String f = mt.group(2);
            if (f != null) v += "½".equals(f) ? 0.5 : "¼".equals(f) ? 0.25 : 0.75;
            return v;
        }
        return Double.NaN;
    }

    /** A short correction (a spelling) right by the circle: under it, over it or after it, wherever the paper is clear. */
    private static void besides(Canvas c, Ink ink, String text, RectF r, TextPaint p, int w, int h, float unit, Paint line) {
        StaticLayout l = layout(text, p, (int) (unit * 34));
        float tw = widest(l), th = l.getHeight();
        float[][] tries = {
                {r.left, r.bottom + unit * 0.1f},
                {r.left, r.top - th - unit * 0.1f},
                {r.right + unit * 0.5f, r.centerY() - th / 2},
                {r.right - tw, r.bottom + unit * 0.1f},
                {r.left - tw - unit * 0.5f, r.centerY() - th / 2}};
        float best = Float.MAX_VALUE, bx = 0, by = 0;
        for (float[] t : tries) {
            float x = Math.max(unit * 0.5f, Math.min(t[0], w - tw - unit * 0.5f)), y = Math.max(unit * 0.5f, Math.min(t[1], h - th - unit * 0.5f));
            float s = ink.share(new RectF(x, y, x + tw, y + th));
            if (s < best - 0.002f) { best = s; bx = x; by = y; }
        }
        if (best > 0.03f) {                       // no room right by it: nearest clear space, with an arrow
            RectF spot = ink.blank(tw, th, r.left, r.bottom + unit, w * 0.08f, w * 0.87f, 0.12f);
            if (spot != null) {
                bx = spot.left; by = spot.top;
                RectF tr = new RectF(bx, by, bx + tw, by + th);
                float[] a = edge(tr, r.centerX(), r.centerY());
                float[] b = edge(r, a[0], a[1]);
                arrow(c, a[0], a[1], b[0], b[1], unit * 0.8f, line);
            }
        }
        write(c, l, bx, by);
        ink.fill(new RectF(bx, by, bx + tw, by + th));
    }

    /**
     * A correction: in the blank space the AI chose if it is really blank, otherwise in the nearest clear space; an
     * arrow joins it to the mistake when it is not right next to it.
     */
    private static void writeNote(Canvas c, Ink ink, String text, RectF from, RectF at, TextPaint p, Paint line,
                                  int w, int h, float unit, float colL, float colR) {
        float width = at != null ? Math.max(unit * 16, Math.min(at.width(), colR - at.left)) : Math.min(unit * 46, colR - colL);
        StaticLayout l = layout(text, p, (int) width);
        float tw = widest(l), th = l.getHeight();
        RectF spot = null;
        if (at != null) {
            float ty = Math.max(unit * 0.5f, Math.min(at.top, h - th - unit * 0.5f));
            RectF tr = new RectF(at.left, ty, at.left + tw, ty + th);
            if (ink.share(tr) < 0.02f) spot = tr;
        }
        if (spot == null) {
            RectF under = new RectF(from.left, from.bottom + unit * 0.4f, from.left + tw, from.bottom + unit * 0.4f + th);
            if (under.right <= colR && ink.share(under) < 0.025f) spot = under;
        }
        if (spot == null) spot = ink.blank(tw, th, from.left, from.bottom + unit, colL, colR, 0.25f);
        if (spot == null) {                        // the page is full: write under the mistake anyway
            float x = Math.max(colL, Math.min(from.left, colR - tw)), y = Math.min(from.bottom + unit * 0.4f, h - th - unit * 0.5f);
            spot = new RectF(x, y, x + tw, y + th);
        }
        if (!RectF.intersects(spot, from) && distance(spot, from) > unit * 2f) {
            float[] a = edge(spot, from.centerX(), from.centerY());
            float[] b = edge(from, a[0], a[1]);
            arrow(c, a[0], a[1], b[0], b[1], unit, line);
        }
        write(c, l, spot.left, spot.top);
        ink.fill(new RectF(spot.left, spot.top, spot.left + tw, spot.top + th));
    }

    /** Red writing in a box: cover-grid entries (centred in the cell), the correct working, notes. */
    private static void drawText(Canvas c, Ink ink, String text, RectF r, boolean circle, boolean cell, float unit,
                                 Paint line, float colL, float colR) {
        int lines = text.split("\n", -1).length;
        float size = cell ? Math.min(unit * 3.2f, r.height() * 0.8f)
                : Math.max(unit * 1.8f, Math.min(unit * 2.6f, r.height() / (lines * 1.3f)));
        TextPaint p = ink(size, false);
        StaticLayout l = layout(text, p, (int) Math.max(unit * 6, cell ? r.width() * 3 : Math.max(r.width(), unit * 30)));
        float tw = widest(l), th = l.getHeight();
        float x, y;
        if (cell) {
            x = r.centerX() - tw / 2;
            y = r.centerY() - th / 2f;
        } else {
            x = r.left;
            y = r.top;
            if (ink.share(new RectF(x, y, x + tw, y + th)) > 0.03f) {    // that spot has writing in it: find clear paper
                RectF spot = ink.blank(tw, th, r.left, r.top, colL, colR, 0.3f);
                if (spot != null) { x = spot.left; y = spot.top; }
            }
        }
        write(c, l, x, y);
        ink.fill(new RectF(x, y, x + tw, y + th));
        if (circle) {
            float pad = unit * 0.8f;
            handOval(c, new RectF(x - pad * 1.5f, y - pad, x + tw + pad * 1.5f, y + th + pad), line);
        }
    }

    /** Where the student's writing is, on a coarse grid, so red notes go on clear paper and not over the answers. */
    static final class Ink {
        private static final int S = 6;            // cell size in pixels
        private final int cw, ch, w, h;
        private final int[] sum;                    // integral image of inked cells

        Ink(Bitmap b) {
            w = b.getWidth();
            h = b.getHeight();
            cw = (w + S - 1) / S;
            ch = (h + S - 1) / S;
            boolean[] on = new boolean[cw * ch];
            int[] row = new int[w];
            for (int y = 0; y < h; y += 2) {
                b.getPixels(row, 0, w, 0, y, w, 1);
                for (int x = 0; x < w; x += 2) {
                    int p = row[x];
                    int r = (p >> 16) & 255, g = (p >> 8) & 255, bl = p & 255;
                    int lum = (r * 3 + g * 6 + bl) / 10;
                    // pen ink: dark, or clearly blue; the printed ruled lines are pale and do not count
                    if (lum < 120 || (bl > r + 60 && lum < 170)) on[(y / S) * cw + x / S] = true;
                }
            }
            sum = new int[(cw + 1) * (ch + 1)];
            for (int y = 0; y < ch; y++) {
                int run = 0;
                for (int x = 0; x < cw; x++) {
                    run += on[y * cw + x] ? 1 : 0;
                    sum[(y + 1) * (cw + 1) + x + 1] = sum[y * (cw + 1) + x + 1] + run;
                }
            }
        }

        private int count(int x0, int y0, int x1, int y1) {
            x0 = Math.max(0, Math.min(cw, x0)); x1 = Math.max(0, Math.min(cw, x1));
            y0 = Math.max(0, Math.min(ch, y0)); y1 = Math.max(0, Math.min(ch, y1));
            if (x1 <= x0 || y1 <= y0) return 0;
            int W = cw + 1;
            return sum[y1 * W + x1] - sum[y0 * W + x1] - sum[y1 * W + x0] + sum[y0 * W + x0];
        }

        /** Share of the area (0..1) that has writing in it. */
        float share(RectF r) {
            int x0 = (int) (r.left / S), y0 = (int) (r.top / S), x1 = (int) Math.ceil(r.right / S), y1 = (int) Math.ceil(r.bottom / S);
            int n = Math.max(1, (Math.min(cw, x1) - Math.max(0, x0)) * (Math.min(ch, y1) - Math.max(0, y0)));
            if (x1 <= 0 || y1 <= 0 || x0 >= cw || y0 >= ch) return 1f;    // off the page
            return count(x0, y0, x1, y1) / (float) n;
        }

        /** Marks an area as used (a red note was put there). */
        void fill(RectF r) {
            int x0 = Math.max(0, (int) (r.left / S)), y0 = Math.max(0, (int) (r.top / S));
            int x1 = Math.min(cw, (int) Math.ceil(r.right / S)), y1 = Math.min(ch, (int) Math.ceil(r.bottom / S));
            if (x1 <= x0 || y1 <= y0) return;
            // rebuild the integral image rows below y0 with the area set (cheap at this grid size)
            boolean[] on = new boolean[cw * ch];
            for (int y = 0; y < ch; y++) for (int x = 0; x < cw; x++) on[y * cw + x] = count(x, y, x + 1, y + 1) > 0;
            for (int y = y0; y < y1; y++) for (int x = x0; x < x1; x++) on[y * cw + x] = true;
            for (int y = 0; y < ch; y++) {
                int run = 0;
                for (int x = 0; x < cw; x++) {
                    run += on[y * cw + x] ? 1 : 0;
                    sum[(y + 1) * (cw + 1) + x + 1] = sum[y * (cw + 1) + x + 1] + run;
                }
            }
        }

        /** Bottom of the lowest writing in the column, in pixels. */
        float lastInk(float left, float right) {
            int x0 = (int) (left / S), x1 = (int) Math.ceil(right / S);
            for (int y = ch - 1 - (int) (h * 0.05f / S); y > 0; y--) {
                if (count(x0, y, x1, y + 1) > 2) return (y + 1) * S;
            }
            return h * 0.1f;
        }

        /**
         * The clear space nearest to (nx, ny) that fits tw x th inside the column, searching at most maxDist (share of
         * page height) away; null if there is none.
         */
        RectF blank(float tw, float th, float nx, float ny, float left, float right, float maxDist) {
            float stepY = S * 2, stepX = S * 4;
            RectF best = null;
            double bestScore = Double.MAX_VALUE;
            float pad = S;
            for (float y = h * 0.04f; y + th < h * 0.96f; y += stepY) {
                if (Math.abs(y - ny) > maxDist * h && Math.abs(y + th - ny) > maxDist * h) continue;
                for (float x = left; x + tw <= right; x += stepX) {
                    RectF r = new RectF(x - pad, y - pad, x + tw + pad, y + th + pad);
                    if (share(r) > 0.004f) continue;
                    double d = Math.hypot((x - nx) * 0.6, (y - ny) * (y < ny ? 1.6 : 1.0));   // prefer below
                    if (d < bestScore) { bestScore = d; best = new RectF(x, y, x + tw, y + th); }
                }
            }
            return best;
        }
    }

    private static float distance(RectF a, RectF b) {
        float dx = Math.max(0, Math.max(a.left - b.right, b.left - a.right));
        float dy = Math.max(0, Math.max(a.top - b.bottom, b.top - a.bottom));
        return (float) Math.hypot(dx, dy);
    }

    /** The point on the edge of r nearest to (x, y). */
    private static float[] edge(RectF r, float x, float y) {
        return new float[]{Math.max(r.left, Math.min(x, r.right)), Math.max(r.top, Math.min(y, r.bottom))};
    }

    private static float clamp(double v) {
        if (Double.isNaN(v)) return 0;
        return (float) Math.max(0, Math.min(1000, v));
    }

    /** An oval that does not quite close, the way a pen circles a word. */
    private static void handOval(Canvas c, RectF o, Paint p) {
        Path path = new Path();
        path.addArc(o, 200, 340);
        RectF o2 = new RectF(o.left - o.width() * 0.02f, o.top + o.height() * 0.04f, o.right + o.width() * 0.03f, o.bottom - o.height() * 0.02f);
        path.addArc(o2, 170, 40);
        c.drawPath(path, p);
    }

    private static void tick(Canvas c, float x, float y, float s, Paint p) {
        Path t = new Path();
        t.moveTo(x, y);
        t.lineTo(x + s * 0.38f, y + s * 0.45f);
        t.quadTo(x + s * 0.7f, y - s * 0.2f, x + s * 1.25f, y - s * 0.85f);
        c.drawPath(t, p);
    }

    private static void cross(Canvas c, float x, float y, float s, Paint p) {
        c.drawLine(x, y - s, x + s * 1.8f, y + s, p);
        c.drawLine(x + s * 1.8f, y - s, x, y + s, p);
    }

    private static void caret(Canvas c, float x, float y, float s, Paint p) {
        Path t = new Path();
        t.moveTo(x - s, y + s * 1.4f);
        t.lineTo(x, y);
        t.lineTo(x + s, y + s * 1.4f);
        c.drawPath(t, p);
    }

    /** Line from (x1,y1) to (x2,y2) with the arrowhead at (x2,y2). */
    private static void arrow(Canvas c, float x1, float y1, float x2, float y2, float unit, Paint p) {
        if (Math.hypot(x2 - x1, y2 - y1) < unit) return;
        c.drawLine(x1, y1, x2, y2, p);
        double ang = Math.atan2(y2 - y1, x2 - x1);
        float hl = unit * 1.5f;
        Path hd = new Path();
        hd.moveTo(x2, y2);
        hd.lineTo((float) (x2 - hl * Math.cos(ang - 0.45)), (float) (y2 - hl * Math.sin(ang - 0.45)));
        hd.moveTo(x2, y2);
        hd.lineTo((float) (x2 - hl * Math.cos(ang + 0.45)), (float) (y2 - hl * Math.sin(ang + 0.45)));
        c.drawPath(hd, p);
    }

    // ------------------------------------------------------------------ marks page, only when the script has no grid

    static Bitmap cover(JSONObject marks, String title) {
        int w = PDF_WIDTH, h = Math.round(PDF_WIDTH * 1.414f);
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawColor(Color.WHITE);
        float u = w / 100f;

        TextPaint head = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        head.setColor(0xFF1B1D2A);
        head.setTypeface(Typeface.DEFAULT_BOLD);
        head.setTextSize(u * 4);
        c.drawText("Checked answer script", u * 8, u * 12, head);
        TextPaint small = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        small.setColor(0xFF5D6275);
        small.setTextSize(u * 2.2f);
        String when = new SimpleDateFormat("d MMM yyyy, h:mm a", Locale.ENGLISH).format(new Date());
        c.drawText("Physics AI · " + when, u * 8, u * 16, small);
        if (title != null && !title.isEmpty()) {
            StaticLayout tl = layout(title, small, (int) (u * 84));
            write(c, tl, u * 8, u * 18);
        }

        JSONArray qs = marks.optJSONArray("questions");
        int rows = qs == null ? 0 : Math.min(qs.length(), 40);
        float left = u * 8, right = w - u * 8, top = u * 26;
        float rowH = Math.min(u * 5.2f, (h - top - u * 34) / (rows + 2));
        float c1 = left + (right - left) * 0.34f, c2 = left + (right - left) * 0.67f;
        Paint grid = new Paint(Paint.ANTI_ALIAS_FLAG);
        grid.setColor(0xFF1B1D2A);
        grid.setStyle(Paint.Style.STROKE);
        grid.setStrokeWidth(u * 0.2f);
        Paint headBg = new Paint();
        headBg.setColor(0xFFF1F1F1);
        TextPaint cell = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        cell.setColor(0xFF1B1D2A);
        cell.setTextSize(Math.min(u * 2.5f, rowH * 0.5f));
        cell.setTypeface(Typeface.DEFAULT_BOLD);
        TextPaint red = ink(Math.min(u * 3.2f, rowH * 0.62f), false);

        c.drawRect(left, top, right, top + rowH, headBg);
        String[] heads = {"Question", "Marks obtained", "Full marks"};
        float[] xs = {left, c1, c2, right};
        for (int k = 0; k < 3; k++) c.drawText(heads[k], xs[k] + u * 1.5f, top + rowH * 0.66f, cell);
        cell.setTypeface(Typeface.DEFAULT);
        for (int r = 0; r < rows; r++) {
            JSONObject q = qs.optJSONObject(r);
            if (q == null) continue;
            float y = top + rowH * (r + 1);
            c.drawText(q.optString("q", String.valueOf(r + 1)), left + u * 1.5f, y + rowH * 0.66f, cell);
            c.drawText(q.optBoolean("na") ? "0 (not attempted)" : num(q.opt("got")), c1 + u * 1.5f, y + rowH * 0.72f, red);
            c.drawText(num(q.opt("max")), c2 + u * 1.5f, y + rowH * 0.66f, cell);
        }
        float bottom = top + rowH * (rows + 1);
        JSONObject t = marks.optJSONObject("total");
        double got = 0, max = 0;
        if (qs != null) for (int r = 0; r < qs.length(); r++) {
            JSONObject q = qs.optJSONObject(r);
            if (q == null) continue;
            got += q.optDouble("got", 0);
            max += q.optDouble("max", 0);
        }
        if (t != null) { got = t.optDouble("got", got); max = t.optDouble("max", max); }
        c.drawRect(left, bottom, right, bottom + rowH, headBg);
        cell.setTypeface(Typeface.DEFAULT_BOLD);
        c.drawText("Total", left + u * 1.5f, bottom + rowH * 0.66f, cell);
        c.drawText(num(got), c1 + u * 1.5f, bottom + rowH * 0.74f, red);
        c.drawText(num(max), c2 + u * 1.5f, bottom + rowH * 0.66f, cell);
        bottom += rowH;
        c.drawRect(left, top, right, bottom, grid);
        for (float y = top + rowH; y < bottom - 1; y += rowH) c.drawLine(left, y, right, y, grid);
        c.drawLine(c1, top, c1, bottom, grid);
        c.drawLine(c2, top, c2, bottom, grid);

        String tot = num(got) + " / " + num(max);
        TextPaint huge = ink(u * 7, false);
        float tw = huge.measureText(tot);
        float cx = w / 2f, cy = Math.min(h - u * 14, bottom + u * 16);
        handOval(c, new RectF(cx - tw / 2 - u * 4, cy - u * 8, cx + tw / 2 + u * 4, cy + u * 4), pen(u * 0.45f));
        c.drawText(tot, cx - tw / 2, cy, huge);
        return b;
    }

    /** 1.5 -> "1½", 2.0 -> "2" */
    static String num(Object v) {
        double d;
        if (v instanceof Number) d = ((Number) v).doubleValue();
        else try { d = Double.parseDouble(String.valueOf(v)); } catch (NumberFormatException e) { return String.valueOf(v); }
        long whole = (long) Math.floor(d + 1e-9);
        double frac = d - whole;
        if (Math.abs(frac) < 0.01) return String.valueOf(whole);
        if (Math.abs(frac - 0.5) < 0.01) return (whole == 0 ? "" : String.valueOf(whole)) + "½";
        if (Math.abs(frac - 0.25) < 0.01) return (whole == 0 ? "" : String.valueOf(whole)) + "¼";
        if (Math.abs(frac - 0.75) < 0.01) return (whole == 0 ? "" : String.valueOf(whole)) + "¾";
        return String.format(Locale.ENGLISH, "%.1f", d);
    }
}
