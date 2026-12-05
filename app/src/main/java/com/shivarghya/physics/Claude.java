package com.shivarghya.physics;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Talks to Anthropic's Claude API (paid key from console.anthropic.com) and streams the answer back. */
final class Claude {
    private Claude() {}

    private static final String URL_MESSAGES = "https://api.anthropic.com/v1/messages";
    private static final String URL_MODELS = "https://api.anthropic.com/v1/models";
    private static final String VERSION = "2023-06-01";
    private static final int MAX_TOKENS = 16000;   // long enough for a full checked script

    /** Setting value -> model ID. If a name is retired, the app asks Anthropic for the newest one in that family. */
    static String modelFor(String choice) {
        switch (choice == null ? "" : choice) {
            case "haiku": return "claude-haiku-5-5";
            case "opus": return "claude-opus-5-5";
            default: return "claude-sonnet-5-5";
        }
    }

    static final class ApiError extends IOException {
        final int code;
        final String type;
        ApiError(int code, String type, String message) {
            super(message);
            this.code = code;
            this.type = type == null ? "" : type;
        }
        boolean modelMissing() { return code == 404 || "not_found_error".equals(type); }
        boolean noCredit() {
            String m = String.valueOf(getMessage()).toLowerCase(Locale.ROOT);
            return m.contains("credit balance") || m.contains("billing");
        }
    }

    // ------------------------------------------------------------------ answer

    /** @param contents the conversation in Gemini's format; converted here. Returns {text, model}. */
    static String[] answer(Store store, String system, JSONArray contents, Gemini.Call call, Gemini.Listener l)
            throws IOException {
        JSONObject body;
        try {
            body = new JSONObject()
                    .put("max_tokens", store.cap.get() != null ? store.cap.get() : MAX_TOKENS)
                    .put("system", systemBlocks(system))
                    .put("messages", cacheTail(convert(contents)))
                    .put("stream", true);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        String family = store.get("cmodel");
        String model = modelFor(family);
        String key = store.claudeKey();
        StringBuilder got = new StringBuilder();
        boolean ok = false;
        try {
        try {
            body.put("model", model);
            stream(key, body, call, got, l);
        } catch (ApiError e) {
            if (!e.modelMissing() || got.length() > 0) throw e;
            String newer = newest(key, family);
            if (newer == null || newer.equals(model)) throw e;
            model = newer;
            try { body.put("model", model); } catch (JSONException ignored) { }
            stream(key, body, call, got, l);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        } catch (IOException e) {
            if (call.cancelled) throw new Gemini.Cancelled();
            throw e;
        }
        ok = true;
        } finally {
            if (!ok) charge(store, "claude", model, got, 0);
        }
        store.addUsage("claude", model, Saver.LAST.get());
        Saver.LAST.remove();
        return new String[]{got.toString(), model};
    }

    /**
     * Prompt caching: the long teacher instructions (before Saver.SPLIT) are cached, and so is the conversation up to
     * the newest question, so the next question re-reads them at 5-10 % of the price.
     */
    private static JSONArray systemBlocks(String system) throws JSONException {
        String[] sp = (system == null ? "" : system).split(java.util.regex.Pattern.quote(Saver.SPLIT), 2);
        JSONArray a = new JSONArray().put(new JSONObject().put("type", "text").put("text", sp[0])
                .put("cache_control", new JSONObject().put("type", "ephemeral")));
        if (sp.length > 1 && !sp[1].trim().isEmpty()) a.put(new JSONObject().put("type", "text").put("text", sp[1]));
        return a;
    }

    private static JSONArray cacheTail(JSONArray msgs) throws JSONException {
        if (msgs.length() == 0) return msgs;
        JSONObject last = msgs.getJSONObject(msgs.length() - 1);
        Object content = last.opt("content");
        if (content instanceof JSONArray && ((JSONArray) content).length() > 0) {
            JSONArray arr = (JSONArray) content;
            arr.getJSONObject(arr.length() - 1).put("cache_control", new JSONObject().put("type", "ephemeral"));
        } else if (content instanceof String) {
            last.put("content", new JSONArray().put(new JSONObject().put("type", "text").put("text", content)
                    .put("cache_control", new JSONObject().put("type", "ephemeral"))));
        }
        return msgs;
    }

    /** Gemini {role:user|model, parts:[{text}|{inlineData}]} -> Claude {role:user|assistant, content:[...]} */
    static JSONArray convert(JSONArray contents) throws JSONException {
        JSONArray out = new JSONArray();
        for (int i = 0; i < contents.length(); i++) {
            JSONObject c = contents.getJSONObject(i);
            JSONArray parts = c.getJSONArray("parts"), blocks = new JSONArray();
            for (int k = 0; k < parts.length(); k++) {
                JSONObject p = parts.getJSONObject(k);
                JSONObject img = p.optJSONObject("inlineData");
                if (img != null) {
                    blocks.put(new JSONObject().put("type", "image").put("source", new JSONObject()
                            .put("type", "base64").put("media_type", img.optString("mimeType", "image/jpeg"))
                            .put("data", img.getString("data"))));
                } else if (!p.optString("text").trim().isEmpty()) {
                    blocks.put(new JSONObject().put("type", "text").put("text", p.getString("text")));
                }
            }
            if (blocks.length() == 0) continue;
            out.put(new JSONObject().put("role", "model".equals(c.optString("role")) ? "assistant" : "user")
                    .put("content", blocks));
        }
        return out;
    }

    private static HttpURLConnection open(String url, String key) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(20000);
        c.setReadTimeout(150000);
        c.setRequestProperty("x-api-key", key);
        c.setRequestProperty("anthropic-version", VERSION);
        c.setRequestProperty("content-type", "application/json; charset=utf-8");
        return c;
    }

    /**
     * A new account has low per-minute limits: when the AI says "too many requests" (429) or "overloaded" (529), wait as
     * long as it asks (up to a minute) and try once more; if the answer room is more than the account may use per
     * minute, ask again with less room. Refused requests are not billed.
     */
    private static void stream(String key, JSONObject body, Gemini.Call call, StringBuilder out, Gemini.Listener l)
            throws IOException {
        for (int attempt = 0; ; attempt++) {
            try {
                streamOnce(key, body, call, out, l);
                return;
            } catch (ApiError e) {
                if (attempt >= 2 || out.length() > 0 || (e.code != 429 && e.code != 529 && e.code != 503)) throw e;
                String m = String.valueOf(e.getMessage()).toLowerCase(java.util.Locale.ROOT);
                String capKey = body.has("max_tokens") ? "max_tokens" : "max_completion_tokens";
                int cap = body.optInt(capKey, 0);
                if (m.contains("output tokens") && cap > 6000) {
                    try { body.put(capKey, Math.max(6000, cap / 2)); } catch (JSONException ignored) { }
                }
                long wait = Math.min(60, Math.max(3, retryAfter));
                for (long t = 0; t < wait * 10; t++) {
                    if (call.cancelled) throw new Gemini.Cancelled();
                    try { Thread.sleep(100); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); throw e; }
                }
            }
        }
    }

    /** Seconds the server asked to wait (Retry-After), from the last refused request. */
    private static volatile long retryAfter = 10;

    private static void streamOnce(String key, JSONObject body, Gemini.Call call, StringBuilder out, Gemini.Listener l)
            throws IOException {
        HttpURLConnection c = open(URL_MESSAGES, key);
        call.conn = c;
        try {
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            byte[] data = body.toString().getBytes(StandardCharsets.UTF_8);
            c.setFixedLengthStreamingMode(data.length);
            try (OutputStream os = c.getOutputStream()) {
                os.write(data);
            }
            int code = c.getResponseCode();
            if (code != 200) {
                try { retryAfter = Long.parseLong(String.valueOf(c.getHeaderField("retry-after")).trim()); } catch (NumberFormatException ignored) { retryAfter = 10; }
                throw parseError(code, Gemini.read(c.getErrorStream()));
            }

            String stop = "";
            try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) {
                    if (call.cancelled) throw new Gemini.Cancelled();
                    if (!line.startsWith("data:")) continue;
                    String json = line.substring(5).trim();
                    if (json.isEmpty()) continue;
                    JSONObject ev;
                    try {
                        ev = new JSONObject(json);
                    } catch (JSONException e) {
                        continue;
                    }
                    String type = ev.optString("type");
                    if ("message_start".equals(type)) {
                        JSONObject msg = ev.optJSONObject("message");
                        JSONObject u = msg == null ? null : msg.optJSONObject("usage");
                        if (u != null) Saver.LAST.set(new long[]{u.optLong("input_tokens"), u.optLong("cache_read_input_tokens"),
                                u.optLong("cache_creation_input_tokens"), u.optLong("output_tokens")});
                    }
                    if ("message_delta".equals(type)) {
                        JSONObject u = ev.optJSONObject("usage");
                        long[] t = Saver.LAST.get();
                        if (u != null && t != null) t[3] = Math.max(t[3], u.optLong("output_tokens"));
                    }
                    if ("content_block_delta".equals(type)) {
                        JSONObject d = ev.optJSONObject("delta");
                        if (d != null && "text_delta".equals(d.optString("type"))) {
                            out.append(d.optString("text"));
                            l.onText(out.toString());
                        }
                    } else if ("message_delta".equals(type)) {
                        JSONObject d = ev.optJSONObject("delta");
                        if (d != null && !d.isNull("stop_reason")) stop = d.optString("stop_reason");
                    } else if ("error".equals(type)) {
                        JSONObject e = ev.optJSONObject("error");
                        String et = e == null ? "" : e.optString("type");
                        throw new ApiError("overloaded_error".equals(et) ? 529 : 500, et,
                                e == null ? "Claude stopped with an error." : e.optString("message"));
                    }
                }
            }
            if (out.length() == 0) {
                throw new ApiError(200, "empty", "refusal".equals(stop)
                        ? "Claude would not answer this. Try asking in a different way."
                        : "Claude sent an empty answer. Please try again.");
            }
            if ("max_tokens".equals(stop)) out.append("\n\n*(The answer was too long and got cut off. Ask \"continue\".)*");
        } finally {
            call.conn = null;
            c.disconnect();
        }
    }

    // ------------------------------------------------------------------ key test, model list

    /** Small request to check the key. Returns the model that answered. */
    static String test(Store store, String key) throws IOException {
        String family = store.get("cmodel");
        String model = modelFor(family);
        for (int attempt = 0; attempt < 2; attempt++) {
            HttpURLConnection c = open(URL_MESSAGES, key);
            try {
                c.setRequestMethod("POST");
                c.setDoOutput(true);
                byte[] data = new JSONObject().put("model", model).put("max_tokens", 5)
                        .put("messages", new JSONArray().put(new JSONObject().put("role", "user")
                                .put("content", "Reply with just: OK"))).toString().getBytes(StandardCharsets.UTF_8);
                c.setFixedLengthStreamingMode(data.length);
                try (OutputStream os = c.getOutputStream()) {
                    os.write(data);
                }
                int code = c.getResponseCode();
                if (code == 200) return model;
                ApiError e = parseError(code, Gemini.read(c.getErrorStream()));
                if (attempt == 0 && e.modelMissing()) {
                    String newer = newest(key, family);
                    if (newer != null && !newer.equals(model)) { model = newer; continue; }
                }
                throw e;
            } catch (JSONException e) {
                throw new IllegalStateException(e);
            } finally {
                c.disconnect();
            }
        }
        throw new IOException("Claude did not answer.");
    }

    /** Newest model ID in a family (haiku / sonnet / opus) that this key can use, or null. */
    static String newest(String key, String family) {
        String fam = family == null || family.isEmpty() ? "sonnet" : family;
        HttpURLConnection c = null;
        try {
            c = open(URL_MODELS + "?limit=100", key);
            if (c.getResponseCode() != 200) return null;
            JSONArray data = new JSONObject(Gemini.read(c.getInputStream())).optJSONArray("data");
            if (data == null) return null;
            List<String> ids = new ArrayList<>();
            for (int i = 0; i < data.length(); i++) {
                JSONObject m = data.getJSONObject(i);
                String id = m.optString("id");
                String line = m.optString("line", "");
                if (fam.equals(line) || id.contains("-" + fam)) ids.add(id);
            }
            return ids.isEmpty() ? null : ids.get(0);   // the API lists newest first
        } catch (IOException | JSONException e) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    static ApiError parseError(int code, String resp) {
        String msg = "HTTP " + code, type = "";
        try {
            JSONObject e = new JSONObject(resp).getJSONObject("error");
            msg = e.optString("message", msg);
            type = e.optString("type", "");
        } catch (JSONException ignored) {
            // not JSON
        }
        return new ApiError(code, type, msg);
    }

    /** A message a student can act on. */
    static String friendly(Throwable e) {
        if (e instanceof UnknownHostException) return "No internet. Turn on mobile data or Wi-Fi and try again.";
        if (e instanceof SocketTimeoutException) return "The internet is too slow right now. Please try again.";
        if (e instanceof ApiError) {
            ApiError a = (ApiError) e;
            if (a.noCredit()) return "Your Claude account has no credit left. Add credit at console.anthropic.com "
                    + "→ Billing, or switch to Gemini (free) in ⚙ Settings.";
            if (a.code == 401) return "Your Claude key is not correct. Open ⚙ Settings and paste the key again.";
            if (a.code == 403) return "This Claude key is not allowed to do this (" + a.getMessage() + ").";
            if (a.code == 429) return "Too many questions too fast for your Claude key. Wait a minute and try again.";
            if (a.code == 529 || a.code >= 500) return "Claude's servers are busy. Please try again in a few seconds.";
            return a.getMessage();
        }
        return Gemini.friendly(e);
    }

    /**
     * A request that failed or was stopped after the AI started writing is still billed for what it read and wrote:
     * count it too (output estimated from the text received when the stream ended early).
     */
    private static void charge(Store store, String ai, String model, StringBuilder got, int requestChars) {
        long[] t = Saver.LAST.get();
        Saver.LAST.remove();
        if (t == null && got.length() == 0) return;          // refused before it started: not billed
        if (t == null) t = new long[]{requestChars / 4, 0, 0, 0};
        t[3] = Math.max(t[3], got.length() / 3);
        store.addUsage(ai, model, t, false);
    }
}