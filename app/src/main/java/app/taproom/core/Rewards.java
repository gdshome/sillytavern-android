package app.taproom.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Points of the Character Rewards extension. The extension runs in SillyTavern's page and keeps its totals in the settings,
 * which an open page can overwrite. So the app never changes them. It keeps its own count per character in a file, which
 * only ever grows, and the extension notes how much of that count it has added. The difference is still waiting.
 *
 * All that is only for servers without the extension's server plugin. With it, the server counts the points of every
 * account and keeps the images locked, and the app only reports each message and shows what the server answers.
 */
public final class Rewards {
    private static final String NAME = "character-rewards-taproom.json", FILE = "/user/files/" + NAME;

    public static final class Image {
        public final String path;
        public final int cost;
        /** Where the extension put its copy in the gallery, or empty. The copy may have been deleted since. */
        final String copy;
        Image(String path, int cost, String copy) { this.path = path; this.cost = cost; this.copy = copy; }
    }

    /** The extension's own rules and pictures. */
    public static final class Rules {
        final long read = System.nanoTime();
        String folder = "";
        /** The server plugin is running. */
        boolean server;

        /** The extension's page and the app both report messages to the server, which applies the rules itself. */
        public boolean server() { return server; }

        int perMessage = 10, bonusEvery = 100, maxBonus = 10, minChars = 3;
        public int cooldown = 5;
        boolean testing;
        List<JSONObject> bundle = new ArrayList<JSONObject>();

        /** What a message earns, or 0. */
        public int worth(String text) {
            int n = text.length();
            return n < minChars ? 0 : perMessage + (bonusEvery > 0 ? Math.min(maxBonus, n / bonusEvery) : 0);
        }
    }

    /** What can't be lost when the connection breaks. It belongs to one server and account. */
    public interface Local { String read(); void write(String text); }

    /** The extension's total, and what the app earned on top of it. */
    public int counted, waiting;
    public boolean all;
    public final List<Image> images = new ArrayList<Image>();

    public int points() { return counted + waiting; }

    public boolean open(Image i) { return all || points() >= i.cost; }

    /**
     * The gallery with the unlocked images in it, the dearest first. An image that the extension has copied into the
     * gallery shows only as that copy, and not at all when the person deleted the copy.
     */
    public void mix(List<String> gallery, List<String> pictures, java.util.Set<String> hearts) {
        Map<String, String> there = new HashMap<String, String>();
        for (String p : gallery) there.put(plain(p), p);
        for (Image i : images) {
            if (!i.copy.isEmpty()) { String p = there.get(plain(i.copy)); if (p != null) hearts.add(p); }
            else if (open(i) && hearts.add(i.path)) pictures.add(0, i.path);
        }
        pictures.addAll(gallery);
    }

    /** A path as the server's disk has it. */
    private static String plain(String path) {
        String p = path.startsWith("/") ? path.substring(1) : path;
        try { return java.net.URLDecoder.decode(p.replace("+", "%2B"), "UTF-8"); } catch (IOException e) { return p; } catch (IllegalArgumentException e) { return p; }
    }

    /** The cheapest image that is still locked, or null. */
    public Image next() { for (Image i : images) if (!open(i)) return i; return null; }

    public int openCount() { int n = 0; for (Image i : images) if (open(i)) n++; return n; }

    /** Images that these points opened. */
    public int opened(int before) { int n = 0; for (Image i : images) if (i.cost > before && i.cost <= points()) n++; return n; }

    // ---- The extension ----

    private static final Map<String, Rules> KNOWN = new HashMap<String, Rules>();

    private static final String SERVER = "/api/plugins/character-rewards";

    /** Returns null when the extension isn't installed or is switched off. The server plugin is enough by itself. */
    public static synchronized Rules rules(StClient client, Setup setup) throws IOException {
        Rules r = KNOWN.get(client.base());
        if (r == null || System.nanoTime() - r.read > 600000000000L) {
            r = new Rules();
            r.server = client.optional(SERVER + "/status") != null;
            if (!r.server) for (JSONObject e : J.objects(client.getArray("/api/extensions/discover"))) if (J.str(e, "name").toLowerCase(java.util.Locale.ROOT).equals("third-party/character-rewards")) r.folder = J.str(e, "name");
            if (!r.folder.isEmpty()) {
                String at = "/scripts/extensions/" + r.folder + "/", config = text(client, at + "config.js"), bundle = text(client, at + "rewards.json");
                if (config != null) {
                    r.perMessage = number(config, "perMessage", r.perMessage);
                    r.bonusEvery = number(config, "bonusEveryChars", r.bonusEvery);
                    r.maxBonus = number(config, "maxBonus", r.maxBonus);
                    r.minChars = number(config, "minChars", r.minChars);
                    r.cooldown = number(config, "cooldownSeconds", r.cooldown);
                }
                try { if (bundle != null) r.bundle = J.objects(J.arr(new JSONObject(bundle), "characters")); } catch (JSONException ignored) { }
                r.testing = client.optional(at + "testing-on.txt") != null;
            }
            KNOWN.put(client.base(), r);
        }
        if (r.server) return r;
        // The plugin was in use and isn't running now. Points counted here would never reach it.
        if (J.bool(J.obj(J.obj(setup.root, "extension_settings"), "characterRewards"), "server", false)) return null;
        return r.folder.isEmpty() || J.strings(J.arr(J.obj(setup.root, "extension_settings"), "disabledExtensions")).contains(r.folder) ? null : r;
    }

    /** Forgets what is known about the extension, so that a new version is noticed. */
    public static synchronized void forget() { KNOWN.clear(); }

    private static int number(String js, String name, int otherwise) {
        Matcher m = Pattern.compile("(?m)^\\s*" + name + "\\s*:\\s*([0-9]{1,6})").matcher(js);
        return m.find() ? Integer.parseInt(m.group(1)) : otherwise;
    }

    private static String text(StClient client, String path) throws IOException { byte[] b = client.optional(path); return b == null ? null : new String(b, "UTF-8"); }

    /** Trims what JavaScript trims. */
    public static String trim(String s) {
        int a = 0, b = s.length();
        while (a < b && blank(s.charAt(a))) a++;
        while (b > a && blank(s.charAt(b - 1))) b--;
        return s.substring(a, b);
    }

    private static boolean blank(char c) { return c == '\uFEFF' || c >= '\t' && c <= '\r' || Character.isSpaceChar(c); }

    // ---- Reading ----

    private static JSONObject own(Setup setup, String avatar) { return J.obj(J.obj(J.obj(J.obj(setup.root, "extension_settings"), "characterRewards"), "characters"), avatar); }

    private static JSONObject ledger(StClient client) throws IOException {
        String t = text(client, FILE);
        if (t == null) return new JSONObject();
        // A file that can't be read must not be replaced by an empty one.
        try { return new JSONObject(t); } catch (JSONException e) { throw new StException("The file with your points can't be read."); }
    }

    private static int earned(JSONObject ledger, String avatar) { return Math.max(0, J.integer(J.obj(J.obj(ledger, "characters"), avatar), "earned", 0)); }

    public static Rewards read(StClient client, Setup setup, JSONObject character, Local local) throws IOException {
        Rules rules = rules(client, setup);
        if (rules == null) return null;
        String avatar = J.str(character, "avatar");
        JSONObject own = own(setup, avatar);
        Rewards r = new Rewards();
        if (rules.server) {
            String t = text(client, SERVER + "/me?avatar=" + java.net.URLEncoder.encode(avatar, "UTF-8"));
            try { return t == null ? null : r.answered(new JSONObject(t), own); } catch (JSONException e) { throw new StException("The points can't be read."); }
        }
        r.counted = Math.max(0, J.integer(own, "points", 0));
        JSONObject ledger = ledger(client), queue = queue(local);
        r.waiting = Math.max(0, earned(ledger, avatar) - J.integer(own, "taproom", 0)) + unsaved(J.obj(queue, avatar), earned(ledger, avatar));
        r.all = rules.testing && J.bool(J.obj(J.obj(setup.root, "extension_settings"), "characterRewards"), "revealAll", false);
        List<JSONObject> mine = J.objects(J.arr(own, "images"));
        if (rules.testing && !mine.isEmpty()) for (JSONObject i : mine) r.images.add(new Image(encode(J.str(i, "url").replace("%23", "#")), J.integer(i, "cost", 0), copy(own, J.str(i, "id"))));
        else {
            JSONObject entry = null;
            for (JSONObject b : rules.bundle) if (entry == null && J.str(b, "avatar").equals(avatar)) entry = b;
            for (JSONObject b : rules.bundle) if (entry == null && J.str(b, "name").equals(J.str(character, "name"))) entry = b;
            for (JSONObject i : J.objects(J.arr(entry, "images"))) r.images.add(new Image("/scripts/extensions/" + rules.folder + "/rewards/" + encode(J.str(i, "file")), J.integer(i, "cost", 0), copy(own, J.str(i, "file"))));
        }
        Collections.sort(r.images, new Comparator<Image>() { @Override public int compare(Image a, Image b) { return a.cost < b.cost ? -1 : a.cost == b.cost ? 0 : 1; } });
        return r;
    }

    /** Takes an answer of the server plugin. A locked image comes without an address. */
    private Rewards answered(JSONObject o, JSONObject own) throws IOException {
        counted = J.integer(o, "points", 0);
        for (JSONObject i : J.objects(J.arr(o, "images"))) {
            String id = J.str(i, "id");
            images.add(new Image(id.isEmpty() ? "" : SERVER + "/image/" + encode(id), J.integer(i, "cost", 0), id.isEmpty() ? "" : copy(own, id)));
        }
        return this;
    }

    // ---- Earning with the server plugin ----

    /** Notes a message until the server has heard about it. */
    public static void note(Local local, String avatar, String text, long now) {
        JSONObject q = queue(local);
        JSONArray left = new JSONArray(), all = J.arr(q, "messages");
        for (int i = Math.max(0, all.length() - 99); i < all.length(); i++) left.put(all.opt(i));
        left.put(J.of("id", java.util.UUID.randomUUID().toString(), "avatar", avatar, "text", text, "at", now));
        J.put(q, "messages", left);
        local.write(q.toString());
    }

    /** Reports the noted messages, oldest first. The server knows a message that it is told about twice. */
    public static void report(StClient client, Local local, long now) throws IOException {
        while (true) {
            JSONObject q = queue(local);
            JSONArray all = J.arr(q, "messages"), left = new JSONArray();
            JSONObject first = all.optJSONObject(0);
            if (first == null) return;
            client.postObject(SERVER + "/earn", J.of("id", J.str(first, "id"), "avatar", J.str(first, "avatar"), "text", J.str(first, "text"), "ago", Math.max(0, now - first.optLong("at", now))));
            for (int i = 1; i < all.length(); i++) left.put(all.opt(i));
            J.put(q, "messages", left);
            local.write(q.toString());
        }
    }

    private static String copy(JSONObject own, String id) { return J.str(J.obj(own, "gallery"), id.replaceAll("\\.[^.]+$", "")); }

    private static String encode(String path) throws IOException {
        StringBuilder out = new StringBuilder();
        for (String p : path.split("/", -1)) { if (out.length() > 0 || path.startsWith("/") && !p.isEmpty()) out.append('/'); out.append(java.net.URLEncoder.encode(p, "UTF-8").replace("+", "%20")); }
        return out.toString();
    }

    // ---- Earning ----

    private static JSONObject queue(Local local) { try { return new JSONObject(local.read()); } catch (JSONException e) { return new JSONObject(); } }

    /** Points that aren't in the file yet. sent and goal belong to a save whose answer never came: it worked if the file reached the goal. */
    private static int unsaved(JSONObject q, int earned) {
        int goal = J.integer(q, "goal", 0);
        return Math.max(0, J.integer(q, "points", 0) - (goal > 0 && earned >= goal ? J.integer(q, "sent", 0) : 0));
    }

    public static void earn(Local local, String avatar, int points) {
        JSONObject all = queue(local), q = J.copy(all.optJSONObject(avatar));
        J.put(q, "points", J.integer(q, "points", 0) + points);
        J.put(all, avatar, q);
        local.write(all.toString());
    }

    /** Moves the points from this phone into the file on the server. Only one of these may run at a time. */
    public static void save(StClient client, Setup setup, Local local) throws IOException {
        JSONObject all = queue(local);
        if (all.length() == 0) return;
        JSONObject ledger = ledger(client), characters = J.copy(ledger.optJSONObject("characters")), left = new JSONObject();
        for (String avatar : J.names(all)) {
            if (avatar.equals("messages")) continue;
            int now = earned(ledger, avatar), more = unsaved(J.obj(all, avatar), now);
            if (more == 0) continue;
            // After a rename the extension's note is ahead of the file.
            int goal = Math.max(now, J.integer(own(setup, avatar), "taproom", 0)) + more;
            J.put(left, avatar, J.of("points", more, "sent", more, "goal", goal));
            J.put(characters, avatar, J.of("earned", goal));
        }
        local.write(left.toString());
        if (left.length() == 0) return;
        J.put(ledger, "version", 1);
        J.put(ledger, "characters", characters);
        client.call("/api/files/upload", J.of("name", NAME, "data", StClient.base64(ledger.toString())), new StClient.Cancel());
        local.write("{}");
    }

    // ---- The copy for a page that opens without a connection ----

    public JSONObject save() {
        JSONArray a = new JSONArray();
        for (Image i : images) a.put(J.of("path", i.path, "cost", i.cost, "copy", i.copy));
        return J.of("counted", counted, "waiting", waiting, "all", all, "images", a);
    }

    public static Rewards saved(JSONObject o) {
        if (o == null) return null;
        Rewards r = new Rewards();
        r.counted = J.integer(o, "counted", 0);
        r.waiting = J.integer(o, "waiting", 0);
        r.all = J.bool(o, "all", false);
        for (JSONObject i : J.objects(J.arr(o, "images"))) r.images.add(new Image(J.str(i, "path"), J.integer(i, "cost", 0), J.str(i, "copy")));
        return r;
    }
}
