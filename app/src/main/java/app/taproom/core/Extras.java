package app.taproom.core;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** What the add-on plugins on the server know about a character: reward notes, the streak, and whether it may write first. */
public final class Extras {
    private static final String NOTES = "/api/plugins/character-reward-notes", STREAKS = "/api/plugins/character-streaks", MESSAGES = "/api/plugins/character-messages";
    /** Plugins that a server didn't have, so that not every message asks again. */
    private static final Map<String, Long> MISSING = new HashMap<String, Long>();

    private Extras() { }

    private static synchronized boolean missing(String key) { Long t = MISSING.get(key); return t != null && System.nanoTime() - t < 600000000000L; }

    private static synchronized void missing(String key, boolean yes) { if (yes) MISSING.put(key, System.nanoTime()); else MISSING.remove(key); }

    /** Forgets what is missing, for when the person refreshes. */
    public static synchronized void forget() { MISSING.clear(); }

    private static JSONObject get(StClient client, String plugin, String path, String avatar) throws IOException {
        String key = client.base() + plugin;
        if (missing(key)) return null;
        byte[] b = client.optional(plugin + path + "?avatar=" + URLEncoder.encode(avatar, "UTF-8"));
        missing(key, b == null);
        if (b == null) return null;
        try { return new JSONObject(new String(b, "UTF-8")); } catch (JSONException e) { throw new StException("SillyTavern sent something unreadable."); }
    }

    /** {points, notes: [{open, cost, id, title, text}]}, or null without the plugin. A locked note has only its cost. */
    public static JSONObject notes(StClient client, String avatar) throws IOException {
        JSONObject o = get(client, NOTES, "/me", avatar);
        return o == null || !J.bool(o, "ready", false) ? null : o;
    }

    /** {streak, today, best, tomorrow, messages, next, nextBonus, news}, or null without the plugin. The server tells its news only once. */
    public static JSONObject streak(StClient client, String avatar) {
        String key = client.base() + STREAKS;
        if (missing(key)) return null;
        try {
            JSONObject o = client.postObject(STREAKS + "/me", J.of("avatar", avatar));
            return J.bool(o, "ready", false) ? o : null;
        } catch (IOException e) { missing(key, true); return null; }
    }

    /** {trouble, pictureTrouble, wish: {on, hours, pictures}, quiet}, or null without the plugin. */
    public static JSONObject messages(StClient client, String avatar) throws IOException { return get(client, MESSAGES, "/settings", avatar); }

    public static void saveMessages(StClient client, JSONObject settings) throws IOException { client.postObject(MESSAGES + "/settings", settings); }

    // ---- Words ----

    public static List<JSONObject> list(JSONObject notes) { return J.objects(J.arr(notes, "notes")); }

    public static int open(JSONObject notes) { int n = 0; for (JSONObject o : list(notes)) if (J.bool(o, "open", false)) n++; return n; }

    /** Notes that these points opened. */
    public static int opened(JSONObject notes, int before) { int n = 0; for (JSONObject o : list(notes)) if (J.bool(o, "open", false) && J.integer(o, "cost", 0) > before) n++; return n; }

    private static String many(int n, String one) { return n + " " + one + (n == 1 ? "" : "s"); }

    /** The streak in a few lines. */
    public static List<String> tell(JSONObject s) {
        List<String> out = new ArrayList<String>();
        int streak = J.integer(s, "streak", 0), best = J.integer(s, "best", 0), next = J.integer(s, "next", 0), bonus = J.integer(s, "tomorrow", 0);
        boolean today = J.bool(s, "today", false);
        out.add((streak == 0 ? "No streak right now" : many(streak, "day") + " in a row") + " · " + many(J.integer(s, "messages", 0), "message"));
        if (streak > 0 && !today) out.add("Send a message today to keep your streak" + (bonus > 0 ? " and earn " + bonus + " bonus points." : "."));
        else if (bonus > 0) out.add("Tomorrow is worth " + bonus + " bonus points.");
        if (next > 0) out.add(J.integer(s, "nextBonus", 0) + " bonus points at " + next + " messages.");
        if (best > streak) out.add("Best streak: " + many(best, "day") + ".");
        return out;
    }

    /** What the person earned since the last look, or empty. */
    public static String news(JSONObject streak) {
        List<String> out = new ArrayList<String>();
        for (JSONObject n : J.objects(J.arr(streak, "news"))) out.add((J.str(n, "kind").equals("streak") ? J.integer(n, "count", 0) + " days in a row" : J.integer(n, "count", 0) + " messages") + ". " + J.integer(n, "bonus", 0) + " bonus points!");
        return J.join(out, "\n");
    }

    /** One line about whether the character writes first. */
    public static String mail(JSONObject settings) {
        JSONObject w = J.obj(settings, "wish");
        if (!J.bool(w, "on", false)) return "Off. Tap to let them write to you after a quiet spell.";
        String trouble = J.str(settings, "trouble");
        return trouble.isEmpty() ? "On, " + hours(J.arr(w, "hours").optDouble(0, 6)) + " to " + hours(J.arr(w, "hours").optDouble(1, 24)) + " hours after the last message" : "On, but not working now. " + trouble;
    }

    public static String hours(double h) { return h == Math.rint(h) ? String.valueOf((long) h) : String.valueOf(h); }
}
