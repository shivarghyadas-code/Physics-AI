package com.shivarghya.physics;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Credit saver: spends as little of the paid Claude and ChatGPT credit as it can without lowering the answer.
 *
 *  - Free first: easy and medium questions go to Gemini (free plan) when its key is saved; the paid AIs answer
 *    the hard ones, check answer scripts and make papers, and take over when Gemini fails.
 *  - The right size of model for the job: easy → the cheapest model (Claude Haiku, GPT Luna), medium → Haiku or
 *    GPT Terra, hard → Claude Sonnet or GPT Sol. Opus and Astra only when the student picks "hard" themself or
 *    taps "Try again" on a hard answer (each Try again steps up one size).
 *  - No answering three times: in Auto, the all-AI team runs only when the student picks "All".
 *  - Answer length capped by the job (a 2-mark answer does not get 16,000 tokens of room) and ChatGPT's thinking
 *    effort set by the difficulty.
 *  - Claude prompt caching on the long, unchanging teacher instructions and the conversation so far: repeated
 *    input costs 5–10 % of the normal price. ChatGPT caches the same unchanging start automatically.
 *
 * Prices (USD per million tokens, standard API, Dec 2026) to show what was spent: Claude Haiku 5.5 0.10 in / 0.50
 * out, Sonnet 5.5 2 / 10 (cache read 0.10), Opus 5.5 4 / 20 (cache read 0.20); GPT-6 Luna 0.10 / 0.50, GPT-6.1
 * Terra 1 / 5, GPT-6.2 Sol 2 / 10, GPT-6.2 Astra 8 / 40 (cached input 5 % of input).
 */
final class Saver {
    private Saver() {}

    /** Between the unchanging teacher instructions and the parts that change; Claude caches what is before it. */
    static final String SPLIT = "\n\n⁣⁣\n";

    static String join(String system) {
        return system == null ? "" : system.replace(SPLIT, "\n\n");
    }

    /**
     * Which AIs to try, in order. keyed = AIs with a key. The free Gemini key goes first for everything - question
     * papers and answer sheets too - except picture lessons (Claude Haiku draws far cleaner diagrams for very little)
     * and "Try again", which asks a paid AI.
     */
    static List<String> order(List<String> keyed, int level, int boost, String mode, String keep) {
        List<String> o = new ArrayList<>();
        boolean paidFirst = boost > 0 || "visual".equals(mode) || "check".equals(mode);
        String[] pref = paidFirst ? new String[]{"claude", "openai", "gemini"} : new String[]{"gemini", "claude", "openai"};
        if (keep != null && keyed.contains(keep) && boost == 0) o.add(keep);
        for (String a : pref) if (keyed.contains(a) && !o.contains(a)) o.add(a);
        return o;
    }

    /**
     * Model size 0..2 (Claude: Haiku, Haiku, Sonnet; ChatGPT: Luna, Terra, Sol). Haiku / Terra by default, also for hard
     * questions, papers and answer sheets; Sonnet / Sol only when the student picks Hard or taps Try again. The most
     * expensive models (Opus, Astra) are never used by the credit saver.
     */
    static int size(int level, int boost, boolean picked, String mode) {
        int t = level == Router.EASY ? 0 : 1;
        if (picked && level == Router.HARD) t = 2;
        if ("check".equals(mode)) t = 2;           // marking a script: Claude Sonnet reads handwriting and marks best
        return Math.min(2, t + Math.max(0, boost));
    }

    /** Room for the answer, in tokens. */
    static int cap(String mode, int level, int marks) {
        switch (mode == null ? "" : mode) {
            case "check": return 10000;
            case "paper": return 16000;
            case "suggest": return 7000;      // a list of questions (or their answers when asked)
            case "teach": case "visual": case "trick": case "formula": case "practice": return 9000;
            case "board": return Math.min(8000, 2500 + Math.max(1, marks) * 600);
            default:
                return level == Router.EASY ? 3000 : level == Router.HARD ? 9000 : 5000;
        }
    }

    /** ChatGPT's thinking effort for a model size. */
    static String effort(int size) {
        return size <= 1 ? "low" : size == 2 ? "medium" : "high";
    }

    // ------------------------------------------------------------------ prices

    /** {input, cached input, cache write, output} USD per million tokens. */
    static double[] price(String model) {
        String m = model == null ? "" : model.toLowerCase(Locale.ROOT);
        if (m.contains("haiku")) return new double[]{0.10, 0.01, 0.125, 0.50};
        if (m.contains("sonnet")) return new double[]{2, 0.10, 2.50, 10};
        if (m.contains("opus")) return new double[]{4, 0.20, 5, 20};
        if (m.contains("luna")) return new double[]{0.10, 0.01, 0.10, 0.50};
        if (m.contains("terra")) return new double[]{1, 0.05, 1, 5};
        if (m.contains("astra")) return new double[]{8, 0.40, 8, 40};
        if (m.startsWith("gpt") || m.contains("sol")) return new double[]{2, 0.10, 2, 10};
        return new double[]{0, 0, 0, 0};    // Gemini on the free plan
    }

    /** Cost in USD. in = uncached input tokens. */
    static double cost(String model, long in, long cacheRead, long cacheWrite, long out) {
        double[] p = price(model);
        return (in * p[0] + cacheRead * p[1] + cacheWrite * p[2] + out * p[3]) / 1e6;
    }

    /** What the same tokens would cost on Claude Sonnet without caching: the "before" for "saved". */
    static double plain(long in, long cacheRead, long cacheWrite, long out) {
        return ((in + cacheRead + cacheWrite) * 2.0 + out * 10.0) / 1e6;
    }

    /** Tokens of the last request on this thread: {input, cache read, cache write, output}; set by the AI clients. */
    static final ThreadLocal<long[]> LAST = new ThreadLocal<>();
}
