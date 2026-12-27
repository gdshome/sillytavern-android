package app.taproom.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * SillyTavern's own tags. They are a part of its settings file, which can only be saved as a whole. So every change
 * starts from a fresh copy and replaces just the two values that hold tags. All other text stays exactly as it was.
 */
public class Tags {
    public static final class Tag {
        public final String id, name;
        /** The avatars of the characters that have it. */
        public final List<String> on = new ArrayList<String>();
        Tag(String id, String name) { this.id = id; this.name = name; }
    }

    private String raw;
    private JSONArray tags;
    private JSONObject map;

    private Tags() { }

    public static Tags load(StClient client) throws IOException { return read(J.str(client.postObject("/api/settings/get", new JSONObject()), "settings")); }

    static Tags read(String raw) throws IOException {
        Tags t = new Tags();
        t.raw = raw;
        try {
            JSONObject o = new JSONObject(raw);
            t.tags = J.arr(o, "tags");
            t.map = J.obj(o, "tag_map");
        } catch (JSONException e) { throw new StException("SillyTavern's settings couldn't be read, so nothing was changed."); }
        return t;
    }

    public List<Tag> all() {
        List<Tag> out = new ArrayList<Tag>();
        List<String> owners = J.names(map);
        for (JSONObject o : J.objects(tags)) {
            Tag t = new Tag(J.str(o, "id"), J.str(o, "name"));
            for (String avatar : owners) if (J.strings(J.arr(map, avatar)).contains(t.id)) t.on.add(avatar);
            out.add(t);
        }
        Collections.sort(out, new Comparator<Tag>() { @Override public int compare(Tag a, Tag b) { return a.name.compareToIgnoreCase(b.name); } });
        return out;
    }

    /** The names of a character's tags. */
    public List<String> of(String avatar) {
        List<String> out = new ArrayList<String>();
        for (Tag t : all()) if (t.on.contains(avatar)) out.add(t.name);
        return out;
    }

    private JSONObject find(String name) {
        for (JSONObject o : J.objects(tags)) if (J.str(o, "name").trim().equalsIgnoreCase(name.trim())) return o;
        return null;
    }

    private String make(String name) {
        JSONObject known = find(name);
        if (known != null) return J.str(known, "id");
        double order = 0;
        for (JSONObject o : J.objects(tags)) order = Math.max(order, J.num(o, "sort_order", 0));
        String id = UUID.randomUUID().toString();
        tags.put(J.of("id", id, "name", name.trim(), "folder_type", "NONE", "filter_state", "UNDEFINED", "sort_order", order + 1, "is_hidden_on_character_card", false, "color", "", "color2", "", "create_date", System.currentTimeMillis()));
        return id;
    }

    private void give(String avatar, String id) {
        JSONArray a = map.optJSONArray(avatar);
        if (a == null) { a = new JSONArray(); J.put(map, avatar, a); }
        if (!J.strings(a).contains(id)) a.put(id);
    }

    private void take(String avatar, String id) {
        if (map.optJSONArray(avatar) == null) return;
        JSONArray left = new JSONArray();
        for (String x : J.strings(J.arr(map, avatar))) if (!x.equals(id)) left.put(x);
        J.put(map, avatar, left);
    }

    // ---- Changes. Each one works on what the server has at that moment, so changes made elsewhere stay. ----

    static final Object ONE = new Object();

    /** Gives a character some tags by name, creating the ones that don't exist, and takes others away. */
    public static void change(StClient client, String avatar, Collection<String> add, Collection<String> remove) throws IOException {
        synchronized (ONE) {
            Tags t = load(client);
            for (String name : add) if (!name.trim().isEmpty()) t.give(avatar, t.make(name));
            for (String name : remove) { JSONObject o = t.find(name); if (o != null) t.take(avatar, J.str(o, "id")); }
            t.save(client);
        }
    }

    /** Gives one tag to some characters and takes it away from others. An unknown name becomes a new tag. */
    public static void members(StClient client, String name, Collection<String> add, Collection<String> remove) throws IOException {
        synchronized (ONE) {
            Tags t = load(client);
            String id = t.make(name);
            for (String avatar : add) t.give(avatar, id);
            for (String avatar : remove) t.take(avatar, id);
            t.save(client);
        }
    }

    /** Takes a tag away from some characters. The tag itself stays. Nothing is saved when none of them has it. */
    public static void remove(StClient client, String name, Collection<String> from) throws IOException {
        synchronized (ONE) {
            Tags t = load(client);
            boolean changed = false;
            for (JSONObject o : J.objects(t.tags)) {
                String id = J.str(o, "id");
                if (!J.str(o, "name").trim().equalsIgnoreCase(name)) continue;
                for (String avatar : from) if (J.strings(J.arr(t.map, avatar)).contains(id)) { t.take(avatar, id); changed = true; }
            }
            if (changed) t.save(client);
        }
    }

    public static void rename(StClient client, String id, String name) throws IOException {
        synchronized (ONE) {
            Tags t = load(client);
            JSONObject same = t.find(name);
            if (same != null && !J.str(same, "id").equals(id)) throw new StException("There is already a tag with that name.");
            for (JSONObject o : J.objects(t.tags)) if (J.str(o, "id").equals(id)) J.put(o, "name", name.trim());
            t.save(client);
        }
    }

    public static void delete(StClient client, String id) throws IOException {
        synchronized (ONE) {
            Tags t = load(client);
            JSONArray left = new JSONArray();
            for (int i = 0; i < t.tags.length(); i++) { JSONObject o = t.tags.optJSONObject(i); if (o == null || !J.str(o, "id").equals(id)) left.put(t.tags.opt(i)); }
            t.tags = left;
            for (String avatar : J.names(t.map)) t.take(avatar, id);
            t.save(client);
        }
    }

    private void save(StClient client) throws IOException { post(client, text()); }

    static void post(StClient client, String settings) throws IOException {
        String reply = client.callText("/api/settings/save", settings);
        try { if (J.str(new JSONObject(reply), "result").equals("ok")) return; } catch (JSONException ignored) { }
        throw new StException("SillyTavern didn't save the change.");
    }

    String text() throws IOException { return replace(replace(raw, "tags", tags.toString()), "tag_map", map.toString()); }

    /** Replaces the value of one key at the top of a JSON object and leaves the rest of the text alone. */
    static String replace(String raw, String key, String value) throws IOException {
        int depth = 0;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '{' || c == '[') depth++;
            else if (c == '}' || c == ']') depth--;
            else if (c == '"') {
                int end = string(raw, i), colon = skip(raw, end);
                if (depth == 1 && colon < raw.length() && raw.charAt(colon) == ':' && raw.substring(i + 1, end - 1).equals(key)) {
                    int from = skip(raw, colon + 1);
                    return raw.substring(0, from) + value + raw.substring(value(raw, from));
                }
                i = end - 1;
            }
        }
        int open = raw.indexOf('{');
        if (open < 0) throw new StException("SillyTavern's settings couldn't be read, so nothing was changed.");
        boolean empty = raw.charAt(skip(raw, open + 1)) == '}';
        return raw.substring(0, open + 1) + JSONObject.quote(key) + ":" + value + (empty ? "" : ",") + raw.substring(open + 1);
    }

    private static int skip(String s, int i) { while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++; return i; }

    /** The place after a string that starts here. */
    private static int string(String s, int i) {
        for (i++; i < s.length(); i++) { if (s.charAt(i) == '\\') i++; else if (s.charAt(i) == '"') return i + 1; }
        return s.length();
    }

    /** The place after a value that starts here. */
    private static int value(String s, int i) {
        if (s.charAt(i) == '"') return string(s, i);
        int depth = 0;
        for (; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"') { i = string(s, i) - 1; continue; }
            if (c == '{' || c == '[') depth++;
            else if (c == '}' || c == ']') { if (depth == 0) return i; if (--depth == 0) return i + 1; }
            else if (depth == 0 && (c == ',' || Character.isWhitespace(c))) return i;
        }
        return i;
    }
}
