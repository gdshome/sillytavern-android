package app.taproom.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;

/** The server's saved settings: which API, model, preset and persona the web interface last used. */
public class Setup {
    public final JSONObject root, oai, power, textgen, world, note, variables;
    public final String api;

    public Setup(JSONObject reply) throws IOException {
        try {
            root = new JSONObject(J.str(reply, "settings", "{}"));
        } catch (JSONException e) {
            throw new StException("SillyTavern's settings couldn't be read.");
        }
        oai = J.obj(root, "oai_settings");
        power = J.obj(root, "power_user");
        textgen = J.obj(root, "textgenerationwebui_settings");
        world = J.obj(root, "world_info_settings");
        note = J.obj(J.obj(root, "extension_settings"), "note");
        variables = J.obj(J.obj(J.obj(root, "extension_settings"), "variables"), "global");
        api = J.str(root, "main_api");
    }

    public static Setup load(StClient client) throws IOException {
        return new Setup(client.postObject("/api/settings/get", new JSONObject()));
    }

    public boolean isChat() { return api.equals("openai"); }

    public boolean isText() { return api.equals("textgenerationwebui"); }

    public String source() { return isChat() ? J.str(oai, "chat_completion_source", "openai") : isText() ? J.str(textgen, "type", "ooba") : api; }

    public String model() { return isChat() ? Requests.chatModel(oai) : isText() ? Requests.textModel(textgen) : ""; }

    public String unsupported() {
        if (isChat() || isText()) return null;
        return "SillyTavern is set to an API that this app can't use (" + (api.isEmpty() ? "none" : api)
                + "). In SillyTavern, choose Chat Completion or Text Completion, then try again.";
    }

    public boolean streams() {
        if (!isChat()) return J.bool(textgen, "streaming", false);
        String m = model();
        boolean gpt = source().equals("openai") || source().equals("azure_openai") || source().equals("openrouter");
        return J.bool(oai, "stream_openai", false) && !(gpt && (m.equals("o1") || m.equals("o1-2024-12-17")));
    }

    public boolean showsThoughts() { return !isChat() || J.bool(oai, "show_thoughts", false); }

    public int maxContext() { return isChat() ? J.integer(oai, "openai_max_context", 4095) : J.integer(root, "max_context", 4096); }

    public int maxReply() { return isChat() ? J.integer(oai, "openai_max_tokens", 300) : J.integer(root, "amount_gen", 300); }

    /** The persona for a chat: the one locked to the chat if it still exists, otherwise the selected one. */
    public JSONObject persona(JSONObject metadata) {
        String locked = J.str(metadata, "persona");
        JSONObject names = J.obj(power, "personas");
        String current = J.str(root, "user_avatar");
        JSONObject p = new JSONObject();
        if (!locked.isEmpty() && !locked.equals(current) && names.has(locked)) {
            JSONObject d = J.obj(J.obj(power, "persona_descriptions"), locked);
            J.put(p, "avatar", locked);
            J.put(p, "name", J.str(names, locked, "User"));
            J.put(p, "description", J.str(d, "description"));
            J.put(p, "position", J.integer(d, "position", 0));
            J.put(p, "depth", J.integer(d, "depth", 2));
            J.put(p, "role", J.integer(d, "role", 0));
            J.put(p, "lorebook", J.str(d, "lorebook"));
        } else {
            J.put(p, "avatar", current);
            J.put(p, "name", J.str(root, "username", "User"));
            J.put(p, "description", J.str(power, "persona_description"));
            J.put(p, "position", J.integer(power, "persona_description_position", 0));
            J.put(p, "depth", J.integer(power, "persona_description_depth", 2));
            J.put(p, "role", J.integer(power, "persona_description_role", 0));
            J.put(p, "lorebook", J.str(power, "persona_description_lorebook"));
        }
        return p;
    }

    public JSONArray globalBooks() { return J.arr(J.obj(world, "world_info"), "globalSelect"); }
}
