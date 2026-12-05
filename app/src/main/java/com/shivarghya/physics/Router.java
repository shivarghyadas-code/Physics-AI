package com.shivarghya.physics;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * "Auto" mode: decides from the question itself whether one AI is enough, or whether every AI with a key should
 * solve it and the answers be compared (slower and costs more, but catches mistakes).
 */
final class Router {
    private Router() {}

    /** Real problems: something has to be worked out, not just explained. */
    private static final Pattern WORK = Pattern.compile("calculate|find|derive|deriv|prove|show that|velocity|acceleration|force|momentum|energy|work done|power|current|voltage|resistance|capacit|inductor|field|potential|flux|wavelength|frequency|lens|mirror|refract|interference|diffraction|nucle|photoelectric|circuit|numerical|=|\\b[0-9.]+\\s*(m|s|kg|n|j|v|a|w|hz|ev|ω|ohm|cm|mm|nm|μf|°c|k)\\b", Pattern.CASE_INSENSITIVE);

    /** Questions that only ask for an explanation, a definition or a chat reply. */
    private static final Pattern LIGHT = Pattern.compile(
            "^\\s*(hi|hello|hey|thanks|thank you|ok|okay|got it|yes|no|what is|what are|what's|define|definition|"
            + "meaning of|explain|why|how does|how do|difference between|tell me about|who|when|give me an? (idea|overview)|"
            + "summar|list|name|state)\\b",
            Pattern.CASE_INSENSITIVE);

    /**
     * @param mode   ask | board | check | teach | quiz | formula | practice …
     * @param text   the student's message
     * @param images pictures sent with it (photo or PDF pages)
     * @param marks  marks chosen in Exam answer mode, else 0
     */
    static boolean hard(String mode, String text, int images, int marks, String level) {
        // Lessons, quizzes, formula sheets and question sets are conversations or long write-ups: one AI does them.
        if (!teamable(mode)) return false;
        if (images > 6) return false;   // a long PDF / answer script: three AIs would be very slow and costly
        return level(mode, text, images, marks, level) == HARD;
    }

    static final int EASY = 1, MEDIUM = 2, HARD = 3;

    /** How hard the question is: EASY (explain, define, chat), MEDIUM (a normal problem) or HARD. */
    static int level(String mode, String text, int images, int marks, String level) {
        String t = text == null ? "" : text.trim();
        if ("check".equals(mode)) return images > 0 || t.length() > 150 ? HARD : MEDIUM;   // marking must be right
        if ("formula".equals(mode) || "quiz".equals(mode) || "suggest".equals(mode)) return MEDIUM;
        if ("paper".equals(mode)) return HARD;   // a whole paper must be right and match the pattern
        if ("teach".equals(mode)) return t.length() < 25 ? EASY : MEDIUM;
        if ("practice".equals(mode)) return t.startsWith("Make a FULL MOCK PAPER") ? HARD : MEDIUM;
        if (images > 0 && t.length() < 200 && !LIGHT.matcher(t).find()) return HARD;   // a question from a photo

        int score = 0;
        if (t.length() > 120) score++;
        if (t.length() > 350) score++;
        java.util.regex.Matcher m = WORK.matcher(t);
        int hits = 0;
        while (m.find() && hits < 2) hits++;
        score += hits;
        if (digits(t) >= 3) score++;
        if ("board".equals(mode) && marks >= 4) score++;
        String lv = level == null ? "" : level.toLowerCase(Locale.ROOT);
        if (lv.equals("jee") || lv.equals("ug") || lv.equals("pg")) score++;
        if (LIGHT.matcher(t).find()) score -= 2;
        if (t.length() < 25) score -= 2;   // short follow-ups: "next", "explain step 3", "why?"
        return score >= 3 ? HARD : score >= 1 ? MEDIUM : EASY;
    }

    /** Modes where several AIs' answers can be compared (one question, one answer). */
    static boolean teamable(String mode) {
        return "ask".equals(mode) || "board".equals(mode) || "check".equals(mode) || "react".equals(mode);
    }

    private static int digits(String t) {
        int n = 0;
        for (int i = 0; i < t.length(); i++) if (Character.isDigit(t.charAt(i))) n++;
        return n;
    }
}
