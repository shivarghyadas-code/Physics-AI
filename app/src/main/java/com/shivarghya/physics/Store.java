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

    String masked() {
        String k = key();
        if (k.length() < 10) return k.isEmpty() ? "" : "••••";
        return k.substring(0, 4) + "…" + k.substring(k.length() - 4);
    }

    /** lang = en | bn, level = board | jee, theme = light | dark, size = s | m | l */
    String get(String name) {
        switch (name) {
            case "lang": return p.getString("lang", "en");
            case "level": return p.getString("level", "board");
            case "theme": return p.getString("theme", "light");
            case "size": return p.getString("size", "m");
            default: return "";
        }
    }

    void set(String name, String value) {
        if (!name.matches("lang|level|theme|size") || value == null || !value.matches("[a-z]{1,8}")) return;
        p.edit().putString(name, value).apply();
    }

    synchronized String model() { return p.getString("model", null); }
    synchronized void setModel(String m) {
        if (m == null) p.edit().remove("model").apply();
        else p.edit().putString("model", m).apply();
    }
}
