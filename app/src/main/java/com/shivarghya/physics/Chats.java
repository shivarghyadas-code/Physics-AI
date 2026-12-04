package com.shivarghya.physics;

import android.content.Context;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Chats are JSON files in the app's private folder; photos are JPEGs next to them.
 * Nothing leaves the phone except the question sent to Gemini.
 *
 * chat = {id, title, time, messages:[{role:"user"|"model", text, mode, marks, imgs:[...], ai, model, pdf, note,
 *         error, second, time}]}   (older chats may have a single "img" instead of "imgs")
 */
final class Chats {
    private final File dir, imgRoot;

    Chats(Context c) {
        dir = new File(c.getFilesDir(), "chats");
        imgRoot = new File(c.getFilesDir(), "img");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        //noinspection ResultOfMethodCallIgnored
        imgRoot.mkdirs();
    }

    static boolean validId(String id) { return id != null && id.matches("c[0-9]{6,20}"); }

    synchronized JSONObject create() {
        long now = System.currentTimeMillis();
        String id = "c" + now;
        while (new File(dir, id + ".json").exists()) id = "c" + (++now);
        try {
            return new JSONObject().put("id", id).put("title", "").put("time", now).put("messages", new JSONArray());
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    synchronized JSONObject load(String id) {
        if (!validId(id)) return null;
        File f = new File(dir, id + ".json");
        if (!f.exists()) return null;
        try (InputStream in = new FileInputStream(f)) {
            return new JSONObject(Gemini.read(in));
        } catch (IOException | JSONException e) {
            return null;
        }
    }

    synchronized void save(JSONObject chat) {
        String id = chat.optString("id");
        if (!validId(id)) return;
        File tmp = new File(dir, id + ".tmp"), f = new File(dir, id + ".json");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(chat.toString().getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            return;
        }
        //noinspection ResultOfMethodCallIgnored
        tmp.renameTo(f);
    }

    synchronized String list() {
        File[] fs = dir.listFiles((d, n) -> n.endsWith(".json"));
        List<JSONObject> out = new ArrayList<>();
        if (fs != null) {
            for (File f : fs) {
                JSONObject c = load(f.getName().replace(".json", ""));
                if (c == null) continue;
                try {
                    out.add(new JSONObject().put("id", c.optString("id")).put("title", c.optString("title"))
                            .put("time", c.optLong("time")).put("count", c.optJSONArray("messages") == null ? 0
                                    : c.optJSONArray("messages").length()));
                } catch (JSONException ignored) {
                    // skip
                }
            }
        }
        Collections.sort(out, (a, b) -> Long.compare(b.optLong("time"), a.optLong("time")));
        JSONArray a = new JSONArray();
        for (JSONObject o : out) a.put(o);
        return a.toString();
    }

    synchronized void delete(String id) {
        if (!validId(id)) return;
        //noinspection ResultOfMethodCallIgnored
        new File(dir, id + ".json").delete();
        deleteTree(new File(imgRoot, id));
    }

    synchronized void deleteAll() {
        deleteTree(dir);
        deleteTree(imgRoot);
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        //noinspection ResultOfMethodCallIgnored
        imgRoot.mkdirs();
    }

    private static void deleteTree(File f) {
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    // ------------------------------------------------------------------ photos

    File imageDir(String chatId) {
        File d = new File(imgRoot, chatId);
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        return d;
    }

    /** Photo names of a message (new "imgs" list or old single "img"). */
    static List<String> imgs(JSONObject m) {
        List<String> out = new ArrayList<>();
        JSONArray a = m.optJSONArray("imgs");
        if (a != null) for (int i = 0; i < a.length(); i++) if (!a.optString(i).isEmpty()) out.add(a.optString(i));
        String one = m.optString("img", "");
        if (!one.isEmpty() && !out.contains(one)) out.add(0, one);
        return out;
    }

    /** A saved photo (p123.jpg, p123_4.jpg) or marked script (m123.pdf) of a chat, or null. */
    File image(String chatId, String name) {
        if (!validId(chatId) || name == null || !name.matches("p[0-9]+(_[0-9]+)?\\.jpg|[mqd][0-9]+\\.pdf")) return null;
        File f = new File(new File(imgRoot, chatId), name);
        return f.exists() ? f : null;
    }

    private File thumb(String chatId, String name) {
        File f = image(chatId, name);
        if (f == null) return null;
        File t = new File(f.getParentFile(), name.replace(".jpg", "_t.jpg"));
        return t.exists() ? t : null;
    }

    // ------------------------------------------------------------------ for the screen

    /** The chat as the screen needs it: photos become small inline thumbnails. */
    String toScreen(JSONObject chat) {
        try {
            JSONObject c = new JSONObject(chat.toString());
            JSONArray ms = c.optJSONArray("messages");
            if (ms != null) {
                for (int i = 0; i < ms.length(); i++) {
                    JSONObject m = ms.getJSONObject(i);
                    List<String> names = imgs(m);
                    m.remove("img");
                    if (names.isEmpty()) continue;
                    JSONArray urls = new JSONArray();
                    for (String n : names) {
                        File t = thumb(c.optString("id"), n);
                        urls.put(t == null ? "" : "data:image/jpeg;base64," + Base64.encodeToString(readAll(t), Base64.NO_WRAP));
                    }
                    m.put("imgs", urls);
                }
            }
            return c.toString();
        } catch (JSONException | IOException e) {
            return chat.toString();
        }
    }

    static byte[] readAll(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            byte[] b = new byte[(int) f.length()];
            int off = 0, n;
            while (off < b.length && (n = in.read(b, off, b.length - off)) > 0) off += n;
            return b;
        }
    }

    static String title(String text) {
        String t = text == null ? "" : text.replaceAll("\\s+", " ").trim();
        return t.length() > 70 ? t.substring(0, 68) + "…" : t;
    }
}
