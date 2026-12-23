package app.taproom.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** Lorebooks as files. SillyTavern saves a book as a whole, so every change starts from a fresh copy and touches one entry. */
public class Books {
    /** A new entry, as SillyTavern makes it. */
    private static JSONObject blank(int uid) {
        return J.nulls(J.of("uid", uid, "key", new JSONArray(), "keysecondary", new JSONArray(), "comment", "", "content", "", "constant", false, "vectorized", false, "selective", true, "selectiveLogic", 0,
                "addMemo", false, "order", 100, "position", 0, "disable", false, "ignoreBudget", false, "excludeRecursion", false, "preventRecursion", false,
                "matchPersonaDescription", false, "matchCharacterDescription", false, "matchCharacterPersonality", false, "matchCharacterDepthPrompt", false, "matchScenario", false, "matchCreatorNotes", false,
                "delayUntilRecursion", 0, "probability", 100, "useProbability", true, "depth", 4, "outletName", "", "group", "", "groupOverride", false, "groupWeight", 100,
                "automationId", "", "role", 0, "triggers", new JSONArray()), "scanDepth", "caseSensitive", "matchWholeWords", "useGroupScoring", "sticky", "cooldown", "delay");
    }

    /** All books, and which of them are used in every chat. */
    public static final class Shelf {
        public final List<String> names = new ArrayList<String>(), everywhere = new ArrayList<String>();
    }

    public static Shelf list(StClient client) throws IOException {
        JSONObject reply = client.postObject("/api/settings/get", new JSONObject());
        Shelf s = new Shelf();
        s.names.addAll(J.strings(J.arr(reply, "world_names")));
        try { s.everywhere.addAll(J.strings(J.arr(J.obj(J.obj(new JSONObject(J.str(reply, "settings", "{}")), "world_info_settings"), "world_info"), "globalSelect"))); } catch (JSONException ignored) { }
        return s;
    }

    private static JSONObject load(StClient client, String book) throws IOException {
        JSONObject o = client.postObject("/api/worldinfo/get", J.of("name", book));
        // The server answers with an empty book when there is no such file. Saving that would create one.
        if (o.optJSONObject("entries") == null) throw new StException("This lorebook couldn't be read.");
        return o;
    }

    private static void save(StClient client, String book, JSONObject data) throws IOException { client.call("/api/worldinfo/edit", J.of("name", book, "data", data), new StClient.Cancel()); }

    /** The entries in the order that SillyTavern shows. */
    public static List<JSONObject> entries(StClient client, String book) throws IOException {
        List<JSONObject> out = J.values(J.obj(load(client, book), "entries"));
        Collections.sort(out, new Comparator<JSONObject>() {
            @Override public int compare(JSONObject a, JSONObject b) {
                int c = Double.compare(J.num(a, "displayIndex", J.num(a, "uid", 0)), J.num(b, "displayIndex", J.num(b, "uid", 0)));
                return c != 0 ? c : Double.compare(J.num(a, "uid", 0), J.num(b, "uid", 0));
            }
        });
        return out;
    }

    private static final Object ONE = new Object();

    private static String find(JSONObject entries, int uid) throws IOException {
        for (String k : J.names(entries)) if (J.integer(entries.optJSONObject(k), "uid", -1) == uid) return k;
        throw new StException("This entry isn't in the lorebook any more.");
    }

    /** Changes some values of an entry. A uid below 0 adds a new one. */
    public static void put(StClient client, String book, int uid, JSONObject values) throws IOException {
        synchronized (ONE) {
            JSONObject data = load(client, book), all = J.obj(data, "entries");
            if (uid < 0) {
                for (uid = 0; all.has(String.valueOf(uid)); ) uid++;
                J.put(all, String.valueOf(uid), blank(uid));
            }
            JSONObject e = all.optJSONObject(find(all, uid));
            for (String k : J.names(values)) J.put(e, k, values.opt(k));
            save(client, book, data);
        }
    }

    public static void remove(StClient client, String book, int uid) throws IOException {
        synchronized (ONE) {
            JSONObject data = load(client, book), all = J.obj(data, "entries");
            all.remove(find(all, uid));
            save(client, book, data);
        }
    }

    /** Creates an empty book. Returns its name, which leaves out what a file name can't have. */
    public static String create(StClient client, String name) throws IOException { return create(client, name, J.of("entries", new JSONObject()), false); }

    private static String create(StClient client, String name, JSONObject data, boolean another) throws IOException {
        name = J.str(client.postObject("/api/files/sanitize-filename", J.of("fileName", name.trim())), "fileName").trim();
        if (name.isEmpty()) throw new StException("Choose another name for the lorebook.");
        List<String> known = list(client).names;
        String free = name;
        for (int i = 2; has(known, free); i++) {
            if (!another) throw new StException("There is already a lorebook with that name.");
            free = name + " " + i;
        }
        save(client, free, data);
        return free;
    }

    private static boolean has(List<String> all, String name) { for (String s : all) if (s.equalsIgnoreCase(name)) return true; return false; }

    public static void delete(StClient client, String book) throws IOException {
        everywhere(client, book, false);
        client.call("/api/worldinfo/delete", J.of("name", book), new StClient.Cancel());
    }

    /** Uses a book in every chat, or no longer. This is a part of SillyTavern's settings, so it is changed the way tags are. */
    public static void everywhere(StClient client, String book, boolean on) throws IOException {
        synchronized (Tags.ONE) {
            String raw = J.str(client.postObject("/api/settings/get", new JSONObject()), "settings");
            JSONObject world, info;
            try { world = J.obj(new JSONObject(raw), "world_info_settings"); } catch (JSONException e) { throw new StException("SillyTavern's settings couldn't be read, so nothing was changed."); }
            info = J.obj(world, "world_info");
            List<String> now = J.strings(J.arr(info, "globalSelect"));
            if (now.contains(book) == on) return;
            if (on) now.add(book); else now.remove(book);
            J.put(info, "globalSelect", new JSONArray(now));
            J.put(world, "world_info", info);
            Tags.post(client, Tags.replace(raw, "world_info_settings", world.toString()));
        }
    }

    /** Links a character to a book. An empty name unlinks it. */
    public static void link(StClient client, String avatar, String book) throws IOException {
        client.call("/api/characters/merge-attributes", J.of("avatar", avatar, "data", J.of("extensions", J.of("world", book))), new StClient.Cancel());
    }

    /** Turns the book inside a card into a lorebook and links the character to it. Returns the book's name. */
    public static String unpack(StClient client, JSONObject character) throws IOException {
        JSONObject book = J.obj(J.obj(character, "data"), "character_book");
        String name = J.str(book, "name");
        // An older book with the same name can belong to something else, so it is never overwritten.
        name = create(client, name.trim().isEmpty() ? J.str(character, "name") + "'s Lorebook" : name, convert(book), true);
        link(client, J.str(character, "avatar"), name);
        return name;
    }

    static JSONObject convert(JSONObject book) {
        JSONObject original = J.copy(book), entries = new JSONObject();
        List<JSONObject> all = J.objects(J.arr(original, "entries"));
        for (int i = 0; i < all.size(); i++) {
            JSONObject e = all.get(i), x = J.obj(e, "extensions");
            if (!e.has("id")) J.put(e, "id", i);
            Object id = e.opt("id");
            JSONObject o = blank(0);
            J.put(o, "uid", id);
            J.put(o, "key", J.arr(e, "keys"));
            J.put(o, "keysecondary", J.arr(e, "secondary_keys"));
            J.put(o, "comment", J.str(e, "comment"));
            J.put(o, "content", J.str(e, "content"));
            J.put(o, "constant", J.bool(e, "constant", false));
            J.put(o, "selective", J.bool(e, "selective", false));
            if (e.has("insertion_order")) J.put(o, "order", e.opt("insertion_order"));
            J.put(o, "position", x.isNull("position") ? (Object) (J.str(e, "position").equals("before_char") ? 0 : 1) : x.opt("position"));
            J.put(o, "disable", !J.bool(e, "enabled", false));
            J.put(o, "addMemo", !J.str(e, "comment").isEmpty());
            J.put(o, "displayIndex", x.isNull("display_index") ? (Object) i : x.opt("display_index"));
            J.put(o, "delayUntilRecursion", false);
            for (int k = 0; k < SAME.length; k += 2) if (!x.isNull(SAME[k])) J.put(o, SAME[k + 1], x.opt(SAME[k]));
            J.put(o, "extensions", x);
            J.put(entries, String.valueOf(id), o);
        }
        return J.of("entries", entries, "originalData", original);
    }

    private static final String[] SAME = {"exclude_recursion", "excludeRecursion", "prevent_recursion", "preventRecursion", "delay_until_recursion", "delayUntilRecursion", "probability", "probability", "useProbability", "useProbability",
            "depth", "depth", "selectiveLogic", "selectiveLogic", "outlet_name", "outletName", "group", "group", "group_override", "groupOverride", "group_weight", "groupWeight", "scan_depth", "scanDepth", "case_sensitive", "caseSensitive",
            "match_whole_words", "matchWholeWords", "use_group_scoring", "useGroupScoring", "automation_id", "automationId", "role", "role", "vectorized", "vectorized", "sticky", "sticky", "cooldown", "cooldown", "delay", "delay",
            "match_persona_description", "matchPersonaDescription", "match_character_description", "matchCharacterDescription", "match_character_personality", "matchCharacterPersonality", "match_character_depth_prompt", "matchCharacterDepthPrompt",
            "match_scenario", "matchScenario", "match_creator_notes", "matchCreatorNotes", "triggers", "triggers", "ignore_budget", "ignoreBudget"};
}
