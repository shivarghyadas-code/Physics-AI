package com.shivarghya.physics;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Double-check: a second AI, cheap or free, re-solves the question on its own and checks the first answer the way a
 * strict board examiner would. Only when it finds a real mistake does a stronger model write the answer again, told
 * what was found. Most answers pass, so correctness costs a few paise instead of always using the biggest model.
 */
final class Verify {
    private Verify() {}

    static final String SYSTEM = "You are a strict head examiner (WBCHSE Class 11-12, JEE and university level) checking a "
            + "teacher's model answer BEFORE a student learns it for an exam. Board examiners mark strictly and step by "
            + "step, so a wrong number, unit, sign, formula, fact, definition, equation, diagram label or a missing required "
            + "step costs the student marks.\n"
            + "Do this: 1) solve or answer the question yourself, independently; 2) compare with the teacher's answer line by "
            + "line: every number (recompute it), unit, sign, formula, fact, definition, balanced equation, condition, "
            + "reagent, final answer, and whether it answers EVERYTHING the question asks at the level and for the marks "
            + "asked; 3) decide.\n"
            + "Reply with JSON only, no other text:\n"
            + "{\"severity\":\"none|minor|major\",\"issues\":[\"short, exact description of each problem and the correct "
            + "version\"],\"final\":\"your own final answer(s), short\",\"style\":[\"up to 5 concrete presentation fixes "
            + "that would earn more marks from a strict examiner, e.g. write the formula before substituting; units in every "
            + "step; final answer in bold with unit; balanced equation first; a labelled diagram; a comparison table — empty "
            + "if the presentation is already exam-ready\"]}\n"
            + "major = anything that would lose marks or teach something wrong (wrong value, unit, fact, formula, equation, "
            + "missing part or step the scheme needs). minor = presentation only. none = correct and complete. Do not call "
            + "a correct answer wrong because it is written differently from yours; check the numbers before you decide.";

    static final String PAPER_SYSTEM = "You are the chief paper-setter of the board / exam named in the request, checking a "
            + "question paper and its answer key before students practise with it. Check: 1) the pattern exactly as asked — "
            + "number of questions in every section, marks of each, total, time, choices, chapters asked for (no question "
            + "from other chapters); 2) EVERY question: correct science and maths, solvable with the data given, unambiguous, "
            + "at the right level, exactly one correct option where one is required, options not giving the answer away, "
            + "numerical answers that work out; 3) the answer key: solve each question yourself and compare.\n"
            + "Reply with JSON only:\n"
            + "{\"severity\":\"none|minor|major\",\"issues\":[\"Q<number>: what is wrong → the exact corrected question, "
            + "options or key\"],\"final\":\"\"}\n"
            + "major = any wrong question, option, key, count, mark or chapter. Give the full correction for each, so it can "
            + "be applied without guessing.";

    /** The editor (the third AI): applies the examiner's corrections and gives the answer its exam-ready form. */
    static final String EDITOR = "You are the editor of a student's exam-preparation app. You get a question, a draft answer, "
            + "an examiner's corrections and presentation fixes. Write the FINAL answer:\n"
            + "- apply EVERY correction exactly as the examiner gives it, and the presentation fixes;\n"
            + "- keep everything else as it is: the facts, numbers, equations, chemical formulas and the order of ideas;\n"
            + "- keep every placeholder like ⟦FIG1⟧ exactly as it is, on its own line, in the same place (it stands for a "
            + "diagram);\n"
            + "- exam-ready layout: short headings, numbered steps, formula → substitution with units → result, the final "
            + "answer in bold with its unit, balanced equations with conditions, tables where they help; Markdown with "
            + "$…$ for maths;\n"
            + "- keep the hidden ```learn block at the end if the draft has one;\n"
            + "- no new facts, no comments about the draft, the examiner or the editing. Output only the final answer.";

    /** Diagrams and structures are kept out of the editor's hands (and its bill): swapped for placeholders. */
    static String protect(String text, java.util.List<String> figs) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("```(svg|smiles|mermaid|graph|plot)[\\s\\S]*?```").matcher(text);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            figs.add(m.group());
            m.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement("⟦FIG" + figs.size() + "⟧"));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    static String restore(String text, java.util.List<String> figs) {
        String t = text;
        for (int i = 0; i < figs.size(); i++) t = t.replace("⟦FIG" + (i + 1) + "⟧", figs.get(i));
        return t;
    }

    /** Every diagram came back. */
    static boolean complete(String edited, int figs) {
        for (int i = 1; i <= figs; i++) if (!edited.contains("⟦FIG" + i + "⟧")) return false;
        return true;
    }

    static String editorRequest(String question, String draft, JSONObject v, boolean corrections) {
        StringBuilder s = new StringBuilder("QUESTION:\n").append(question == null ? "" : question.trim())
                .append("\n\nDRAFT ANSWER:\n").append(draft).append("\n\n");
        JSONArray is = v.optJSONArray("issues");
        if (corrections && is != null && is.length() > 0) {
            s.append("EXAMINER'S CORRECTIONS (apply every one):\n");
            for (int i = 0; i < Math.min(12, is.length()); i++) s.append("- ").append(is.optString(i)).append('\n');
            String fin = v.optString("final").trim();
            if (!fin.isEmpty()) s.append("Examiner's final answer: ").append(fin).append('\n');
        } else {
            s.append("The examiner found the content correct: change no fact or number.\n");
        }
        JSONArray st = v.optJSONArray("style");
        if (st != null && st.length() > 0) {
            s.append("PRESENTATION FIXES:\n");
            for (int i = 0; i < Math.min(6, st.length()); i++) s.append("- ").append(st.optString(i)).append('\n');
        }
        s.append("\nWrite the final answer now.");
        return s.toString();
    }

    static boolean hasStyle(JSONObject v) {
        JSONArray st = v == null ? null : v.optJSONArray("style");
        return st != null && st.length() > 0;
    }

    /** Builds the checker's conversation: the student's conversation, the answer, then the request. */
    static JSONArray conversation(JSONArray conv, String answer) throws JSONException {
        JSONArray v = new JSONArray(conv.toString());
        String a = answer.replaceAll("```(learn|marks)[\\s\\S]*?(```|$)", "").trim();
        v.put(new JSONObject().put("role", "model").put("parts", new JSONArray().put(new JSONObject().put("text", a))));
        v.put(new JSONObject().put("role", "user").put("parts", new JSONArray().put(new JSONObject().put("text",
                "Check the answer above as the strict examiner described. JSON only."))));
        return v;
    }

    /** The checker's verdict, or null when it could not be read. */
    static JSONObject verdict(String reply) {
        JSONObject o = Locate.json(reply);
        if (o == null || !o.has("severity")) return null;
        return o;
    }

    static boolean major(JSONObject v) {
        if (v == null) return false;
        JSONArray is = v.optJSONArray("issues");
        return "major".equalsIgnoreCase(v.optString("severity")) && is != null && is.length() > 0;
    }

    /** The note for the stronger model that writes the answer again. */
    static String redoNote(JSONObject v) {
        StringBuilder s = new StringBuilder("\n\n[A STRICT EXAMINER CHECKED A FIRST DRAFT OF THIS ANSWER AND FOUND POSSIBLE "
                + "MISTAKES:\n");
        JSONArray is = v.optJSONArray("issues");
        for (int i = 0; is != null && i < Math.min(8, is.length()); i++) s.append("- ").append(is.optString(i)).append('\n');
        String fin = v.optString("final").trim();
        if (!fin.isEmpty()) s.append("The examiner's own final answer: ").append(fin).append('\n');
        s.append("Check each point yourself (the examiner can also be wrong), then write the complete, fully correct "
                + "answer from the start, exam-ready, applying every correction. Do not mention the draft or the examiner.]");
        return s.toString();
    }

    /** Modes where the answer is something the student will write in an exam or learn as fact. */
    static boolean worth(String mode, String text) {
        if (text == null || text.length() < 120) return false;
        if ("suggest".equals(mode)) return text.contains("**Answer");   // only answers are checked; a question list is not
        return !"check".equals(mode);
    }
}
