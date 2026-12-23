package app.taproom.core;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Runs SillyTavern's regex scripts: the global ones, then those of the preset and the character if they are allowed. */
public class Regex {
    public static final int USER_INPUT = 1, AI_OUTPUT = 2, SLASH_COMMAND = 3, WORLD_INFO = 5, REASONING = 6;
    /** When a script runs: on text that is stored, on text that is shown, on text for the model, or on an edit. */
    public static final int STORE = 0, SHOW = 1, PROMPT = 2, EDIT = 3;
    public static final int NO_DEPTH = Integer.MIN_VALUE;

    private final List<JSONObject> scripts = new ArrayList<JSONObject>();
    private final Macros macros;

    public Regex(Setup setup, JSONObject character, Macros macros) {
        this.macros = macros;
        JSONObject ext = J.obj(setup.root, "extension_settings");
        if (J.strings(J.arr(ext, "disabledExtensions")).contains("regex")) return;
        scripts.addAll(J.objects(J.arr(ext, "regex")));
        String api = setup.isChat() ? "openai" : setup.api;
        if (J.strings(J.arr(J.obj(ext, "preset_allowed_regex"), api)).contains(setup.preset)) scripts.addAll(J.objects(J.arr(J.obj(setup.presetData(), "extensions"), "regex_scripts")));
        if (J.strings(J.arr(ext, "character_allowed_regex")).contains(J.str(character, "avatar"))) scripts.addAll(J.objects(J.arr(J.obj(J.obj(character, "data"), "extensions"), "regex_scripts")));
    }

    /** depth counts back from the newest message, which is 0. */
    public String run(String text, int placement, int when, int depth) {
        if (text.isEmpty()) return text;
        for (JSONObject s : scripts) {
            boolean show = J.bool(s, "markdownOnly", false), prompt = J.bool(s, "promptOnly", false);
            boolean fits = when == SHOW ? show : when == PROMPT ? prompt : !show && !prompt;
            if (!fits || J.bool(s, "disabled", false) || when == EDIT && !J.bool(s, "runOnEdit", false)) continue;
            if (depth != NO_DEPTH) {
                double min = J.num(s, "minDepth", -2), max = J.num(s, "maxDepth", -1);
                if (min >= -1 && depth < min || max >= 0 && depth > max) continue;
            }
            if (!J.strings(J.arr(s, "placement")).contains(String.valueOf(placement))) continue;
            text = replace(s, text);
        }
        return text;
    }

    /** Whether any script looks at how far back a message is. */
    boolean usesDepth() {
        for (JSONObject s : scripts) if (J.num(s, "minDepth", -2) >= -1 || J.num(s, "maxDepth", -1) >= 0) return true;
        return false;
    }

    private String replace(JSONObject s, String text) {
        String find = J.str(s, "findRegex");
        if (find.isEmpty()) return text;
        int how = J.integer(s, "substituteRegex", 0);
        if (how == 1) find = macros.fill(find);
        if (how == 2) find = escaped(find);
        Compiled c = compile(find);
        if (c == null) return text;
        String with = Macros.swap(J.str(s, "replaceString"), "{{match}}", "$0");
        List<String> trims = J.strings(J.arr(s, "trimStrings"));
        try {
            Matcher m = c.pattern.matcher(text);
            StringBuilder out = new StringBuilder();
            int last = 0;
            while (m.find()) {
                out.append(text, last, m.start()).append(macros.fill(expand(with, m, c, trims)));
                last = m.end();
                if (!c.all) break;
            }
            return last == 0 && out.length() == 0 ? text : out.append(text, last, text.length()).toString();
        } catch (StackOverflowError e) {
            return text;
        }
    }

    private String expand(String with, Matcher m, Compiled c, List<String> trims) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < with.length(); i++) {
            if (with.charAt(i) != '$' || i + 1 >= with.length()) { out.append(with.charAt(i)); continue; }
            int j = i + 1;
            String got = null;
            if (digit(with.charAt(j))) {
                while (j < with.length() && digit(with.charAt(j))) j++;
                String n = with.substring(i + 1, j);
                int group = n.length() > 3 ? -1 : Integer.parseInt(n);
                got = group >= 0 && group <= m.groupCount() ? m.group(group) : "";
            } else if (with.charAt(j) == '<' && with.indexOf('>', j) > j + 1) {
                int end = with.indexOf('>', j);
                Integer group = c.names.get(with.substring(j + 1, end));
                got = group == null ? "" : m.group(group);
                j = end + 1;
            } else { out.append('$'); continue; }
            if (got == null) got = "";
            for (String t : trims) { String f = macros.fill(t); if (!f.isEmpty()) got = got.replace(f, ""); }
            out.append(got);
            i = j - 1;
        }
        return out.toString();
    }

    private static boolean digit(char c) { return c >= '0' && c <= '9'; }

    /** Fills macros with their special characters escaped, so that a name such as "Dr. Who" is matched as it is. */
    private String escaped(String find) {
        StringBuilder out = new StringBuilder();
        int last = 0;
        for (int at = find.indexOf("{{"); at >= 0; at = find.indexOf("{{", last)) {
            int end = find.indexOf("}}", at);
            if (end < 0) break;
            String macro = find.substring(at, end + 2), value = macros.fill(macro);
            out.append(find, last, at);
            if (value.equals(macro)) out.append(macro);
            else for (int i = 0; i < value.length(); i++) {
                char c = value.charAt(i);
                if (c == '\n') out.append("\\n");
                else if (c == '\r') out.append("\\r");
                else if (c == '\t') out.append("\\t");
                else { if (".^$*+?{}[]\\/|()".indexOf(c) >= 0) out.append('\\'); out.append(c); }
            }
            last = end + 2;
        }
        return out.append(find, last, find.length()).toString();
    }

    // ---- JavaScript patterns on Java's and Android's engines ----

    static class Compiled {
        Pattern pattern;
        boolean all;
        final Map<String, Integer> names = new HashMap<String, Integer>();
    }

    private static final Map<String, Compiled> CACHE = new HashMap<String, Compiled>();
    private static final Pattern PARTS = Pattern.compile("(/?)(.+)\\1([a-z]*)", Pattern.CASE_INSENSITIVE);

    static synchronized Compiled compile(String input) {
        if (CACHE.containsKey(input)) return CACHE.get(input);
        Compiled c = null;
        try {
            Matcher m = PARTS.matcher(input);
            if (m.find()) {
                String body = m.group(2), flags = m.group(3);
                boolean known = true;
                for (int i = 0; i < flags.length(); i++) if ("gmixXsuUAJ".indexOf(flags.charAt(i)) < 0 || flags.indexOf(flags.charAt(i)) != i) known = false;
                if (!known) { body = input; flags = ""; }
                boolean valid = true;
                for (int i = 0; i < flags.length(); i++) if ("gimsu".indexOf(flags.charAt(i)) < 0) valid = false;
                if (valid) {
                    Compiled made = new Compiled();
                    int f = 0;
                    if (flags.contains("i")) f |= Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
                    if (flags.contains("m")) f |= Pattern.MULTILINE;
                    if (flags.contains("s")) f |= Pattern.DOTALL;
                    made.all = flags.contains("g");
                    made.pattern = Pattern.compile(translate(body, flags.contains("m"), flags.contains("u"), made.names), f);
                    c = made;
                }
            }
        } catch (RuntimeException ignored) {
            // SillyTavern skips a script with a broken pattern too.
        }
        if (CACHE.size() > 500) CACHE.clear();
        CACHE.put(input, c);
        return c;
    }

    /** Rewrites the places where the two dialects differ. Android is strict about loose braces and brackets. */
    static String translate(String s, boolean lines, boolean unicode, Map<String, Integer> names) {
        StringBuilder out = new StringBuilder();
        boolean set = false;
        int groups = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char n = s.charAt(++i);
                if (n == 'd') out.append(set ? "0-9" : "[0-9]");
                else if (n == 'D') out.append("[^0-9]");
                else if (n == 'w') out.append(set ? "a-zA-Z0-9_" : "[a-zA-Z0-9_]");
                else if (n == 'W') out.append("[^a-zA-Z0-9_]");
                else if (n == 'v') out.append("\\x0B");
                else if (n == '0' && (i + 1 >= s.length() || !digit(s.charAt(i + 1)))) out.append("\\x00");
                else if (n == 'b' && set) out.append("\\x08");
                else if (n == 'k' && s.startsWith("<", i + 1) && s.indexOf('>', i) > 0) {
                    int end = s.indexOf('>', i);
                    Integer g = names.get(s.substring(i + 2, end));
                    out.append(g == null ? "" : "(?:\\" + g + ")");
                    i = end;
                } else if (n == 'u' && s.startsWith("{", i + 1) && s.indexOf('}', i) > 0) {
                    int end = s.indexOf('}', i);
                    out.append(new String(Character.toChars(Integer.parseInt(s.substring(i + 2, end), 16))));
                    i = end;
                } else if ((n == 'p' || n == 'P') && unicode && s.startsWith("{", i + 1) && s.indexOf('}', i) > 0) {
                    int end = s.indexOf('}', i);
                    out.append('\\').append(n).append(s, i + 1, end + 1);
                    i = end;
                } else if (n == 'p' || n == 'P') out.append(n);
                else if (n >= 'a' && n <= 'z' || n >= 'A' && n <= 'Z') out.append("sSbBtnrfxucpP".indexOf(n) >= 0 ? "\\" + n : String.valueOf(n));
                else if (n == '\n' || n == ' ') out.append(n == ' ' ? "\\x20" : "\\n");
                else out.append('\\').append(n);
            } else if (set) {
                if (c == ']') { set = false; out.append(c); }
                else if ("[{}&$~".indexOf(c) >= 0) out.append('\\').append(c);
                else out.append(c);
            } else if (c == '[') {
                if (s.startsWith("[^]", i)) { out.append("[\\s\\S]"); i += 2; }
                else if (s.startsWith("[]", i)) { out.append("(?!)"); i++; }
                else { set = true; out.append(c); if (s.startsWith("^", i + 1)) { out.append('^'); i++; } }
            } else if (c == '{') {
                int end = s.indexOf('}', i);
                if (i > 0 && end > 0 && s.substring(i + 1, end).matches("[0-9]+(,[0-9]*)?")) { out.append(s, i, end + 1); i = end; } else out.append("\\{");
            } else if (c == '}') out.append("\\}");
            else if (c == '$' && !lines) out.append("\\z");
            else if (c == '(') {
                out.append(c);
                if (!s.startsWith("?", i + 1)) groups++;
                else if (s.startsWith("?<", i + 1) && i + 3 < s.length() && s.charAt(i + 3) != '=' && s.charAt(i + 3) != '!') {
                    // Android doesn't allow every group name, so named groups become numbered ones.
                    int end = s.indexOf('>', i);
                    names.put(s.substring(i + 3, end), ++groups);
                    i = end;
                }
            } else out.append(c);
        }
        return out.toString();
    }
}
