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
    /** Credit saver, per request: room for the answer (tokens), ChatGPT's thinking effort, cost so far ($). */
    final ThreadLocal<Integer> cap = new ThreadLocal<>();
    final ThreadLocal<String> effort = new ThreadLocal<>();
    final ThreadLocal<double[]> spent = new ThreadLocal<>();
    /** Set when ChatGPT refused the thinking-effort setting: not sent again. */
    volatile Boolean noEffort;

    String get(String name) {
        String tr = tier.get();
        if ("best".equals(tr)) {
            if ("cmodel".equals(name)) return "opus";
            if ("omodel".equals(name)) return "best";
        }
        if (tr != null && tr.matches("t[0-3]")) {        // credit saver's model size
            int n = tr.charAt(1) - '0';
            if ("cmodel".equals(name)) return new String[]{"haiku", "haiku", "sonnet", "opus"}[n];
            if ("omodel".equals(name)) return new String[]{"lite", "fast", "smart", "best"}[n];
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
            case "saver": return p.getString("saver", "on");
            case "verify": return p.getString("verify", "on");
            case "vlang": return p.getString("vlang", "auto");
            case "budget": return p.getString("budget", "0.25");
            case "cmodel": return p.getString("cmodel", "sonnet");
            case "first": {
                String v = p.getString("first", "claude");
                return v.matches("claude|openai|gemini") ? v : "claude";
            }
            default: return "";
        }
    }

    void set(String name, String value) {
        if (!name.matches("lang|level|theme|size|ai|cmodel|first|omodel|easy|medium|hard|teamhard|strong|saver|verify|vlang|budget") || value == null || !value.matches("[a-z]{1,8}")) return;
        p.edit().putString(name, value).apply();
    }

    synchronized String model() { return p.getString("model", null); }
    synchronized void setModel(String m) {
        if (m == null) p.edit().remove("model").apply();
        else p.edit().putString("model", m).apply();
    }

    // ------------------------------------------------------------------ what the paid AIs cost, by month

    /** Adds one request's tokens; returns its cost in USD. */
    /** What the current request is for, shown in the spending log. */
    final ThreadLocal<String> purpose = new ThreadLocal<>();

    synchronized double addUsage(String ai, String model, long[] t) {
        return addUsage(ai, model, t, true);
    }

    synchronized double addUsage(String ai, String model, long[] t, boolean finished) {
        if (t == null) t = new long[4];
        double cost = Saver.cost(model, t[0], t[1], t[2], t[3]);
        double plain = Saver.plain(t[0], t[1], t[2], t[3]);
        String key = "use_" + new java.text.SimpleDateFormat("yyyyMM", java.util.Locale.US).format(new java.util.Date());
        try {
            org.json.JSONObject m = new org.json.JSONObject(p.getString(key, "{}"));
            org.json.JSONObject a = m.optJSONObject(ai);
            if (a == null) { a = new org.json.JSONObject(); m.put(ai, a); }
            a.put("n", a.optInt("n") + 1).put("cost", a.optDouble("cost", 0) + cost)
             .put("in", a.optLong("in") + t[0] + t[1] + t[2]).put("cached", a.optLong("cached") + t[1]).put("out", a.optLong("out") + t[3]);
            m.put("saved", m.optDouble("saved", 0) + Math.max(0, plain - cost));
            p.edit().putString(key, m.toString()).apply();
        } catch (org.json.JSONException ignored) { }
        double[] sp = spent.get();
        if (sp != null) sp[0] += cost;
        if (!"gemini".equals(ai)) {
            try {
                org.json.JSONArray log = new org.json.JSONArray(p.getString("uselog", "[]"));
                log.put(new org.json.JSONObject().put("at", System.currentTimeMillis()).put("ai", ai).put("model", model == null ? "" : model)
                        .put("what", purpose.get() == null ? "answer" : purpose.get()).put("in", t[0]).put("cached", t[1])
                        .put("write", t[2]).put("out", t[3]).put("cost", cost).put("ok", finished));
                org.json.JSONArray keep = new org.json.JSONArray();
                for (int i = Math.max(0, log.length() - 60); i < log.length(); i++) keep.put(log.get(i));
                p.edit().putString("uselog", keep.toString()).apply();
            } catch (org.json.JSONException ignored) { }
        }
        return cost;
    }

    synchronized String usage() {
        java.util.Date now = new java.util.Date();
        String key = "use_" + new java.text.SimpleDateFormat("yyyyMM", java.util.Locale.US).format(now);
        try {
            org.json.JSONObject m = new org.json.JSONObject(p.getString(key, "{}"));
            m.put("month", new java.text.SimpleDateFormat("MMMM yyyy", java.util.Locale.ENGLISH).format(now));
            m.put("log", new org.json.JSONArray(p.getString("uselog", "[]")));
            return m.toString();
        } catch (org.json.JSONException e) {
            return "{}";
        }
    }

    /** Paid credit spent today (this phone's day), from the request log. */
    synchronized double todaySpent() {
        String today = new java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US).format(new java.util.Date());
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US);
        double sum = 0;
        try {
            org.json.JSONArray log = new org.json.JSONArray(p.getString("uselog", "[]"));
            for (int i = 0; i < log.length(); i++) {
                org.json.JSONObject e = log.getJSONObject(i);
                if (today.equals(f.format(new java.util.Date(e.optLong("at"))))) sum += e.optDouble("cost", 0);
            }
        } catch (org.json.JSONException ignored) { }
        return sum;
    }

    /** The daily limit in USD, or -1 for none. */
    double budget() {
        try {
            String b = get("budget");
            return "off".equals(b) ? -1 : Double.parseDouble(b);
        } catch (NumberFormatException e) {
            return 0.25;
        }
    }

    /** May the paid AIs (Claude, ChatGPT) be used now? */
    boolean paidAllowed() {
        double b = budget();
        return b < 0 || todaySpent() < b;
    }
}