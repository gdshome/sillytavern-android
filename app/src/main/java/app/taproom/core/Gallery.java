package app.taproom.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.TimeZone;

/** A character's pictures. They are the same ones that SillyTavern's Gallery shows, and /sd adds to them. */
public class Gallery {
    /** Encoded paths on the server, latest first. */
    public final List<String> pictures = new ArrayList<String>();
    private final StClient client;
    private final String wanted, folder;

    private Gallery(StClient client, String wanted, String folder) { this.client = client; this.wanted = wanted; this.folder = folder; }

    public static Gallery open(StClient client, Setup setup, JSONObject character) throws IOException {
        JSONObject folders = J.obj(J.obj(J.obj(setup.root, "extension_settings"), "gallery"), "folders");
        String name = J.str(folders, J.str(character, "avatar"));
        if (name.isEmpty()) name = J.str(character, "name");
        // The server leaves out characters that a folder can't have, such as the colon in "Alien: Queen".
        Gallery g = new Gallery(client, name, J.str(client.postObject("/api/files/sanitize-filename", J.of("fileName", name)), "fileName"));
        g.load();
        return g;
    }

    private void load() throws IOException {
        pictures.clear();
        if (folder.isEmpty()) return;
        // Asking for the pictures of a character without a folder would create an empty one.
        boolean exists = false;
        for (String f : J.strings(client.postArray("/api/images/folders", new JSONObject()))) if (f.equalsIgnoreCase(folder)) exists = true;
        if (!exists) return;
        for (String f : J.strings(client.postArray("/api/images/list", J.of("folder", wanted, "sortField", "date", "sortOrder", "desc", "type", 1)))) pictures.add("/user/images/" + encode(folder) + "/" + encode(f));
    }

    private static String encode(String s) throws IOException { return URLEncoder.encode(s, "UTF-8").replace("+", "%20"); }

    /** Saves a picture in one of the formats that SillyTavern accepts, such as png or jpg. */
    public void add(byte[] picture, String format) throws IOException {
        if (folder.isEmpty()) throw new StException("This character has no name that a folder could have.");
        String name = folder + "_" + Chat.stamp("yyyy-MM-dd@HH'h'mm'm'ss's'SSS'ms'", TimeZone.getDefault());
        String reply = client.call("/api/images/upload", J.of("image", StClient.base64(picture), "format", format, "ch_name", wanted, "filename", name.replace('.', '_')), new StClient.Cancel());
        try { if (!J.str(new JSONObject(reply), "path").isEmpty()) return; } catch (JSONException ignored) { }
        throw new StException("SillyTavern didn't save the picture.");
    }

    public void delete(String picture) throws IOException { client.call("/api/images/delete", J.of("path", URLDecoder.decode(picture, "UTF-8")), new StClient.Cancel()); }

    /** The parts of a card that tell who the character is: title and text, in turns. */
    public static List<String> story(Setup setup, JSONObject character) {
        Macros m = new Macros();
        m.user = J.str(setup.persona(new JSONObject()), "name", "User");
        m.character = J.str(character, "name");
        List<String> out = new ArrayList<String>();
        String notes = J.str(J.obj(character, "data"), "creator_notes");
        String[] all = {"Backstory", J.str(character, "description"), "Personality", J.str(character, "personality"), "Scenario", J.str(character, "scenario"), "Creator's notes", notes.isEmpty() ? J.str(character, "creatorcomment") : notes};
        for (int i = 0; i < all.length; i += 2) {
            String text = Html.text(m.fill(all[i + 1])).trim();
            if (!text.isEmpty()) { out.add(all[i]); out.add(text); }
        }
        return out;
    }
}
