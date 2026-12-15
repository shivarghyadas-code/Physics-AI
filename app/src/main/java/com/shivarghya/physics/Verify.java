package com.shivarghya.physics;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * The second AI: re-solves the question on its own and checks the teacher's answer like a strict WBCHSE examiner
 * (right answer, and written by the board's rules). Only when it finds a real mistake is the answer written again.
 */
final class Verify {
    private Verify() {}

    static final String SYSTEM = "You are a strict WBCHSE head examiner (Class 11-12, also JEE and university level) checking "
            + "a teacher's answer BEFORE a student learns it for the exam. The board marks step by step, so a wrong number, "
            + "unit, sign, formula, fact, equation or diagram label, a missing step that carries a mark, or a broken board "
            + "rule costs the student marks.\n"
            + "Board rules the answer's \"Board answer\" part must follow: the formula or law first, then the substitution "
            + "with units, then the result with its unit; every mark-carrying step shown; symbols defined; a labelled "
            + "diagram where one is needed; in chemistry a BALANCED equation (with arrow, reagents and conditions) written "
            + "first whenever a reaction is involved (organic conversions: main product of each step is enough); NCERT "
            + "methods only; correct spelling of technical words; exactly what is asked, within the length for the marks.\n"
            + "Do this: 1) solve the question yourself, independently; 2) compare with the teacher's answer line by line "
            + "(recompute every number); 3) decide.\n"
            + "Reply with JSON only, no other text:\n"
            + "{\"severity\":\"none|minor|major\",\"issues\":[\"short, exact description of each problem and the correct "
            + "version\"],\"final\":\"your own final answer, short\"}\n"
            + "major = anything that would lose marks or teach something wrong (a wrong value, unit, fact, formula or "
            + "equation, an unbalanced or missing equation, a missing required step, or a broken board rule). minor = "
            + "wording only. none = correct and complete. Do not call a correct answer wrong because it is written "
            + "differently from yours; check the numbers before you decide.";

    /** The checker's conversation: the student's conversation, the answer, then the request. */
    static JSONArray conversation(JSONArray conv, String answer) throws JSONException {
        JSONArray v = new JSONArray(conv.toString());
        v.put(new JSONObject().put("role", "model").put("parts", new JSONArray().put(new JSONObject().put("text", answer))));
        v.put(new JSONObject().put("role", "user").put("parts", new JSONArray().put(new JSONObject().put("text",
                "Check the answer above as the strict examiner described. JSON only."))));
        return v;
    }

    /** The checker's verdict, or null when it could not be read. */
    static JSONObject verdict(String reply) {
        if (reply == null) return null;
        int a = reply.indexOf('{'), b = reply.lastIndexOf('}');
        if (a < 0 || b <= a) return null;
        try {
            JSONObject o = new JSONObject(reply.substring(a, b + 1));
            return o.has("severity") ? o : null;
        } catch (JSONException e) {
            return null;
        }
    }

    static boolean major(JSONObject v) {
        if (v == null) return false;
        JSONArray is = v.optJSONArray("issues");
        return "major".equalsIgnoreCase(v.optString("severity")) && is != null && is.length() > 0;
    }

    /** The note for the AI that writes the answer again. */
    static String redoNote(JSONObject v) {
        StringBuilder s = new StringBuilder("\n\n[A STRICT EXAMINER CHECKED A FIRST DRAFT OF THIS ANSWER AND FOUND POSSIBLE "
                + "MISTAKES:\n");
        JSONArray is = v.optJSONArray("issues");
        for (int i = 0; is != null && i < Math.min(8, is.length()); i++) s.append("- ").append(is.optString(i)).append('\n');
        String fin = v.optString("final").trim();
        if (!fin.isEmpty()) s.append("The examiner's own final answer: ").append(fin).append('\n');
        s.append("Check each point yourself (the examiner can also be wrong), then write the complete, correct answer from "
                + "the start in the usual parts, following the board rules. Do not mention the draft or the examiner.]");
        return s.toString();
    }

    /** Worth checking: a real solved answer, not a one-line reply or a re-explanation. */
    static boolean worth(String text) {
        return text != null && text.length() >= 200 && (text.contains("Board answer") || text.contains("Exam answer") || text.contains("Full solution"));
    }
}
