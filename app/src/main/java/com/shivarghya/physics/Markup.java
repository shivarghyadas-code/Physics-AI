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

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Marks the student's script like a teacher with a red pen: a circle round each mistake, an arrow to the
 * correction written beside it, a tick on correct answers, each question's marks in the left margin,
 * and a front page with the question-wise marks grid and total. Saved as a PDF.
 */
final class Markup {
    private Markup() {}

    static final int RED = 0xFFD50000;
    private static final int PDF_WIDTH = 1240;   // ~150 dpi on A4: sharp enough, small enough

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

    /** Draws on every page and writes the PDF, one page at a time. Returns false if there was nothing to draw. */
    static boolean makePdf(JSONObject marks, List<File> pages, File out, String title) throws IOException {
        if (marks == null || pages.isEmpty()) return false;
        try (FileOutputStream os = new FileOutputStream(out)) {
            JpegPdf pdf = new JpegPdf(new java.io.BufferedOutputStream(os, 1 << 16), pages.size() + 1);
            addPage(pdf, cover(marks, title));
            JSONArray pg = marks.optJSONArray("pages");
            for (int i = 0; i < pages.size(); i++) {
                Bitmap b = drawPage(pages.get(i), findPage(pg, i + 1));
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
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.JPEG, 80, bo);
        pdf.addPage(bo.toByteArray(), b.getWidth(), b.getHeight());
        b.recycle();
    }

    private static Bitmap blank() {
        Bitmap b = Bitmap.createBitmap(PDF_WIDTH, Math.round(PDF_WIDTH * 1.414f), Bitmap.Config.ARGB_8888);
        b.eraseColor(Color.WHITE);
        return b;
    }

    private static JSONObject findPage(JSONArray pages, int n) {
        if (pages == null) return null;
        for (int i = 0; i < pages.length(); i++) {
            JSONObject p = pages.optJSONObject(i);
            if (p != null && p.optInt("page", i + 1) == n) return p;
        }
        return n - 1 < pages.length() ? pages.optJSONObject(n - 1) : null;
    }

    // ------------------------------------------------------------------ pens

    private static Typeface hand() {
        Typeface t = Typeface.create("casual", Typeface.BOLD);   // handwriting-like font where the phone has one
        return t != null ? t : Typeface.DEFAULT_BOLD;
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

    private static TextPaint ink(float size) {
        TextPaint t = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        t.setColor(RED);
        t.setTextSize(size);
        t.setTypeface(hand());
        return t;
    }

    private static StaticLayout layout(String text, TextPaint p, int width) {
        return StaticLayout.Builder.obtain(text, 0, text.length(), p, Math.max(40, width))
                .setAlignment(Layout.Alignment.ALIGN_NORMAL).setLineSpacing(0, 1f).build();
    }

    // ------------------------------------------------------------------ one page

    static Bitmap drawPage(File photo, JSONObject page) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inMutable = true;
        Bitmap src = BitmapFactory.decodeFile(photo.getAbsolutePath(), o);
        if (src == null) return null;
        // work at the PDF width so pens look the same on every page
        float k = PDF_WIDTH / (float) src.getWidth();
        Bitmap b = Bitmap.createBitmap(PDF_WIDTH, Math.round(src.getHeight() * k), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawColor(Color.WHITE);
        c.drawBitmap(src, null, new RectF(0, 0, b.getWidth(), b.getHeight()), new Paint(Paint.FILTER_BITMAP_FLAG));
        src.recycle();
        if (page != null) draw(c, b.getWidth(), b.getHeight(), page);
        return b;
    }

    /** Draws the marks for one page onto a canvas of size w x h. Separate so it can be tested. */
    static void draw(Canvas c, int w, int h, JSONObject page) {
        float unit = w / 100f;
        Paint line = pen(unit * 0.35f);
        TextPaint text = ink(unit * 2.6f);
        Paint backing = new Paint();
        backing.setColor(0xD9FFFFFF);

        JSONArray items = page.optJSONArray("items");
        if (items != null) {
            for (int i = 0; i < items.length(); i++) {
                JSONObject it = items.optJSONObject(i);
                if (it == null) continue;
                JSONArray box = it.optJSONArray("box");
                if (box == null || box.length() < 4) continue;
                float y1 = clamp(box.optDouble(0)) * h / 1000f, x1 = clamp(box.optDouble(1)) * w / 1000f;
                float y2 = clamp(box.optDouble(2)) * h / 1000f, x2 = clamp(box.optDouble(3)) * w / 1000f;
                if (y2 < y1) { float t = y1; y1 = y2; y2 = t; }
                if (x2 < x1) { float t = x1; x1 = x2; x2 = t; }
                String kind = it.optString("kind", "wrong");
                String fix = it.optString("fix", "").trim();

                if ("ok".equals(kind)) {
                    tick(c, x2 + unit, (y1 + y2) / 2, unit * 2.2f, line);
                    continue;
                }
                if ("blank".equals(kind) || "extra".equals(kind)) {
                    float pad = unit;
                    c.drawLine(x1 + pad, y1 + pad, x2 - pad, y2 - pad, line);
                    c.drawLine(x2 - pad, y1 + pad, x1 + pad, y2 - pad, line);
                    if (fix.isEmpty()) fix = "extra".equals(kind) ? "Extra" : "Blank";
                    note(c, fix, (x1 + x2) / 2 - unit * 6, (y1 + y2) / 2, text, backing, unit * 14);
                    continue;
                }
                // circle round the mistake (a hand-drawn looking oval, a little bigger than the box)
                float px = Math.max(unit * 0.8f, (x2 - x1) * 0.08f), py = Math.max(unit * 0.8f, (y2 - y1) * 0.25f);
                RectF oval = new RectF(x1 - px, y1 - py, x2 + px, y2 + py);
                if ("missing".equals(kind)) {
                    caret(c, (x1 + x2) / 2, y2, unit * 1.6f, line);
                } else {
                    c.drawOval(oval, line);
                }
                if (fix.isEmpty()) continue;

                // write the correction to the right if there is room, otherwise below, with an arrow to it
                int maxW = (int) (unit * 30);
                StaticLayout l = layout(fix, text, maxW);
                float tw = 0;
                for (int k = 0; k < l.getLineCount(); k++) tw = Math.max(tw, l.getLineWidth(k));
                float tx, ty;
                float ax, ay;
                if (oval.right + unit * 6 + tw < w - unit) {
                    tx = oval.right + unit * 6;
                    ty = oval.centerY() - l.getHeight() / 2f;
                    ax = oval.right;
                    ay = oval.centerY();
                } else {
                    tx = Math.max(unit, Math.min(oval.left, w - unit - tw));
                    ty = oval.bottom + unit * 3.5f;
                    if (ty + l.getHeight() > h - unit) ty = oval.top - unit * 3.5f - l.getHeight();
                    ax = oval.centerX();
                    ay = ty > oval.bottom ? oval.bottom : oval.top;
                }
                ty = Math.max(unit * 0.5f, Math.min(ty, h - l.getHeight() - unit * 0.5f));
                float bx = Math.max(tx - unit * 0.6f, 0), by = ty + l.getHeight() / 2f;
                arrow(c, bx, by, ax, ay, unit, line);
                c.drawRect(tx - unit * 0.4f, ty - unit * 0.2f, tx + tw + unit * 0.4f, ty + l.getHeight() + unit * 0.2f, backing);
                c.save();
                c.translate(tx, ty);
                l.draw(c);
                c.restore();
            }
        }

        // question marks in the left margin, circled
        JSONArray ms = page.optJSONArray("marks");
        if (ms != null) {
            TextPaint big = ink(unit * 3.2f);
            for (int i = 0; i < ms.length(); i++) {
                JSONObject m = ms.optJSONObject(i);
                if (m == null) continue;
                String t = m.optString("text", "");
                if (t.isEmpty()) continue;
                float y = clamp(m.optDouble("y", 50)) * h / 1000f;
                float tw = big.measureText(t);
                float x = unit * 1.2f;
                float top = Math.max(unit, y - unit * 2.4f);
                RectF r = new RectF(x - unit * 0.6f, top - unit * 0.6f, x + tw + unit * 0.8f, top + unit * 4.4f);
                c.drawRect(r, backing);
                c.drawRoundRect(r, unit * 2, unit * 2, line);
                c.drawText(t, x, top + unit * 3.0f, big);
            }
        }
    }

    private static float clamp(double v) {
        if (Double.isNaN(v)) return 0;
        return (float) Math.max(0, Math.min(1000, v));
    }

    private static void tick(Canvas c, float x, float y, float s, Paint p) {
        Path t = new Path();
        t.moveTo(x, y);
        t.lineTo(x + s * 0.4f, y + s * 0.5f);
        t.lineTo(x + s * 1.2f, y - s * 0.8f);
        c.drawPath(t, p);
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
        c.drawLine(x1, y1, x2, y2, p);
        double ang = Math.atan2(y2 - y1, x2 - x1);
        float hl = unit * 1.6f;
        Path h = new Path();
        h.moveTo(x2, y2);
        h.lineTo((float) (x2 - hl * Math.cos(ang - 0.45)), (float) (y2 - hl * Math.sin(ang - 0.45)));
        h.moveTo(x2, y2);
        h.lineTo((float) (x2 - hl * Math.cos(ang + 0.45)), (float) (y2 - hl * Math.sin(ang + 0.45)));
        c.drawPath(h, p);
    }

    private static void note(Canvas c, String t, float x, float y, TextPaint p, Paint backing, float maxW) {
        StaticLayout l = layout(t, p, (int) maxW);
        c.drawRect(x, y - l.getHeight() / 2f, x + maxW, y + l.getHeight() / 2f, backing);
        c.save();
        c.translate(x, y - l.getHeight() / 2f);
        l.draw(c);
        c.restore();
    }

    // ------------------------------------------------------------------ front page: marks grid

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
            c.save();
            c.translate(u * 8, u * 18);
            tl.draw(c);
            c.restore();
        }

        // the marks cage
        JSONArray qs = marks.optJSONArray("questions");
        int rows = qs == null ? 0 : Math.min(qs.length(), 40);
        float left = u * 8, right = w - u * 8, top = u * 26;
        float rowH = Math.min(u * 5.2f, (h - top - u * 34) / (rows + 2));   // long papers: thinner rows, still one page
        float c1 = left + (right - left) * 0.34f, c2 = left + (right - left) * 0.67f;
        Paint grid = new Paint(Paint.ANTI_ALIAS_FLAG);
        grid.setColor(0xFF1B1D2A);
        grid.setStyle(Paint.Style.STROKE);
        grid.setStrokeWidth(u * 0.2f);
        Paint headBg = new Paint();
        headBg.setColor(0xFFECEAFE);
        TextPaint cell = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        cell.setColor(0xFF1B1D2A);
        cell.setTextSize(Math.min(u * 2.5f, rowH * 0.5f));
        cell.setTypeface(Typeface.DEFAULT_BOLD);
        TextPaint red = ink(Math.min(u * 3.2f, rowH * 0.62f));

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
            c.drawText(num(q.opt("got")), c1 + u * 1.5f, y + rowH * 0.72f, red);
            c.drawText(num(q.opt("max")), c2 + u * 1.5f, y + rowH * 0.66f, cell);
        }
        float bottom = top + rowH * (rows + 1);
        // total row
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

        // big circled total, like on a real script
        String tot = num(got) + " / " + num(max);
        TextPaint huge = ink(u * 7);
        float tw = huge.measureText(tot);
        float cx = w / 2f, cy = Math.min(h - u * 14, bottom + u * 16);
        c.drawOval(new RectF(cx - tw / 2 - u * 4, cy - u * 8, cx + tw / 2 + u * 4, cy + u * 4), pen(u * 0.45f));
        c.drawText(tot, cx - tw / 2, cy, huge);

        small.setTextSize(u * 1.9f);
        StaticLayout foot = layout("Marked by AI following WBCHSE-style step marking, ½ mark off per spelling mistake. "
                + "Red circles show the place of each mistake; positions are approximate. Read the full report in the app.",
                small, (int) (u * 84));
        c.save();
        c.translate(u * 8, h - u * 9);
        foot.draw(c);
        c.restore();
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
