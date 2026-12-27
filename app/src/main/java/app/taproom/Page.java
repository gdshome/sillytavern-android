package app.taproom;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import app.taproom.core.Gallery;
import app.taproom.core.J;
import app.taproom.core.Rewards;
import app.taproom.core.StClient;

/** What a character's page shows. A copy stays on the phone, so that the page is there at once the next time. */
final class Page {
    String story = "";
    boolean favourite;
    List<Picker.Option> chats = new ArrayList<Picker.Option>();
    Gallery gallery;
    /** Null without the Character Rewards extension. */
    Rewards rewards;
    /** What the add-on plugins say: "notes", "streak" and "messages", and the "user" for the notes. */
    JSONObject extras = new JSONObject();

    /** The copies live with the saved pictures, so Refresh and a change of server remove them too. */
    private static File file(File dir, String avatar) { return new File(dir, "page-" + Shelf.id(avatar) + ".json"); }

    String text() {
        JSONArray all = new JSONArray();
        for (Picker.Option o : chats) all.put(new JSONArray().put(o.value).put(o.title).put(o.detail));
        return J.of("story", story, "favourite", favourite, "chats", all, "gallery", gallery.save(), "rewards", rewards == null ? null : rewards.save(), "extras", extras).toString();
    }

    /** Returns null when there is no usable copy. */
    static Page saved(StClient client, String avatar) {
        String text = Shelf.read(file(Images.folder(), avatar));
        if (text == null) return null;
        try {
            JSONObject o = new JSONObject(text);
            Page p = new Page();
            p.story = J.str(o, "story");
            p.favourite = J.bool(o, "favourite", false);
            JSONArray all = J.arr(o, "chats");
            for (int i = 0; i < all.length(); i++) { JSONArray c = all.getJSONArray(i); p.chats.add(new Picker.Option(c.getString(0), c.getString(1), c.getString(2))); }
            p.gallery = Gallery.saved(client, J.obj(o, "gallery"));
            p.rewards = Rewards.saved(o.optJSONObject("rewards"));
            p.extras = J.obj(o, "extras");
            return p;
        } catch (JSONException e) { return null; }
    }

    static void keep(File dir, String avatar, String text) { Shelf.write(file(dir, avatar), text); }

    static void drop(File dir, String avatar) { file(dir, avatar).delete(); }
}
