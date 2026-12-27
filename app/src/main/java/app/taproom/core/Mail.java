package app.taproom.core;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.List;

/** Messages that characters wrote first. The Character Messages server plugin writes them and keeps them until a chat is opened. */
public final class Mail {
    private static final String SERVER = "/api/plugins/character-messages";

    private Mail() { }

    /** What is waiting, or null without the plugin. */
    public static List<JSONObject> waiting(StClient client) throws IOException {
        byte[] b = client.optional(SERVER + "/inbox");
        if (b == null) return null;
        try { return J.objects(J.arr(new JSONObject(new String(b, "UTF-8")), "messages")); } catch (JSONException e) { throw new StException("SillyTavern sent something unreadable."); }
    }

    /** Lets the server put a waiting message into its chat. Has to be done before the chat is read. */
    public static void deliver(StClient client, String avatar) throws IOException { client.postObject(SERVER + "/deliver", J.of("avatar", avatar)); }
}
