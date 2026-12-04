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
            JSONArray conv = new JSONArray().put(new JSONObject().put("role", "user").put("parts", new JSONArray()
                    .put(new JSONObject().put("inlineData", new JSONObject().put("mimeType", "audio/wav")
                            .put("data", Base64.encodeToString(wav, Base64.NO_WRAP))))
                    .put(new JSONObject().put("text", "Write down what is said in this recording."))));
            try {
                String[] r = Gemini.answer(store, system(english, subject), conv, new Gemini.Call(), s -> { });
                return clean(r[0]);
            } catch (Gemini.ApiError e) {
                if ("EMPTY".equals(e.status) || String.valueOf(e.getMessage()).contains("empty")) return "";
                if (!store.has("openai")) throw e;
            }
        }
        if (store.has("openai")) return clean(openai(store, wav, english, subject));
        throw new IOException("Add a Gemini (free) or ChatGPT key for voice typing.");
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
