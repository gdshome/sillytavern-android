package app.taproom.core;

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.TimeZone;

/** Fills in {{macros}}. Anything unknown is left as it was written. */
public class Macros {
    public String user = "User", character = "";
    public final Map<String, String> values = new HashMap<String, String>();
    /** Chat variables. They are stored in the chat's metadata, so {{setvar}} carries over to the web interface. */
    public JSONObject local = new JSONObject();
    public JSONObject global = new JSONObject();
    public List<JSONObject> messages;
    private final Random random = new Random();

    public String fill(String s) { return fill(s, null); }

    public String fill(String s, String original) {
        if (s == null || s.isEmpty()) return "";
        if (s.indexOf('<') >= 0) {
            s = swap(swap(swap(s, "<USER>", user), "<BOT>", character), "<CHAR>", character);
        }
        if (!s.contains("{{")) return s;
        String out = new Parser(s, original).run();
        return out.contains(TRIM) ? trimMarks(out) : out;
    }

    private static final String TRIM = "\u0001trim\u0001";

    private static String trimMarks(String s) {
        int at;
        while ((at = s.indexOf(TRIM)) >= 0) {
            int from = at, to = at + TRIM.length();
            while (from > 0 && (s.charAt(from - 1) == '\n' || s.charAt(from - 1) == '\r')) from--;
            while (to < s.length() && (s.charAt(to) == '\n' || s.charAt(to) == '\r')) to++;
            s = s.substring(0, from) + s.substring(to);
        }
        return s;
    }

    static String swap(String s, String find, String with) {
        String low = s.toLowerCase(Locale.ROOT), f = find.toLowerCase(Locale.ROOT);
        int at = low.length() == s.length() ? low.indexOf(f) : -1;
        if (at < 0) return s;
        StringBuilder b = new StringBuilder();
        int last = 0;
        for (; at >= 0; at = low.indexOf(f, last)) {
            b.append(s, last, at).append(with);
            last = at + f.length();
        }
        return b.append(s, last, s.length()).toString();
    }

    private class Parser {
        final String s, original;
        int i;

        Parser(String s, String original) { this.s = s; this.original = original; }

        String run() {
            StringBuilder b = new StringBuilder();
            while (i < s.length()) {
                if (s.startsWith("{{", i)) macro(b); else b.append(s.charAt(i++));
            }
            return b.toString();
        }

        void macro(StringBuilder out) {
            // In "{{{x}}" the first brace is plain text.
            while (s.startsWith("{{{", i)) { out.append('{'); i++; }
            int start = i;
            i += 2;
            StringBuilder body = new StringBuilder();
            while (i < s.length()) {
                if (s.startsWith("{{", i)) macro(body);
                else if (s.startsWith("}}", i)) {
                    i += 2;
                    String v = value(body.toString(), start);
                    if (v != null) out.append(v); else out.append("{{").append(body).append("}}");
                    return;
                } else body.append(s.charAt(i++));
            }
            out.append("{{").append(body);
        }

        String value(String body, int at) {
            String name = body.trim();
            String low = name.toLowerCase(Locale.ROOT);
            if (name.startsWith("//")) return "";
            if (low.equals("user")) return user;
            if (low.equals("char") || low.equals("group") || low.equals("charifnotgroup")) return character;
            if (low.equals("original")) return original == null ? "" : original;
            if (low.equals("newline")) return "\n";
            if (low.equals("trim")) return TRIM;
            if (low.equals("noop") || low.equals("input")) return "";
            if (values.containsKey(low)) return values.get(low);
            String v = time(low);
            if (v == null) v = fromChat(low);
            if (v == null) v = variable(name, low);
            if (v == null) v = chance(name, low, at);
            return v;
        }

        String chance(String name, String low, int at) {
            boolean pick = low.startsWith("pick");
            if (pick || low.startsWith("random")) {
                String rest = name.substring(pick ? 4 : 6);
                String[] options;
                if (rest.startsWith("::")) options = rest.substring(2).split("::", -1);
                else if (rest.startsWith(":") || rest.startsWith(" ")) options = rest.substring(1).split(",", -1);
                else return null;
                int n = options.length;
                // A pick stays the same for the same place in the same text.
                int k = pick ? (int) ((((long) s.hashCode() * 31 + at) & 0x7fffffffL) % n) : random.nextInt(n);
                return options[k].trim();
            }
            if (low.startsWith("roll")) {
                String f = low.substring(4).trim();
                while (f.startsWith(":")) f = f.substring(1);
                return roll(f.trim());
            }
            return null;
        }
    }

    private String roll(String f) {
        try {
            int d = f.indexOf('d');
            int bonus = 0, count = 1;
            String sides = f;
            if (d >= 0) {
                if (d > 0) count = Integer.parseInt(f.substring(0, d).trim());
                sides = f.substring(d + 1);
                int plus = Math.max(sides.indexOf('+'), sides.indexOf('-'));
                if (plus > 0) {
                    int sign = sides.charAt(plus) == '-' ? -1 : 1;
                    bonus = sign * Integer.parseInt(sides.substring(plus + 1).trim());
                    sides = sides.substring(0, plus);
                }
            }
            int n = Integer.parseInt(sides.trim());
            if (n < 1 || count < 1 || count > 1000) return "";
            int total = bonus;
            for (int k = 0; k < count; k++) total += 1 + random.nextInt(n);
            return String.valueOf(total);
        } catch (NumberFormatException e) {
            return "";
        }
    }

    private String variable(String name, String low) {
        boolean g = low.contains("globalvar");
        String verb = null;
        for (String v : new String[]{"set", "add", "inc", "dec", "get"}) if (low.startsWith(v + (g ? "globalvar" : "var") + "::")) verb = v;
        if (verb == null) return null;
        String[] parts = name.split("::", 3);
        JSONObject store = g ? global : local;
        String key = parts[1].trim();
        String arg = parts.length > 2 ? parts[2] : "";
        String old = J.str(store, key);
        if (verb.equals("get")) return old;
        if (verb.equals("set")) { J.put(store, key, arg); return ""; }
        if (verb.equals("inc")) arg = "1";
        if (verb.equals("dec")) arg = "-1";
        String now;
        try {
            double sum = (old.isEmpty() ? 0 : Double.parseDouble(old)) + Double.parseDouble(arg.trim());
            now = sum == Math.rint(sum) ? String.valueOf((long) sum) : String.valueOf(sum);
        } catch (NumberFormatException e) {
            now = old + arg;
        }
        J.put(store, key, now);
        return verb.equals("add") ? "" : now;
    }

    private String fromChat(String low) {
        if (messages == null || !low.startsWith("last")) return null;
        if (low.equals("lastmessageid")) return messages.isEmpty() ? "" : String.valueOf(messages.size() - 1);
        boolean any = low.equals("lastmessage"), mine = low.equals("lastusermessage"), theirs = low.equals("lastcharmessage");
        if (!any && !mine && !theirs) return null;
        for (int i = messages.size() - 1; i >= 0; i--) {
            JSONObject m = messages.get(i);
            if (J.bool(m, "is_system", false)) continue;
            if (any || J.bool(m, "is_user", false) == mine) return J.str(m, "mes");
        }
        return "";
    }

    private static String time(String low) {
        String pattern = low.equals("time") ? "h:mm a" : low.equals("date") ? "MMMM d, yyyy" : low.equals("weekday") ? "EEEE"
                : low.equals("isotime") ? "HH:mm" : low.equals("isodate") ? "yyyy-MM-dd" : null;
        TimeZone zone = TimeZone.getDefault();
        if (pattern == null && low.startsWith("time_utc")) {
            pattern = "h:mm a";
            zone = TimeZone.getTimeZone("GMT" + low.substring(8).trim());
        }
        if (pattern == null) return null;
        SimpleDateFormat f = new SimpleDateFormat(pattern, Locale.US);
        f.setTimeZone(zone);
        return f.format(new Date());
    }
}
