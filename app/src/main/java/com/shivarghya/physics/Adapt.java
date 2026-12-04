package com.shivarghya.physics;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The teacher that gets to know the student, on the phone only. It notices how the student learns (asks for
 * pictures, says "I didn't understand", wants it simpler or shorter or deeper, writes in Bengali), which topics come
 * up and which ones go badly (confusion, marks lost in checked scripts), and the choices the student keeps making;
 * then it tells the AI, in a few lines at the top of every question, how to teach this student. Nothing leaves the
 * phone except that short note. It can be switched off or wiped in Settings.
 */
final class Adapt {
    private final SharedPreferences p;
    private JSONObject prof;

    Adapt(Context c) {
        p = c.getSharedPreferences("adapt", Context.MODE_PRIVATE);
        try {
            prof = new JSONObject(p.getString("profile", "{}"));
        } catch (JSONException e) {
            prof = new JSONObject();
        }
    }

    private synchronized void save() {
        p.edit().putString("profile", prof.toString()).apply();
    }

    synchronized boolean on() {
        return prof.optBoolean("on", true);
    }

    /** style: auto | visual | steps | short */
    synchronized String style() {
        String s = prof.optString("style", "auto");
        return s.matches("auto|visual|steps|short") ? s : "auto";
    }

    synchronized void set(String key, String val) {
        try {
            if ("on".equals(key)) prof.put("on", !"false".equals(val));
            else if ("style".equals(key) && val.matches("auto|visual|steps|short")) prof.put("style", val);
            else if ("paper".equals(key) && val.length() < 2000) prof.put("paper", new JSONObject(val));
            else return;
            save();
        } catch (JSONException ignored) {
            // bad value: nothing changes
        }
    }

    synchronized void reset() {
        boolean was = on();
        String st = style();
        prof = new JSONObject();
        try {
            prof.put("on", was).put("style", st);
        } catch (JSONException ignored) { }
        save();
    }

    // ------------------------------------------------------------------ signals in what the student writes

    private static final Pattern CONFUSED = Pattern.compile("(?i)(\\b(don'?t|didn'?t|do not|did not|can'?t|cannot|not able to|unable to)\\s+"
            + "(understand|get it|get this|follow|figure)|\\bconfus|explain (it |this |that )?(again|once more|in another way|differently)"
            + "|not clear|unclear|\\bbujh(i ?ni|ini|te par(chi|i) ?na|lam ?na|chi ?na)|bujhlam na|bujhte parlam na"
            + "|বুঝি\\s?নি|বুঝিনি|বুঝতে পার(ছি|লাম)\\s?না|বুঝলাম না|মাথায় ঢুকছে না|samajh (nahi|nhi|na)|samjha nahi|samjh nahi"
            + "|what do you mean|makes no sense|\\bhuh\\b|\\?\\?\\?)");
    private static final Pattern VISUAL = Pattern.compile("(?i)(\\bpictures?\\b|\\bimages?\\b|\\bdiagrams?\\b|\\bdraw\\b|\\bvisual|"
            + "\\bfigure\\b|\\bsketch|\\bgraph\\b|\\bchobi|ছবি|ডায়াগ্রাম|চিত্র|show me)");
    private static final Pattern SIMPLE = Pattern.compile("(?i)(\\bsimple|\\bsimply|\\beasy\\b|\\beasier|\\bbasic|\\bsohoj|সহজ|layman|eli5|"
            + "like i'?m (5|five|a kid)|step by step|from scratch|from the basics)");
    private static final Pattern SHORT = Pattern.compile("(?i)(\\bin short\\b|\\bshort answer|\\bbriefly|\\bbrief\\b|in one line|one word|"
            + "\\bchhoto|ছোট করে|\\bquick(ly)?\\b|\\btl;?dr)");
    private static final Pattern DEEP = Pattern.compile("(?i)(in detail|\\bdetailed|\\bderivation|\\bderive|\\bdeep(er|ly)?\\b|elaborate|"
            + "\\bbistarit|বিস্তারিত|full explanation|explain fully|\\bwhy\\b.*\\bwhy\\b)");
    private static final Pattern BENGALI = Pattern.compile("([\\u0980-\\u09FF])|(?i)\\b(ki|keno|kivabe|kibhabe|bolo|bujh\\w*|ache|achhe|"
            + "hobe|korbo|koro|amar|amake|tumi|eta|ota|ekta|kore|holo|hoy|parchi|parbo|dao|bolte)\\b");

    static boolean confused(String text) {
        return text != null && CONFUSED.matcher(text).find();
    }

    private void bump(String key, double by) throws JSONException {
        // recent behaviour counts more: every score fades a little with each new message
        prof.put(key, prof.optDouble(key, 0) + by);
    }

    /** Called for every question the student sends. */
    synchronized void observe(String text, String mode) {
        if (!on() || text == null) return;
        try {
            for (String k : new String[]{"visual", "simple", "short", "deep", "bn", "confused"}) {
                prof.put(k, prof.optDouble(k, 0) * 0.93);
            }
            prof.put("n", prof.optInt("n") + 1);
            JSONObject modes = prof.optJSONObject("modes");
            if (modes == null) { modes = new JSONObject(); prof.put("modes", modes); }
            modes.put(mode, modes.optInt(mode) + 1);
            boolean conf = confused(text);
            if (conf) {
                bump("confused", 1);
                bump("visual", 0.6);     // a picture is the second way in when words did not work
                String last = prof.optString("lastTopic");
                if (!last.isEmpty()) topic(last).put("conf", topic(last).optInt("conf") + 1);
            }
            if ("visual".equals(mode) || VISUAL.matcher(text).find()) bump("visual", 1);
            if (SIMPLE.matcher(text).find()) bump("simple", 1);
            if (SHORT.matcher(text).find()) bump("short", 1);
            if (DEEP.matcher(text).find()) bump("deep", 1);
            Matcher bn = BENGALI.matcher(text);
            int hits = 0;
            while (bn.find() && hits < 3) hits++;
            if (hits >= 2) bump("bn", 1);
            save();
        } catch (JSONException ignored) { }
    }

    private JSONObject topic(String name) throws JSONException {
        JSONObject ts = prof.optJSONObject("topics");
        if (ts == null) { ts = new JSONObject(); prof.put("topics", ts); }
        String key = name.trim();
        if (key.length() > 60) key = key.substring(0, 60);
        JSONObject t = ts.optJSONObject(key);
        if (t == null) {
            if (ts.length() > 120) prune(ts);
            t = new JSONObject();
            ts.put(key, t);
        }
        return t;
    }

    private static void prune(JSONObject ts) {
        String oldest = null;
        long when = Long.MAX_VALUE;
        for (Iterator<String> it = ts.keys(); it.hasNext(); ) {
            String k = it.next();
            long l = ts.optJSONObject(k) == null ? 0 : ts.optJSONObject(k).optLong("last");
            if (l < when) { when = l; oldest = k; }
        }
        if (oldest != null) ts.remove(oldest);
    }

    // ------------------------------------------------------------------ what the AI tells us after each answer

    private static final Pattern LEARN = Pattern.compile("```learn\\s*(\\{[\\s\\S]*?\\})\\s*(```|$)");

    /** Reads the hidden ```learn tag (topic of the answer) and the marks of a checked script. Returns the text without the tag. */
    synchronized String digest(String answer, String mode) {
        if (answer == null) return null;
        Matcher m = LEARN.matcher(answer);
        String clean = answer;
        if (m.find()) {
            clean = (answer.substring(0, m.start()) + answer.substring(m.end())).replaceAll("\\s+$", "");
            if (on()) {
                try {
                    JSONObject l = new JSONObject(m.group(1));
                    String t = l.optString("topic").trim();
                    if (!t.isEmpty() && t.length() < 80) {
                        JSONObject o = topic(t);
                        o.put("n", o.optInt("n") + 1).put("last", System.currentTimeMillis());
                        String sub = l.optString("sub").trim();
                        if (!sub.isEmpty() && sub.length() < 80) o.put("sub", sub);
                        prof.put("lastTopic", t);
                    }
                } catch (JSONException ignored) { }
            }
        }
        if (on() && "check".equals(mode)) {
            JSONObject marks = Markup.parse(answer);
            JSONArray qs = marks == null ? null : marks.optJSONArray("questions");
            if (qs != null) {
                try {
                    for (int i = 0; i < qs.length(); i++) {
                        JSONObject q = qs.optJSONObject(i);
                        if (q == null || q.optBoolean("na")) continue;
                        String t = q.optString("topic").trim();
                        if (t.isEmpty()) continue;
                        JSONObject o = topic(t);
                        o.put("got", o.optDouble("got", 0) + q.optDouble("got", 0));
                        o.put("max", o.optDouble("max", 0) + q.optDouble("max", 0));
                        o.put("last", System.currentTimeMillis());
                    }
                } catch (JSONException ignored) { }
            }
        }
        save();
        return clean;
    }

    // ------------------------------------------------------------------ what the AI is told

    /** Weak topics: confusion counts double, marks lost count by the share lost. */
    private List<String[]> weak() {
        List<String[]> out = new ArrayList<>();
        JSONObject ts = prof.optJSONObject("topics");
        if (ts == null) return out;
        List<Object[]> sc = new ArrayList<>();
        for (Iterator<String> it = ts.keys(); it.hasNext(); ) {
            String k = it.next();
            JSONObject t = ts.optJSONObject(k);
            if (t == null) continue;
            double max = t.optDouble("max", 0), got = t.optDouble("got", 0);
            double lost = max > 0 ? 1 - got / max : 0;
            double s = t.optInt("conf") * 1.0 + (max > 0 ? lost * 2.5 : 0);
            if (s >= 0.9) {
                String why = (t.optInt("conf") > 0 ? "confused " + t.optInt("conf") + "×" : "")
                        + (max > 0 ? (t.optInt("conf") > 0 ? ", " : "") + Markup.num(got) + "/" + Markup.num(max) + " marks" : "");
                sc.add(new Object[]{s, k, why});
            }
        }
        Collections.sort(sc, (a, b) -> Double.compare((double) b[0], (double) a[0]));
        for (int i = 0; i < Math.min(5, sc.size()); i++) out.add(new String[]{(String) sc.get(i)[1], (String) sc.get(i)[2]});
        return out;
    }

    private List<String> recent(int n) {
        List<Object[]> l = new ArrayList<>();
        JSONObject ts = prof.optJSONObject("topics");
        if (ts != null) for (Iterator<String> it = ts.keys(); it.hasNext(); ) {
            String k = it.next();
            JSONObject t = ts.optJSONObject(k);
            if (t != null && t.optLong("last") > 0) l.add(new Object[]{t.optLong("last"), k});
        }
        Collections.sort(l, (a, b) -> Long.compare((long) b[0], (long) a[0]));
        List<String> out = new ArrayList<>();
        for (int i = 0; i < Math.min(n, l.size()); i++) out.add((String) l.get(i)[1]);
        return out;
    }

    /** True when pictures should come first in every explanation. */
    synchronized boolean visualFirst() {
        String st = style();
        return "visual".equals(st) || ("auto".equals(st) && on() && prof.optDouble("visual", 0) >= 1.5);
    }

    /** The always-on teacher-and-friend part, plus what has been learnt about this student. Goes in the system prompt. */
    synchronized String note(String lang) {
        StringBuilder s = new StringBuilder();
        s.append("\n\nTEACHER AND FRIEND\n")
         .append("- Be the student's best teacher and a warm, patient friend: encourage, never make them feel slow, praise real ")
         .append("progress in a few words, and keep the tone friendly and calm, also before exams.\n")
         .append("- Teach for understanding, not memory: start from what they already know, build the idea in small steps, use ")
         .append("everyday examples from their life (kitchen, cricket, trains, rain, a mobile phone), and when an idea has a shape, a ")
         .append("motion, a structure, a graph or a process, SHOW it with a ```svg diagram — people picture a diagram far more ")
         .append("clearly than they remember sentences.\n")
         .append("- When you teach something new, end with one short question to check they got it.\n")
         .append("- At the very end of every answer add a hidden tag, exactly in this form on its own lines (the app hides it):\n")
         .append("```learn\n{\"topic\":\"<chapter name, e.g. Chemical Kinetics>\",\"sub\":\"<sub-topic, e.g. half-life>\"}\n```\n");
        String st = style();
        if (!on() && "auto".equals(st)) return s.toString();
        List<String> how = new ArrayList<>();
        if (visualFirst()) how.add("Learns best from PICTURES: in every explanation draw at least one clear, labelled ```svg diagram first, "
                + "then explain by pointing at it; prefer flow charts, before→after panels and labelled sketches to long paragraphs.");
        if ("steps".equals(st) || ("auto".equals(st) && prof.optDouble("simple", 0) >= 1.5)) {
            how.add("Often asks for simpler explanations: start from the basics, small numbered steps, plain words, one idea at a time.");
        }
        if ("short".equals(st) || ("auto".equals(st) && prof.optDouble("short", 0) >= 1.5 && prof.optDouble("short", 0) > prof.optDouble("deep", 0))) {
            how.add("Prefers short answers: the key points first, no padding (still complete for exam answers).");
        } else if ("auto".equals(st) && prof.optDouble("deep", 0) >= 1.5) {
            how.add("Likes full depth: give the reasoning and derivations, not only the result.");
        }
        if (on() && prof.optDouble("confused", 0) >= 1.5) {
            how.add("Has said several times lately that an explanation was not clear: go slower, check the prerequisite first, "
                    + "and give one extra worked example.");
        }
        if (on() && !"bn".equals(lang) && prof.optDouble("bn", 0) >= 2) {
            how.add("Often writes in Bengali: after each key idea you may add a one-line Bengali (বাংলা) hint; keep the technical "
                    + "terms and formulas in English as in the exam.");
        }
        if (on()) {
            List<String[]> w = weak();
            if (!w.isEmpty()) {
                StringBuilder ws = new StringBuilder("Finds these topics hard (");
                for (int i = 0; i < w.size(); i++) {
                    if (i > 0) ws.append("; ");
                    ws.append(w.get(i)[0]).append(w.get(i)[1].isEmpty() ? "" : " — " + w.get(i)[1]);
                }
                ws.append("): when they come up, go slower, recall the basics they rest on, draw them, and give an extra example.");
                how.add(ws.toString());
            }
            List<String> r = recent(4);
            if (!r.isEmpty()) how.add("Recently studied: " + String.join(", ", r) + ". Link new ideas to these when it helps.");
        }
        if (how.isEmpty()) return s.toString();
        s.append("\nHOW THIS STUDENT LEARNS (noticed on their phone; adapt to it quietly, do not mention it):\n");
        for (String h : how) s.append("- ").append(h).append('\n');
        return s.toString();
    }

    /** A note for one question: a picture lesson when asked for, or when the student says they did not understand. */
    String messageNote(String mode, String text) {
        boolean visual = "visual".equals(mode);
        boolean conf = on() && confused(text) && !"check".equals(mode) && !"paper".equals(mode);
        if (!visual && !conf) return "";
        return (conf && !visual ? "[THE STUDENT DID NOT UNDERSTAND the last explanation. Do not repeat it: teach it again in a "
                + "different, simpler way, as a picture lesson.]\n" : "")
                + PICTURE_LESSON;
    }

    static final String PICTURE_LESSON = "[PICTURE LESSON: the student understands pictures far better than text. Teach this as a "
            + "short illustrated lesson, like a teacher drawing on the board:\n"
            + "1. One line with the big idea, in plain words.\n"
            + "2. Then 3 to 5 numbered steps. EVERY step is a ```svg diagram followed by one or two short sentences that point at what "
            + "the picture shows (\"the red arrow is…\", \"see how the level drops…\"). Build the idea picture by picture: "
            + "before → after panels, arrows for change, motion or flow, labelled parts, a simple real-life analogy picture "
            + "where it helps, and the graph or structure the exam asks for.\n"
            + "3. Equations come only after the picture that explains them, with each symbol labelled on the picture.\n"
            + "4. End with a one-picture summary (a flow chart or concept map joining the steps) and one quick check question.\n"
            + "Drawing rules: viewBox about 0 0 360 240 (at most 360 high), text size 13–16, thick strokes, a white background "
            + "rectangle, a few clear colours (#1565c0 blue, #c62828 red, #2e7d32 green, #ef6c00 orange, #6a1b9a purple, black "
            + "outlines), every important part labelled, nothing crowded. The usual limit of two diagrams does not apply here: "
            + "up to 6 diagrams.]";

    /** For the Settings card: what the app has noticed. */
    synchronized String info() {
        try {
            JSONObject o = new JSONObject();
            o.put("on", on()).put("style", style()).put("n", prof.optInt("n"));
            JSONArray how = new JSONArray();
            if (visualFirst()) how.put("Learns best from pictures — diagrams come first");
            if (prof.optDouble("simple", 0) >= 1.5) how.put("Likes simple, step-by-step explanations");
            if (prof.optDouble("short", 0) >= 1.5) how.put("Prefers short answers");
            if (prof.optDouble("deep", 0) >= 1.5) how.put("Likes full depth and derivations");
            if (prof.optDouble("bn", 0) >= 2) how.put("Often writes in Bengali — short Bengali hints added");
            o.put("how", how);
            JSONArray w = new JSONArray();
            for (String[] x : weak()) w.put(x[0] + (x[1].isEmpty() ? "" : " (" + x[1] + ")"));
            o.put("weak", w);
            o.put("recent", new JSONArray(recent(6)));
            JSONObject modes = prof.optJSONObject("modes");
            String fav = "";
            int best = 0;
            if (modes != null) for (Iterator<String> it = modes.keys(); it.hasNext(); ) {
                String k = it.next();
                if (modes.optInt(k) > best) { best = modes.optInt(k); fav = k; }
            }
            o.put("fav", fav);
            if (prof.has("paper")) o.put("paper", prof.optJSONObject("paper"));
            return o.toString();
        } catch (JSONException e) {
            return "{}";
        }
    }

    static String lower(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT);
    }
}
