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
import java.util.Locale;
import java.util.regex.Pattern;

/** Talks to OpenAI's API (the AI behind ChatGPT; paid key from platform.openai.com) and streams the answer back. */
final class OpenAI {
    private OpenAI() {}

    private static final String URL_CHAT = "https://api.openai.com/v1/chat/completions";
    private static final String URL_MODELS = "https://api.openai.com/v1/models";
    private static final int MAX_TOKENS = 16000;

    /**
     * Setting value -> model ID (December 2026). OpenAI renames models often: if a name is retired, the app asks
     * OpenAI for the newest model of the same kind that this key can use.
     */
    static String modelFor(String choice) {
        switch (choice == null ? "" : choice) {
            case "lite": return "gpt-6-luna";
            case "fast": return "gpt-6.1-terra";
            case "best": return "gpt-6.2-astra";
            default: return "gpt-6.2-sol";
        }
    }

    private static String family(String choice) {
        switch (choice == null ? "" : choice) {
            case "lite": return "luna";
            case "fast": return "terra";
            case "best": return "astra";
            default: return "sol";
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
        boolean modelMissing() {
            return code == 404 || "model_not_found".equals(type)
                    || String.valueOf(getMessage()).toLowerCase(Locale.ROOT).contains("does not exist");
        }
        boolean noCredit() { return "insufficient_quota".equals(type); }
    }

    // ------------------------------------------------------------------ answer

    /** @param contents the conversation in Gemini's format; converted here. Returns {text, model}. */
    static String[] answer(Store store, String system, JSONArray contents, Gemini.Call call, Gemini.Listener l)
            throws IOException {
        JSONObject body;
        try {
            JSONArray msgs = new JSONArray().put(new JSONObject().put("role", "system").put("content", Saver.join(system)));
            JSONArray conv = convert(contents);
            for (int i = 0; i < conv.length(); i++) msgs.put(conv.get(i));
            body = new JSONObject()
                    .put("messages", msgs)
                    .put("max_completion_tokens", room(store))
                    .put("stream", true)
                    .put("stream_options", new JSONObject().put("include_usage", true));
            String eff = store.effort.get();
            if (eff != null && store.noEffort == null) body.put("reasoning_effort", eff);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        String choice = store.get("omodel");
        String key = store.openaiKey();
        String model = store.openaiModel(choice);
        StringBuilder got = new StringBuilder();
        boolean ok = false;
        try {
        try {
            body.put("model", model);
            try {
                stream(key, body, call, got, l);
            } catch (ApiError e) {
                // a model that does not take a thinking effort: ask again without it, and remember
                if (got.length() > 0 || e.code != 400 || !String.valueOf(e.getMessage()).contains("reasoning")) throw e;
                store.noEffort = Boolean.TRUE;
                body.remove("reasoning_effort");
                stream(key, body, call, got, l);
            }
        } catch (ApiError e) {
            if (!e.modelMissing() || got.length() > 0) throw e;
            String newer = newest(key, choice);
            if (newer == null || newer.equals(model)) throw e;
            model = newer;
            store.setOpenaiModel(choice, newer);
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
            if (!ok) charge(store, "openai", model, got, body.toString().length());
        }
        store.addUsage("openai", model, Saver.LAST.get());
        Saver.LAST.remove();
        return new String[]{got.toString(), model};
    }

    /** Room for thinking and the answer: the saver's cap plus thinking room for the effort, else the full 16,000. */
    private static int room(Store store) {
        Integer cap = store.cap.get();
        if (cap == null) return MAX_TOKENS;
        String eff = store.effort.get();
        int think = "low".equals(eff) ? 3000 : "medium".equals(eff) ? 8000 : 16000;
        return Math.min(32000, cap + think);
    }

    /** Gemini {role:user|model, parts:[{text}|{inlineData}]} -> OpenAI {role:user|assistant, content:[...]} */
    static JSONArray convert(JSONArray contents) throws JSONException {
        JSONArray out = new JSONArray();
        for (int i = 0; i < contents.length(); i++) {
            JSONObject c = contents.getJSONObject(i);
            boolean user = !"model".equals(c.optString("role"));
            JSONArray parts = c.getJSONArray("parts"), blocks = new JSONArray();
            StringBuilder plain = new StringBuilder();
            for (int k = 0; k < parts.length(); k++) {
                JSONObject p = parts.getJSONObject(k);
                JSONObject img = p.optJSONObject("inlineData");
                if (img != null) {
                    if (!user) continue;   // only the student's messages can carry pictures
                    blocks.put(new JSONObject().put("type", "image_url").put("image_url", new JSONObject()
                            .put("url", "data:" + img.optString("mimeType", "image/jpeg") + ";base64," + img.getString("data"))
                            .put("detail", "high")));
                } else if (!p.optString("text").trim().isEmpty()) {
                    blocks.put(new JSONObject().put("type", "text").put("text", p.getString("text")));
                    if (plain.length() > 0) plain.append("\n\n");
                    plain.append(p.getString("text"));
                }
            }
            if (blocks.length() == 0) continue;
            out.put(new JSONObject().put("role", user ? "user" : "assistant")
                    .put("content", user ? blocks : plain.toString()));
        }
        return out;
    }

    private static HttpURLConnection open(String url, String key) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(20000);
        c.setReadTimeout(240000);   // the strongest models can think for a few minutes before writing
        c.setRequestProperty("Authorization", "Bearer " + key);
        c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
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
        HttpURLConnection c = open(URL_CHAT, key);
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

            String finish = "", refusal = "";
            try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) {
                    if (call.cancelled) throw new Gemini.Cancelled();
                    if (!line.startsWith("data:")) continue;
                    String json = line.substring(5).trim();
                    if (json.isEmpty() || "[DONE]".equals(json)) continue;
                    JSONObject ev;
                    try {
                        ev = new JSONObject(json);
                    } catch (JSONException e) {
                        continue;
                    }
                    JSONObject err = ev.optJSONObject("error");
                    if (err != null) {
                        throw new ApiError(500, err.optString("type", err.optString("code")),
                                err.optString("message", "ChatGPT stopped with an error."));
                    }
                    JSONObject u = ev.optJSONObject("usage");
                    if (u != null) {
                        JSONObject det = u.optJSONObject("prompt_tokens_details");
                        long cached = det == null ? 0 : det.optLong("cached_tokens");
                        Saver.LAST.set(new long[]{Math.max(0, u.optLong("prompt_tokens") - cached), cached, 0, u.optLong("completion_tokens")});
                    }
                    JSONArray choices = ev.optJSONArray("choices");
                    if (choices == null || choices.length() == 0) continue;
                    JSONObject ch = choices.optJSONObject(0);
                    JSONObject d = ch.optJSONObject("delta");
                    if (d != null) {
                        String t = d.optString("content", "");
                        if (!d.isNull("content") && !t.isEmpty()) {
                            out.append(t);
                            l.onText(out.toString());
                        }
                        if (!d.isNull("refusal")) refusal += d.optString("refusal", "");
                    }
                    if (!ch.isNull("finish_reason")) finish = ch.optString("finish_reason");
                }
            }
            if (out.length() == 0) {
                throw new ApiError(200, "empty", !refusal.isEmpty() || "content_filter".equals(finish)
                        ? "ChatGPT would not answer this. Try asking in a different way."
                        : "length".equals(finish)
                        ? "ChatGPT used up its thinking time before writing an answer. Ask again, or pick a faster model."
                        : "ChatGPT sent an empty answer. Please try again.");
            }
            if ("length".equals(finish)) out.append("\n\n*(The answer was too long and got cut off. Ask \"continue\".)*");
        } finally {
            call.conn = null;
            c.disconnect();
        }
    }

    // ------------------------------------------------------------------ key test, model list

    /** Small request to check the key. Returns the model that answered. */
    static String test(Store store, String key) throws IOException {
        String choice = store.get("omodel");
        String model = store.openaiModel(choice);
        for (int attempt = 0; attempt < 2; attempt++) {
            HttpURLConnection c = open(URL_CHAT, key);
            try {
                c.setRequestMethod("POST");
                c.setDoOutput(true);
                byte[] data = new JSONObject().put("model", model).put("max_completion_tokens", 400)
                        .put("messages", new JSONArray().put(new JSONObject().put("role", "user")
                                .put("content", "Reply with just: OK"))).toString().getBytes(StandardCharsets.UTF_8);
                c.setFixedLengthStreamingMode(data.length);
                try (OutputStream os = c.getOutputStream()) {
                    os.write(data);
                }
                int code = c.getResponseCode();
                if (code == 200) {
                    store.setOpenaiModel(choice, model);
                    return model;
                }
                ApiError e = parseError(code, Gemini.read(c.getErrorStream()));
                if (attempt == 0 && e.modelMissing()) {
                    String newer = newest(key, choice);
                    if (newer != null && !newer.equals(model)) { model = newer; continue; }
                }
                throw e;
            } catch (JSONException e) {
                throw new IllegalStateException(e);
            } finally {
                c.disconnect();
            }
        }
        throw new IOException("ChatGPT did not answer.");
    }

    /** Newest general model of a kind (terra / sol / astra) that this key can use, or null. */
    static String newest(String key, String choice) {
        Pattern want = Pattern.compile("gpt-[0-9]+(\\.[0-9]+)?-" + family(choice));
        Pattern anyMain = Pattern.compile("gpt-[0-9]+(\\.[0-9]+)?");   // e.g. gpt-5.5, if the kinds were renamed
        HttpURLConnection c = null;
        try {
            c = open(URL_MODELS, key);
            if (c.getResponseCode() != 200) return null;
            JSONArray data = new JSONObject(Gemini.read(c.getInputStream())).optJSONArray("data");
            if (data == null) return null;
            String best = null, bestMain = null;
            long bestT = -1, bestMainT = -1;
            for (int i = 0; i < data.length(); i++) {
                JSONObject m = data.getJSONObject(i);
                String id = m.optString("id");
                long t = m.optLong("created");
                if (want.matcher(id).matches() && t > bestT) { best = id; bestT = t; }
                if (anyMain.matcher(id).matches() && t > bestMainT) { bestMain = id; bestMainT = t; }
            }
            return best != null ? best : bestMain;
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
            type = e.isNull("code") ? e.optString("type", "") : e.optString("code", e.optString("type", ""));
        } catch (JSONException ignored) {
            // not JSON
        }
        return new ApiError(code, type, msg);
    }

    /** A message a student can act on. */
    static String friendly(Throwable e) {
        if (e instanceof UnknownHostException) return "No internet. Turn on mobile data or Wi-Fi and try again.";
        if (e instanceof SocketTimeoutException) return "ChatGPT took too long. Please try again.";
        if (e instanceof ApiError) {
            ApiError a = (ApiError) e;
            if (a.noCredit()) return "Your OpenAI account has no credit left. Add credit at platform.openai.com "
                    + "→ Billing. (A ChatGPT Plus subscription does not include API credit.)";
            if (a.code == 401) return "Your ChatGPT (OpenAI) key is not correct. Open ⚙ Settings and paste the key again.";
            if (a.code == 403) return "This OpenAI key is not allowed to do this (" + a.getMessage() + ").";
            if (a.code == 429) return "Too many questions too fast for your OpenAI key. Wait a minute and try again.";
            if (a.code >= 500) return "ChatGPT's servers are busy. Please try again in a few seconds.";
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