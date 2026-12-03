package com.shivarghya.physics;

import android.content.Context;
import android.content.SharedPreferences;

/** Settings and the Gemini key, kept only on this phone. */
final class Store {
    private final SharedPreferences p;

    Store(Context c) {
        p = c.getApplicationContext().getSharedPreferences("physics", Context.MODE_PRIVATE);
    }

    String key() { return p.getString("key", "").trim(); }
    boolean hasKey() { return !key().isEmpty(); }
    void setKey(String k) { p.edit().putString("key", clean(k)).apply(); }
    static String clean(String k) { return k == null ? "" : k.replaceAll("\\s+", ""); }

    String claudeKey() { return p.getString("ckey", "").trim(); }
    void setClaudeKey(String k) { p.edit().putString("ckey", clean(k)).apply(); }

    String openaiKey() { return p.getString("okey", "").trim(); }
    void setOpenaiKey(String k) { p.edit().putString("okey", clean(k)).apply(); }

    /** The OpenAI model to use for a choice (fast | smart | best): a newer one found earlier, or the default. */
    synchronized String openaiModel(String choice) {
        String m = p.getString("om_" + choice, null);
        return m != null ? m : OpenAI.modelFor(choice);
    }
    synchronized void setOpenaiModel(String choice, String model) {
        if (choice != null && choice.matches("[a-z]{1,8}")) p.edit().putString("om_" + choice, model).apply();
    }

    /** ai = claude | openai | gemini */
    boolean has(String ai) {
        return "claude".equals(ai) ? !claudeKey().isEmpty() : "openai".equals(ai) ? !openaiKey().isEmpty() : hasKey();
    }

    /** Every AI with a saved key: the main AI ("first") first, then Claude, ChatGPT, Gemini. */
    java.util.List<String> keyed() {
        java.util.List<String> o = new java.util.ArrayList<>();
        o.add(get("first"));
        for (String a : new String[]{"claude", "openai", "gemini"}) if (!o.contains(a)) o.add(a);
        o.removeIf(x -> !has(x));
        return o;
    }

    /**
     * Auto mode: the AIs to ask for a question of this hardness, in order. The AI chosen in Settings for that level
     * comes first; then the others (cheapest first for easy questions, strongest first for hard ones).
     */
    java.util.List<String> forLevel(int level) {
        String chosen = get(level == Router.EASY ? "easy" : level == Router.HARD ? "hard" : "medium");
        String[] rest = level == Router.EASY ? new String[]{"gemini", "openai", "claude"}
                : level == Router.HARD ? new String[]{"claude", "openai", "gemini"}
                : new String[]{"openai", "claude", "gemini"};
        java.util.List<String> o = new java.util.ArrayList<>();
        o.add(chosen);
        for (String a : rest) if (!o.contains(a)) o.add(a);
        o.removeIf(x -> !has(x));
        return o;
    }

    /**
     * The next question-paper booklet: Q.B. Sl. No. (counts up), a Serial No. printed on every page, a paper code.
     * The serial number is what the student writes on the answer script, so the app can find the paper again.
     */
    synchronized org.json.JSONObject newBooklet(String sem) {
        int qb = Math.max(1, p.getInt("bookletNo", 0) + 1);
        p.edit().putInt("bookletNo", qb).apply();
        String serial = String.format(java.util.Locale.US, "%07d", 83500 + 7 * qb);
        String nn = qb < 100 ? String.format(java.util.Locale.US, "%02d", qb) : String.valueOf(qb);
        try {
            return new org.json.JSONObject().put("qb", String.format(java.util.Locale.US, "%03d", qb)).put("serial", serial)
                    .put("code", "MQP/" + sem + "/27" + nn + "(P)").put("centre", "118");
        } catch (org.json.JSONException e) {
            return new org.json.JSONObject();
        }
    }

    /** Remembers which chat holds the paper with this serial number. */
    void rememberBooklet(String serial, String qb, String chatId) {
        p.edit().putString("bk_" + serial, chatId).putString("bkq_" + Integer.parseInt(qb), serial).apply();
    }
    String bookletChat(String serial) { return p.getString("bk_" + serial, null); }
    String bookletSerial(int qb) { return p.getString("bkq_" + qb, null); }

    /** Number of AIs with a key. */
    int keyCount() { return keyed().size(); }

    /**
     * Which AI answers, in order. ai = auto | all (every AI with a key: the main one answers, the others take over if
     * it fails; for hard questions they all solve it together) or one AI: claude | openai | gemini.
     */
    java.util.List<String> order() {
        String ai = get("ai");
        if ("auto".equals(ai) || "all".equals(ai)) return keyed();
        java.util.List<String> o = new java.util.ArrayList<>();
        if (has(ai)) o.add(ai);
        return o;
    }

    /** True when at least one chosen AI has a key. */
    boolean ready() { return !order().isEmpty(); }

    String masked() { return mask(key()); }
    String maskedClaude() { return mask(claudeKey()); }
    String maskedOpenai() { return mask(openaiKey()); }

    private static String mask(String k) {
        if (k.length() < 10) return k.isEmpty() ? "" : "••••";
        return k.substring(0, 4) + "…" + k.substring(k.length() - 4);
    }

    /** lang = en | bn, level = board | jee, theme = light | dark, size = s | m | l,
     *  ai = claude | gemini | both, first = claude | gemini, cmodel = haiku | sonnet | opus */
    /** Set while the Expert solver works: "best" makes Claude use Opus and ChatGPT its Best model. */
    final ThreadLocal<String> tier = new ThreadLocal<>();

    String get(String name) {
        if ("best".equals(tier.get())) {
            if ("cmodel".equals(name)) return "opus";
            if ("omodel".equals(name)) return "best";
        }
        switch (name) {
            case "lang": return p.getString("lang", "en");
            case "level": return p.getString("level", "board");
            case "theme": return p.getString("theme", "light");
            case "size": return p.getString("size", "m");
            case "ai": {
                String v = p.getString("ai", "auto");
                return "both".equals(v) ? "auto" : v;   // "both" was the old two-AI setting
            }
            case "omodel": return p.getString("omodel", "smart");
            case "easy": return p.getString("easy", "gemini");
            case "medium": return p.getString("medium", "openai");
            case "hard": return p.getString("hard", "claude");
            case "teamhard": return p.getString("teamhard", "off");
            case "strong": return p.getString("strong", "on");
            case "cmodel": return p.getString("cmodel", "sonnet");
            case "first": {
                String v = p.getString("first", "claude");
                return v.matches("claude|openai|gemini") ? v : "claude";
            }
            default: return "";
        }
    }

    void set(String name, String value) {
        if (!name.matches("lang|level|theme|size|ai|cmodel|first|omodel|easy|medium|hard|teamhard|strong") || value == null || !value.matches("[a-z]{1,8}")) return;
        p.edit().putString(name, value).apply();
    }

    synchronized String model() { return p.getString("model", null); }
    synchronized void setModel(String m) {
        if (m == null) p.edit().remove("model").apply();
        else p.edit().putString("model", m).apply();
    }
}
