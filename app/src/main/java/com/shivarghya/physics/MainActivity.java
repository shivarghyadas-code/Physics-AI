package com.shivarghya.physics;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.speech.RecognizerIntent;
import android.util.Base64;
import android.view.View;
import android.view.Window;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The whole screen is a local web page (assets/index.html) so that formulas and diagrams look right.
 * This class is the bridge: Gemini calls, photos, voice, and saving chats on the phone.
 */
public final class MainActivity extends Activity {
    private static final int REQ_CAMERA = 1, REQ_GALLERY = 2, REQ_VOICE = 3;
    private static final int MAX_TURNS = 24, MAX_PHOTOS_SENT = 3;

    private WebView web;
    private Store store;
    private Chats chats;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService work = Executors.newSingleThreadExecutor();
    private final ExecutorService photos = Executors.newSingleThreadExecutor();

    private volatile Gemini.Call current;
    private volatile boolean pageReady;
    private final List<String> queued = new ArrayList<>();
    private Intent incoming;

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        store = new Store(this);
        chats = new Chats(this);
        boolean dark = "dark".equals(store.get("theme"));

        web = new WebView(this);
        web.setBackgroundColor(dark ? 0xFF11121A : 0xFFF4F5FB);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setDomStorageEnabled(false);
        s.setSupportZoom(false);
        s.setTextZoom(100);
        s.setMediaPlaybackRequiresUserGesture(true);
        web.addJavascriptInterface(new Bridge(), "PA");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                String u = r.getUrl().toString();
                if (u.startsWith("file:///android_asset/")) return false;
                openLink(u);
                return true;
            }

            @Override
            public void onPageFinished(WebView v, String url) {
                pageReady = true;
                for (String js : queued) web.evaluateJavascript(js, null);
                queued.clear();
                if (incoming != null) { handleIncoming(incoming); incoming = null; }
            }
        });
        setContentView(web);
        bars(dark);
        incoming = getIntent();
        web.loadUrl("file:///android_asset/index.html");
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (pageReady) handleIncoming(intent); else incoming = intent;
    }

    /** Text or a photo shared to the app from another app (WhatsApp, Gallery, a PDF reader…). */
    private void handleIncoming(Intent i) {
        if (i == null) return;
        String a = i.getAction();
        if (Intent.ACTION_PROCESS_TEXT.equals(a)) {
            CharSequence t = i.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT);
            if (t != null) js("App.setInput(" + q(t.toString()) + ")");
        } else if (Intent.ACTION_SEND.equals(a)) {
            String type = i.getType();
            if (type != null && type.startsWith("image/")) {
                Uri u = i.getParcelableExtra(Intent.EXTRA_STREAM);
                if (u != null) loadPhoto(u);
            } else {
                String t = i.getStringExtra(Intent.EXTRA_TEXT);
                if (t != null) js("App.setInput(" + q(t) + ")");
            }
        }
    }

    // ------------------------------------------------------------------ helpers

    private static String q(String s) { return JSONObject.quote(s == null ? "" : s); }

    /** Run JavaScript on the page (waits until the page has loaded). */
    private void js(String code) {
        main.post(() -> {
            if (web == null) return;
            if (pageReady) web.evaluateJavascript(code, null); else queued.add(code);
        });
    }

    private void toast(String msg) { js("App.toast(" + q(msg) + ")"); }

    private void openLink(String u) {
        if (u == null || !u.startsWith("https://")) return;
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(u)));
        } catch (ActivityNotFoundException e) {
            toast("No browser found.");
        }
    }

    private void bars(boolean dark) {
        Window w = getWindow();
        int bg = dark ? 0xFF1B1D29 : 0xFFFFFFFF;
        w.setStatusBarColor(bg);
        w.setNavigationBarColor(bg);
        View d = w.getDecorView();
        int f = d.getSystemUiVisibility();
        int light = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        d.setSystemUiVisibility(dark ? (f & ~light) : (f | light));
    }

    private String version() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "";
        }
    }

    private File pendingPhoto() { return new File(getCacheDir(), "pending.jpg"); }
    private File pendingThumb() { return new File(getCacheDir(), "pending_t.jpg"); }

    private void clearPending() {
        //noinspection ResultOfMethodCallIgnored
        pendingPhoto().delete();
        //noinspection ResultOfMethodCallIgnored
        pendingThumb().delete();
    }

    private void loadPhoto(Uri uri) {
        photos.execute(() -> {
            try {
                byte[] t = Photos.prepare(getContentResolver(), uri, pendingPhoto(), pendingThumb());
                js("App.onAttach(" + q("data:image/jpeg;base64," + Base64.encodeToString(t, Base64.NO_WRAP)) + ")");
            } catch (Exception e) {
                clearPending();
                toast(e.getMessage() == null ? "Could not open that photo." : e.getMessage());
            } catch (OutOfMemoryError e) {
                clearPending();
                toast("That photo is too big. Try another one.");
            }
        });
    }

    // ------------------------------------------------------------------ asking Gemini

    private static final String[] MODES = {"ask", "board", "quiz", "check"};

    private static String validMode(String m) {
        for (String x : MODES) if (x.equals(m)) return m;
        return "ask";
    }

    /** Builds the conversation for Gemini from the saved chat. */
    private JSONArray contents(JSONObject chat) throws JSONException, IOException {
        JSONArray ms = chat.getJSONArray("messages");
        String id = chat.getString("id"), level = store.get("level");
        int start = Math.max(0, ms.length() - MAX_TURNS);
        // photos: only the most recent few are sent again, to keep it fast
        int photosLeft = MAX_PHOTOS_SENT;
        boolean[] sendPhoto = new boolean[ms.length()];
        for (int i = ms.length() - 1; i >= start; i--) {
            JSONObject m = ms.getJSONObject(i);
            if (!m.optString("img").isEmpty() && photosLeft > 0) { sendPhoto[i] = true; photosLeft--; }
        }

        JSONArray out = new JSONArray();
        String lastRole = "";
        JSONArray parts = null;
        for (int i = start; i < ms.length(); i++) {
            JSONObject m = ms.getJSONObject(i);
            if (m.optBoolean("error")) continue;
            String role = "model".equals(m.optString("role")) ? "model" : "user";
            if (out.length() == 0 && role.equals("model")) continue;   // must start with the student
            if (!role.equals(lastRole)) {
                parts = new JSONArray();
                out.put(new JSONObject().put("role", role).put("parts", parts));
                lastRole = role;
            }
            if (role.equals("user")) {
                String img = m.optString("img");
                if (!img.isEmpty()) {
                    File f = chats.image(id, img);
                    if (sendPhoto[i] && f != null) {
                        parts.put(new JSONObject().put("inlineData", new JSONObject().put("mimeType", "image/jpeg")
                                .put("data", Base64.encodeToString(Chats.readAll(f), Base64.NO_WRAP))));
                    } else {
                        parts.put(new JSONObject().put("text", "[The student sent a photo here earlier.]"));
                    }
                }
                String mode = m.optString("mode", "ask");
                String text = m.optString("text").trim();
                if (text.isEmpty()) {
                    text = "check".equals(mode) ? "Check my solution in the photo."
                            : "quiz".equals(mode) ? "Quiz me on the topic in the photo."
                            : "Solve or explain the physics question in the photo.";
                }
                String note = Tutor.modeNote(mode, m.optInt("marks"), level);
                parts.put(new JSONObject().put("text", note.isEmpty() ? text : text + "\n\n" + note));
            } else {
                String t = m.optString("text");
                if (m.optBoolean("second")) t = "(Second opinion, from another AI:)\n" + t;
                parts.put(new JSONObject().put("text", t));
            }
        }
        return out;
    }

    private static String aiName(String ai) { return "claude".equals(ai) ? "Claude" : "Gemini"; }

    /**
     * Gets an answer for the last question in the chat.
     * @param only "claude" / "gemini" to ask just that AI (second opinion), or null to follow the settings:
     *             in "both" mode the first AI answers and the other takes over if the first one fails.
     */
    private void answer(JSONObject chat, String only) {
        final String id = chat.optString("id");
        final Gemini.Call call = new Gemini.Call();
        current = call;
        final List<String> order = only != null ? java.util.Collections.singletonList(only) : store.order();
        final boolean second = only != null;
        js("App.onStart(" + q(id) + ")");
        work.execute(() -> {
            final long[] lastPush = {0};
            final String[] partial = {""};
            JSONObject reply = new JSONObject();
            StringBuilder notes = new StringBuilder();
            try {
                JSONObject forAi = chat;
                if (second) {
                    // the other AI sees the conversation up to the question, not the first AI's answer to it
                    forAi = new JSONObject(chat.toString());
                    JSONArray ms = forAi.getJSONArray("messages");
                    while (ms.length() > 0 && "model".equals(ms.getJSONObject(ms.length() - 1).optString("role"))) {
                        ms.remove(ms.length() - 1);
                    }
                }
                JSONArray conv = contents(forAi);
                String sys = Tutor.system(store.get("level"), store.get("lang"));
                Gemini.Listener l = soFar -> {
                    partial[0] = soFar;
                    long now = System.currentTimeMillis();
                    if (now - lastPush[0] > 90) {
                        lastPush[0] = now;
                        js("App.onDelta(" + q(id) + "," + q(soFar) + ")");
                    }
                };
                for (int i = 0; i < order.size(); i++) {
                    String ai = order.get(i);
                    boolean claude = "claude".equals(ai);
                    try {
                        String[] r = claude ? Claude.answer(store, sys, conv, call, l) : Gemini.answer(store, sys, conv, call, l);
                        reply.put("role", "model").put("text", r[0]).put("model", r[1]).put("ai", ai);
                        if (second) reply.put("second", true);
                        if (notes.length() > 0) reply.put("note", notes.toString());
                        break;
                    } catch (Gemini.Cancelled e) {
                        throw e;
                    } catch (Exception e) {
                        String why = claude ? Claude.friendly(e) : Gemini.friendly(e);
                        boolean more = i < order.size() - 1;
                        if (!more || !partial[0].isEmpty() || call.cancelled) {
                            reply = new JSONObject().put("role", "model").put("error", true).put("ai", ai).put("text",
                                    call.cancelled ? "Stopped." : (notes.length() > 0 ? notes + "\n" : "")
                                            + aiName(ai) + ": " + why);
                            break;
                        }
                        notes.append(aiName(ai)).append(" could not answer (").append(why).append("), so ")
                             .append(aiName(order.get(i + 1))).append(" answered.");
                        js("App.toast(" + q(aiName(ai) + " could not answer. Asking " + aiName(order.get(i + 1)) + "…") + ")");
                    }
                }
            } catch (Gemini.Cancelled e) {
                try {
                    reply = new JSONObject();
                    if (!partial[0].isEmpty()) reply.put("role", "model").put("text", partial[0] + "\n\n*(Stopped)*");
                } catch (JSONException ignored) { }
            } catch (Exception e) {
                try {
                    reply = new JSONObject().put("role", "model").put("error", true).put("text",
                            call.cancelled ? "Stopped." : Gemini.friendly(e));
                } catch (JSONException ignored) { }
            }
            try {
                if (reply.length() > 0) {
                    reply.put("time", System.currentTimeMillis());
                    chat.getJSONArray("messages").put(reply);
                }
                chat.put("time", System.currentTimeMillis());
            } catch (JSONException ignored) { }
            chats.save(chat);
            if (current == call) current = null;
            js("App.onDone(" + q(id) + "," + q(chats.toScreen(chat)) + ")");
        });
    }

    // ------------------------------------------------------------------ the bridge used by app.js

    private final class Bridge {
        @JavascriptInterface
        public String init() {
            try {
                JSONObject st = new JSONObject();
                for (String n : new String[]{"lang", "level", "theme", "size", "ai", "cmodel", "first"}) st.put(n, store.get(n));
                return new JSONObject().put("hasKey", store.ready()).put("hasGemini", store.hasKey())
                        .put("hasClaude", !store.claudeKey().isEmpty()).put("settings", st).toString();
            } catch (JSONException e) {
                return "{}";
            }
        }

        @JavascriptInterface
        public void setDark(boolean dark) {
            main.post(() -> {
                bars(dark);
                web.setBackgroundColor(dark ? 0xFF11121A : 0xFFF4F5FB);
            });
        }

        @JavascriptInterface
        public void setSetting(String name, String value) { store.set(name, value); }

        // ---------- key
        @JavascriptInterface
        public String getKeyInfo() {
            try {
                return new JSONObject().put("hasKey", store.hasKey()).put("masked", store.masked())
                        .put("hasClaude", !store.claudeKey().isEmpty()).put("maskedClaude", store.maskedClaude())
                        .put("ready", store.ready()).put("version", version()).toString();
            } catch (JSONException e) {
                return "{}";
            }
        }

        /** which = "claude" or "gemini" */
        @JavascriptInterface
        public void saveKey(String which, String k) {
            if ("claude".equals(which)) store.setClaudeKey(k); else store.setKey(k);
            // With both keys saved, use both; with one, use that one.
            boolean c = !store.claudeKey().isEmpty(), g = store.hasKey();
            if (c && g) {
                store.set("ai", "both");
                store.set("first", "claude".equals(which) ? "claude" : store.get("first"));
            } else if (c || g) {
                store.set("ai", c ? "claude" : "gemini");
            }
        }

        @JavascriptInterface
        public String pasteKey() {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip() || cm.getPrimaryClip().getItemCount() == 0) return "";
            CharSequence t = cm.getPrimaryClip().getItemAt(0).coerceToText(MainActivity.this);
            return t == null ? "" : Store.clean(t.toString());
        }

        @JavascriptInterface
        public void testKey(String which, String k) {
            final boolean claude = "claude".equals(which);
            final String saved = claude ? store.claudeKey() : store.key();
            final String key = Store.clean(k).isEmpty() ? saved : Store.clean(k);
            final String cb = "App.onKeyTest(" + q(claude ? "claude" : "gemini") + ",";
            if (key.isEmpty()) {
                js(cb + "false," + q("Paste a key first.") + ")");
                return;
            }
            work.execute(() -> {
                try {
                    String m = claude ? Claude.test(store, key) : Gemini.test(store, key);
                    js(cb + "true," + q("The key works ✓ (AI model: " + m + "). Now tap Save.") + ")");
                } catch (Exception e) {
                    js(cb + "false," + q(claude ? Claude.friendly(e) : Gemini.friendly(e)) + ")");
                }
            });
        }

        // ---------- asking
        @JavascriptInterface
        public boolean send(String chatId, String text, String mode, int marks) {
            if (current != null) return false;
            if (!store.ready()) {
                toast("Add your " + ("both".equals(store.get("ai")) ? "Claude or Gemini" : aiName(store.get("ai")))
                        + " key in Settings first.");
                return false;
            }
            JSONObject chat = Chats.validId(chatId) ? chats.load(chatId) : null;
            if (chat == null) chat = chats.create();
            String id = chat.optString("id");
            String t = text == null ? "" : text.trim();
            if (t.length() > 8000) t = t.substring(0, 8000);
            try {
                JSONObject m = new JSONObject().put("role", "user").put("text", t).put("mode", validMode(mode))
                        .put("marks", Math.max(0, Math.min(10, marks))).put("time", System.currentTimeMillis());
                File p = pendingPhoto(), pt = pendingThumb();
                if (p.exists() && pt.exists()) {
                    String name = "p" + System.currentTimeMillis() + ".jpg";
                    File dir = chats.imageDir(id);
                    if (p.renameTo(new File(dir, name)) && pt.renameTo(new File(dir, name.replace(".jpg", "_t.jpg")))) {
                        m.put("img", name);
                    }
                }
                clearPending();
                if (t.isEmpty() && m.optString("img").isEmpty()) return false;
                chat.getJSONArray("messages").put(m);
                if (chat.optString("title").isEmpty()) {
                    chat.put("title", t.isEmpty() ? "Photo question" : Chats.title(t));
                }
                chat.put("time", System.currentTimeMillis());
            } catch (JSONException e) {
                return false;
            }
            chats.save(chat);
            js("App.onChat(" + q(chats.toScreen(chat)) + ")");
            answer(chat, null);
            return true;
        }

        /** Ask again for the last question (after an error, or for a different answer). */
        @JavascriptInterface
        public void retry(String chatId) {
            if (current != null) return;
            JSONObject chat = chats.load(chatId);
            if (chat == null) return;
            JSONArray ms = chat.optJSONArray("messages");
            if (ms == null) return;
            while (ms.length() > 0 && "model".equals(ms.optJSONObject(ms.length() - 1).optString("role"))) {
                ms.remove(ms.length() - 1);
            }
            if (ms.length() == 0) return;
            chats.save(chat);
            js("App.onChat(" + q(chats.toScreen(chat)) + ")");
            answer(chat, null);
        }

        /** Ask the other AI the same last question; its answer is added below the first one. */
        @JavascriptInterface
        public void secondOpinion(String chatId, String ai) {
            if (current != null) return;
            boolean claude = "claude".equals(ai);
            if (claude ? store.claudeKey().isEmpty() : !store.hasKey()) {
                toast("Add your " + aiName(ai) + " key in Settings first.");
                return;
            }
            JSONObject chat = chats.load(chatId);
            if (chat == null) return;
            answer(chat, claude ? "claude" : "gemini");
        }

        @JavascriptInterface
        public void stop() {
            Gemini.Call c = current;
            if (c != null) c.cancel();
        }

        // ---------- chats
        @JavascriptInterface
        public String openChat(String id) {
            JSONObject c = chats.load(id);
            return c == null ? null : chats.toScreen(c);
        }

        @JavascriptInterface
        public String listChats() { return chats.list(); }

        @JavascriptInterface
        public void deleteChat(String id) { chats.delete(id); }

        @JavascriptInterface
        public void deleteAll() { chats.deleteAll(); }

        // ---------- photo, voice
        @JavascriptInterface
        public void attach(String source) {
            main.post(() -> {
                try {
                    if ("camera".equals(source)) {
                        //noinspection ResultOfMethodCallIgnored
                        PhotoProvider.captureFile(MainActivity.this).delete();
                        Uri out = PhotoProvider.captureUri();
                        Intent i = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
                        i.putExtra(MediaStore.EXTRA_OUTPUT, out);
                        i.setClipData(ClipData.newRawUri("photo", out));
                        i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        startActivityForResult(i, REQ_CAMERA);
                    } else {
                        Intent i;
                        if (Build.VERSION.SDK_INT >= 33) {
                            i = new Intent(MediaStore.ACTION_PICK_IMAGES);
                        } else {
                            i = new Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE);
                        }
                        startActivityForResult(i, REQ_GALLERY);
                    }
                } catch (ActivityNotFoundException e) {
                    toast("camera".equals(source) ? "No camera app found." : "No gallery app found.");
                }
            });
        }

        @JavascriptInterface
        public void clearAttach() { clearPending(); }

        @JavascriptInterface
        public void voice(String lang) {
            main.post(() -> {
                Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
                i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
                i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "bn".equals(lang) ? "bn-IN" : "en-IN");
                i.putExtra(RecognizerIntent.EXTRA_PROMPT, "bn".equals(lang) ? "প্রশ্নটা বলো" : "Ask your physics question");
                try {
                    startActivityForResult(i, REQ_VOICE);
                } catch (ActivityNotFoundException e) {
                    js("App.onVoiceEnd()");
                    toast("Voice typing is not available. Install or update the Google app.");
                }
            });
        }

        @JavascriptInterface
        public void viewPhoto(String chatId, int index) {
            JSONObject c = chats.load(chatId);
            if (c == null) return;
            JSONObject m = c.optJSONArray("messages") == null ? null : c.optJSONArray("messages").optJSONObject(index);
            String name = m == null ? "" : m.optString("img");
            if (chats.image(chatId, name) == null) return;
            Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(PhotoProvider.imageUri(chatId, name), "image/jpeg")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            main.post(() -> {
                try {
                    startActivity(i);
                } catch (ActivityNotFoundException e) {
                    toast("No photo viewer found.");
                }
            });
        }

        // ---------- sharing
        @JavascriptInterface
        public void copy(String text) {
            main.post(() -> {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("Physics AI", text));
            });
        }

        @JavascriptInterface
        public void share(String text) {
            main.post(() -> {
                Intent i = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text);
                startActivity(Intent.createChooser(i, "Share answer"));
            });
        }

        @JavascriptInterface
        public void openUrl(String url) { main.post(() -> openLink(url)); }
    }

    // ------------------------------------------------------------------ results from camera / gallery / voice

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_VOICE) {
            String said = "";
            if (res == RESULT_OK && data != null) {
                ArrayList<String> r = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
                if (r != null && !r.isEmpty()) said = r.get(0);
            }
            js("App.onVoice(" + q(said) + ")");
            return;
        }
        if (res != RESULT_OK) return;
        if (req == REQ_CAMERA) {
            File f = PhotoProvider.captureFile(this);
            if (f.exists() && f.length() > 0) loadPhoto(Uri.fromFile(f));
            else if (data != null && data.getData() != null) loadPhoto(data.getData());
            else toast("The camera did not return a photo. Try again.");
        } else if (req == REQ_GALLERY && data != null && data.getData() != null) {
            loadPhoto(data.getData());
        }
    }

    @SuppressWarnings("deprecation")
    @Override
    public void onBackPressed() {
        if (!pageReady) { super.onBackPressed(); return; }
        web.evaluateJavascript("App.back()", v -> {
            if (!"true".equals(v)) finish();
        });
    }

    @Override
    protected void onDestroy() {
        Gemini.Call c = current;
        if (c != null) c.cancel();
        work.shutdownNow();
        photos.shutdownNow();
        if (web != null) {
            web.removeJavascriptInterface("PA");
            web.destroy();
            web = null;
        }
        super.onDestroy();
    }
}
