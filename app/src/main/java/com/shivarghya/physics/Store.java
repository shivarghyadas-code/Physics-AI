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

    /**
     * Which AI answers, in order: ai = "claude", "gemini", or "both" (the "first" one answers; if it fails the
     * other one takes over). Only AIs with a saved key are included.
     */
    java.util.List<String> order() {
        java.util.List<String> o = new java.util.ArrayList<>();
        String ai = get("ai");
        if ("both".equals(ai)) {
            String first = get("first");
            o.add(first);
            o.add("claude".equals(first) ? "gemini" : "claude");
        } else {
            o.add("claude".equals(ai) ? "claude" : "gemini");
        }
        o.removeIf(x -> "claude".equals(x) ? claudeKey().isEmpty() : !hasKey());
        return o;
    }

    /** True when at least one chosen AI has a key. */
    boolean ready() { return !order().isEmpty(); }

    String masked() { return mask(key()); }
    String maskedClaude() { return mask(claudeKey()); }

    private static String mask(String k) {
        if (k.length() < 10) return k.isEmpty() ? "" : "••••";
        return k.substring(0, 4) + "…" + k.substring(k.length() - 4);
    }

    /** lang = en | bn, level = board | jee, theme = light | dark, size = s | m | l,
     *  ai = claude | gemini | both, first = claude | gemini, cmodel = haiku | sonnet | opus */
    String get(String name) {
        switch (name) {
            case "lang": return p.getString("lang", "en");
            case "level": return p.getString("level", "board");
            case "theme": return p.getString("theme", "light");
            case "size": return p.getString("size", "m");
            case "ai": return p.getString("ai", "gemini");
            case "cmodel": return p.getString("cmodel", "sonnet");
            case "first": return p.getString("first", "claude");
            default: return "";
        }
    }

    void set(String name, String value) {
        if (!name.matches("lang|level|theme|size|ai|cmodel|first") || value == null || !value.matches("[a-z]{1,8}")) return;
        p.edit().putString(name, value).apply();
    }

    synchronized String model() { return p.getString("model", null); }
    synchronized void setModel(String m) {
        if (m == null) p.edit().remove("model").apply();
        else p.edit().putString("model", m).apply();
    }
}
