package app.taproom;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import app.taproom.core.Gallery;
import app.taproom.core.J;
import app.taproom.core.StClient;

/** What a character's page shows. A copy stays on the phone, so that the page is there at once the next time. */
final class Page {
    String story = "";
    boolean favourite;
    List<Picker.Option> chats = new ArrayList<Picker.Option>();
    Gallery gallery;

    /** The copies live with the saved pictures, so Refresh and a change of server remove them too. */
    private static File file(File dir, String avatar) { return new File(dir, "page-" + Integer.toHexString(avatar.hashCode()) + "-" + avatar.length() + ".json"); }

    String text() {
        JSONArray all = new JSONArray();
        for (Picker.Option o : chats) all.put(new JSONArray().put(o.value).put(o.title).put(o.detail));
        return J.of("story", story, "favourite", favourite, "chats", all, "gallery", gallery.save()).toString();
    }

    /** Returns null when there is no usable copy. */
    static Page saved(StClient client, String avatar) {
        File f = file(Images.folder(), avatar);
        if (!f.exists()) return null;
        try {
            byte[] b = new byte[(int) f.length()];
            FileInputStream in = new FileInputStream(f);
            try { for (int at = 0, n; at < b.length && (n = in.read(b, at, b.length - at)) > 0; ) at += n; } finally { in.close(); }
            JSONObject o = new JSONObject(new String(b, "UTF-8"));
            Page p = new Page();
            p.story = J.str(o, "story");
            p.favourite = J.bool(o, "favourite", false);
            JSONArray all = J.arr(o, "chats");
            for (int i = 0; i < all.length(); i++) { JSONArray c = all.getJSONArray(i); p.chats.add(new Picker.Option(c.getString(0), c.getString(1), c.getString(2))); }
            p.gallery = Gallery.saved(client, J.obj(o, "gallery"));
            return p;
        } catch (IOException e) { return null; } catch (JSONException e) { return null; }
    }

    static void keep(File dir, String avatar, String text) {
        dir.mkdirs();
        File part = new File(dir, "page." + Thread.currentThread().getId());
        try {
            FileOutputStream out = new FileOutputStream(part);
            try { out.write(text.getBytes("UTF-8")); } finally { out.close(); }
            if (!part.renameTo(file(dir, avatar))) part.delete();
        } catch (IOException e) {
            // The page still works. It only takes longer the next time.
            part.delete();
        }
    }

    static void drop(File dir, String avatar) { file(dir, avatar).delete(); }
}
