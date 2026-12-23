package app.taproom;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

import app.taproom.core.Chat;
import app.taproom.core.J;

/** Copies of lists and chats on this phone, so that they show at once and without a connection. They live with the saved pictures. */
final class Shelf {
    private static final int CHATS = 40, LARGEST = 4 << 20;

    static final class Copy {
        final List<Session.Row> rows;
        final String model, background;
        Copy(List<Session.Row> rows, String model, String background) { this.rows = rows; this.model = model; this.background = background; }
    }

    private Shelf() { }

    // ---- Files ----

    static String read(File f) {
        if (!f.exists()) return null;
        try {
            byte[] b = new byte[(int) f.length()];
            FileInputStream in = new FileInputStream(f);
            try { for (int at = 0, n; at < b.length && (n = in.read(b, at, b.length - at)) > 0; ) at += n; } finally { in.close(); }
            return new String(b, "UTF-8");
        } catch (IOException e) { return null; }
    }

    static void write(File f, String text) {
        f.getParentFile().mkdirs();
        File part = new File(f.getPath() + "." + Thread.currentThread().getId() + ".part");
        try {
            FileOutputStream out = new FileOutputStream(part);
            try { out.write(text.getBytes("UTF-8")); } finally { out.close(); }
            if (!part.renameTo(f)) part.delete();
        } catch (IOException e) {
            // Nothing is lost. It only takes longer the next time.
            part.delete();
        }
    }

    static String id(String s) { return Integer.toHexString(s.hashCode()) + "-" + s.length(); }

    // ---- Chats ----

    private static File chat(File dir, String avatar, String file) { return new File(dir, "chat-" + id(avatar + "/" + file) + ".json"); }

    private static File latest(File dir, String avatar) { return new File(dir, "latest-" + id(avatar)); }

    static Copy take(File dir, String avatar, String file) {
        if (file.isEmpty()) file = read(latest(dir, avatar));
        String text = file == null ? null : read(chat(dir, avatar, file));
        if (text == null) return null;
        try {
            JSONObject o = new JSONObject(text);
            List<Session.Row> rows = new ArrayList<Session.Row>();
            for (JSONObject m : J.objects(J.arr(o, "rows"))) {
                Session.Row r = new Session.Row();
                r.name = J.str(m, "name");
                r.shown = J.str(m, "shown");
                r.text = J.str(m, "text", r.shown);
                r.thoughts = J.str(m, "thoughts");
                r.draw = J.str(m, "draw");
                r.mine = J.bool(m, "mine", false);
                r.hidden = J.bool(m, "hidden", false);
                r.video = J.bool(m, "video", false);
                r.pictures = J.strings(J.arr(m, "pictures"));
                r.swipe = J.integer(m, "swipe", 0);
                r.swipes = J.integer(m, "swipes", 0);
                r.time = m.optLong("time");
                rows.add(r);
            }
            return rows.isEmpty() ? null : new Copy(rows, J.str(o, "model"), J.str(o, "background"));
        } catch (JSONException e) { return null; }
    }

    static void put(File dir, String avatar, String file, boolean isLatest, Copy c) {
        JSONArray rows = new JSONArray();
        for (Session.Row r : c.rows) {
            JSONObject m = J.of("name", r.name, "shown", r.shown, "thoughts", r.thoughts, "draw", r.draw, "mine", r.mine, "hidden", r.hidden, "video", r.video, "pictures", new JSONArray(r.pictures), "swipe", r.swipe, "swipes", r.swipes, "time", r.time);
            if (!r.text.equals(r.shown)) J.put(m, "text", r.text);
            rows.put(m);
        }
        String text = J.of("rows", rows, "model", c.model, "background", c.background).toString();
        File to = chat(dir, avatar, file);
        // A copy that is too large to keep must not leave an older one behind.
        if (text.length() > LARGEST) to.delete(); else write(to, text);
        if (isLatest) write(latest(dir, avatar), file);
        trim(dir);
    }

    static void drop(String avatar, String file) { chat(Images.folder(), avatar, Chat.plainName(file)).delete(); }

    /** Only the chats that were used last are kept. */
    private static void trim(File dir) {
        File[] all = dir.listFiles();
        if (all == null) return;
        final List<File> chats = new ArrayList<File>();
        for (File f : all) if (f.getName().startsWith("chat-") && f.getName().endsWith(".json")) chats.add(f);
        if (chats.size() <= CHATS) return;
        // The times are read once, because a file can change while they are being compared.
        long[][] order = new long[chats.size()][];
        for (int i = 0; i < order.length; i++) order[i] = new long[]{chats.get(i).lastModified(), i};
        Arrays.sort(order, new Comparator<long[]>() { @Override public int compare(long[] a, long[] b) { return a[0] < b[0] ? -1 : a[0] == b[0] ? 0 : 1; } });
        for (int i = 0; i < order.length - CHATS; i++) chats.get((int) order[i][1]).delete();
    }
}
