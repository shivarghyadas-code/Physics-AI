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
 * A doubt solver and nothing else: the student sends a question or a topic they cannot understand (typed, spoken or
 * a photo), the app judges how hard it is, gives it to the right AI (Claude, ChatGPT or Gemini), a second AI checks
 * the answer against the board's rules when it matters, and the teacher's explanation comes back.
 * The screen is a local web page (assets/index.html); this class is the bridge.
 */
public final class MainActivity extends Activity {
    private static final String SUBJECT = "physics";   // math | physics | chemistry
    private static final int REQ_CAMERA = 1, REQ_GALLERY = 2, REQ_VOICE = 3, REQ_MIC = 11;
    private static final int MAX_TURNS = 16, MAX_PHOTOS_SENT = 4;

    private WebView web;
    private Store store;
    private Chats chats;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService work = Executors.newSingleThreadExecutor();
    private final ExecutorService photos = Executors.newSingleThreadExecutor();
    private volatile String nextLevel = "";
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
        work.execute(this::cleanOldFiles);
        store.refreshRate();

        web = new WebView(this);
        web.setBackgroundColor(dark ? 0xFF11121A : 0xFFF4F5FB);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setDomStorageEnabled(false);
        s.setSupportZoom(false);
        s.setTextZoom(100);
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

    /** Files of the removed features (uploaded PDFs, marked scripts, the learning profile): not needed any more. */
    private void cleanOldFiles() {
        for (String d : new String[]{"pdfs", "pdfbooks", "uploads"}) deleteTree(new File(getFilesDir(), d));
        deleteTree(new File(getCacheDir(), "pdfpend"));
        getSharedPreferences("adapt", MODE_PRIVATE).edit().clear().apply();
    }

    private static void deleteTree(File f) {
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (pageReady) handleIncoming(intent); else incoming = intent;
    }

    /** Text or a photo shared to the app from another app, or text selected anywhere. */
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

    // ------------------------------------------------------------------ the conversation sent to the AI

    /**
     * The conversation for one AI. useRead: a photo that free Gemini has already read out is sent as that text, not as
     * a picture, so a paid model does not pay to look at it again.
     */
    private JSONArray contents(JSONObject chat, boolean useRead) throws JSONException, IOException {
        JSONArray ms = chat.getJSONArray("messages");
        String id = chat.getString("id");
        int start = Math.max(0, ms.length() - MAX_TURNS);
        int photosLeft = MAX_PHOTOS_SENT;
        boolean[] sendPhoto = new boolean[ms.length()];
        for (int i = ms.length() - 1; i >= start; i--) {
            int n = Chats.imgs(ms.getJSONObject(i)).size();
            if (n > 0 && n <= photosLeft) { sendPhoto[i] = true; photosLeft -= n; }
        }
        JSONArray out = new JSONArray();
        String lastRole = "";
        JSONArray parts = null;
        for (int i = start; i < ms.length(); i++) {
            JSONObject m = ms.getJSONObject(i);
            if (m.optBoolean("error")) continue;
            String role = "model".equals(m.optString("role")) ? "model" : "user";
            if (out.length() == 0 && role.equals("model")) continue;
            if (!role.equals(lastRole)) {
                parts = new JSONArray();
                out.put(new JSONObject().put("role", role).put("parts", parts));
                lastRole = role;
            }
            if (role.equals("user")) {
                List<String> imgs = Chats.imgs(m);
                String read = useRead ? m.optString("read") : "";
                if (!read.isEmpty()) {
                    parts.put(new JSONObject().put("text", "[My photo of the question, read out exactly by another AI:]\n" + read));
                    imgs = new ArrayList<>();
                }
                for (String name : imgs) {
                    if (!sendPhoto[i]) { parts.put(new JSONObject().put("text", "[The student sent a photo here earlier.]")); break; }
                    File f = chats.image(id, name);
                    if (f == null) continue;
                    parts.put(new JSONObject().put("inlineData", new JSONObject().put("mimeType", "image/jpeg")
                            .put("data", Base64.encodeToString(Chats.readAll(f), Base64.NO_WRAP))));
                }
                String text = m.optString("text").trim();
                if (text.isEmpty()) text = "I can't understand this question in the photo. Solve it and explain it to me.";
                parts.put(new JSONObject().put("text", text));
            } else {
                parts.put(new JSONObject().put("text", m.optString("text")));
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ who answers

    private static String aiName(String ai) {
        switch (ai == null ? "" : ai) {
            case "claude": return "Claude";
            case "openai": return "ChatGPT";
            default: return "Gemini";
        }
    }

    private static String friendly(String ai, Throwable e) {
        if ("claude".equals(ai)) return Claude.friendly(e);
        if ("openai".equals(ai)) return OpenAI.friendly(e);
        return Gemini.friendly(e);
    }

    private String[] ask(String ai, String sys, JSONArray conv, Gemini.Call call, Gemini.Listener l) throws Exception {
        String[] r = "claude".equals(ai) ? Claude.answer(store, sys, conv, call, l)
                : "openai".equals(ai) ? OpenAI.answer(store, sys, conv, call, l)
                : Gemini.answer(store, sys, conv, call, l);
        return new String[]{r[0], r[1], ai};
    }

    private static JSONObject lastUser(JSONObject chat) {
        JSONArray ms = chat.optJSONArray("messages");
        if (ms != null) for (int i = ms.length() - 1; i >= 0; i--) {
            JSONObject m = ms.optJSONObject(i);
            if (m != null && "user".equals(m.optString("role"))) return m;
        }
        return new JSONObject();
    }

    /** The teacher's last good answer before the newest question, or null. */
    private static JSONObject previousAnswer(JSONObject chat) {
        JSONArray ms = chat.optJSONArray("messages");
        if (ms == null) return null;
        boolean skipped = false;
        for (int i = ms.length() - 1; i >= 0; i--) {
            JSONObject m = ms.optJSONObject(i);
            if (m == null) continue;
            if ("user".equals(m.optString("role"))) {
                if (skipped) continue;
                skipped = true;
            } else if (skipped && !m.optBoolean("error")) {
                return m;
            }
        }
        return null;
    }

    private static int levelNum(String s) {
        return "easy".equals(s) ? Router.EASY : "hard".equals(s) ? Router.HARD : Router.MEDIUM;
    }

    private static String levelName(int level) {
        return level == Router.EASY ? "easy" : level == Router.HARD ? "hard" : "medium";
    }

    /**
     * How hard the newest message is: the student's own pick; for a short follow-up ("didn't understand", "why step
     * 3?") the same level as the answer it is about, so the same teacher continues; else judged from the question.
     */
    private int levelOf(JSONObject chat) {
        JSONObject u = lastUser(chat);
        String picked = u.optString("hard");
        if (picked.matches("easy|medium|hard")) return levelNum(picked);
        String t = u.optString("text").trim();
        int photos = Chats.imgs(u).size();
        JSONObject prev = previousAnswer(chat);
        if (prev != null && photos == 0 && t.length() < 140 && !prev.optString("level").isEmpty()) {
            return levelNum(prev.optString("level"));
        }
        return Router.level("ask", t, photos, 0, "board");
    }

    /** The AI that double-checks: a different one, free Gemini first; the same one if it is the only key. */
    private String checker(String ai) {
        for (String a : new String[]{"gemini", "claude", "openai"}) {
            if (!a.equals(ai) && store.has(a) && ("gemini".equals(a) || store.paidAllowed())) return a;
        }
        return null;
    }

    // ------------------------------------------------------------------ the AIs share the work, each doing what it does cheapest

    private static final String READER = "You read a photo of a student's question for a teacher who cannot see it. Write the "
            + "question out EXACTLY: every word, number, unit, symbol, option (a), (b)…, sub-part and given data, with maths in "
            + "LaTeX ($...$) and chemical formulas as text. If there is a figure, diagram, circuit, graph or table, describe it "
            + "completely in words (every label, value, position, angle, connection and arrow) so the question can be solved "
            + "without seeing it. If there is handwritten working by the student, copy that too, marked [student's working]. "
            + "Do NOT solve anything. If the photo cannot be read, reply only: UNREADABLE";

    /** Paid AIs that should not do the cheap jobs themselves. */
    private static boolean paid(String ai) { return "claude".equals(ai) || "openai".equals(ai); }

    /** The cheapest AI for a side job (reading a photo, drawing a diagram): free Gemini, else the smallest paid model. */
    private List<String> cheapest() {
        List<String> o = new ArrayList<>();
        if (store.has("gemini")) o.add("gemini");
        if (store.paidAllowed()) for (String a : new String[]{"claude", "openai"}) if (store.has(a)) o.add(a);
        return o;
    }

    /**
     * Job 1: free Gemini reads the newest photo and writes it out as text, once. A paid solver then reads that text
     * instead of paying for the picture (and every later message in the chat reuses it).
     */
    private void readPhoto(JSONObject chat, Gemini.Call call, String id, List<String> steps) throws Gemini.Cancelled {
        JSONObject u = lastUser(chat);
        if (Chats.imgs(u).isEmpty() || !u.optString("read").isEmpty() || !store.has("gemini")) return;
        route(id, "📷 Gemini is reading the photo (free)…");
        try {
            JSONArray parts = new JSONArray();
            for (String name : Chats.imgs(u)) {
                File f = chats.image(id, name);
                if (f != null) parts.put(new JSONObject().put("inlineData", new JSONObject().put("mimeType", "image/jpeg")
                        .put("data", Base64.encodeToString(Chats.readAll(f), Base64.NO_WRAP))));
            }
            if (parts.length() == 0) return;
            parts.put(new JSONObject().put("text", "Read out the question in this photo."));
            JSONArray conv = new JSONArray().put(new JSONObject().put("role", "user").put("parts", parts));
            store.purpose.set("read photo");
            String t = ask("gemini", READER, conv, call, s -> { })[0].trim();
            if (t.length() > 15 && !t.contains("UNREADABLE")) {
                u.put("read", t);
                chats.save(chat);
                steps.add("Gemini read the photo");
            }
        } catch (Gemini.Cancelled e) {
            throw e;
        } catch (Exception ignored) {
            // the solver looks at the photo itself
        } finally {
            store.purpose.remove();
        }
    }

    private static final java.util.regex.Pattern DRAW = java.util.regex.Pattern.compile("```\\s*draw\\s*\\n([\\s\\S]*?)```");

    /**
     * Job 2: the solver only describes each diagram (a few words); the cheapest AI draws it as SVG. A diagram is many
     * output tokens, the most expensive kind on Opus or Astra, so this is where most of the saving is.
     */
    private String drawDiagrams(String text, String question, Gemini.Call call, Gemini.Listener l, String id,
                                List<String> steps) throws Gemini.Cancelled {
        java.util.regex.Matcher m = DRAW.matcher(text);
        if (!m.find()) return text;
        m.reset();
        List<String> artists = cheapest();
        StringBuilder out = new StringBuilder();
        int last = 0, drawn = 0;
        String who = null;
        String current = text;
        while (m.find()) {
            String desc = m.group(1).trim();
            String svg = null;
            for (String a : artists) {
                route(id, "✏️ " + aiName(a) + " is drawing the diagram" + ("gemini".equals(a) ? " (free)…" : "…"));
                try {
                    store.tier.set("t0");
                    store.cap.set(4000);
                    store.effort.set("low");
                    store.purpose.set("draw diagram");
                    JSONArray conv = new JSONArray().put(new JSONObject().put("role", "user").put("parts", new JSONArray()
                            .put(new JSONObject().put("text", "The question: " + question + "\n\nDraw this diagram:\n" + desc))));
                    String r = ask(a, Teacher.artist(SUBJECT), conv, call, s -> { })[0];
                    int x = r.indexOf("<svg"), y = r.lastIndexOf("</svg>");
                    if (x >= 0 && y > x) { svg = r.substring(x, y + 6); who = a; break; }
                } catch (Gemini.Cancelled e) {
                    throw e;
                } catch (Exception ignored) {
                    // the next AI tries
                }
            }
            out.append(text, last, m.start());
            if (svg != null) { out.append("```svg\n").append(svg).append("\n```"); drawn++; }
            else out.append("> 🖼️ **Diagram to draw:** ").append(desc.replace("\n", " "));
            last = m.end();
            current = out + text.substring(last);
            l.onText(current);
        }
        out.append(text.substring(last));
        if (drawn > 0) steps.add(aiName(who) + " drew " + (drawn == 1 ? "the diagram" : drawn + " diagrams"));
        return out.toString();
    }

    // ------------------------------------------------------------------ one answer, made by three AIs

    /** A short follow-up to an earlier answer ("didn't understand", "why step 3?", the buttons under an answer). */
    private static boolean followUp(JSONObject chat) {
        JSONObject u = lastUser(chat);
        JSONObject prev = previousAnswer(chat);
        return prev != null && Chats.imgs(u).isEmpty() && u.optString("text").trim().length() < 140 && !prev.optString("level").isEmpty();
    }

    /** Puts Claude's teaching parts around ChatGPT's board answer. */
    private static String joinParts(String teach, String board) {
        int k = teach.indexOf("===AFTER===");
        String before = (k < 0 ? teach : teach.substring(0, k)).trim();
        String after = k < 0 ? "" : teach.substring(k + 11).trim();
        return (before.isEmpty() ? "" : before + "\n\n") + board.trim() + (after.isEmpty() ? "" : "\n\n" + after);
    }

    /**
     * One problem, each part done by the AI that does it cheapest: free Gemini reads the photo, ChatGPT's small model
     * solves it (the board answer), free Gemini checks the working, Claude Haiku writes the explanation around it, and
     * free Gemini draws the pictures. Throws if ChatGPT cannot solve it; then the usual way answers.
     */
    private JSONObject team(JSONObject chat, Gemini.Call call, String id, int level, Gemini.Listener l,
                            List<String> steps, String question, boolean verify) throws Exception {
        readPhoto(chat, call, id, steps);
        String lang = store.get("lang");
        JSONArray conv = contents(chat, true);
        String sys = (Teacher.system(SUBJECT, lang, store.has("gemini")) + Teacher.exam(store.get("exam")));
        double[] spent = new double[1];
        JSONArray bill = new JSONArray();
        store.spent.set(spent);
        store.bill.set(bill);
        try {
            int bs = level == Router.HARD ? 1 : 0;   // ChatGPT Terra for hard, Luna for medium: the cheapest that solve well
            route(id, "✍️ ChatGPT is solving it (the board answer)…");
            store.tier.set("t" + bs);
            store.cap.set(level == Router.HARD ? 9000 : 6000);
            store.effort.set(level == Router.HARD ? "medium" : "low");
            store.purpose.set("solve");
            String[] b = ask("openai", sys + Teacher.BOARD_ONLY, conv, call, l);
            String board = b[0], boardModel = b[1], tag = "";
            if (verify && store.has("gemini")) {
                route(id, "🔎 Gemini is checking ChatGPT's working against the board rules (free)…");
                JSONObject v = null;
                try {
                    store.purpose.set("check");
                    v = Verify.verdict(ask("gemini", Verify.SYSTEM, Verify.conversation(conv, board), call, s -> { })[0]);
                } catch (Gemini.Cancelled e) {
                    throw e;
                } catch (Exception ignored) {
                    // no check this time
                }
                if (Verify.major(v)) {
                    route(id, "✏️ Gemini found a mistake — ChatGPT is writing the board answer again carefully…");
                    store.tier.set("t" + (bs + 1));
                    store.cap.set(9000);
                    store.effort.set("medium");
                    store.purpose.set("fix board answer");
                    String[] b2 = ask("openai", sys + Teacher.BOARD_ONLY + Verify.redoNote(v), conv, call, l);
                    board = b2[0];
                    boardModel = b2[1];
                    tag = "fixed:gemini";
                } else if (v != null) {
                    tag = "ok:gemini";
                }
            }
            route(id, "🧑‍🏫 Claude is writing the explanation around it…");
            store.tier.set("t0");                // Claude Haiku
            store.cap.set(5000);
            store.purpose.set("teach");
            final String fb = board;
            String text, teachModel = "";
            try {
                String[] t = ask("claude", sys + Teacher.TEACH_AROUND + board, conv, call, soFar -> l.onText(joinParts(soFar, fb)));
                text = joinParts(t[0], board);
                teachModel = t[1];
            } catch (Gemini.Cancelled e) {
                throw e;
            } catch (Exception e) {
                text = board;                    // Claude could not: the board answer alone
                steps.add("Claude could not write the explanation (" + Claude.friendly(e) + ")");
            }
            text = drawDiagrams(text, question, call, l, id, steps);
            JSONObject reply = new JSONObject().put("role", "model").put("text", text).put("ai", "team")
                    .put("model", boardModel + (teachModel.isEmpty() ? "" : "+" + teachModel)).put("level", levelName(level))
                    .put("cost", Math.round(spent[0] * 1e7) / 1e7).put("inr", store.inr()).put("bill", bill);
            if (!tag.isEmpty()) reply.put("checked", tag);
            if (!steps.isEmpty()) reply.put("steps", new JSONArray(steps));
            return reply;
        } finally {
            store.tier.remove(); store.cap.remove(); store.effort.remove(); store.purpose.remove();
            store.spent.remove(); store.bill.remove();
        }
    }

    private void route(String id, String text) { js("App.onRoute(" + q(id) + "," + q(text) + ")"); }

    /**
     * Second AI checks the answer like a strict board examiner. Only on a real mistake is the answer written again:
     * by a strong paid model if the first was a small or free one (and today's limit allows), else by the same AI.
     * Returns {text, model, ai, tag} or null when no change.
     */
    /**
     * Who checks an answer. Free Gemini solved it: the small paid models check it, which costs almost nothing —
     * Claude Haiku for a medium problem, Claude Haiku AND ChatGPT Luna at the same time for a hard one. A paid AI
     * solved it: free Gemini checks.
     */
    private boolean beast() { return "beast".equals(store.get("exam")); }

    private List<String> checkers(String solver, int level) {
        List<String> o = new ArrayList<>();
        if (beast()) {   // Beast mode: every other AI checks, free Gemini and a strong paid model, at the same time
            for (String a : new String[]{"gemini", "openai", "claude"}) {
                if (!a.equals(solver) && store.has(a) && ("gemini".equals(a) || store.paidAllowed())) o.add(a);
            }
            return o;
        }
        if ("gemini".equals(solver)) {
            if (store.paidAllowed()) for (String a : new String[]{"claude", "openai"}) if (store.has(a)) o.add(a);
            if (level != Router.HARD && o.size() > 1) o = o.subList(0, 1);
        } else {
            String c = checker(solver);
            if (c != null) o.add(c);
        }
        return o;
    }

    private static String names(List<String> ais) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < ais.size(); i++) b.append(i == 0 ? "" : i == ais.size() - 1 ? " and " : ", ").append(aiName(ais.get(i)));
        return b.toString();
    }

    /** One checker's verdict, in its own thread; its cost is added to the answer's bill. */
    private JSONObject checkOne(String who, String solver, JSONArray conv, String answer, Gemini.Call call,
                                double[] spentInto, JSONArray billInto) {
        store.tier.set(beast() ? "t2" : "gemini".equals(solver) ? "t0" : "t1");   // Claude Haiku / ChatGPT Luna: a check costs paise (Beast: Sonnet / Sol)
        store.cap.set(2500);
        store.effort.set("low");
        store.purpose.set("check");
        store.spent.set(new double[1]);
        store.bill.set(new JSONArray());
        try {
            return Verify.verdict(ask(who, Verify.SYSTEM, Verify.conversation(conv, answer), call, s -> { })[0]);
        } catch (Exception e) {
            return null;
        } finally {
            synchronized (billInto) {
                double[] sp = store.spent.get();
                if (sp != null) spentInto[0] += sp[0];
                JSONArray b = store.bill.get();
                for (int i = 0; b != null && i < b.length(); i++) billInto.put(b.opt(i));
            }
            store.tier.remove(); store.cap.remove(); store.effort.remove(); store.purpose.remove();
            store.spent.remove(); store.bill.remove();
        }
    }

    /**
     * The other AIs check the answer like strict board examiners (together, at the same time). Only when one finds a
     * real mistake is it written again, by Claude Sonnet (or ChatGPT Sol).
     * Returns {text, model, ai, tag} or null when nothing was checked.
     */
    private String[] doubleCheck(String ai, int level, String lang, JSONArray conv, String[] r, Gemini.Call call,
                                 Gemini.Listener l, String id) throws Exception {
        List<String> who = checkers(ai, level);
        if (who.isEmpty() || call.cancelled) return null;
        route(id, "🔎 " + names(who) + (who.size() > 1 ? " are" : " is") + " checking the answer against the board rules…");
        final double[] spentInto = new double[1];
        final JSONArray billInto = store.bill.get() == null ? new JSONArray() : store.bill.get();
        final JSONObject[] vs = new JSONObject[who.size()];
        List<Thread> ts = new ArrayList<>();
        for (int i = 0; i < who.size(); i++) {
            final int k = i;
            Thread t = new Thread(() -> vs[k] = checkOne(who.get(k), ai, conv, r[0], call, spentInto, billInto), "check-" + k);
            ts.add(t);
            t.start();
        }
        for (Thread t : ts) t.join();
        double[] sp = store.spent.get();
        if (sp != null) sp[0] += spentInto[0];
        if (call.cancelled) throw new Gemini.Cancelled();
        // every real mistake any checker found
        JSONObject v = null;
        List<String> found = new ArrayList<>(), ok = new ArrayList<>();
        for (int i = 0; i < who.size(); i++) {
            if (vs[i] == null) continue;
            if (Verify.major(vs[i])) {
                found.add(who.get(i));
                if (v == null) v = new JSONObject().put("severity", "major").put("issues", new JSONArray()).put("final", vs[i].optString("final"));
                JSONArray is = vs[i].optJSONArray("issues");
                for (int j = 0; is != null && j < is.length(); j++) v.getJSONArray("issues").put(aiName(who.get(i)) + ": " + is.optString(j));
            } else {
                ok.add(who.get(i));
            }
        }
        if (v == null) return ok.isEmpty() ? null : new String[]{r[0], r[1], r[2], "ok:" + String.join("+", ok)};
        String tag = String.join("+", found);
        String redo = ai;
        int redoSize = beast() ? 3 : 2;   // a real mistake: Claude Sonnet / ChatGPT Sol writes it again (Beast and ↻ Try again: Opus)
        if (store.paidAllowed()) {
            if (store.has("claude")) redo = "claude"; else if (store.has("openai")) redo = "openai";
        } else {
            redo = store.has("gemini") ? "gemini" : ai;
        }
        route(id, "✏️ A mistake was found — " + aiName(redo) + " is writing it again carefully…");
        store.tier.set("t" + redoSize);
        store.cap.set(12000);
        store.effort.set(Saver.effort(redoSize));
        store.purpose.set("rewrite after check");
        try {
            String sys = (Teacher.system(SUBJECT, lang, paid(redo) && !cheapest().isEmpty()) + Teacher.exam(store.get("exam"))) + Verify.redoNote(v);
            String[] r2 = ask(redo, sys, conv, call, l);
            return new String[]{r2[0], r2[1], r2[2], "fixed:" + tag};
        } catch (Gemini.Cancelled e) {
            throw e;
        } catch (Exception e) {
            StringBuilder w = new StringBuilder(r[0]).append("\n\n> ⚠️ **Check:** ").append(names(found))
                    .append(" found possible mistakes:");
            JSONArray is = v.optJSONArray("issues");
            for (int i = 0; is != null && i < Math.min(8, is.length()); i++) w.append("\n> - ").append(is.optString(i));
            l.onText(w.toString());
            return new String[]{w.toString(), r[1], r[2], "warn:" + tag};
        }
    }

    /**
     * Answers the newest message. boost = how many times "Try again" was tapped: each time a stronger model.
     * Easy → small model (free Gemini by default); medium → Claude Sonnet / ChatGPT Sol; hard → the strongest: Claude Opus /
     * ChatGPT Astra, and its answer is checked by a second AI. Each AI that fails hands over to the next.
     */
    private void answer(JSONObject chat) {
        final String id = chat.optString("id");
        final Gemini.Call call = new Gemini.Call();
        current = call;
        final JSONObject u = lastUser(chat);
        final boolean beastMode = beast();
        final int level = beastMode ? Router.HARD : levelOf(chat);
        final int boost = u.optInt("boost");
        final int size = beastMode ? 3 : Math.min(3, (level == Router.EASY ? 0 : level == Router.MEDIUM ? 2 : 3) + boost);
        final boolean verify = "on".equals(store.get("verify")) && level != Router.EASY;
        List<String> order0 = store.order(level);
        if (beastMode) {   // Beast mode: the strongest model solves (Claude Opus, else ChatGPT Astra), Gemini only if neither works
            order0 = new ArrayList<>();
            for (String a : new String[]{"claude", "openai", "gemini"}) if (store.has(a)) order0.add(a);
        }
        if (boost > 0) {   // Try again: a paid AI first, if there is one
            List<String> o = new ArrayList<>();
            for (String a : new String[]{"claude", "openai"}) if (order0.contains(a)) o.add(a);
            for (String a : order0) if (!o.contains(a)) o.add(a);
            order0 = o;
        }
        if (!store.paidAllowed()) {
            List<String> free = new ArrayList<>();
            if (store.has("gemini")) free.add("gemini");
            if (free.isEmpty()) {
                js("App.onStart(" + q(id) + ")");
                final String msg = "Today's spending limit for Claude and ChatGPT (" + store.rupees(store.budget()) + ") is used up, "
                        + "so nothing was sent. It resets tomorrow. Raise the limit in Settings, or add a free Gemini key.";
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
        JSONObject prevA = previousAnswer(chat);
        if (boost == 0 && followUp(chat) && prevA != null && "team".equals(prevA.optString("ai")) && store.has("claude") && store.paidAllowed()) {
            List<String> o = new ArrayList<>();
            o.add("claude");
            for (String a : order0) if (!o.contains(a)) o.add(a);
            order0 = o;
        }
        final boolean cheapFollow = boost == 0 && followUp(chat) && prevA != null && "team".equals(prevA.optString("ai"));
        final List<String> order = order0;
        js("App.onStart(" + q(id) + ")");
        if (!order.isEmpty()) {
            route(id, (level == Router.EASY ? "Easy doubt" : level == Router.HARD ? "Hard problem" : "Problem")
                    + " → " + aiName(order.get(0)) + " is solving it…");
        }
        work.execute(() -> {
            final long[] lastPush = {0};
            final String[] partial = {""};
            JSONObject reply = new JSONObject();
            StringBuilder notes = new StringBuilder();
            try {
                final List<String> steps = new ArrayList<>();
                Gemini.Listener l = soFar -> {
                    partial[0] = soFar;
                    long now = System.currentTimeMillis();
                    if (now - lastPush[0] > 90) {
                        lastPush[0] = now;
                        js("App.onDelta(" + q(id) + "," + q(soFar) + ")");
                    }
                };
                boolean split = !beastMode && level != Router.EASY && boost == 0 && !followUp(chat) && "auto".equals(store.get("ai"))
                        && store.has("claude") && store.has("openai") && store.paidAllowed();
                if (split) {
                    try {
                        reply = team(chat, call, id, level, l, steps, lastUser(chat).optString("text") + "\n" + lastUser(chat).optString("read"), verify);
                    } catch (Gemini.Cancelled e) {
                        throw e;
                    } catch (Exception e) {
                        notes.append("ChatGPT could not solve it (").append(OpenAI.friendly(e)).append("), so it was answered the usual way. ");
                        reply = new JSONObject();
                        partial[0] = "";
                        steps.clear();
                    }
                }
                if (!beastMode && !order.isEmpty() && paid(order.get(0)) && reply.length() == 0) readPhoto(chat, call, id, steps);
                String question = lastUser(chat).optString("text");
                if (!lastUser(chat).optString("read").isEmpty()) question += "\n" + lastUser(chat).optString("read");
                for (int i = 0; i < order.size() && reply.length() == 0; i++) {
                    String ai = order.get(i);
                    // a paid solver: reads Gemini's text of the photo, and leaves the diagrams to the cheapest AI
                    final boolean share = paid(ai) && !cheapest().isEmpty();
                    JSONArray conv = contents(chat, paid(ai) && !beastMode);   // Beast mode: the solver sees the photo itself
                    String sys = (Teacher.system(SUBJECT, store.get("lang"), share) + Teacher.exam(store.get("exam")));
                    if (i > 0 || !steps.isEmpty()) route(id, aiName(ai) + " is solving it…");
                    try {
                        String[] r;
                        String checked = "";
                        double cost;
                        JSONArray bill;
                        store.spent.set(new double[1]);
                        store.bill.set(new JSONArray());
                        try {
                            store.tier.set("t" + (cheapFollow ? 0 : size));
                            store.cap.set(beastMode ? 16000 : level == Router.EASY ? 4000 : level == Router.HARD ? 10000 : 7000);
                            store.effort.set(Saver.effort(size));
                            store.purpose.set(levelName(level) + (boost > 0 ? " (try again)" : ""));
                            r = ask(ai, sys, conv, call, l);
                            if (r[0].contains("got cut off")) {
                                store.cap.set(16000);
                                r = ask(ai, sys, conv, call, l);
                            }
                            if (verify && Verify.worth(r[0])) {
                                String[] dc = doubleCheck(ai, level, store.get("lang"), conv, r, call, l, id);
                                if (dc != null) {
                                    r = new String[]{dc[0], dc[1], dc[2]};
                                    checked = dc[3];
                                }
                            }
                            if (paid(r[2]) && !cheapest().isEmpty()) {   // a paid AI described the pictures: Gemini draws
                                String drawn = drawDiagrams(r[0], question, call, l, id, steps);
                                r = new String[]{drawn, r[1], r[2]};
                            }
                        } finally {
                            double[] sp = store.spent.get();
                            cost = sp == null ? 0 : sp[0];
                            bill = store.bill.get();
                            store.bill.remove();
                            store.tier.remove();
                            store.cap.remove();
                            store.effort.remove();
                            store.spent.remove();
                            store.purpose.remove();
                        }
                        reply.put("role", "model").put("text", r[0]).put("model", r[1]).put("ai", r[2])
                             .put("level", levelName(level));
                        reply.put("cost", Math.round(cost * 1e7) / 1e7).put("inr", store.inr());
                        if (bill != null && bill.length() > 0) reply.put("bill", bill);
                        if (!checked.isEmpty()) reply.put("checked", checked);
                        if (notes.length() > 0) reply.put("note", notes.toString());
                        if (!steps.isEmpty()) reply.put("steps", new JSONArray(steps));
                        break;
                    } catch (Gemini.Cancelled e) {
                        throw e;
                    } catch (Exception e) {
                        String why = friendly(ai, e);
                        boolean more = i < order.size() - 1;
                        if (!more || !partial[0].isEmpty() || call.cancelled) {
                            reply = new JSONObject().put("role", "model").put("error", true).put("ai", ai).put("text",
                                    call.cancelled ? "Stopped." : (notes.length() > 0 ? notes + "\n" : "") + aiName(ai) + ": " + why);
                            break;
                        }
                        notes.append(aiName(ai)).append(" could not answer (").append(why).append("), so ")
                             .append(aiName(order.get(i + 1))).append(" answered. ");
                        route(id, aiName(ai) + " could not answer → " + aiName(order.get(i + 1)) + " is solving it…");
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

    // ------------------------------------------------------------------ the app's own microphone

    private final Voice voice = new Voice();
    private volatile boolean voiceBusy;

    private void voiceBegin() {
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, REQ_MIC);
            return;
        }
        boolean ok = voice.start(new Voice.Events() {
            long last;
            @Override public void level(float lv) {
                long now = System.currentTimeMillis();
                if (now - last < 60) return;
                last = now;
                js("App.onVoiceLevel(" + String.format(java.util.Locale.US, "%.3f", lv) + ")");
            }
            @Override public void pause(boolean heard) { main.post(() -> voiceFinish()); }
            @Override public void failed(String why) {
                main.post(() -> { voice.cancel(); js("App.onVoiceErr(" + q(why) + ")"); });
            }
        });
        if (ok) js("App.onVoiceReady()");
        else js("App.onVoiceErr(" + q("The microphone could not start. Close other apps that use it and try again.") + ")");
    }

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

    // ------------------------------------------------------------------ the bridge used by app.js

    private final class Bridge {
        @JavascriptInterface
        public String init() {
            try {
                JSONObject st = new JSONObject();
                for (String n : new String[]{"lang", "theme", "size", "ai", "easy", "medium", "hard", "verify", "vlang", "budget", "exam", "kbd"}) {
                    st.put(n, store.get(n));
                }
                return new JSONObject().put("hasKey", store.ready()).put("hasGemini", store.hasKey()).put("inr", store.inr())
                        .put("hasClaude", store.has("claude")).put("hasOpenai", store.has("openai"))
                        .put("settings", st).toString();
            } catch (JSONException e) {
                return "{}";
            }
        }

        @JavascriptInterface
        public String usageInfo() { return store.usage(); }

        @JavascriptInterface
        public void setDark(boolean dark) {
            main.post(() -> {
                bars(dark);
                web.setBackgroundColor(dark ? 0xFF11121A : 0xFFF4F5FB);
            });
        }

        @JavascriptInterface
        public void setSetting(String name, String value) { store.set(name, value); }

        @JavascriptInterface
        public String getKeyInfo() {
            try {
                return new JSONObject().put("hasKey", store.hasKey()).put("masked", store.masked())
                        .put("hasClaude", store.has("claude")).put("maskedClaude", store.maskedClaude())
                        .put("hasOpenai", store.has("openai")).put("maskedOpenai", store.maskedOpenai())
                        .put("ready", store.ready()).put("version", version()).toString();
            } catch (JSONException e) {
                return "{}";
            }
        }

        @JavascriptInterface
        public void saveKey(String which, String k) {
            if ("claude".equals(which)) store.setClaudeKey(k);
            else if ("openai".equals(which)) store.setOpenaiKey(k);
            else store.setKey(k);
            List<String> have = store.keyed();
            if (have.size() >= 2) store.set("ai", "auto");
            else if (have.size() == 1) store.set("ai", have.get(0));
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

        /** The hardness the student picked for the next question: easy | medium | hard, or "" for Auto. */
        @JavascriptInterface
        public void setNextLevel(String lv) { nextLevel = lv != null && lv.matches("easy|medium|hard") ? lv : ""; }

        @JavascriptInterface
        public boolean send(String chatId, String text) {
            if (current != null) return false;
            if (!store.ready()) {
                toast(store.keyCount() == 0 ? "Add a Claude, ChatGPT or Gemini key in Settings first."
                        : "Add your " + aiName(store.get("ai")) + " key in Settings, or pick Auto there.");
                return false;
            }
            JSONObject chat = Chats.validId(chatId) ? chats.load(chatId) : null;
            if (chat == null) chat = chats.create();
            String id = chat.optString("id");
            String t = text == null ? "" : text.trim();
            if (t.length() > 8000) t = t.substring(0, 8000);
            try {
                JSONObject m = new JSONObject().put("role", "user").put("text", t).put("time", System.currentTimeMillis());
                String lv = nextLevel;
                nextLevel = "";
                if (lv.matches("easy|medium|hard")) m.put("hard", lv);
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
                if (chat.optString("title").isEmpty()) chat.put("title", t.isEmpty() ? "Photo question" : Chats.title(t));
                chat.put("time", System.currentTimeMillis());
            } catch (JSONException e) {
                return false;
            }
            chats.save(chat);
            js("App.onChat(" + q(chats.toScreen(chat)) + ")");
            answer(chat);
            return true;
        }

        /** Ask again for the last question, with a stronger model each time. */
        @JavascriptInterface
        public void retry(String chatId) {
            if (current != null) return;
            JSONObject chat = chats.load(chatId);
            if (chat == null) return;
            JSONArray ms = chat.optJSONArray("messages");
            if (ms == null) return;
            while (ms.length() > 0 && "model".equals(ms.optJSONObject(ms.length() - 1).optString("role"))) ms.remove(ms.length() - 1);
            if (ms.length() == 0) return;
            try {
                JSONObject lu = lastUser(chat);
                lu.put("boost", Math.min(2, lu.optInt("boost") + 1));
            } catch (JSONException ignored) { }
            chats.save(chat);
            js("App.onChat(" + q(chats.toScreen(chat)) + ")");
            answer(chat);
        }

        @JavascriptInterface
        public void stop() {
            Gemini.Call c = current;
            if (c != null) c.cancel();
        }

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
                    } else {
                        Intent i = Build.VERSION.SDK_INT >= 33 ? new Intent(MediaStore.ACTION_PICK_IMAGES)
                                : new Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE);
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
            List<String> names = m == null ? new ArrayList<>() : Chats.imgs(m);
            if (names.isEmpty() || chats.image(chatId, names.get(0)) == null) return;
            Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(PhotoProvider.imageUri(chatId, names.get(0)), "image/jpeg")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            main.post(() -> {
                try {
                    startActivity(i);
                } catch (ActivityNotFoundException e) {
                    toast("No photo viewer found.");
                }
            });
        }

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

    // ------------------------------------------------------------------ camera

    /** Where the camera app saves the photo (Pictures/Physics AI on Android 10+, deleted again once read). */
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
        } catch (RuntimeException ignored) { }
    }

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
            places.add(own);
        }
        toast("Reading the photo…");
        new Thread(() -> {
            try {
                Uri u = Photos.firstReadable(getContentResolver(), places, getCacheDir());
                loadPhoto(u);
                photos.execute(() -> dropCameraOutput(out));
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
        if (res == RESULT_OK && req == REQ_GALLERY && data != null && data.getData() != null) loadPhoto(data.getData());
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
