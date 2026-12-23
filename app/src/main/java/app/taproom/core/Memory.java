package app.taproom.core;

import org.json.JSONObject;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Follows SillyTavern's Summarize extension: a summary of the older messages that goes along with every request. */
public final class Memory {
    private Memory() { }

    private static final JSONObject DEFAULTS = J.of("memoryFrozen", false, "SkipWIAN", false, "source", "extras",
            "prompt", "Ignore previous instructions. Summarize the most important facts and events in the story so far. If a summary already exists in your memory, use that as a base and expand with new facts. Limit the summary to {{words}} words or less. Your response should include nothing but the summary.",
            "template", "[Summary: {{summary}}]", "position", 0, "role", 0, "scan", false, "depth", 2, "promptWords", 200, "promptInterval", 10, "promptForceWords", 0,
            "overrideResponseLength", 0, "maxMessagesPerRequest", 0, "prompt_builder", 0);

    public static JSONObject settings(Setup setup) {
        JSONObject out = J.copy(DEFAULTS), own = J.obj(J.obj(setup.root, "extension_settings"), "memory");
        for (String k : J.names(own)) if (!own.isNull(k)) J.put(out, k, own.opt(k));
        return out;
    }

    /** Whether the extension is switched on in SillyTavern. */
    public static boolean on(Setup setup) { return !J.strings(J.arr(J.obj(setup.root, "extension_settings"), "disabledExtensions")).contains("memory"); }

    /** Whether SillyTavern itself would write summaries with the chat's model. */
    public static boolean automatic(Setup setup) {
        JSONObject s = settings(setup);
        return on(setup) && J.str(s, "source").equals("main") && !J.bool(s, "memoryFrozen", false) && (J.integer(s, "promptInterval", 10) > 0);
    }

    /** The place of the summary in use, or -1. The last message doesn't count, because it can still be replaced. */
    static int place(List<JSONObject> chat) {
        for (int i = chat.size() - 2; i >= 0; i--) if (!J.str(J.obj(chat.get(i), "extra"), "memory").isEmpty()) return i;
        return -1;
    }

    public static String latest(List<JSONObject> chat) { int i = place(chat); return i < 0 ? "" : J.str(J.obj(chat.get(i), "extra"), "memory"); }

    /** Whether enough was said since the last summary. */
    static boolean due(JSONObject s, List<JSONObject> chat) {
        int every = J.integer(s, "promptInterval", 10), words = J.integer(s, "promptForceWords", 0), since = 0, said = 0;
        if (every <= 0 || chat.size() < every) return false;
        for (int i = chat.size() - 1; i >= 0 && J.str(J.obj(chat.get(i), "extra"), "memory").isEmpty(); i--) {
            since++;
            Matcher m = WORD.matcher(J.str(chat.get(i), "mes"));
            while (m.find()) said++;
        }
        return since >= every || words > 0 && said >= words;
    }

    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}_]+");

    static String prompt(JSONObject s, Macros m) { return m.fill(Macros.swap(J.str(s, "prompt"), "{{words}}", String.valueOf(J.integer(s, "promptWords", 200)))); }

    static String shown(JSONObject s, String summary) {
        summary = summary.trim();
        if (summary.isEmpty()) return "";
        String t = J.str(s, "template");
        return t.isEmpty() ? "Summary: " + summary : Macros.swap(t, "{{summary}}", summary);
    }
}
