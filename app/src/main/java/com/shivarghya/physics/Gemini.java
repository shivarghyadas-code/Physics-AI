package com.shivarghya.physics;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Talks to Google's Gemini API (free key from aistudio.google.com) and streams the answer back. */
final class Gemini {
    private Gemini() {}

    private static final String BASE = "https://generativelanguage.googleapis.com/v1beta/";

    /**
     * Tried in order. "gemini-flash-latest" always points at Google's newest Flash model, so the app keeps
     * working when Google retires old names. The rest are fallbacks (also used when one model's free quota
     * runs out). If all fail, the app asks Google which models this key can use.
     */
    static final String[] MODELS = {
            "gemini-flash-latest",
            "gemini-3.8-flash",
            "gemini-3.6-flash",
            "gemini-3.5-flash",
            "gemini-2.5-flash",
            "gemini-3.5-flash-lite",
            "gemini-flash-lite-latest",
            "gemini-2.5-flash-lite",
    };

    interface Listener {
        /** Called with the whole answer so far, each time more arrives. */
        void onText(String soFar);
    }

    /** Lets the Stop button cut the connection. */
    static final class Call {
        volatile boolean cancelled;
        volatile HttpURLConnection conn;
        /** In team mode each AI has its own call; stopping this one stops them all. */
        final java.util.List<Call> kids = new java.util.concurrent.CopyOnWriteArrayList<>();
        Call kid() {
            Call k = new Call();
            kids.add(k);
            if (cancelled) k.cancel();
            return k;
        }
        void cancel() {
            cancelled = true;
            HttpURLConnection c = conn;
            if (c != null) try { c.disconnect(); } catch (Exception ignored) { }
            for (Call k : kids) k.cancel();
        }
    }

    static final class Cancelled extends IOException {
        Cancelled() { super("Stopped"); }
    }

    static final class ApiError extends IOException {
        final int code;
        final String status;
        ApiError(int code, String status, String message) {
            super(message);
            this.code = code;
            this.status = status == null ? "" : status;
        }
        boolean badKey() {
            String m = String.valueOf(getMessage()).toLowerCase(Locale.ROOT);
            return (code == 400 && (m.contains("api key") || status.equals("API_KEY_INVALID")))
                    || code == 401 || m.contains("api_key_invalid");
        }
        boolean modelProblem() {
            String m = String.valueOf(getMessage()).toLowerCase(Locale.ROOT);
            return code == 404 || status.equals("NOT_FOUND")
                    || (code == 400 && (m.contains("not found") || m.contains("not supported")
                    || m.contains("is not available") || m.contains("deprecated")));
        }
        boolean tryAnotherModel() {
            return modelProblem() || code == 429 || code == 403 || code >= 500;
        }
    }

    // ------------------------------------------------------------------ streaming answer

    /**
     * @param contents the conversation (Gemini "contents" array)
     * @return the full answer text and the model that wrote it: {text, model}
     */
    static String[] answer(Store store, String system, JSONArray contents, Call call, Listener l) throws IOException {
        JSONObject body;
        try {
            body = new JSONObject()
                    .put("systemInstruction", new JSONObject().put("parts",
                            new JSONArray().put(new JSONObject().put("text", Saver.join(system)))))
                    .put("contents", contents)
                    .put("generationConfig", new JSONObject().put("temperature", 0.4));
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }

        List<String> models = new ArrayList<>();
        String saved = store.model();
        if (saved != null && !saved.isEmpty()) models.add(saved);
        for (String m : MODELS) if (!models.contains(m)) models.add(m);

        IOException last = null;
        boolean discovered = false;
        for (int i = 0; i < models.size(); i++) {
            if (call.cancelled) throw new Cancelled();
            String m = models.get(i);
            StringBuilder got = new StringBuilder();
            try {
                stream(store.key(), m, body, call, got, l);
                store.setModel(m);
                store.addUsage("gemini", m, Saver.LAST.get());
                Saver.LAST.remove();
                return new String[]{got.toString(), m};
            } catch (ApiError e) {
                last = e;
                // Once part of the answer has arrived, don't silently restart with another model.
                if (got.length() > 0 || e.badKey() || !e.tryAnotherModel()) throw e;
                if (e.modelProblem() && m.equals(saved)) store.setModel(null);
            } catch (IOException e) {
                if (call.cancelled) throw new Cancelled();
                throw e;
            }
            if (i == models.size() - 1 && !discovered) {
                discovered = true;
                try {
                    for (String d : discover(store.key())) if (!models.contains(d)) models.add(d);
                } catch (IOException ignored) {
                    // keep the error from the last real attempt
                }
            }
        }
        throw last != null ? last : new IOException("No AI model is available right now.");
    }

    private static void stream(String key, String model, JSONObject body, Call call, StringBuilder out,
                               Listener l) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(BASE + "models/" + model
                + ":streamGenerateContent?alt=sse").openConnection();
        call.conn = c;
        try {
            c.setRequestMethod("POST");
            c.setConnectTimeout(20000);
            c.setReadTimeout(150000);   // "thinking" can take a while before the first words
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            c.setRequestProperty("x-goog-api-key", key);
            byte[] data = body.toString().getBytes(StandardCharsets.UTF_8);
            c.setFixedLengthStreamingMode(data.length);
            try (OutputStream os = c.getOutputStream()) {
                os.write(data);
            }
            int code = c.getResponseCode();
            if (code != 200) throw parseError(code, read(c.getErrorStream()));

            String finish = "";
            try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) {
                    if (call.cancelled) throw new Cancelled();
                    if (!line.startsWith("data:")) continue;
                    String json = line.substring(5).trim();
                    if (json.isEmpty()) continue;
                    if (json.contains("usageMetadata")) {
                        try {
                            JSONObject um = new JSONObject(json).optJSONObject("usageMetadata");
                            if (um != null) Saver.LAST.set(new long[]{um.optLong("promptTokenCount"), 0, 0,
                                    um.optLong("candidatesTokenCount") + um.optLong("thoughtsTokenCount")});
                        } catch (JSONException ignored) { }
                    }
                    String[] piece = parseChunk(json);
                    if (!piece[1].isEmpty()) finish = piece[1];
                    if (!piece[0].isEmpty()) {
                        out.append(piece[0]);
                        l.onText(out.toString());
                    }
                }
            }
            if (out.length() == 0) {
                throw new ApiError(200, "EMPTY", "SAFETY".equals(finish) || "PROHIBITED_CONTENT".equals(finish)
                        ? "The AI would not answer this. Try asking in a different way."
                        : "The AI sent an empty answer. Please try again.");
            }
            if ("MAX_TOKENS".equals(finish)) out.append("\n\n*(The answer was too long and got cut off. Ask \"continue\".)*");
        } finally {
            call.conn = null;
            c.disconnect();
        }
    }

    /** One SSE chunk -> {text, finishReason}. Skips the model's hidden "thoughts". */
    static String[] parseChunk(String json) throws IOException {
        try {
            JSONObject o = new JSONObject(json);
            if (o.has("error")) throw parseError(500, json);
            JSONArray cands = o.optJSONArray("candidates");
            if (cands == null || cands.length() == 0) return new String[]{"", ""};
            JSONObject cand = cands.getJSONObject(0);
            StringBuilder sb = new StringBuilder();
            JSONObject content = cand.optJSONObject("content");
            JSONArray parts = content == null ? null : content.optJSONArray("parts");
            if (parts != null) {
                for (int i = 0; i < parts.length(); i++) {
                    JSONObject p = parts.getJSONObject(i);
                    if (p.optBoolean("thought", false)) continue;
                    sb.append(p.optString("text", ""));
                }
            }
            return new String[]{sb.toString(), cand.optString("finishReason", "")};
        } catch (JSONException e) {
            return new String[]{"", ""};
        }
    }

    // ------------------------------------------------------------------ key test

    /** Small request to check that the key works. Returns the model that answered. */
    static String test(Store store, String key) throws IOException {
        JSONObject body;
        try {
            body = new JSONObject().put("contents", new JSONArray().put(new JSONObject().put("role", "user")
                    .put("parts", new JSONArray().put(new JSONObject().put("text", "Reply with just: OK")))));
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        IOException last = null;
        for (String m : MODELS) {
            HttpURLConnection c = (HttpURLConnection) new URL(BASE + "models/" + m + ":generateContent").openConnection();
            try {
                c.setRequestMethod("POST");
                c.setConnectTimeout(15000);
                c.setReadTimeout(60000);
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                c.setRequestProperty("x-goog-api-key", key);
                byte[] data = body.toString().getBytes(StandardCharsets.UTF_8);
                c.setFixedLengthStreamingMode(data.length);
                try (OutputStream os = c.getOutputStream()) {
                    os.write(data);
                }
                int code = c.getResponseCode();
                if (code == 200) {
                    store.setModel(m);
                    return m;
                }
                ApiError e = parseError(code, read(c.getErrorStream()));
                last = e;
                if (e.badKey() || !e.tryAnotherModel()) throw e;
            } finally {
                c.disconnect();
            }
        }
        throw last != null ? last : new IOException("No AI model answered.");
    }

    // ------------------------------------------------------------------ errors

    static ApiError parseError(int code, String resp) {
        String msg = "HTTP " + code, status = "";
        try {
            JSONObject e = new JSONObject(resp).getJSONObject("error");
            msg = e.optString("message", msg);
            status = e.optString("status", "");
            code = e.optInt("code", code);
            JSONArray det = e.optJSONArray("details");
            if (det != null) {
                for (int i = 0; i < det.length(); i++) {
                    String reason = det.getJSONObject(i).optString("reason", "");
                    if (reason.equals("API_KEY_INVALID")) status = reason;
                }
            }
        } catch (JSONException ignored) {
            // not JSON
        }
        return new ApiError(code, status, msg);
    }

    /** A message a student can act on. */
    static String friendly(Throwable e) {
        if (e instanceof UnknownHostException) return "No internet. Turn on mobile data or Wi-Fi and try again.";
        if (e instanceof SocketTimeoutException) return "The internet is too slow right now. Please try again.";
        if (e instanceof ApiError) {
            ApiError a = (ApiError) e;
            if (a.badKey()) return "Your Gemini key is not correct. Open ⚙ Settings and paste the key again.";
            if (a.code == 429) return "The free limit is used up for now. Wait a minute and try again "
                    + "(the free key allows only a certain number of questions per minute and per day).";
            if (a.code == 403) return "Google blocked this key (" + a.getMessage() + "). Make a new key at "
                    + "aistudio.google.com and paste it in ⚙ Settings.";
            if (a.code >= 500) return "Google's AI server is busy. Please try again in a few seconds.";
            return a.getMessage();
        }
        String m = e.getMessage();
        return m == null || m.isEmpty() ? "Something went wrong. Please try again." : m;
    }

    // ------------------------------------------------------------------ model discovery

    private static final Pattern VERSION = Pattern.compile("gemini-(\\d+(?:\\.\\d+)?)");

    /** Asks Google which Flash models this key can use, best first. */
    static List<String> discover(String key) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(BASE + "models?pageSize=1000").openConnection();
        List<String> out = new ArrayList<>();
        try {
            c.setConnectTimeout(15000);
            c.setReadTimeout(30000);
            c.setRequestProperty("x-goog-api-key", key);
            int code = c.getResponseCode();
            String resp = read(code >= 400 ? c.getErrorStream() : c.getInputStream());
            if (code != 200) throw parseError(code, resp);
            JSONArray arr = new JSONObject(resp).optJSONArray("models");
            if (arr == null) return out;
            List<String[]> found = new ArrayList<>();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject m = arr.getJSONObject(i);
                String name = m.optString("name", "").replace("models/", "");
                String low = name.toLowerCase(Locale.ROOT);
                JSONArray methods = m.optJSONArray("supportedGenerationMethods");
                boolean gen = false;
                if (methods != null) for (int k = 0; k < methods.length(); k++)
                    if ("generateContent".equals(methods.optString(k))) gen = true;
                if (!gen || !low.contains("flash")) continue;
                if (low.contains("tts") || low.contains("live") || low.contains("image") || low.contains("embed")
                        || low.contains("audio") || low.contains("transcribe") || low.contains("translate")
                        || low.contains("robotics") || low.contains("computer")) continue;
                double v = 0;
                Matcher mt = VERSION.matcher(low);
                if (mt.find()) try { v = Double.parseDouble(mt.group(1)); } catch (NumberFormatException ignored) { }
                double score = (low.contains("lite") ? 1000 : 0) + (low.contains("preview") || low.contains("exp") ? 500 : 0) - v * 10;
                found.add(new String[]{name, String.valueOf(score)});
            }
            Collections.sort(found, (x, y) -> Double.compare(Double.parseDouble(x[1]), Double.parseDouble(y[1])));
            for (String[] f : found) out.add(f[0]);
            return out;
        } catch (JSONException e) {
            return out;
        } finally {
            c.disconnect();
        }
    }

    static String read(InputStream in) throws IOException {
        if (in == null) return "";
        try (InputStream is = in) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) bo.write(buf, 0, n);
            return bo.toString("UTF-8");
        }
    }
}
