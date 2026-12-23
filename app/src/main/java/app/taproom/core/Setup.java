package app.taproom.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/** The server's saved settings: which API, model, preset and persona the web interface last used. */
public class Setup {
    public final JSONObject root, oai, power, textgen, world, note, variables;
    public final String api;
    /** What SillyTavern itself is set to, before this app's own choices are laid over it. */
    public final String serverModel, serverPreset, serverPersona;
    /** The preset in use. */
    public final String preset;
    private final List<String> presetNames;

    /** choices holds what the person picked in this app, under the names that slot() gives. Nothing of it is sent back to the settings. */
    public Setup(JSONObject reply, JSONObject choices) throws IOException {
        this.reply = reply;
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
        serverModel = model();
        serverPreset = isChat() ? J.str(oai, "preset_settings_openai") : J.str(textgen, "preset");
        serverPersona = J.str(root, "user_avatar");
        presetNames = J.strings(J.arr(reply, isChat() ? "openai_setting_names" : "textgenerationwebui_preset_names"));

        String wanted = J.str(choices, slot("preset"));
        int at = isChat() || isText() ? presetNames.indexOf(wanted) : -1;
        if (at >= 0) usePreset(J.arr(reply, isChat() ? "openai_settings" : "textgenerationwebui_presets").opt(at));
        preset = at >= 0 ? wanted : serverPreset;
        String m = J.str(choices, slot("model"));
        if (!m.isEmpty() && canChooseModel()) J.put(isChat() ? oai : textgen, isChat() ? Requests.chatModelKey(oai) : Requests.textModelKey(textgen), m);
        String p = J.str(choices, slot("persona"));
        if (!p.isEmpty() && !p.equals(serverPersona) && personaNames().has(p)) usePersona(p);
    }

    public static Setup load(StClient client, JSONObject choices) throws IOException {
        return new Setup(client.postObject("/api/settings/get", new JSONObject()), choices);
    }

    /** The name a choice is kept under. A model only makes sense for the service that it was picked for. */
    public String slot(String kind) {
        return kind.equals("model") ? "model|" + api + "|" + source() : kind.equals("preset") ? "preset|" + api : kind;
    }

    private final JSONObject reply;

    /** The preset in use as it was saved, for the scripts that it brings along. */
    JSONObject presetData() {
        int at = presetNames.indexOf(preset);
        Object saved = at < 0 ? null : J.arr(reply, isChat() ? "openai_settings" : "textgenerationwebui_presets").opt(at);
        try { return saved instanceof JSONObject ? (JSONObject) saved : new JSONObject(String.valueOf(saved)); } catch (JSONException e) { return new JSONObject(); }
    }

    public List<String> presets() { return new ArrayList<String>(presetNames); }

    public JSONObject personaNames() { return J.obj(power, "personas"); }

    public String personaDescription(String avatar) { return J.str(J.obj(J.obj(power, "persona_descriptions"), avatar), "description"); }

    public boolean canChooseModel() { return isChat() || isText() && !source().equals("huggingface") && !source().equals("koboldcpp"); }

    private void usePersona(String avatar) {
        JSONObject d = J.obj(J.obj(power, "persona_descriptions"), avatar);
        J.put(root, "user_avatar", avatar);
        J.put(root, "username", J.str(personaNames(), avatar, "User"));
        J.put(power, "persona_description", J.str(d, "description"));
        J.put(power, "persona_description_position", J.integer(d, "position", 0));
        J.put(power, "persona_description_depth", J.integer(d, "depth", 2));
        J.put(power, "persona_description_role", J.integer(d, "role", 0));
        J.put(power, "persona_description_lorebook", J.str(d, "lorebook"));
    }

    /** Preset names on the left that have another name in the settings. */
    private static final String[] RENAMED = {"temperature", "temp_openai", "frequency_penalty", "freq_pen_openai", "presence_penalty", "pres_pen_openai",
            "top_p", "top_p_openai", "top_k", "top_k_openai", "top_a", "top_a_openai", "min_p", "min_p_openai", "repetition_penalty", "repetition_penalty_openai"};
    /** The rest that a preset may set. Its service, address and model are left out: those are chosen separately. */
    private static final String[] SAME = {"openai_max_context", "openai_max_tokens", "names_behavior", "send_if_empty", "impersonation_prompt", "new_chat_prompt",
            "new_example_chat_prompt", "continue_nudge_prompt", "wi_format", "scenario_format", "personality_format", "stream_openai", "prompts", "prompt_order",
            "assistant_prefill", "assistant_impersonation", "use_sysprompt", "squash_system_messages", "continue_prefill", "continue_postfix", "show_thoughts",
            "reasoning_effort", "verbosity", "enable_web_search", "seed", "request_images", "request_image_aspect_ratio", "request_image_resolution"};

    private void usePreset(Object saved) throws StException {
        JSONObject p;
        try {
            p = saved instanceof JSONObject ? (JSONObject) saved : new JSONObject(String.valueOf(saved));
        } catch (JSONException e) {
            throw new StException("The preset you chose can't be read. Choose another one.");
        }
        if (isChat()) {
            for (int i = 0; i < RENAMED.length; i += 2) if (!p.isNull(RENAMED[i])) J.put(oai, RENAMED[i + 1], p.opt(RENAMED[i]));
            for (String k : SAME) if (!p.isNull(k)) J.put(oai, k, p.opt(k));
            return;
        }
        for (Iterator<String> it = p.keys(); it.hasNext(); ) {
            String k = it.next();
            boolean connection = k.equals("type") || k.equals("server_urls") || k.equals("streaming") || k.equals("extensions") || k.equals("preset") || k.endsWith("_model") || k.startsWith("openrouter_");
            if (!connection) J.put(textgen, k, p.opt(k));
        }
        if (!p.isNull("genamt")) J.put(root, "amount_gen", p.opt("genamt"));
        if (!p.isNull("max_length")) J.put(root, "max_context", p.opt("max_length"));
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

    /** Sets another reply length for one request. Returns what restoreLimit() needs. */
    Object replyLimit(int tokens) {
        Object before = isChat() ? oai.opt("openai_max_tokens") : root.opt("amount_gen");
        if (tokens > 0) J.put(isChat() ? oai : root, isChat() ? "openai_max_tokens" : "amount_gen", tokens);
        return before;
    }

    void restoreLimit(Object before) { J.put(isChat() ? oai : root, isChat() ? "openai_max_tokens" : "amount_gen", before); }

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
