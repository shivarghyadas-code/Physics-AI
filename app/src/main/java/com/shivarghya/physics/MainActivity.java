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
    private static final int REQ_CAMERA = 1, REQ_GALLERY = 2, REQ_VOICE = 3, REQ_PDF = 4, REQ_BOOK = 5;
    private static final int MAX_TURNS = 24, MAX_OLD_PHOTOS = 3, MAX_PAGES = 16;

    private WebView web;
    private Store store;
    private Chats chats;
    private Books books;
    private final ExecutorService bookWork = Executors.newSingleThreadExecutor();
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
        books = new Books(this);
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
        } else if (Intent.ACTION_SEND_MULTIPLE.equals(a)) {
            ArrayList<Uri> us = i.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (us != null) loadPhotos(us);
        } else if (Intent.ACTION_SEND.equals(a)) {
            String type = i.getType();
            Uri u = i.getParcelableExtra(Intent.EXTRA_STREAM);
            if (type != null && type.startsWith("image/")) {
                if (u != null) loadPhotos(java.util.Collections.singletonList(u));
            } else if ("application/pdf".equals(type)) {
                if (u != null) loadPdf(u);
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

    // ------------------------------------------------------------------ photos waiting to be sent (a0.jpg, a1.jpg …)

    private File pendingDir() {
        File d = new File(getCacheDir(), "pending");
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        return d;
    }

    /** Pending page photos in order. */
    private List<File> pending() {
        File[] fs = pendingDir().listFiles((d, n) -> n.matches("a[0-9]+\\.jpg"));
        List<File> out = new ArrayList<>();
        if (fs != null) java.util.Collections.addAll(out, fs);
        java.util.Collections.sort(out, (x, y) -> Integer.compare(num(x), num(y)));
        return out;
    }

    private static int num(File f) {
        try {
            return Integer.parseInt(f.getName().replaceAll("[^0-9]", ""));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static File thumbOf(File photo) { return new File(photo.getParentFile(), photo.getName().replace(".jpg", "_t.jpg")); }

    private List<String> nextNames(int count) {
        int next = 0;
        for (File f : pending()) next = Math.max(next, num(f) + 1);
        List<String> names = new ArrayList<>();
        for (int i = 0; i < count; i++) names.add("a" + (next + i));
        return names;
    }

    private void clearPending() {
        File[] fs = pendingDir().listFiles();
        if (fs != null) for (File f : fs) {
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }

    /** Sends all pending thumbnails to the screen. */
    private void showPending() {
        JSONArray a = new JSONArray();
        for (File f : pending()) {
            File t = thumbOf(f);
            try {
                a.put(t.exists() ? "data:image/jpeg;base64," + Base64.encodeToString(Chats.readAll(t), Base64.NO_WRAP) : "");
            } catch (java.io.IOException e) {
                a.put("");
            }
        }
        js("App.onAttach(" + q(a.toString()) + ")");
    }

    private void loadPhotos(List<Uri> uris) {
        photos.execute(() -> {
            int room = MAX_PAGES - pending().size();
            if (room <= 0) { toast("You can add up to " + MAX_PAGES + " pages at a time."); return; }
            List<String> names = nextNames(Math.min(room, uris.size()));
            int ok = 0;
            for (int i = 0; i < names.size(); i++) {
                File photo = new File(pendingDir(), names.get(i) + ".jpg");
                try {
                    Photos.prepare(getContentResolver(), uris.get(i), photo, thumbOf(photo));
                    ok++;
                } catch (Exception e) {
                    //noinspection ResultOfMethodCallIgnored
                    photo.delete();
                    toast(e.getMessage() == null ? "Could not open that photo." : e.getMessage());
                } catch (OutOfMemoryError e) {
                    //noinspection ResultOfMethodCallIgnored
                    photo.delete();
                    toast("That photo is too big. Try another one.");
                }
            }
            if (uris.size() > names.size()) toast("Only " + MAX_PAGES + " pages can be sent at a time.");
            if (ok > 0) showPending();
        });
    }

    private void loadPdf(Uri uri) {
        photos.execute(() -> {
            File copy = new File(getCacheDir(), "in.pdf");
            try {
                int room = MAX_PAGES - pending().size();
                if (room <= 0) { toast("You can add up to " + MAX_PAGES + " pages at a time."); return; }
                Photos.copyPdf(getContentResolver(), uri, copy);
                List<byte[]> made = Photos.pdfPages(copy, pendingDir(), nextNames(room));
                if (made.isEmpty()) toast("That PDF has no pages.");
                else showPending();
            } catch (Exception e) {
                toast(e.getMessage() == null ? "Could not open that PDF." : e.getMessage());
            } catch (OutOfMemoryError e) {
                toast("That PDF is too big. Try sending fewer pages.");
            } finally {
                //noinspection ResultOfMethodCallIgnored
                copy.delete();
            }
        });
    }

    // ------------------------------------------------------------------ asking Gemini

    private static final String[] MODES = {"ask", "teach", "board", "quiz", "check"};

    private static String validMode(String m) {
        for (String x : MODES) if (x.equals(m)) return m;
        return "ask";
    }

    /** Builds the conversation for Gemini from the saved chat. */
    private JSONArray contents(JSONObject chat) throws JSONException, java.io.IOException {
        JSONArray ms = chat.getJSONArray("messages");
        String id = chat.getString("id"), level = store.get("level");
        int start = Math.max(0, ms.length() - MAX_TURNS);
        // photos: all pages of the newest question, plus a few older ones, to keep it fast
        int lastUser = -1;
        for (int i = ms.length() - 1; i >= start; i--) {
            if ("user".equals(ms.getJSONObject(i).optString("role"))) { lastUser = i; break; }
        }
        int oldLeft = MAX_OLD_PHOTOS;
        java.util.Map<Integer, Integer> photosFor = new java.util.HashMap<>();
        for (int i = ms.length() - 1; i >= start; i--) {
            int n = Chats.imgs(ms.getJSONObject(i)).size();
            if (n == 0) continue;
            if (i == lastUser) photosFor.put(i, n);
            else { int k = Math.min(n, oldLeft); photosFor.put(i, k); oldLeft -= k; }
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
                JSONArray bookPages = m.optJSONArray("pages");
                String bookId = chat.optString("book", "");
                if (bookPages != null && Books.validId(bookId)) {
                    if (i == lastUser) addBookPages(parts, bookId, bookPages);
                    else if (bookPages.length() > 0) {
                        parts.put(new JSONObject().put("text", "[Pages " + bookPages.join(", ") + " of my book were shown here earlier.]"));
                    }
                }
                List<String> names = Chats.imgs(m);
                int send = photosFor.containsKey(i) ? photosFor.get(i) : 0;
                for (int k = 0; k < names.size(); k++) {
                    File f = chats.image(id, names.get(k));
                    if (k < send && f != null) {
                        if (names.size() > 1) parts.put(new JSONObject().put("text", "Photo " + (k + 1) + ":"));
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
                            : "teach".equals(mode) ? "Teach me the topic in the photo."
                            : "Solve or explain the physics question in the photo.";
                }
                String note = Tutor.modeNote(mode, m.optInt("marks"), level, names.size());
                if (bookPages != null && i == lastUser) {
                    String bn = Tutor.bookNote(chat.optString("bookName", "my book"), bookPages.length());
                    note = note.isEmpty() ? bn : bn + "\n" + note;
                }
                parts.put(new JSONObject().put("text", note.isEmpty() ? text : text + "\n\n" + note));
            } else {
                String t = m.optString("text");
                if (m.optBoolean("second")) t = "(Second opinion, from another AI:)\n" + t;
                parts.put(new JSONObject().put("text", t));
            }
        }
        return out;
    }

    /** The text (and pictures) of the book pages chosen for this question. */
    private void addBookPages(JSONArray parts, String bookId, JSONArray pages) throws JSONException {
        JSONObject meta = books.meta(bookId);
        if (meta == null || pages.length() == 0) return;
        boolean hasText = meta.optBoolean("text");
        List<Integer> nums = new ArrayList<>();
        for (int k = 0; k < pages.length(); k++) nums.add(pages.getInt(k));
        // pictures keep equations, diagrams and tables readable; scanned books only have pictures
        int pics = hasText ? Math.min(Books.IMAGE_PAGES, nums.size()) : nums.size();
        List<byte[]> imgs = books.images(bookId, nums.subList(0, pics));
        for (int k = 0; k < nums.size(); k++) {
            int pg = nums.get(k);
            StringBuilder t = new StringBuilder("--- Book page ").append(pg).append(" ---");
            if (hasText) t.append('\n').append(books.pageText(bookId, pg));
            parts.put(new JSONObject().put("text", t.toString()));
            byte[] img = k < imgs.size() ? imgs.get(k) : null;
            if (img != null) {
                parts.put(new JSONObject().put("inlineData", new JSONObject().put("mimeType", "image/jpeg")
                        .put("data", Base64.encodeToString(img, Base64.NO_WRAP))));
            }
        }
    }

    /** In "Check my work" with photos: draw the red-ink marks on the pages and save the PDF. */
    private void markScript(JSONObject chat, JSONObject reply, StringBuilder notes) {
        try {
            JSONArray ms = chat.getJSONArray("messages");
            JSONObject q = null;
            for (int i = ms.length() - 1; i >= 0; i--) {
                if ("user".equals(ms.getJSONObject(i).optString("role"))) { q = ms.getJSONObject(i); break; }
            }
            if (q == null || !"check".equals(q.optString("mode"))) return;
            List<String> names = Chats.imgs(q);
            if (names.isEmpty()) return;
            String id = chat.getString("id");
            List<File> pages = new ArrayList<>();
            for (String n : names) {
                File f = chats.image(id, n);
                if (f != null) pages.add(f);
            }
            JSONObject marks = Markup.parse(reply.optString("text"));
            if (marks != null) toast("Marking your script in red ink…");
            if (marks == null) {
                if (notes.length() > 0) notes.append(' ');
                notes.append("(The red-ink marked script could not be drawn this time. Tap Try again for it.)");
                return;
            }
            String pdf = "m" + System.currentTimeMillis() + ".pdf";
            File out = new File(chats.imageDir(id), pdf);
            if (Markup.makePdf(marks, pages, out, Chats.title(q.optString("text")))) {
                reply.put("pdf", pdf);
                JSONObject t = marks.optJSONObject("total");
                if (t != null) reply.put("score", Markup.num(t.opt("got")) + "/" + Markup.num(t.opt("max")));
            }
        } catch (Exception | OutOfMemoryError e) {
            if (notes.length() > 0) notes.append(' ');
            notes.append("(Could not draw the red-ink marked script: ").append(e.getMessage()).append(")");
        }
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
                        markScript(forAi, reply, notes);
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
        public boolean send(String chatId, String text, String mode, int marks, String bookId) {
            if (current != null) return false;
            if (!store.ready()) {
                toast("Add your " + ("both".equals(store.get("ai")) ? "Claude or Gemini" : aiName(store.get("ai")))
                        + " key in Settings first.");
                return false;
            }
            JSONObject chat = Chats.validId(chatId) ? chats.load(chatId) : null;
            if (chat == null) {
                chat = chats.create();
                JSONObject bm = Books.validId(bookId) ? books.meta(bookId) : null;
                if (bm != null) {
                    try { chat.put("book", bookId).put("bookName", bm.optString("name")); } catch (JSONException ignored) { }
                }
            }
            String id = chat.optString("id");
            String t = text == null ? "" : text.trim();
            if (t.length() > 8000) t = t.substring(0, 8000);
            // asking from a book: find the pages to send
            JSONArray bookPages = null;
            String book = chat.optString("book", "");
            if (Books.validId(book)) {
                JSONObject bm = books.meta(book);
                if (bm == null) {
                    toast("That book was deleted from My Books.");
                } else if (bm.optInt("done") < bm.optInt("pages") && bm.optBoolean("indexing")) {
                    toast("Still reading the book. Try again in a moment.");
                    return false;
                } else {
                    List<Integer> pg = books.pagesFor(book, t);
                    if (pg.isEmpty() && !bm.optBoolean("text") && !"check".equals(mode)) {
                        toast("This PDF is scanned, so I can't search inside it. Say the pages, e.g. \"page 45\" or "
                                + "\"pages 45-50\" (the page number your PDF viewer shows).");
                        return false;
                    }
                    bookPages = new JSONArray();
                    for (int x : pg) bookPages.put(x);
                }
            }
            try {
                JSONObject m = new JSONObject().put("role", "user").put("text", t).put("mode", validMode(mode))
                        .put("marks", Math.max(0, Math.min(10, marks))).put("time", System.currentTimeMillis());
                if (bookPages != null) m.put("pages", bookPages);
                List<File> pend = pending();
                JSONArray imgs = new JSONArray();
                if (!pend.isEmpty()) {
                    long stamp = System.currentTimeMillis();
                    File dir = chats.imageDir(id);
                    for (int k = 0; k < pend.size(); k++) {
                        String name = "p" + stamp + "_" + k + ".jpg";
                        File ph = pend.get(k), th = thumbOf(ph);
                        if (ph.renameTo(new File(dir, name))) {
                            //noinspection ResultOfMethodCallIgnored
                            th.renameTo(new File(dir, name.replace(".jpg", "_t.jpg")));
                            imgs.put(name);
                        }
                    }
                    if (imgs.length() > 0) m.put("imgs", imgs);
                }
                clearPending();
                if (t.isEmpty() && imgs.length() == 0) return false;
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
                    } else if ("pdf".equals(source)) {
                        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("application/pdf")
                                .addCategory(Intent.CATEGORY_OPENABLE);
                        startActivityForResult(i, REQ_PDF);
                    } else {
                        Intent i;
                        if (Build.VERSION.SDK_INT >= 33) {
                            i = new Intent(MediaStore.ACTION_PICK_IMAGES)
                                    .putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, MAX_PAGES);
                        } else {
                            i = new Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE)
                                    .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                        }
                        startActivityForResult(i, REQ_GALLERY);
                    }
                } catch (ActivityNotFoundException e) {
                    toast("camera".equals(source) ? "No camera app found." : "pdf".equals(source)
                            ? "No file picker found." : "No gallery app found.");
                }
            });
        }

        @JavascriptInterface
        public void clearAttach() { photos.execute(MainActivity.this::clearPending); }

        @JavascriptInterface
        public void removeAttach(int index) {
            photos.execute(() -> {
                List<File> p = pending();
                if (index >= 0 && index < p.size()) {
                    //noinspection ResultOfMethodCallIgnored
                    thumbOf(p.get(index)).delete();
                    //noinspection ResultOfMethodCallIgnored
                    p.get(index).delete();
                }
                showPending();
            });
        }

        // ---------- My Books
        @JavascriptInterface
        public String listBooks() { return books.list(); }

        @JavascriptInterface
        public void addBook() {
            main.post(() -> {
                try {
                    startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("application/pdf")
                            .addCategory(Intent.CATEGORY_OPENABLE), REQ_BOOK);
                } catch (ActivityNotFoundException e) {
                    toast("No file picker found.");
                }
            });
        }

        @JavascriptInterface
        public void deleteBook(String id) {
            bookWork.execute(() -> {
                books.delete(id);
                js("App.onBooks(" + q(books.list()) + ")");
            });
        }

        /** Opens the book itself in the phone's PDF viewer, at the start. */
        @JavascriptInterface
        public void openBook(String id) {
            if (!Books.validId(id) || !books.pdf(id).exists()) return;
            Uri u = PhotoProvider.bookUri(id);
            Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(u, "application/pdf")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            main.post(() -> {
                try {
                    startActivity(i);
                } catch (ActivityNotFoundException e) {
                    toast("No PDF viewer found.");
                }
            });
        }

        /** Opens the red-ink marked script with the phone's PDF viewer, or shares it. */
        @JavascriptInterface
        public void openPdf(String chatId, int index, boolean share) {
            JSONObject c = chats.load(chatId);
            JSONArray ms = c == null ? null : c.optJSONArray("messages");
            JSONObject m = ms == null ? null : ms.optJSONObject(index);
            String name = m == null ? "" : m.optString("pdf");
            if (chats.image(chatId, name) == null) { toast("The marked script was not found."); return; }
            Uri u = PhotoProvider.imageUri(chatId, name);
            Intent i;
            if (share) {
                Intent send = new Intent(Intent.ACTION_SEND).setType("application/pdf")
                        .putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                send.setClipData(ClipData.newRawUri("script", u));
                i = Intent.createChooser(send, "Share marked script");
            } else {
                i = new Intent(Intent.ACTION_VIEW).setDataAndType(u, "application/pdf")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            }
            final Intent go = i;
            main.post(() -> {
                try {
                    startActivity(go);
                } catch (ActivityNotFoundException e) {
                    toast("No PDF viewer found. Install Google Drive or a PDF reader.");
                }
            });
        }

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
        public void viewPhoto(String chatId, int index, int page) {
            JSONObject c = chats.load(chatId);
            if (c == null) return;
            JSONObject m = c.optJSONArray("messages") == null ? null : c.optJSONArray("messages").optJSONObject(index);
            List<String> names = m == null ? new ArrayList<>() : Chats.imgs(m);
            String name = page >= 0 && page < names.size() ? names.get(page) : "";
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
            if (f.exists() && f.length() > 0) loadPhotos(java.util.Collections.singletonList(Uri.fromFile(f)));
            else if (data != null && data.getData() != null) loadPhotos(java.util.Collections.singletonList(data.getData()));
            else toast("The camera did not return a photo. Try again.");
        } else if (req == REQ_GALLERY && data != null) {
            List<Uri> us = new ArrayList<>();
            ClipData cd = data.getClipData();
            if (cd != null) for (int k = 0; k < cd.getItemCount(); k++) us.add(cd.getItemAt(k).getUri());
            else if (data.getData() != null) us.add(data.getData());
            if (!us.isEmpty()) loadPhotos(us);
        } else if (req == REQ_PDF && data != null && data.getData() != null) {
            loadPdf(data.getData());
        } else if (req == REQ_BOOK && data != null && data.getData() != null) {
            addBook(data.getData());
        }
    }

    private void addBook(Uri uri) {
        js("App.onBookProgress('start', 0)");
        bookWork.execute(() -> {
            try {
                final long[] last = {0};
                String id = books.add(getContentResolver(), uri, (stage, pct) -> {
                    long now = System.currentTimeMillis();
                    if (now - last[0] > 250 || pct >= 100) {
                        last[0] = now;
                        js("App.onBookProgress(" + q(stage) + "," + pct + ")");
                    }
                });
                JSONObject m = books.meta(id);
                js("App.onBookProgress('done', 100)");
                js("App.onBooks(" + q(books.list()) + ")");
                if (m != null && !m.optBoolean("text")) {
                    toast("Added. This PDF has no readable text (it may be scanned), so mention page numbers when you ask.");
                } else {
                    toast("Book added. Tap it to ask questions from it.");
                }
            } catch (Exception e) {
                js("App.onBookProgress('error', 0)");
                toast(e.getMessage() == null ? "Could not add this PDF." : e.getMessage());
            } catch (OutOfMemoryError e) {
                js("App.onBookProgress('error', 0)");
                toast("The phone ran out of memory reading this PDF.");
            }
        });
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
        bookWork.shutdownNow();
        if (web != null) {
            web.removeJavascriptInterface("PA");
            web.destroy();
            web = null;
        }
        super.onDestroy();
    }
}
