package com.shivarghya.physics;

import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Writes down what the student said in a recording from {@link Voice}. Gemini (free key) listens to the audio
 * itself, so it understands English, Bengali and Hindi mixed in one sentence and writes science words and formulas
 * properly (H₂O, x², ΔH, 10⁻³). Without a Gemini key, OpenAI's transcription model does it.
 */
final class Listen {
    private Listen() {}

    static String system(boolean english, String subject) {
        return "You are the speech-to-text engine of a student's " + subject + " study app (West Bengal, India). Write down "
                + "exactly what the student says in the recording — nothing else: no answer, no comment, no quotation "
                + "marks, no labels.\n"
                + (english
                ? "The student may speak English, Bengali or Hindi, or mix them: write it all in clear, grammatically correct "
                + "English with the same meaning (translate the Bengali or Hindi parts).\n"
                : "The student may speak English, Bengali or Hindi, or mix them: write English words in English, Bengali speech "
                + "in Bengali script (বাংলা) and Hindi in Devanagari, exactly as spoken.\n")
                + "Write subject words, names, symbols, formulas and numbers in standard English notation, as in a textbook: "
                + "\"H two O\" → H₂O, \"x square\" → x², \"root two\" → √2, \"delta H\" → ΔH, \"ten to the power minus three\" → "
                + "10⁻³, \"k equals\" → k =, \"sin theta\" → sin θ, \"d y by d x\" → dy/dx. Correct obvious mishearings of "
                + "subject terms (e.g. \"lanthanide contraction\", \"Nernst equation\"). Add normal punctuation and a question "
                + "mark for questions. If nobody speaks, reply with nothing.";
    }

    static String transcribe(Store store, byte[] wav, boolean english, String subject) throws Exception {
        if (store.has("gemini")) {
            try {
                return clean(gemini(store, wav, system(english, subject)));
            } catch (Gemini.ApiError e) {
                if (!store.has("openai")) throw e;
            }
        }
        if (store.has("openai")) return clean(openai(store, wav, english, subject));
        throw new IOException("Add a Gemini (free) or ChatGPT key for voice typing.");
    }

    // ------------------------------------------------------------------ fast Gemini: light model, no thinking

    private static final String BASE = "https://generativelanguage.googleapis.com/v1beta/models/";
    /** Light, fast models first: writing down speech needs no big model and no "thinking". */
    private static final String[] FAST = {"gemini-flash-lite-latest", "gemini-2.5-flash-lite", "gemini-flash-latest", "gemini-2.5-flash"};
    private static volatile String fastModel;
    private static volatile boolean noThinkingConfig;

    /** Opens the connection to Google while the student is still speaking, so the real request starts at once. */
    static void warm(Store store) {
        if (!store.has("gemini")) return;
        new Thread(() -> {
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(BASE.substring(0, BASE.length() - 1) + "?pageSize=1").openConnection();
                c.setConnectTimeout(8000);
                c.setReadTimeout(8000);
                c.setRequestProperty("x-goog-api-key", store.key());
                int code = c.getResponseCode();
                Gemini.read(code == 200 ? c.getInputStream() : c.getErrorStream());   // read it all: the connection is kept for reuse
            } catch (IOException | RuntimeException ignored) {
                // only a head start
            }
        }, "warm").start();
    }

    private static String gemini(Store store, byte[] wav, String sys) throws Exception {
        java.util.List<String> order = new java.util.ArrayList<>();
        if (fastModel != null) order.add(fastModel);
        for (String m : FAST) if (!order.contains(m)) order.add(m);
        Gemini.ApiError last = null;
        for (String m : order) {
            try {
                String t = once(store, m, wav, sys, !noThinkingConfig);
                fastModel = m;
                store.addUsage("gemini", m, null);
                return t;
            } catch (Gemini.ApiError e) {
                String msg = String.valueOf(e.getMessage()).toLowerCase(java.util.Locale.ROOT);
                if (e.code == 400 && msg.contains("think") && !noThinkingConfig) {
                    noThinkingConfig = true;                       // this model has no thinking switch: ask again plainly
                    try {
                        String t = once(store, m, wav, sys, false);
                        fastModel = m;
                        return t;
                    } catch (Gemini.ApiError e2) {
                        last = e2;
                        if (!e2.tryAnotherModel()) throw e2;
                        continue;
                    }
                }
                last = e;
                if (!e.tryAnotherModel()) throw e;
            }
        }
        throw last != null ? last : new IOException("Voice typing is not available right now.");
    }

    private static String once(Store store, String model, byte[] wav, String sys, boolean noThinking) throws Exception {
        JSONObject gen = new JSONObject().put("temperature", 0).put("maxOutputTokens", 1500);
        if (noThinking) gen.put("thinkingConfig", new JSONObject().put("thinkingBudget", 0));
        JSONObject body = new JSONObject()
                .put("systemInstruction", new JSONObject().put("parts", new JSONArray().put(new JSONObject().put("text", sys))))
                .put("contents", new JSONArray().put(new JSONObject().put("role", "user").put("parts", new JSONArray()
                        .put(new JSONObject().put("inlineData", new JSONObject().put("mimeType", "audio/wav")
                                .put("data", Base64.encodeToString(wav, Base64.NO_WRAP))))
                        .put(new JSONObject().put("text", "Write down what is said in this recording.")))))
                .put("generationConfig", gen);
        HttpURLConnection c = (HttpURLConnection) new URL(BASE + model + ":generateContent").openConnection();
        try {
            c.setConnectTimeout(15000);
            c.setReadTimeout(60000);
            c.setDoOutput(true);
            c.setRequestMethod("POST");
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            c.setRequestProperty("x-goog-api-key", store.key());
            byte[] data = body.toString().getBytes(StandardCharsets.UTF_8);
            c.setFixedLengthStreamingMode(data.length);
            try (OutputStream os = c.getOutputStream()) {
                os.write(data);
            }
            int code = c.getResponseCode();
            if (code != 200) throw Gemini.parseError(code, Gemini.read(c.getErrorStream()));
            JSONObject r = new JSONObject(Gemini.read(c.getInputStream()));
            JSONArray cands = r.optJSONArray("candidates");
            StringBuilder sb = new StringBuilder();
            JSONObject content = cands == null || cands.length() == 0 ? null : cands.getJSONObject(0).optJSONObject("content");
            JSONArray parts = content == null ? null : content.optJSONArray("parts");
            if (parts != null) for (int i = 0; i < parts.length(); i++) {
                JSONObject pt = parts.getJSONObject(i);
                if (!pt.optBoolean("thought", false)) sb.append(pt.optString("text", ""));
            }
            return sb.toString();
        } finally {
            c.disconnect();
        }
    }

    /** Takes away anything that is not the words themselves. */
    static String clean(String s) {
        if (s == null) return "";
        String t = s.trim().replaceAll("^```[a-z]*\\s*|\\s*```$", "").trim();
        t = t.replaceAll("(?i)^(transcript(ion)?|text|student)\\s*:\\s*", "");
        if (t.length() > 1 && (t.startsWith("\"") && t.endsWith("\"") || t.startsWith("“") && t.endsWith("”"))) {
            t = t.substring(1, t.length() - 1).trim();
        }
        return t;
    }

    private static String openai(Store store, byte[] wav, boolean english, String subject) throws IOException {
        String[] models = english ? new String[]{"whisper-1"} : new String[]{"gpt-4o-mini-transcribe", "whisper-1"};
        String url = english ? "https://api.openai.com/v1/audio/translations" : "https://api.openai.com/v1/audio/transcriptions";
        String hint = subject + " class. Formulas like H₂O, x², ΔH, 10⁻³. English, Bengali or Hindi.";
        IOException last = null;
        for (String model : models) {
            try {
                return post(store.openaiKey(), url, model, wav, hint);
            } catch (OpenAI.ApiError e) {
                last = e;
                if (!e.modelMissing() && e.code != 400) throw e;
            }
        }
        throw last != null ? last : new IOException("Voice typing is not available.");
    }

    private static String post(String key, String url, String model, byte[] wav, String hint) throws IOException {
        String b = "----voice" + System.nanoTime();
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(20000);
            c.setReadTimeout(90000);
            c.setDoOutput(true);
            c.setRequestMethod("POST");
            c.setRequestProperty("Authorization", "Bearer " + key);
            c.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + b);
            try (OutputStream os = c.getOutputStream()) {
                field(os, b, "model", model);
                field(os, b, "response_format", "text");
                field(os, b, "prompt", hint);
                os.write(("--" + b + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"speech.wav\"\r\n"
                        + "Content-Type: audio/wav\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                os.write(wav);
                os.write(("\r\n--" + b + "--\r\n").getBytes(StandardCharsets.UTF_8));
            }
            int code = c.getResponseCode();
            if (code != 200) throw OpenAI.parseError(code, Gemini.read(c.getErrorStream()));
            return Gemini.read(c.getInputStream());
        } finally {
            c.disconnect();
        }
    }

    private static void field(OutputStream os, String b, String name, String value) throws IOException {
        os.write(("--" + b + "\r\nContent-Disposition: form-data; name=\"" + name + "\"\r\n\r\n" + value + "\r\n")
                .getBytes(StandardCharsets.UTF_8));
    }
}
