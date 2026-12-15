package com.shivarghya.physics;

import android.content.Context;
import android.content.SharedPreferences;

/** Settings and the three AI keys, kept only on this phone. */
final class Store {
    private final SharedPreferences p;

    Store(Context c) {
        p = c.getApplicationContext().getSharedPreferences("physics", Context.MODE_PRIVATE);
        if (!p.getBoolean("lowcost1", false)) {   // the lowest-cost plan: Gemini solves, Claude and ChatGPT check
            p.edit().remove("easy").remove("medium").remove("hard").putBoolean("lowcost1", true).apply();
        }
    }

    String key() { return p.getString("key", "").trim(); }
    boolean hasKey() { return !key().isEmpty(); }
    void setKey(String k) { p.edit().putString("key", clean(k)).apply(); }
    static String clean(String k) { return k == null ? "" : k.replaceAll("\\s+", ""); }

    String claudeKey() { return p.getString("ckey", "").trim(); }
    void setClaudeKey(String k) { p.edit().putString("ckey", clean(k)).apply(); }

    String openaiKey() { return p.getString("okey", "").trim(); }
    void setOpenaiKey(String k) { p.edit().putString("okey", clean(k)).apply(); }

    /** The OpenAI model to use for a choice (lite | fast | smart | best): a newer one found earlier, or the default. */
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

    /** Every AI with a saved key. */
    java.util.List<String> keyed() {
        java.util.List<String> o = new java.util.ArrayList<>();
        for (String a : new String[]{"claude", "openai", "gemini"}) if (has(a)) o.add(a);
        return o;
    }

    int keyCount() { return keyed().size(); }

    /**
     * Auto: the AIs to ask for a question of this hardness, in order. The AI chosen in Settings for that level first;
     * then the others (free first for easy questions, strongest first for hard ones).
     */
    java.util.List<String> forLevel(int level) {
        String chosen = get(level == Router.EASY ? "easy" : level == Router.HARD ? "hard" : "medium");
        String[] rest = level == Router.EASY ? new String[]{"gemini", "claude", "openai"}
                : level == Router.HARD ? new String[]{"claude", "openai", "gemini"}
                : new String[]{"claude", "gemini", "openai"};
        java.util.List<String> o = new java.util.ArrayList<>();
        o.add(chosen);
        for (String a : rest) if (!o.contains(a)) o.add(a);
        o.removeIf(x -> !has(x));
        return o;
    }

    /** The AIs to ask, in order. ai = auto, or one AI (claude | openai | gemini). */
    java.util.List<String> order(int level) {
        String ai = get("ai");
        if ("auto".equals(ai)) return forLevel(level);
        java.util.List<String> o = new java.util.ArrayList<>();
        if (has(ai)) o.add(ai);
        return o;
    }

    boolean ready() { return !order(Router.MEDIUM).isEmpty(); }

    String masked() { return mask(key()); }
    String maskedClaude() { return mask(claudeKey()); }
    String maskedOpenai() { return mask(openaiKey()); }

    private static String mask(String k) {
        if (k.length() < 10) return k.isEmpty() ? "" : "••••";
        return k.substring(0, 4) + "…" + k.substring(k.length() - 4);
    }

    /** Per request: the model size t0..t3 (Claude Haiku, Haiku, Sonnet, Opus; ChatGPT Luna, Terra, Sol, Astra). */
    final ThreadLocal<String> tier = new ThreadLocal<>();
    /** Per request: room for the answer (tokens), ChatGPT's thinking effort, cost so far ($), what it is for. */
    final ThreadLocal<Integer> cap = new ThreadLocal<>();
    final ThreadLocal<String> effort = new ThreadLocal<>();
    final ThreadLocal<double[]> spent = new ThreadLocal<>();
    final ThreadLocal<String> purpose = new ThreadLocal<>();
    /** Per answer: every request it made, with its exact tokens and cost, for the bill under the answer. */
    final ThreadLocal<org.json.JSONArray> bill = new ThreadLocal<>();
    /** Set when ChatGPT refused the thinking-effort setting: not sent again. */
    volatile Boolean noEffort;

    String get(String name) {
        String tr = tier.get();
        if (tr != null && tr.matches("t[0-3]")) {
            int n = tr.charAt(1) - '0';
            if ("cmodel".equals(name)) return new String[]{"haiku", "haiku", "sonnet", "opus"}[n];
            if ("omodel".equals(name)) return new String[]{"lite", "fast", "smart", "best"}[n];
        }
        switch (name) {
            case "lang": return p.getString("lang", "en");
            case "theme": return p.getString("theme", "light");
            case "size": return p.getString("size", "m");
            case "ai": {
                String v = p.getString("ai", "auto");
                return v.matches("claude|openai|gemini") ? v : "auto";   // old "both" / "all" become Auto
            }
            case "omodel": return "smart";
            case "cmodel": return "sonnet";
            case "easy": return p.getString("easy", "gemini");
            case "medium": return p.getString("medium", "gemini");
            case "hard": return p.getString("hard", "gemini");
            case "verify": return p.getString("verify", "on");
            case "vlang": return p.getString("vlang", "auto");
            case "budget": return p.getString("budget", "0.25");
            case "exam": return p.getString("exam", "board");
            case "kbd": return p.getString("kbd", "app");
            default: return "";
        }
    }

    void set(String name, String value) {
        if (!name.matches("lang|theme|size|ai|easy|medium|hard|verify|vlang|budget|exam|kbd") || value == null
                || !value.matches("[a-z0-9.]{1,8}")) return;
        p.edit().putString(name, value).apply();
    }

    synchronized String model() { return p.getString("model", null); }
    synchronized void setModel(String m) {
        if (m == null) p.edit().remove("model").apply();
        else p.edit().putString("model", m).apply();
    }

    // ------------------------------------------------------------------ what the paid AIs cost

    synchronized double addUsage(String ai, String model, long[] t) {
        return addUsage(ai, model, t, true);
    }

    synchronized double addUsage(String ai, String model, long[] t, boolean finished) {
        if (t == null) t = new long[4];
        double cost = Saver.cost(model, t[0], t[1], t[2], t[3]);
        String key = "use_" + new java.text.SimpleDateFormat("yyyyMM", java.util.Locale.US).format(new java.util.Date());
        try {
            org.json.JSONObject m = new org.json.JSONObject(p.getString(key, "{}"));
            org.json.JSONObject a = m.optJSONObject(ai);
            if (a == null) { a = new org.json.JSONObject(); m.put(ai, a); }
            a.put("n", a.optInt("n") + 1).put("cost", a.optDouble("cost", 0) + cost);
            p.edit().putString(key, m.toString()).apply();
        } catch (org.json.JSONException ignored) { }
        double[] sp = spent.get();
        if (sp != null) sp[0] += cost;
        org.json.JSONArray b = bill.get();
        if (b != null) {
            try {
                b.put(new org.json.JSONObject().put("ai", ai).put("model", model == null ? "" : model)
                        .put("what", purpose.get() == null ? "" : purpose.get()).put("usd", cost)
                        .put("tok", new org.json.JSONArray().put(t[0]).put(t[1]).put(t[2]).put(t[3])));
            } catch (org.json.JSONException ignored) { }
        }
        if (!"gemini".equals(ai)) {
            try {
                org.json.JSONArray log = new org.json.JSONArray(p.getString("uselog", "[]"));
                log.put(new org.json.JSONObject().put("at", System.currentTimeMillis()).put("ai", ai)
                        .put("model", model == null ? "" : model).put("cost", cost).put("ok", finished));
                org.json.JSONArray keep = new org.json.JSONArray();
                for (int i = Math.max(0, log.length() - 60); i < log.length(); i++) keep.put(log.get(i));
                p.edit().putString("uselog", keep.toString()).apply();
            } catch (org.json.JSONException ignored) { }
        }
        return cost;
    }

    /** Rupees per US dollar: today's market rate, fetched at most every 6 hours (needs internet), else the last one. */
    double inr() {
        try { return Double.parseDouble(p.getString("inr", "93.0")); } catch (NumberFormatException e) { return 93.0; }
    }

    void refreshRate() {
        if (System.currentTimeMillis() - p.getLong("inr_at", 0) < 6 * 3600_000L) return;
        new Thread(() -> {
            for (String u : new String[]{"https://open.er-api.com/v6/latest/USD", "https://api.frankfurter.app/latest?from=USD&to=INR"}) {
                try {
                    java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(u).openConnection();
                    c.setConnectTimeout(10000);
                    c.setReadTimeout(10000);
                    if (c.getResponseCode() != 200) continue;
                    double r = new org.json.JSONObject(Gemini.read(c.getInputStream())).getJSONObject("rates").getDouble("INR");
                    if (r > 40 && r < 300) {
                        p.edit().putString("inr", String.valueOf(r)).putLong("inr_at", System.currentTimeMillis()).apply();
                        return;
                    }
                } catch (Exception ignored) {
                    // try the next source; the last rate stays
                }
            }
        }, "inr-rate").start();
    }

    /** USD as rupees for messages, e.g. "₹23". */
    String rupees(double usd) {
        double r = usd * inr();
        return r >= 100 ? "₹" + Math.round(r) : String.format(java.util.Locale.US, "₹%.2f", r);
    }

    /** This month's spending per AI, and today's. */
    synchronized String usage() {
        java.util.Date now = new java.util.Date();
        String key = "use_" + new java.text.SimpleDateFormat("yyyyMM", java.util.Locale.US).format(now);
        try {
            org.json.JSONObject m = new org.json.JSONObject(p.getString(key, "{}"));
            m.put("month", new java.text.SimpleDateFormat("MMMM yyyy", java.util.Locale.ENGLISH).format(now));
            m.put("today", todaySpent()).put("inr", inr());
            return m.toString();
        } catch (org.json.JSONException e) {
            return "{}";
        }
    }

    /** Paid credit spent today, from the request log. */
    synchronized double todaySpent() {
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US);
        String today = f.format(new java.util.Date());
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
