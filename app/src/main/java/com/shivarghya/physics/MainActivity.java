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
    private static final int REQ_CAMERA = 1, REQ_GALLERY = 2, REQ_VOICE = 3, REQ_PDF = 4;
    private static final int MAX_TURNS = 24, MAX_OLD_PHOTOS = 3, MAX_PAGES = 50, FULL_SIZE_PAGES = 16;

    private WebView web;
    private Store store;
    private Adapt adapt;
    private Chats chats;
    private volatile String nextLevel = "";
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
        adapt = new Adapt(this);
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

    private File pdfFile() { return new File(getCacheDir(), "in.pdf"); }

    /** A PDF up to 1 GB: copied in with progress; if it has more pages than fit, the student picks the pages. */
    private void loadPdf(Uri uri) {
        js("App.onPdfProgress('copy', 0)");
        photos.execute(() -> {
            File copy = pdfFile();
            try {
                int room = MAX_PAGES - pending().size();
                if (room <= 0) { done("You can add up to " + MAX_PAGES + " pages at a time."); return; }
                final long[] last = {0};
                Photos.copyPdf(getContentResolver(), uri, copy, pct -> {
                    long now = System.currentTimeMillis();
                    if (now - last[0] > 200) { last[0] = now; js("App.onPdfProgress('copy'," + pct + ")"); }
                });
                int count = Photos.pageCount(copy);
                if (count == 0) { done("That PDF has no pages."); return; }
                if (count <= room) {
                    renderPdf(0, count);
                } else {
                    // too many pages for one question: ask which ones
                    js("App.onPdfProgress('done', 100)");
                    js("App.onPdfAsk(" + count + "," + room + ")");
                }
            } catch (Exception e) {
                //noinspection ResultOfMethodCallIgnored
                copy.delete();
                done(e.getMessage() == null ? "Could not open that PDF." : e.getMessage());
            }
        });
    }

    private void done(String toast) {
        js("App.onPdfProgress('done', 100)");
        if (toast != null) toast(toast);
    }

    /** Renders PDF pages [from, from+count) (0-based) into the waiting pages. Runs on the photos thread. */
    private void renderPdf(int from, int count) {
        File pdf = pdfFile();
        try {
            final long[] last = {0};
            int made = Photos.pdfPages(pdf, pendingDir(), nextNames(count), from, pct -> {
                long now = System.currentTimeMillis();
                if (now - last[0] > 200 || pct >= 100) { last[0] = now; js("App.onPdfProgress('pages'," + pct + ")"); }
            });
            done(made == 0 ? "No pages could be read from that PDF." : null);
            if (made > 0) showPending();
        } catch (Exception e) {
            done(e.getMessage() == null ? "Could not read that PDF." : e.getMessage());
        } catch (OutOfMemoryError e) {
            done("The phone ran out of memory reading this PDF. Try fewer pages.");
        } finally {
            //noinspection ResultOfMethodCallIgnored
            pdf.delete();
        }
    }

    // ------------------------------------------------------------------ asking Gemini

    private static final String[] MODES = {"ask", "teach", "visual", "trick", "board", "quiz", "check", "paper", "suggest"};

    private static String validMode(String m) {
        for (String x : MODES) if (x.equals(m)) return m;
        return "ask";
    }

    /** Builds the conversation for Gemini from the saved chat. */
    private JSONArray contents(JSONObject chat) throws JSONException, java.io.IOException {
        JSONArray ms = chat.getJSONArray("messages");
        String id = chat.getString("id"), level = store.get("level");
        int start = Math.max(0, ms.length() - MAX_TURNS);
        // the WBCHSE board pack goes with the newest message only, so a long chat does not resend it every turn
        int newest = -1;
        for (int i = ms.length() - 1; i >= start; i--) {
            JSONObject x = ms.getJSONObject(i);
            if (!x.optBoolean("error") && !"model".equals(x.optString("role"))) { newest = i; break; }
        }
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
                List<String> names = Chats.imgs(m);
                int send = photosFor.containsKey(i) ? photosFor.get(i) : 0;
                for (int k = 0; k < names.size(); k++) {
                    File f = chats.image(id, names.get(k));
                    if (k < send && f != null) {
                        if (names.size() > 1) parts.put(new JSONObject().put("text", "Photo " + (k + 1) + ":"));
                        // many pages: smaller copies keep the request within Gemini's and Claude's size limits
                        byte[] data = names.size() > FULL_SIZE_PAGES
                                ? Photos.shrink(f, names.size() > 32 ? 1250 : 1500, 72) : Chats.readAll(f);
                        if ("check".equals(m.optString("mode"))) {
                            byte[] g = Markup.gridJpeg(f, names.size() > 32 ? 1250 : names.size() > FULL_SIZE_PAGES ? 1500 : 1800);
                            if (g != null) data = g;
                        }
                        parts.put(new JSONObject().put("inlineData", new JSONObject().put("mimeType", "image/jpeg")
                                .put("data", Base64.encodeToString(data, Base64.NO_WRAP))));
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
                String an = adapt.messageNote(mode, text);
                if (wantsPdf(m) && !"paper".equals(mode) && !"check".equals(mode)) an = an.isEmpty() ? PDF_NOTE : an + "\n\n" + PDF_NOTE;
                if (!an.isEmpty()) note = note.isEmpty() ? an : note + "\n\n" + an;
                if ("check".equals(mode)) {
                    String bk = bookletNote(m.optString("text"));
                    if (!bk.isEmpty()) note = (note.isEmpty() ? "" : note + "\n\n") + bk;
                }
                if (i == newest && Board.wanted(mode, level)) note = (note.isEmpty() ? "" : note + "\n\n") + Board.pack();
                parts.put(new JSONObject().put("text", note.isEmpty() ? text : text + "\n\n" + note));
            } else {
                String t = m.optString("text");
                if (m.optBoolean("second")) t = "(Second opinion, from another AI:)\n" + t;
                parts.put(new JSONObject().put("text", t));
            }
        }
        return out;
    }

    /** In "Check my work" with photos: draw the red-ink marks on the pages and save the PDF. */
    // ------------------------------------------------------------------ the app's own microphone

    private static final int REQ_MIC = 11;
    private final Voice voice = new Voice();
    private volatile boolean voiceBusy;

    /** Starts listening; asks for the microphone permission the first time. */
    private void voiceBegin() {
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, REQ_MIC);
            return;
        }
        boolean ok = voice.start(new Voice.Events() {
            long last;
            @Override public void level(float l) {
                long now = System.currentTimeMillis();
                if (now - last < 60) return;
                last = now;
                js("App.onVoiceLevel(" + String.format(java.util.Locale.US, "%.3f", l) + ")");
            }
            @Override public void pause(boolean heard) { main.post(() -> voiceFinish()); }
            @Override public void failed(String why) {
                main.post(() -> { voice.cancel(); js("App.onVoiceErr(" + q(why) + ")"); });
            }
        });
        if (ok) js("App.onVoiceReady()");
        else js("App.onVoiceErr(" + q("The microphone could not start. Close other apps that use it and try again.") + ")");
    }

    /** Stops listening and writes down what was said. */
    private void voiceFinish() {
        if (voiceBusy) return;
        byte[] wav = voice.stop();
        if (wav == null) {
            js("App.onVoiceErr(" + q("I didn't hear anything. Tap the mic and speak.") + ")");
            return;
        }
        voiceBusy = true;
        js("App.onVoiceBusy()");
        final boolean english = "en".equals(store.get("vlang"));
        final String subject = getApplicationInfo().loadLabel(getPackageManager()).toString().replace(" AI", "");
        new Thread(() -> {
            try {
                String text = Listen.transcribe(store, wav, english, subject);
                js("App.onVoice(" + q(text) + ")");
                if (text.isEmpty()) toast("I couldn't make out any words. Try again a little closer to the phone.");
            } catch (Exception e) {
                js("App.onVoiceErr(" + q("Voice typing failed: " + Gemini.friendly(e)) + ")");
            } finally {
                voiceBusy = false;
            }
        }, "listen").start();
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        super.onRequestPermissionsResult(req, perms, res);
        if (req != REQ_MIC) return;
        if (res.length > 0 && res[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) voiceBegin();
        else js("App.onVoiceErr(" + q("The app needs the microphone permission for voice typing.") + ")");
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (voice.running()) { voice.cancel(); js("App.onVoiceEnd()"); }
    }

    // ------------------------------------------------------------------ any answer as a PDF

    private static final java.util.regex.Pattern PDF_STRONG = java.util.regex.Pattern.compile(
            "(?i)(পিডিএফ|पीडीएफ|\\b(as|in|into)\\s+(a\\s+)?pdf\\b"
            + "|\\bpdf\\b[^.?!\\n]{0,24}\\b(banao|banai|bana|dao|dio|chai|chahiye|korbe|kore|koro|format|file|form|version|copy)\\b"
            + "|\\b(make|create|generate|prepare|export|convert|download|save)\\b[^.?!\\n]{0,40}\\bpdf\\b)");
    private static final java.util.regex.Pattern PDF_WEAK = java.util.regex.Pattern.compile(
            "(?i)\\b(give|send|want|need|share)\\b[^.?!\\n]{0,40}\\bpdf\\b");

    /** The student asks for the answer as a PDF ("make a pdf of the solution", "pdf banao", "as a PDF"). */
    static boolean wantsPdf(JSONObject m) {
        String t = m.optString("text");
        if (t.isEmpty()) return false;
        if (PDF_STRONG.matcher(t).find()) return true;
        // "give me the answers of this pdf" with a PDF attached is about the attached PDF, not a request for one
        return PDF_WEAK.matcher(t).find() && m.optJSONObject("pdf") == null && m.optJSONArray("imgs") == null;
    }

    static final String PDF_NOTE = "[The app turns your answer into a PDF file for the student automatically. Write the "
            + "complete, well-organised content for that document — a clear title, headings, every step, diagrams — and do "
            + "not say that you cannot make PDFs or files.]";

    /** Copies a PDF into Downloads/<app name>; returns where, or null (Android 9 and older: shared instead). */
    private String toDownloads(File f, String title) {
        if (Build.VERSION.SDK_INT < 29) return null;
        String app = getApplicationInfo().loadLabel(getPackageManager()).toString();
        String name = (title == null ? "Answer" : title).replaceAll("[\\\\/:*?\"<>|\\n\\r\\t]", " ").replaceAll("\\s+", " ").trim();
        if (name.isEmpty()) name = "Answer";
        if (name.length() > 60) name = name.substring(0, 60).trim();
        name += " " + new java.text.SimpleDateFormat("d MMM HH.mm", java.util.Locale.ENGLISH).format(new java.util.Date()) + ".pdf";
        try {
            android.content.ContentValues v = new android.content.ContentValues();
            v.put(MediaStore.Downloads.DISPLAY_NAME, name);
            v.put(MediaStore.Downloads.MIME_TYPE, "application/pdf");
            v.put(MediaStore.Downloads.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS + "/" + app);
            Uri u = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (u == null) return null;
            try (java.io.OutputStream os = getContentResolver().openOutputStream(u)) {
                if (os == null) return null;
                os.write(Chats.readAll(f));
            }
            return "Downloads/" + app + "/" + name;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** The AI that double-checks an answer: a different one, free Gemini first; the same one if it is the only key. */
    private String checker(String ai) {
        for (String a : new String[]{"gemini", "claude", "openai"}) if (!a.equals(ai) && store.has(a)) return a;
        return store.has(ai) ? ai : null;
    }

    /**
     * Exam-grade check at a small cost: a cheap or free AI writes the answer (or the paper); for exam-type work a strong
     * examiner (Claude Sonnet / ChatGPT Sol) checks it. Checking costs little (mostly reading, a short verdict). Only if
     * it finds real mistakes is the answer written again, by the cheap AI, with the examiner's exact corrections.
     * Returns {text, model, ai, null, "ok:checker" | "fixed:checker" | "warn:checker"} or null when no check was done.
     */
    private String[] doubleCheck(String ai, int size, String sys, JSONArray conv, String[] r, Gemini.Call call,
                                 Gemini.Listener l, String chatId, int level, String qmode, int marks) throws Exception {
        boolean paper = "paper".equals(qmode);
        boolean exam = paper || level == Router.HARD || "board".equals(qmode) || "practice".equals(qmode);
        String who;
        int whoSize;
        if (exam && size < 2 && store.paidAllowed() && (store.has("claude") || store.has("openai"))) {
            who = store.has("claude") ? "claude" : "openai";       // the strong examiner
            whoSize = 2;
        } else {
            who = checker(ai);
            whoSize = 1;
            if (who != null && !"gemini".equals(who) && !store.paidAllowed()) return null;
        }
        if (who == null || call.cancelled) return null;
        String pt = store.tier.get(), pe = store.effort.get();
        Integer pc = store.cap.get();
        try {
            js("App.toast(" + q(paper ? "🔎 An examiner is checking every question of the paper…" : "🔎 Double-checking the answer…") + ")");
            JSONObject v;
            try {
                store.tier.set("t" + whoSize);
                store.cap.set(paper ? 5000 : 2500);
                store.effort.set(whoSize >= 2 ? "medium" : "low");
                String pp = store.purpose.get();
                store.purpose.set(paper ? "paper check (examiner)" : whoSize >= 2 ? "exam check (examiner)" : "double-check");
                String[] vr;
                try {
                    vr = ask(who, paper ? Verify.PAPER_SYSTEM : Verify.SYSTEM, Verify.conversation(conv, r[0]), call, s -> { }, chatId);
                } finally {
                    store.purpose.set(pp);
                }
                v = Verify.verdict(vr[0]);
            } catch (Gemini.Cancelled e) {
                throw e;
            } catch (Exception e) {
                return null;
            }
            if (v == null) return null;
            boolean wrong = Verify.major(v);
            // three AIs together: the writer's draft, the examiner's verdict, and the editor's final exam-ready form
            if (whoSize >= 2 && (wrong || (!paper && Verify.hasStyle(v)))) {
                String question = "";
                for (int i = conv.length() - 1; i >= 0; i--) {
                    JSONObject m = conv.optJSONObject(i);
                    if (m != null && "user".equals(m.optString("role"))) {
                        JSONArray ps = m.optJSONArray("parts");
                        for (int k = 0; ps != null && k < ps.length(); k++) question += ps.optJSONObject(k).optString("text", "");
                        break;
                    }
                }
                String[] ed = edit(ai, question, r[0], v, wrong, call, l, chatId);
                if (ed != null) return new String[]{ed[0], ed[1], ed[2], null, (wrong ? "fixed:" : "ok:") + who + "|edited:" + ed[3]};
            }
            if (!wrong) return new String[]{r[0], r[1], r[2], null, "ok:" + who};
            // real mistakes: write it again with the exact corrections. After a strong examiner the cheap AI that wrote it
            // can apply them (little cost); after a weak checker a strong model writes it (if today's limit allows).
            String redo;
            int redoSize;
            if (whoSize >= 2) {
                redo = ai;
                redoSize = Math.max(1, size);
            } else if (store.paidAllowed() && (store.has("claude") || store.has("openai"))) {
                redo = store.has("claude") ? "claude" : "openai";
                redoSize = 2;
            } else {
                redo = ai;
                redoSize = Math.max(1, size);
            }
            if (!"gemini".equals(redo) && !store.paidAllowed()) redo = store.has("gemini") ? "gemini" : ai;
            store.tier.set("t" + redoSize);
            store.cap.set(Math.max(6000, Saver.cap(qmode, level, marks)));
            store.effort.set(Saver.effort(redoSize));
            js("App.toast(" + q(paper ? "✏️ Fixing the questions the examiner found wrong…" : "✏️ A mistake was found — writing the answer again carefully…") + ")");
            try {
                store.purpose.set(paper ? "paper rewrite with fixes" : "rewrite after check");
                String[] r2 = ask(redo, sys + Verify.redoNote(v), conv, call, l, chatId);
                return new String[]{r2[0], r2[1], r2[2], null, "fixed:" + who};
            } catch (Gemini.Cancelled e) {
                throw e;
            } catch (Exception e) {
                StringBuilder w = new StringBuilder(r[0]).append("\n\n> ⚠️ **Check:** the examiner found possible mistakes:");
                JSONArray is = v.optJSONArray("issues");
                for (int i = 0; is != null && i < Math.min(8, is.length()); i++) w.append("\n> - ").append(is.optString(i));
                l.onText(w.toString());
                return new String[]{w.toString(), r[1], r[2], null, "warn:" + who};
            }
        } finally {
            if (pt == null) store.tier.remove(); else store.tier.set(pt);
            if (pc == null) store.cap.remove(); else store.cap.set(pc);
            if (pe == null) store.effort.remove(); else store.effort.set(pe);
        }
    }

    /**
     * The third AI, the editor: applies the examiner's corrections and presentation fixes to the draft and writes the
     * exam-ready answer. ChatGPT's smallest model (Luna, very cheap) when there is a ChatGPT key, else free Gemini, else
     * Claude Haiku. Diagrams are kept aside and put back unchanged. Returns {text, model, ai, editor} or null.
     */
    private String[] edit(String writer, String question, String draft, JSONObject v, boolean corrections, Gemini.Call call,
                          Gemini.Listener l, String chatId) throws Gemini.Cancelled {
        String ed = store.has("openai") && store.paidAllowed() ? "openai"
                : store.has("gemini") ? "gemini" : store.has("claude") && store.paidAllowed() ? "claude" : null;
        if (ed == null || call.cancelled) return null;
        List<String> figs = new ArrayList<>();
        String safe = Verify.protect(draft, figs);
        String pp = store.purpose.get();
        try {
            JSONArray conv = new JSONArray().put(new JSONObject().put("role", "user").put("parts",
                    new JSONArray().put(new JSONObject().put("text", Verify.editorRequest(question, safe, v, corrections)))));
            store.tier.set("t0");
            store.cap.set(Math.min(16000, Math.max(3000, safe.length() / 2)));
            store.effort.set("low");
            store.purpose.set("editor (final form)");
            js("App.toast(" + q("✍️ Putting the answer in its final exam form…") + ")");
            String[] r = ask(ed, Verify.EDITOR, conv, call, s -> l.onText(Verify.restore(s, figs)), chatId);
            String out = r[0].trim();
            if (!Verify.complete(out, figs.size()) || out.length() < safe.length() * 0.5) {
                l.onText(draft);                         // the edit lost something: keep the checked draft
                return null;
            }
            return new String[]{Verify.restore(out, figs), r[1], r[2], ed};
        } catch (Gemini.Cancelled e) {
            throw e;
        } catch (Exception e) {
            l.onText(draft);
            return null;
        } finally {
            store.purpose.set(pp);
        }
    }

    /** An AI that can look at one page and point at things on it: Gemini first (best at positions), then Claude, ChatGPT. */
    /** What the page-finding calls of the current marked script cost (added to that answer's cost). */
    private final double[] visionSpent = new double[1];

    private Locate.Vision vision() {
        final String ai = store.has("gemini") ? "gemini" : store.has("claude") ? "claude" : store.has("openai") ? "openai" : null;
        if (ai == null || (!"gemini".equals(ai) && !store.paidAllowed())) return null;
        return (jpg, prompt) -> {
            JSONArray conv = new JSONArray().put(new JSONObject().put("role", "user").put("parts", new JSONArray()
                    .put(new JSONObject().put("inlineData", new JSONObject().put("mimeType", "image/jpeg").put("data", Locate.b64(jpg))))
                    .put(new JSONObject().put("text", prompt))));
            String sys = "You find handwriting on scanned answer-script pages with exact coordinates. Reply with JSON only.";
            Gemini.Listener none = s -> { };
            store.purpose.set("finding marks on the page");
            store.spent.set(visionSpent);
            store.tier.set("t1");          // finding words on a page needs no big model
            store.cap.set(4000);
            store.effort.set("low");
            try {
                String[] r = "claude".equals(ai) ? Claude.answer(store, sys, conv, new Gemini.Call(), none)
                        : "openai".equals(ai) ? OpenAI.answer(store, sys, conv, new Gemini.Call(), none)
                        : Gemini.answer(store, sys, conv, new Gemini.Call(), none);
                return r[0];
            } finally {
                store.tier.remove();
                store.cap.remove();
                store.effort.remove();
                store.spent.remove();
                store.purpose.remove();
            }
        };
    }

    /** In "Check my work" the pages go with a faint coordinate grid, so the AI can say where each mistake is. */
    private static byte[] pageBytes(File f, JSONObject m, int side) throws java.io.IOException {
        if ("check".equals(m.optString("mode"))) {
            byte[] g = Markup.gridJpeg(f, side);
            if (g != null) return g;
        }
        return Chats.readAll(f);
    }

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
            js("App.toast(" + q("Finding the exact spots on each page…") + ")");
            Markup.useFont(getAssets());
            synchronized (visionSpent) { visionSpent[0] = 0; }
            Locate.refine(marks, pages, vision());
            double extra;
            synchronized (visionSpent) { extra = visionSpent[0]; }
            if (extra > 0) reply.put("cost", Math.round((reply.optDouble("cost", 0) + extra) * 1e5) / 1e5);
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

    private static final java.util.regex.Pattern SERIAL = java.util.regex.Pattern.compile("\\b(0\\d{6})\\b");
    private static final java.util.regex.Pattern QBNO = java.util.regex.Pattern.compile(
            "(?i)(?:q\\.?\\s*b\\.?\\s*(?:sl\\.?\\s*)?no\\.?|booklet\\s*(?:no\\.?|number)?|model\\s*paper|paper\\s*no\\.?)\\s*[:#-]?\\s*(\\d{1,3})\\b");

    /**
     * If the student's message names the Serial No. or Q.B. Sl. No. of a paper this app made, the paper and its
     * answer key go with the answer script, so the AI marks it against exactly that paper.
     */
    private String bookletNote(String text) {
        if (text == null || text.isEmpty()) return "";
        String serial = null;
        java.util.regex.Matcher m = SERIAL.matcher(text);
        if (m.find()) serial = m.group(1);
        if (serial == null || store.bookletChat(serial) == null) {
            java.util.regex.Matcher q2 = QBNO.matcher(text);
            if (q2.find()) serial = store.bookletSerial(Integer.parseInt(q2.group(1)));
        }
        if (serial == null) return "";
        String chatId = store.bookletChat(serial);
        JSONObject c = chatId == null ? null : chats.load(chatId);
        JSONArray ms = c == null ? null : c.optJSONArray("messages");
        if (ms == null) return "";
        for (int i = 0; i < ms.length(); i++) {
            JSONObject x = ms.optJSONObject(i);
            JSONObject bk = x == null ? null : x.optJSONObject("booklet");
            if (bk == null || !serial.equals(bk.optString("serial"))) continue;
            String paper = x.optString("text");
            if (paper.length() > 60000) paper = paper.substring(0, 60000);
            return "[THIS ANSWER SCRIPT IS FOR MY MODEL QUESTION PAPER Q.B. Sl. No. " + bk.optString("qb") + " (Serial No. "
                    + serial + ", Paper Code " + bk.optString("code") + "). The full paper, with its answer key and marking "
                    + "scheme if it has one, is below. Mark strictly against THIS paper: use its question numbers, its full "
                    + "marks for each question and its marking scheme; if I attempted a question that is not in the paper, "
                    + "say so.\n=== PAPER ===\n" + paper + "\n=== END OF PAPER ===]";
        }
        return "";
    }

    private static String aiName(String ai) {
        switch (ai == null ? "" : ai) {
            case "claude": return "Claude";
            case "openai": return "ChatGPT";
            case "team": return "The AIs together";
            default: return "Gemini";
        }
    }

    private static String friendly(String ai, Throwable e) {
        if ("claude".equals(ai)) return Claude.friendly(e);
        if ("openai".equals(ai)) return OpenAI.friendly(e);
        return Gemini.friendly(e);
    }

    /** One AI answers. Returns {text, model, ai, teamJson or null}. "team": every AI with a key, then compared. */
    private String[] ask(String ai, String sys, JSONArray conv, Gemini.Call call, Gemini.Listener l, String chatId)
            throws Exception {
        if ("team".equals(ai)) return team(sys, conv, call, l, chatId);
        String[] r = "claude".equals(ai) ? Claude.answer(store, sys, conv, call, l)
                : "openai".equals(ai) ? OpenAI.answer(store, sys, conv, call, l)
                : Gemini.answer(store, sys, conv, call, l);
        return new String[]{r[0], r[1], ai, null};
    }

    private static JSONObject lastUser(JSONObject chat) {
        JSONArray ms = chat.optJSONArray("messages");
        if (ms != null) for (int i = ms.length() - 1; i >= 0; i--) {
            JSONObject m = ms.optJSONObject(i);
            if (m != null && "user".equals(m.optString("role"))) return m;
        }
        return new JSONObject();
    }

    private static int countImages(JSONObject m) {
        JSONArray a = m.optJSONArray("imgs");
        if (a != null && a.length() > 0) return a.length();
        JSONObject pdf = m.optJSONObject("pdf");   // PDF pages picked but not drawn yet
        if (pdf != null) return Math.max(1, pdf.optInt("to") - pdf.optInt("from") + 1);
        return m.optString("img").isEmpty() ? 0 : 1;
    }

    /** The hardness of the chat's last question (Router.EASY / MEDIUM / HARD): the student's choice, or judged. */
    private int levelOf(JSONObject chat) {
        JSONObject q = lastUser(chat);
        switch (q.optString("hard")) {
            case "easy": return Router.EASY;
            case "medium": return Router.MEDIUM;
            case "hard": return Router.HARD;
            default: break;
        }
        return Router.level(q.optString("mode", "ask"), q.optString("text"), countImages(q), q.optInt("marks"),
                store.get("level"));
    }

    /** In a lesson or quiz, the AI that is already teaching keeps going, so the lesson stays consistent. */
    private static String lessonAi(JSONObject chat) {
        JSONObject q = lastUser(chat);
        String mode = q.optString("mode");
        if (!"teach".equals(mode) && !"quiz".equals(mode)) return null;
        JSONArray ms = chat.optJSONArray("messages");
        if (ms == null) return null;
        boolean skippedQuestion = false;
        for (int i = ms.length() - 1; i >= 0; i--) {
            JSONObject m = ms.optJSONObject(i);
            if (m == null) continue;
            if ("user".equals(m.optString("role"))) {
                if (!skippedQuestion) { skippedQuestion = true; continue; }
                if (!mode.equals(m.optString("mode"))) return null;
            } else if (skippedQuestion && !m.optBoolean("error") && !m.optString("ai").isEmpty()) {
                return m.optString("ai");
            }
        }
        return null;
    }

    /**
     * Which AIs answer this question, in order (the first answers; the next take over if it fails).
     * Auto: the app judges how hard the question is and gives it to the one AI chosen for that level
     * (and, if "all AIs on the hardest problems" is on, a hard problem goes to all of them together).
     * All together: every AI solves it and the answers are compared.
     */
    private List<String> plan(JSONObject chat, int level) {
        List<String> order = store.order();
        String ai = store.get("ai");
        if (order.size() < 2 || !("auto".equals(ai) || "all".equals(ai))) return order;
        String mode = lastUser(chat).optString("mode", "ask");
        if ("all".equals(ai)) {
            if (!Router.teamable(mode)) return order;
            List<String> o = new ArrayList<>();
            o.add("team");
            o.addAll(order);
            return o;
        }
        List<String> o = new ArrayList<>(store.forLevel(level));
        String keep = lessonAi(chat);
        if (keep != null && store.has(keep)) { o.remove(keep); o.add(0, keep); }
        else if (level == Router.HARD && "on".equals(store.get("teamhard")) && Router.teamable(mode)
                && countImages(lastUser(chat)) <= 6) {
            o.add(0, "team");
        }
        return o;
    }

    private static String levelName(int level) {
        return level == Router.EASY ? "easy" : level == Router.HARD ? "hard" : "medium";
    }

    private void teamStatus(String chatId, List<String> ais, String[] texts, String[] errs, String judge) {
        try {
            JSONArray a = new JSONArray();
            for (int i = 0; i < ais.size(); i++) {
                a.put(new JSONObject().put("ai", ais.get(i))
                        .put("state", texts[i] != null ? "ok" : errs[i] != null ? "fail" : "work"));
            }
            JSONObject j = new JSONObject().put("ais", a);
            if (judge != null) j.put("judge", judge);
            js("App.onTeam(" + q(chatId) + "," + q(j.toString()) + ")");
        } catch (JSONException ignored) { }
    }

    private static final String SOLVER_NOTE = "\n\n[TEAM MODE: other AIs are solving the same question, and your "
            + "solution will be compared with theirs. Work carefully, check your own working, and state the final "
            + "answer clearly at the end.]";

    /**
     * Every AI with a key solves the question at the same time; then the main AI (or the next one that answered)
     * checks all the solutions against each other and writes the one final answer the student sees.
     */
    private String[] team(String sys, JSONArray conv, Gemini.Call call, Gemini.Listener l, String chatId)
            throws Exception {
        final List<String> ais = store.keyed();
        final int n = ais.size();
        if (n < 2) throw new IOException("Only one AI key is saved.");
        final String[] texts = new String[n], models = new String[n], errs = new String[n];
        teamStatus(chatId, ais, texts, errs, null);
        Thread[] ts = new Thread[n];
        for (int i = 0; i < n; i++) {
            final int k = i;
            final Gemini.Call kc = call.kid();
            ts[i] = new Thread(() -> {
                try {
                    String[] r = ask(ais.get(k), sys + SOLVER_NOTE, conv, kc, soFar -> { }, chatId);
                    models[k] = r[1];
                    texts[k] = r[0];
                } catch (Exception e) {
                    errs[k] = kc.cancelled ? "stopped" : friendly(ais.get(k), e);
                }
                teamStatus(chatId, ais, texts, errs, null);
            }, "team-" + ais.get(k));
            ts[i].start();
        }
        for (Thread t : ts) t.join();
        if (call.cancelled) throw new Gemini.Cancelled();

        JSONArray team = new JSONArray();
        List<Integer> ok = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            JSONObject o = new JSONObject().put("ai", ais.get(i));
            if (texts[i] != null) { o.put("model", models[i]).put("text", texts[i]); ok.add(i); }
            else o.put("error", errs[i] == null ? "No answer." : errs[i]);
            team.put(o);
        }
        if (ok.isEmpty()) {
            StringBuilder why = new StringBuilder("None of the AIs could answer.");
            for (int i = 0; i < n; i++) why.append("\n").append(aiName(ais.get(i))).append(": ").append(errs[i]);
            throw new IOException(why.toString());
        }
        if (ok.size() == 1) {
            int i = ok.get(0);
            l.onText(texts[i]);
            return new String[]{texts[i], models[i], ais.get(i), team.toString()};
        }

        // the check: the solutions go to the main AI (the first in the list that answered)
        StringBuilder sb = new StringBuilder();
        sb.append("[TEAM CHECK: ").append(ok.size()).append(" different AIs solved my last message independently. ")
          .append("Their solutions are below. You are the final examiner. Re-solve the question yourself and check every ")
          .append("solution step by step. Where they differ, find the mistake and decide what is correct. Then write ONE ")
          .append("complete, correct answer for me, in exactly the format your instructions ask for (all the usual steps, ")
          .append("graphs, figures and any required blocks), as if you were answering me directly. Begin with ONE short line: ")
          .append("\"✅ All ").append(ok.size()).append(" AIs agree: <final answer>\" if their final answers agree, or ")
          .append("\"⚠️ The AIs disagreed: <who got what>. Correct: <answer>, because <one short reason>\". ")
          .append("Do not mention this note otherwise.]\n");
        for (int i : ok) {
            sb.append("\n=== Solution by ").append(aiName(ais.get(i))).append(" ===\n").append(texts[i]).append("\n");
        }
        JSONArray judgeConv = new JSONArray(conv.toString());
        JSONObject last = judgeConv.getJSONObject(judgeConv.length() - 1);
        last.getJSONArray("parts").put(new JSONObject().put("text", sb.toString()));

        Exception lastErr = null;
        for (int i : ok) {
            String judge = ais.get(i);
            teamStatus(chatId, ais, texts, errs, judge);
            try {
                String[] r = ask(judge, sys, judgeConv, call, l, chatId);
                return new String[]{r[0], r[1], judge, team.toString()};
            } catch (Gemini.Cancelled e) {
                throw e;
            } catch (Exception e) {
                lastErr = e;
                if (call.cancelled) throw new Gemini.Cancelled();
            }
        }
        // nobody could do the check: show the main AI's own solution
        int i = ok.get(0);
        l.onText(texts[i]);
        return new String[]{texts[i] + "\n\n*(The answers could not be compared this time: "
                + friendly(ais.get(i), lastErr) + ")*", models[i], ais.get(i), team.toString()};
    }


    /**
     * Gets an answer for the last question in the chat.
     * @param only "claude" / "gemini" to ask just that AI (second opinion), or null to follow the settings:
     *             with several keys the main AI answers (or, for a hard problem in Auto mode, all of them
     *             together) and the next one takes over if it fails.
     */
    private void answer(JSONObject chat, String only) {
        final String id = chat.optString("id");
        final Gemini.Call call = new Gemini.Call();
        current = call;
        final boolean auto = only == null && "auto".equals(store.get("ai")) && store.keyCount() >= 2;
        final int level = levelOf(chat);   // every question gets the teaching agent for its level
        final String qmode = lastUser(chat).optString("mode", "ask");
        final boolean picked = !lastUser(chat).optString("hard").isEmpty();
        final boolean strong = level == Router.HARD && "on".equals(store.get("strong"));
        final boolean saver = "on".equals(store.get("saver"));
        final boolean verify = "on".equals(store.get("verify"));
        final int boost = saver ? lastUser(chat).optInt("boost") : 0;   // each Try again: one size stronger
        List<String> order0 = only != null ? java.util.Collections.singletonList(only)
                : saver && auto ? Saver.order(store.keyed(), level, boost, qmode, lessonAi(chat))
                : auto ? plan(chat, level) : plan(chat, Router.MEDIUM);
        // today's spending limit reached: only the free Gemini key answers
        if (!store.paidAllowed()) {
            List<String> free = new ArrayList<>();
            for (String a : order0) if ("gemini".equals(a)) free.add(a);
            if (free.isEmpty() && store.has("gemini")) free.add("gemini");
            if (free.isEmpty()) {
                js("App.onStart(" + q(id) + ")");
                final String msg = "Today's spending limit for Claude and ChatGPT ($" + store.get("budget") + ") is used up, "
                        + "so nothing was sent and no credit was spent. It resets tomorrow. You can raise the limit in "
                        + "Settings → Credit saver, or add a free Gemini key so the app keeps answering for free.";
                work.execute(() -> {
                    try {
                        chat.getJSONArray("messages").put(new JSONObject().put("role", "model").put("error", true)
                                .put("text", msg).put("time", System.currentTimeMillis()));
                    } catch (JSONException ignored) { }
                    chats.save(chat);
                    js("App.onDone(" + q(id) + "," + q(chats.toScreen(chat)) + ")");
                });
                return;
            }
            toast("Today's paid limit is used up — the free Gemini key is answering.");
            order0 = free;
        }
        // a suggestion is a list of questions: free Gemini first, then the cheapest paid model (Claude Haiku), ChatGPT last
        if (only == null && "suggest".equals(qmode)) {
            List<String> o = new ArrayList<>();
            for (String a : new String[]{"gemini", "claude", "openai"}) if (order0.contains(a)) o.add(a);
            if (!o.isEmpty()) order0 = o;
        }
        final List<String> order = order0;
        final boolean second = only != null;
        js("App.onStart(" + q(id) + ")");
        if (!order.isEmpty()) {
            js("App.onRoute(" + q(id) + "," + q(levelName(level)) + "," + q(order.get(0)) + "," + q(Agents.name(level)) + ")");
        }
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
                String sys = Tutor.system(store.get("level"), store.get("lang")) + Saver.SPLIT + Agents.note(level, qmode)
                        + adapt.note(store.get("lang"));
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
                    try {
                        int size = Saver.size(level, boost + (second ? 1 : 0), picked, qmode);
                        if ("suggest".equals(qmode) && !"team".equals(ai)) {
                            store.tier.set("t" + Math.min(size, 1));          // Claude Haiku / ChatGPT Terra at most
                            store.cap.set(Saver.cap(qmode, level, 0));
                            store.effort.set("low");
                        } else if (saver && !"team".equals(ai)) {
                            store.tier.set("t" + size);
                            store.cap.set(Saver.cap(qmode, level, lastUser(chat).optInt("marks")));
                            store.effort.set(Saver.effort(size));
                        } else if (strong) {
                            store.tier.set("best");
                        }
                        store.spent.set(new double[1]);
                        store.purpose.set("check".equals(qmode) ? "answer-sheet check" : "paper".equals(qmode) ? "question paper"
                                : qmode + (boost > 0 ? " (try again)" : ""));
                        String[] r;
                        double cost;
                        String checked = "";
                        try {
                            r = ask(ai, sys, conv, call, l, id);
                            Integer capNow = store.cap.get();
                            if (saver && capNow != null && capNow < 16000 && r[0].contains("got cut off")) {
                                store.cap.set(16000);          // too little room: once more, with full room
                                r = ask(ai, sys, conv, call, l, id);
                            }
                            if (verify && !"team".equals(ai) && !second && Verify.worth(qmode, r[0])) {
                                String[] dc = doubleCheck(ai, size, sys, conv, r, call, l, id, level, qmode,
                                        lastUser(chat).optInt("marks"));
                                if (dc != null) {
                                    r = new String[]{dc[0], dc[1], dc[2], r[3]};
                                    checked = dc[4];
                                }
                            }
                        } finally {
                            double[] sp = store.spent.get();
                            cost = sp == null ? 0 : sp[0];
                            store.tier.remove();
                            store.cap.remove();
                            store.effort.remove();
                            store.spent.remove();
                            store.purpose.remove();
                        }
                        reply.put("role", "model").put("text", r[0]).put("model", r[1]).put("ai", r[2]);
                        if (r[3] != null) reply.put("team", new JSONArray(r[3]));
                        reply.put("level", levelName(level)).put("agent", Agents.name(level));
                        if (cost > 0) reply.put("cost", Math.round(cost * 1e5) / 1e5);
                        if (!checked.isEmpty()) reply.put("checked", checked);
                        if ("paper".equals(qmode)) {
                            reply.put("paper", true);
                            String qt = lastUser(chat).optString("text");
                            java.util.regex.Matcher pc = java.util.regex.Pattern
                                    .compile("Paper code:\\s*([A-Z0-9-]{2,12})").matcher(qt);
                            String sem = pc.find() ? pc.group(1)
                                    : qt.contains("Semester III") ? "SEM-III" : qt.contains("Semester IV") ? "SEM-IV"
                                    : qt.toLowerCase(java.util.Locale.ROOT).contains("full syllabus") ? "FULL" : "PRAC";
                            JSONObject bk = store.newBooklet(sem);
                            reply.put("booklet", bk);
                            store.rememberBooklet(bk.optString("serial"), bk.optString("qb"), id);
                        }
                        if (picked) reply.put("picked", true);
                        if (!"paper".equals(qmode) && !"check".equals(qmode) && wantsPdf(lastUser(chat))) reply.put("autopdf", true);
                        if (second) reply.put("second", true);
                        reply.put("text", adapt.digest(reply.optString("text"), qmode));
                        markScript(forAi, reply, notes);
                        if (notes.length() > 0) reply.put("note", notes.toString());
                        break;
                    } catch (Gemini.Cancelled e) {
                        throw e;
                    } catch (Exception e) {
                        String why = friendly(ai, e);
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
        public String usageInfo() { return store.usage(); }

        @JavascriptInterface
        public String adaptInfo() { return adapt.info(); }

        @JavascriptInterface
        public void adaptSet(String key, String val) { if (key != null && val != null) adapt.set(key, val); }

        @JavascriptInterface
        public void adaptReset() { adapt.reset(); }

        @JavascriptInterface
        public String init() {
            try {
                JSONObject st = new JSONObject();
                for (String n : new String[]{"lang", "level", "theme", "size", "ai", "cmodel", "first", "omodel", "easy", "medium", "hard", "teamhard", "strong", "saver", "verify", "vlang", "budget"}) st.put(n, store.get(n));
                return new JSONObject().put("hasKey", store.ready()).put("hasGemini", store.hasKey())
                        .put("hasClaude", !store.claudeKey().isEmpty()).put("hasOpenai", store.has("openai"))
                        .put("settings", st).toString();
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
                        .put("hasOpenai", store.has("openai")).put("maskedOpenai", store.maskedOpenai())
                        .put("ready", store.ready()).put("version", version()).toString();
            } catch (JSONException e) {
                return "{}";
            }
        }

        /** which = "claude", "openai" or "gemini" */
        @JavascriptInterface
        public void saveKey(String which, String k) {
            if ("claude".equals(which)) store.setClaudeKey(k);
            else if ("openai".equals(which)) store.setOpenaiKey(k);
            else store.setKey(k);
            // Two or more keys: Auto (the AIs work together when a problem needs it). One key: that AI.
            List<String> have = store.keyed();
            String ai = store.get("ai");
            if (have.size() >= 2) {
                if (!"all".equals(ai)) store.set("ai", "auto");
            } else if (have.size() == 1) {
                store.set("ai", have.get(0));
            }
            if (!store.has(store.get("first")) && !have.isEmpty()) store.set("first", have.get(0));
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
            final boolean claude = "claude".equals(which), openai = "openai".equals(which);
            final String saved = claude ? store.claudeKey() : openai ? store.openaiKey() : store.key();
            final String key = Store.clean(k).isEmpty() ? saved : Store.clean(k);
            final String cb = "App.onKeyTest(" + q(claude ? "claude" : openai ? "openai" : "gemini") + ",";
            if (key.isEmpty()) {
                js(cb + "false," + q("Paste a key first.") + ")");
                return;
            }
            work.execute(() -> {
                try {
                    String m = claude ? Claude.test(store, key) : openai ? OpenAI.test(store, key) : Gemini.test(store, key);
                    js(cb + "true," + q("The key works ✓ (AI model: " + m + "). Now tap Save.") + ")");
                } catch (Exception e) {
                    js(cb + "false," + q(friendly(which, e)) + ")");
                }
            });
        }

        // ---------- asking
        /** The hardness the student chose for the next question: easy | medium | hard, or "" to let the app decide. */
        @JavascriptInterface
        public void setNextLevel(String lv) { nextLevel = lv != null && lv.matches("easy|medium|hard") ? lv : ""; }

        @JavascriptInterface
        public boolean send(String chatId, String text, String mode, int marks) {
            if (current != null) return false;
            if (!store.ready()) {
                toast(store.keyCount() == 0 ? "Add a Claude, ChatGPT or Gemini key in Settings first."
                        : "Add your " + aiName(store.get("ai")) + " key in Settings, or pick another AI there.");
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
                String lv = nextLevel;
                nextLevel = "";
                if (lv.matches("easy|medium|hard")) m.put("hard", lv);
                adapt.observe(t, validMode(mode));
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
            if ("on".equals(store.get("saver"))) {
                try {
                    JSONObject lu = lastUser(chat);
                    lu.put("boost", Math.min(3, lu.optInt("boost") + 1));
                } catch (JSONException ignored) { }
            }
            chats.save(chat);
            js("App.onChat(" + q(chats.toScreen(chat)) + ")");
            answer(chat, null);
        }

        /** Ask the other AI the same last question; its answer is added below the first one. */
        @JavascriptInterface
        public void secondOpinion(String chatId, String ai) {
            if (current != null) return;
            if (!ai.matches("claude|openai|gemini")) return;
            if (!store.has(ai)) {
                toast("Add your " + aiName(ai) + " key in Settings first.");
                return;
            }
            JSONObject chat = chats.load(chatId);
            if (chat == null) return;
            answer(chat, ai);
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
                        Uri out = newCameraOutput();
                        Intent i = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
                        i.putExtra(MediaStore.EXTRA_OUTPUT, out);
                        i.setClipData(ClipData.newRawUri("photo", out));
                        i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        startActivityForResult(i, REQ_CAMERA);
                    } else if ("pdf".equals(source)) {
                        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
                        .putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/pdf", "image/*"})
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

        /** The student chose which PDF pages to add (1-based, inclusive). */
        @JavascriptInterface
        public void pdfRange(int from, int to) {
            photos.execute(() -> {
                if (!pdfFile().exists()) { toast("Choose the PDF again."); return; }
                int room = MAX_PAGES - pending().size();
                int a = Math.max(1, Math.min(from, to)), b = Math.max(from, to);
                int count = Math.max(0, Math.min(b - a + 1, room));
                if (count == 0) { done("You can add up to " + MAX_PAGES + " pages at a time."); return; }
                js("App.onPdfProgress('pages', 0)");
                renderPdf(a - 1, count);
            });
        }

        @JavascriptInterface
        public void pdfCancel() {
            photos.execute(() -> {
                //noinspection ResultOfMethodCallIgnored
                pdfFile().delete();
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

        /** Opens the red-ink marked script with the phone's PDF viewer, or shares it. */
        @JavascriptInterface
        public void openPdf(String chatId, int index, boolean share) {
            JSONObject c = chats.load(chatId);
            JSONArray ms = c == null ? null : c.optJSONArray("messages");
            JSONObject m = ms == null ? null : ms.optJSONObject(index);
            String name = m == null ? "" : m.optString("pdf");
            if (name.isEmpty() && m != null) name = m.optString("qpdf");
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

        /** One page picture of the question-paper booklet (JPEG, base64), page i of total. */
        /** All pages of an answer PDF drawn: join them, keep the PDF with the chat, copy it to Downloads and show it. */
        @JavascriptInterface
        public void docDone(String chatId, int index, int total, String title) {
            work.execute(() -> {
                try {
                    JSONObject chat = chats.load(chatId);
                    JSONObject m = chat == null ? null : chat.getJSONArray("messages").optJSONObject(index);
                    if (m == null) throw new IOException("The answer was not found.");
                    File dir = new File(getCacheDir(), "booklet");
                    String name = "d" + System.currentTimeMillis() + ".pdf";
                    File out = new File(chats.imageDir(chatId), name);
                    try (java.io.OutputStream os = new java.io.BufferedOutputStream(new java.io.FileOutputStream(out), 1 << 16)) {
                        JpegPdf pdf = new JpegPdf(os, total);
                        for (int i = 0; i < total; i++) {
                            File f = new File(dir, i + ".jpg");
                            android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
                            o.inJustDecodeBounds = true;
                            android.graphics.BitmapFactory.decodeFile(f.getAbsolutePath(), o);
                            if (o.outWidth <= 0) throw new IOException("Page " + (i + 1) + " is missing.");
                            pdf.addPage(Chats.readAll(f), o.outWidth, o.outHeight);
                        }
                        pdf.finish();
                    }
                    String old = m.optString("dpdf");
                    if (!old.isEmpty()) {
                        File of = chats.image(chatId, old);
                        if (of != null) {
                            //noinspection ResultOfMethodCallIgnored
                            of.delete();
                        }
                    }
                    m.put("dpdf", name);
                    String where = toDownloads(out, title);
                    if (where != null) m.put("dpdfAt", where);
                    chats.save(chat);
                    js("App.onDocPdf(" + q(chatId) + "," + index + "," + q(chats.toScreen(chat)) + "," + q(where == null ? "" : where) + ")");
                } catch (Exception e) {
                    toast("Could not make the PDF: " + e.getMessage());
                    js("App.onDocPdf(" + q(chatId) + "," + index + ",'','')");
                }
            });
        }

        @JavascriptInterface
        public void openDoc(String chatId, int index, boolean share) {
            JSONObject c = chats.load(chatId);
            JSONArray ms = c == null ? null : c.optJSONArray("messages");
            JSONObject m = ms == null ? null : ms.optJSONObject(index);
            String name = m == null ? "" : m.optString("dpdf");
            if (name.isEmpty() || chats.image(chatId, name) == null) { toast("The PDF was not found. Make it again."); return; }
            Uri u = PhotoProvider.imageUri(chatId, name);
            Intent i;
            if (share) {
                Intent send = new Intent(Intent.ACTION_SEND).setType("application/pdf")
                        .putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                send.setClipData(ClipData.newRawUri("pdf", u));
                i = Intent.createChooser(send, "Share PDF");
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
        public boolean paperPage(int i, int total, String b64) {
            try {
                File dir = new File(getCacheDir(), "booklet");
                //noinspection ResultOfMethodCallIgnored
                dir.mkdirs();
                if (i == 0) {
                    File[] old = dir.listFiles();
                    if (old != null) for (File f : old) {
                        //noinspection ResultOfMethodCallIgnored
                        f.delete();
                    }
                }
                try (java.io.FileOutputStream o = new java.io.FileOutputStream(new File(dir, i + ".jpg"))) {
                    o.write(Base64.decode(b64, Base64.DEFAULT));
                }
                return true;
            } catch (IOException | RuntimeException e) {
                return false;
            }
        }

        /** All pages drawn: save the booklet PDF with the chat and show it. */
        @JavascriptInterface
        public void paperDone(String chatId, int index, int total) {
            work.execute(() -> {
                try {
                    JSONObject chat = chats.load(chatId);
                    JSONObject m = chat == null ? null : chat.getJSONArray("messages").optJSONObject(index);
                    if (m == null) throw new IOException("The paper was not found.");
                    File dir = new File(getCacheDir(), "booklet");
                    String name = "q" + System.currentTimeMillis() + ".pdf";
                    File out = new File(chats.imageDir(chatId), name);
                    try (java.io.OutputStream os = new java.io.BufferedOutputStream(new java.io.FileOutputStream(out), 1 << 16)) {
                        JpegPdf pdf = new JpegPdf(os, total);
                        for (int i = 0; i < total; i++) {
                            File f = new File(dir, i + ".jpg");
                            android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
                            o.inJustDecodeBounds = true;
                            android.graphics.BitmapFactory.decodeFile(f.getAbsolutePath(), o);
                            if (o.outWidth <= 0) throw new IOException("Page " + (i + 1) + " is missing.");
                            pdf.addPage(Chats.readAll(f), o.outWidth, o.outHeight);
                        }
                        pdf.finish();
                    }
                    String oldPdf = m.optString("qpdf");
                    if (!oldPdf.isEmpty()) {
                        File old = chats.image(chatId, oldPdf);
                        if (old != null) {
                            //noinspection ResultOfMethodCallIgnored
                            old.delete();
                        }
                    }
                    m.put("qpdf", name);
                    chats.save(chat);
                    js("App.onPaperPdf(" + q(chatId) + "," + index + "," + q(chats.toScreen(chat)) + ")");
                } catch (Exception e) {
                    toast("Could not make the PDF: " + e.getMessage());
                    js("App.onPaperPdf(" + q(chatId) + "," + index + ",'')");
                }
            });
        }

        /** "Save as PDF" for a question paper: Android's print screen, with the paper laid out for A4. */
        @JavascriptInterface
        public void printPaper(String title) {
            main.post(() -> {
                try {
                    android.print.PrintManager pm = (android.print.PrintManager) getSystemService(PRINT_SERVICE);
                    String name = (title == null || title.trim().isEmpty() ? "Question paper" : title.trim())
                            .replaceAll("[\\\\/:*?\"<>|]", " ");
                    pm.print(name, web.createPrintDocumentAdapter(name), new android.print.PrintAttributes.Builder()
                            .setMediaSize(android.print.PrintAttributes.MediaSize.ISO_A4)
                            .setMinMargins(android.print.PrintAttributes.Margins.NO_MARGINS).build());
                } catch (RuntimeException e) {
                    toast("Could not open the print screen: " + e.getMessage());
                }
            });
        }

        /** The app's own voice typing. Returns "on", or "google" when no Gemini or ChatGPT key can write it down. */
        @JavascriptInterface
        public String voiceStart() {
            if (!store.has("gemini") && !store.has("openai")) return "google";
            if (voiceBusy || voice.running()) return "on";
            main.post(() -> voiceBegin());
            return "on";
        }

        @JavascriptInterface
        public void voiceStop() { main.post(() -> voiceFinish()); }

        @JavascriptInterface
        public void voiceCancel() { main.post(() -> voice.cancel()); }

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

    // ------------------------------------------------------------------ camera

    /**
     * Where the camera app should save the photo. On Android 10+ this is a new, empty entry in the phone's photo
     * store (Pictures/Physics AI): camera apps (Oppo / ColorOS included) save there reliably. The entry is deleted
     * again once the photo has been read, so the photo stays private to this app. Older phones: our own file.
     * Remembered in prefs because the phone may close this app while the camera is open.
     */
    private Uri newCameraOutput() {
        Uri out = null;
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                android.content.ContentValues v = new android.content.ContentValues();
                v.put(MediaStore.Images.Media.DISPLAY_NAME, "camera_" + System.currentTimeMillis() + ".jpg");
                v.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
                v.put(MediaStore.Images.Media.RELATIVE_PATH, android.os.Environment.DIRECTORY_PICTURES + "/Physics AI");
                out = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
            } catch (RuntimeException ignored) {
                out = null;
            }
        }
        if (out == null) {
            //noinspection ResultOfMethodCallIgnored
            PhotoProvider.captureFile(this).delete();
            out = PhotoProvider.captureUri();
        }
        getSharedPreferences("camera", MODE_PRIVATE).edit().putString("out", out.toString()).commit();
        return out;
    }

    private void dropCameraOutput(Uri out) {
        if (out == null || !"media".equals(out.getAuthority())) return;
        try {
            getContentResolver().delete(out, null, null);
        } catch (RuntimeException ignored) {
            // already gone
        }
    }

    /** The camera is back: find the photo wherever the camera app put it, then add it like a gallery photo. */
    private void onCamera(int res, Intent data) {
        android.content.SharedPreferences sp = getSharedPreferences("camera", MODE_PRIVATE);
        String saved = sp.getString("out", null);
        sp.edit().remove("out").apply();
        final Uri out = saved == null ? null : Uri.parse(saved);
        if (res != RESULT_OK) { dropCameraOutput(out); return; }
        final List<Uri> places = new ArrayList<>();
        if (out != null) places.add(out);
        if (data != null && data.getData() != null && !data.getData().equals(out)) places.add(data.getData());
        File f = PhotoProvider.captureFile(this);
        Uri own = Uri.fromFile(f);
        if (out == null || "media".equals(out.getAuthority())) {
            if (f.exists()) places.add(own);
        } else {
            places.remove(out);
            places.add(own);   // our own file: read it directly
        }
        toast("Reading the photo…");
        new Thread(() -> {
            try {
                Uri u = Photos.firstReadable(getContentResolver(), places, getCacheDir());
                loadPhotos(java.util.Collections.singletonList(u));                               // queued on the photo thread…
                photos.execute(() -> dropCameraOutput(out));   // …and the camera's copy deleted after it is read
            } catch (Exception e) {
                dropCameraOutput(out);
                toast(e.getMessage() == null ? "Could not read the photo. Try again, or pick it from the gallery." : e.getMessage());
            }
        }, "camera").start();
    }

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
        if (req == REQ_CAMERA) { onCamera(res, data); return; }
        if (res != RESULT_OK) return;
        if (req == REQ_GALLERY && data != null) {
            List<Uri> us = new ArrayList<>();
            ClipData cd = data.getClipData();
            if (cd != null) for (int k = 0; k < cd.getItemCount(); k++) us.add(cd.getItemAt(k).getUri());
            else if (data.getData() != null) us.add(data.getData());
            if (!us.isEmpty()) loadPhotos(us);
        } else if (req == REQ_PDF && data != null && data.getData() != null) {
            Uri u = data.getData();
            String type = null;
            try {
                type = getContentResolver().getType(u);
            } catch (RuntimeException ignored) { }
            if (type != null && type.startsWith("image/")) loadPhotos(java.util.Collections.singletonList(u));   // a photo picked here works too
            else loadPdf(u);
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
