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
            else if ("sugg".equals(key) && val.length() < 6000) prof.put("sugg", new JSONObject(val));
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
                        // the student's own attempt, when this answer judged one (a quiz reply, a solution, a script)
                        String res = l.optString("result").trim().toLowerCase(Locale.ROOT);
                        if (res.startsWith("wrong")) o.put("wrong", o.optInt("wrong") + 1);
                        else if (res.startsWith("part")) o.put("wrong", o.optDouble("wrong", 0) + 0.5);
                        else if (res.startsWith("right") || res.startsWith("correct")) o.put("right", o.optInt("right") + 1);
                        Object wk = l.opt("weak");
                        JSONArray parts = o.optJSONArray("parts");
                        if (parts == null) { parts = new JSONArray(); o.put("parts", parts); }
                        List<String> add = new ArrayList<>();
                        if (wk instanceof JSONArray) for (int i = 0; i < ((JSONArray) wk).length(); i++) add.add(((JSONArray) wk).optString(i));
                        else if (wk instanceof String) add.add((String) wk);
                        for (String a : add) {
                            a = a.trim();
                            if (a.isEmpty() || a.length() > 70) continue;
                            boolean seen = false;
                            for (int i = 0; i < parts.length(); i++) if (parts.optString(i).equalsIgnoreCase(a)) seen = true;
                            if (seen) continue;
                            parts.put(a);
                            while (parts.length() > 5) parts.remove(0);
                        }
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
                        String wk = q.optString("weak").trim();
                        if (!wk.isEmpty() && wk.length() <= 70 && q.optDouble("got", 0) < q.optDouble("max", 0)) {
                            JSONArray parts = o.optJSONArray("parts");
                            if (parts == null) { parts = new JSONArray(); o.put("parts", parts); }
                            boolean seen = false;
                            for (int k = 0; k < parts.length(); k++) if (parts.optString(k).equalsIgnoreCase(wk)) seen = true;
                            if (!seen) { parts.put(wk); while (parts.length() > 5) parts.remove(0); }
                        }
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
            double wrong = t.optDouble("wrong", 0), right = t.optDouble("right", 0);
            JSONArray parts = t.optJSONArray("parts");
            double s = t.optInt("conf") * 1.0 + wrong * 0.8 - Math.min(right * 0.3, wrong * 0.8) + (max > 0 ? lost * 2.5 : 0)
                    + (parts != null ? Math.min(parts.length(), 3) * 0.2 : 0);
            if (s >= 0.9) {
                List<String> why = new ArrayList<>();
                if (t.optInt("conf") > 0) why.add("confused " + t.optInt("conf") + "×");
                if (wrong > 0) why.add("wrong " + Markup.num(wrong) + "×");
                if (max > 0) why.add(Markup.num(got) + "/" + Markup.num(max) + " marks");
                StringBuilder ps = new StringBuilder();
                if (parts != null) for (int i = parts.length() - 1; i >= 0; i--) {
                    if (ps.length() > 0) ps.append(", ");
                    ps.append(parts.optString(i));
                }
                sc.add(new Object[]{s, k, String.join(", ", why), ps.toString()});
            }
        }
        Collections.sort(sc, (a, b) -> Double.compare((double) b[0], (double) a[0]));
        for (int i = 0; i < Math.min(6, sc.size()); i++) out.add(new String[]{(String) sc.get(i)[1], (String) sc.get(i)[2], (String) sc.get(i)[3]});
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
         .append("- DIAGRAM RULES for every ```svg: plain Unicode text only — never $…$, LaTeX or \\commands (write Δ, ₂, ², ⁻, →, ⇌, √); ")
         .append("no emoji. Plan the layout on a grid first: every label sits in clear space at least 12 px from any shape it does not ")
         .append("belong to — never on top of another shape or another label; a label inside a box must fit it (box width ≥ ")
         .append("0.6 × font-size × characters + 16); use text-anchor=\"middle\" for centred labels; keep everything inside the ")
         .append("viewBox with a 10 px margin and no large empty areas; highlight with a pale filled rounded rectangle, never ")
         .append("hand-drawn circles or scribbles; one idea per diagram, at most 8 labels, sizes and arrows that are chemically and ")
         .append("physically correct (e.g. a bigger atom drawn bigger, an arrow pointing the way the trend goes).\n")
         .append("- EXAM-SAFE: everything you teach must be right to the last digit, because board examiners mark strictly, ")
         .append("step by step. In every worked answer: the formula or law first, substitution with units, one step per line, ")
         .append("the final answer in bold with its unit and sensible significant figures; standard textbook definitions and ")
         .append("terms; balanced equations with conditions; labelled diagrams. Before you finish, recheck every number and ")
         .append("unit. Tricks and shortcuts are extra help, never a replacement for the full board method in an exam answer ")
         .append("— say so when a shortcut alone would not get marks.\n")
         .append("- Most value per word: no preamble, no repeating the question, no filler; complete but compact.\n")
         .append("- Every formula that looks hard gets explained in simple words: what each symbol is, what the formula says in ")
         .append("one plain sentence (\"the bigger X, the smaller Y\"), when to use it, and a line \"> ⚡ **Trick:** …\" — a ")
         .append("short way to remember or apply it (a pattern, a mnemonic, a unit check, a sign rule, a shortcut for exam sums).\n")
         .append("- At the very end of every answer add a hidden tag, exactly in this form on its own lines (the app hides it):\n")
         .append("```learn\n{\"topic\":\"<chapter name, e.g. Chemical Kinetics>\",\"sub\":\"<sub-topic, e.g. half-life>\",")
         .append("\"result\":\"<right | partly | wrong | none>\",\"weak\":[\"<the exact part they got wrong or did not ")
         .append("understand, e.g. units of k for nth order>\"]}\n```\n")
         .append("\"result\" judges the STUDENT'S OWN attempt in their message (a quiz reply, their solution, their answer, their ")
         .append("script): none if they only asked a question. \"weak\" lists the specific parts they got wrong, mixed up or said ")
         .append("they did not understand (empty [] if none). Be exact and honest — this is how the app finds their weak parts.\n");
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
                StringBuilder ws = new StringBuilder("WEAK PARTS (found from their questions, answers and marks): ");
                for (int i = 0; i < w.size(); i++) {
                    if (i > 0) ws.append("; ");
                    ws.append(w.get(i)[0]);
                    if (!w.get(i)[2].isEmpty()) ws.append(" — especially ").append(w.get(i)[2]);
                    if (!w.get(i)[1].isEmpty()) ws.append(" (").append(w.get(i)[1]).append(")");
                }
                ws.append(". Whenever one of these comes up: go slower, recall the basics it rests on, draw it, and add a box "
                        + "\"⚡ Quick trick\" with ONE short trick or simple formula for exactly that weak part (the formula in "
                        + "plain words, a memory hook or a shortcut), then one small practice question on it.");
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
        if ("trick".equals(mode)) return TRICKS;
        boolean visual = "visual".equals(mode);
        boolean conf = on() && confused(text) && !"check".equals(mode) && !"paper".equals(mode);
        if (!visual && !conf) return "";
        return (conf && !visual ? "[THE STUDENT DID NOT UNDERSTAND the last explanation. Do not repeat it: teach it again in a "
                + "different, simpler way, as a picture lesson.]\n" : "")
                + PICTURE_LESSON;
    }

    static final String TRICKS = "[QUICK TRICKS: the student wants short, easy ways to understand and remember the weak part(s) "
            + "named (or the topic just discussed). For EACH part, keep it short:\n"
            + "1. 💡 The idea in one plain line.\n"
            + "2. 📐 The formula in simple words: write the formula, then each symbol in words, then what it says in one sentence "
            + "(\"double the … → half the …\"); a small ```svg picture if it has a shape, a graph or a process.\n"
            + "3. ⚡ The trick: one memory hook, pattern, mnemonic, unit check, sign rule or exam shortcut that really works "
            + "(say when it does NOT work).\n"
            + "4. ✍️ A 30-second example using the trick.\n"
            + "5. ⚠️ The usual trap examiners set.\n"
            + "End with a table: Part | Formula | In simple words | Trick — the student's one-look revision card.]";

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
            + "outlines), every important part labelled, nothing crowded, and the DIAGRAM RULES above (no $ or LaTeX inside the "
            + "SVG, no labels on top of shapes, everything inside the frame). The usual limit of two diagrams does not apply here: "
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
            JSONArray wl = new JSONArray();
            for (String[] x : weak()) {
                w.put(x[0] + (x[2].isEmpty() ? "" : " — " + x[2]) + (x[1].isEmpty() ? "" : " (" + x[1] + ")"));
                wl.put(new JSONObject().put("t", x[0]).put("parts", x[2]));
            }
            o.put("weak", w).put("weakList", wl);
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
            if (prof.has("sugg")) o.put("sugg", prof.optJSONObject("sugg"));
            return o.toString();
        } catch (JSONException e) {
            return "{}";
        }
    }

    static String lower(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT);
    }
}
