package app.taproom.core;

import org.json.JSONObject;

import java.util.HashMap;
import java.util.Map;

/** Works out how a message looks on the screen. Results are kept, because scripts can be slow on long chats. */
public class Display {
    private final Regex regex;
    private final boolean deep;
    private final Macros macros = new Macros();
    private final Map<String, String> known = new HashMap<String, String>();

    public Display(Setup setup, JSONObject character, JSONObject metadata) {
        macros.user = J.str(setup.persona(metadata), "name", "User");
        macros.character = J.str(character, "name");
        regex = new Regex(setup, character, macros);
        deep = regex.usesDepth();
    }

    public String message(JSONObject m, int depth, boolean greeting) {
        if (!deep) depth = 0;
        int placement = J.bool(m, "is_user", false) ? Regex.USER_INPUT : J.str(J.obj(m, "extra"), "type").equals("narrator") ? Regex.SLASH_COMMAND : Regex.AI_OUTPUT;
        String text = J.str(m, "mes"), key = placement + "/" + Math.min(depth, 200) + "/" + greeting + "/" + text, old = known.get(key);
        if (old != null) return old;
        // A greeting keeps its {{user}} until the first reply, so that a change of persona still reaches it.
        String shown = Html.text(regex.run(greeting ? macros.fill(text) : text, placement, Regex.SHOW, depth));
        if (known.size() > 3000) known.clear();
        known.put(key, shown);
        return shown;
    }

    public String live(String text) { return Html.text(regex.run(text, Regex.AI_OUTPUT, Regex.SHOW, 0)); }

    public String thoughts(String text, int depth) { return regex.run(text, Regex.REASONING, Regex.SHOW, depth); }
}
