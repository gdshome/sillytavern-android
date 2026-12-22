package app.taproom.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.UUID;

/**
 * One chat file, kept in the format that SillyTavern saves. Everything here except the simple getters does network
 * work, so it must run on a background thread.
 */
public class Chat {
    public interface Progress { void onText(String text, String reasoning); }

    public final StClient client;
    public final JSONObject character;
    public final String avatar, file;
    public final List<JSONObject> messages = new ArrayList<JSONObject>();
    private JSONObject header = new JSONObject();
    private String synced = "";
    private boolean fresh;

    private Chat(StClient client, JSONObject character, String file) {
        this.client = client;
        this.character = character;
        this.avatar = J.str(character, "avatar");
        this.file = file;
    }

    public JSONObject metadata() {
        if (header.optJSONObject("chat_metadata") == null) J.put(header, "chat_metadata", new JSONObject());
        return header.optJSONObject("chat_metadata");
    }

    public static JSONObject character(StClient client, String avatar) throws IOException {
        return client.postObject("/api/characters/get", J.of("avatar_url", avatar));
    }

    /** A character's chats, latest first. */
    public static List<JSONObject> list(StClient client, String avatar) throws IOException {
        List<JSONObject> chats = J.objects(client.postArray("/api/characters/chats", J.of("avatar_url", avatar)));
        java.util.Collections.sort(chats, new java.util.Comparator<JSONObject>() {
            @Override public int compare(JSONObject a, JSONObject b) { long x = when(a.opt("last_mes")), y = when(b.opt("last_mes")); return x < y ? 1 : x == y ? 0 : -1; }
        });
        return chats;
    }

    public static String plainName(String fileName) { return fileName.endsWith(".jsonl") ? fileName.substring(0, fileName.length() - 6) : fileName; }

    public static Chat open(StClient client, JSONObject character, String file) throws IOException {
        Chat c = new Chat(client, character, plainName(file));
        JSONArray saved = c.fetch();
        // SillyTavern answers a missing file with an empty chat. Opening that would bring a deleted chat back at the next save.
        if (saved.length() == 0) throw new StException("This chat isn't on the server any more. It may have been renamed or deleted.");
        c.adopt(saved);
        return c;
    }

    private static List<String> names(StClient client, String avatar) throws IOException {
        List<String> out = new ArrayList<String>();
        for (JSONObject c : list(client, avatar)) out.add(plainName(J.str(c, "file_name")));
        return out;
    }

    /** Renames a chat file. Returns the name that the server gave it. */
    public static String rename(StClient client, String avatar, String file, String name) throws IOException {
        String old = plainName(file), wanted = name.replaceAll("[\\\\/:*?\"<>|\\x00-\\x1f]", " ").trim();
        if (wanted.isEmpty()) throw new StException("Enter a name for the chat.");
        if (wanted.equals(old)) return old;
        for (String n : names(client, avatar)) if (n.equalsIgnoreCase(wanted)) throw new StException("There is already a chat with that name.");
        JSONObject r = client.postObject("/api/chats/rename", J.of("is_group", false, "avatar_url", avatar, "original_file", old + ".jsonl", "renamed_file", wanted + ".jsonl"));
        String now = J.str(r, "sanitizedFileName", wanted);
        moveCurrent(client, avatar, old, now);
        return now;
    }

    public static void remove(StClient client, String avatar, String file) throws IOException {
        String old = plainName(file);
        client.postObject("/api/chats/delete", J.of("avatar_url", avatar, "chatfile", old + ".jsonl"));
        List<String> rest = names(client, avatar);
        if (!rest.isEmpty()) moveCurrent(client, avatar, old, rest.get(0));
    }

    /** The card remembers which chat the web interface opens. It must not point to a file that is gone. */
    private static void moveCurrent(StClient client, String avatar, String old, String now) {
        try {
            if (J.str(character(client, avatar), "chat").equals(old)) client.postObject("/api/characters/merge-attributes", J.of("avatar", avatar, "chat", now));
        } catch (IOException ignored) {
            // The chat itself was changed. The web interface only starts on another chat than expected.
        }
    }

    /** Copies the chat up to and including one message into a new file and returns its name. */
    public String branch(int index) throws IOException {
        check();
        if (index < 0 || index >= messages.size()) throw new StException("That message isn't there any more.");
        List<String> taken = names(client, avatar);
        String base = file.replaceAll(" - Branch #\\d+$", "").replaceAll("^Branch #\\d+ - ", ""), name;
        int n = 1;
        do name = base + " - Branch #" + n++; while (taken.contains(name));
        Chat copy = new Chat(client, character, name);
        copy.fresh = true;
        copy.header = J.copy(header);
        J.put(copy.metadata(), "main_chat", file);
        J.put(copy.metadata(), "integrity", UUID.randomUUID().toString());
        for (int i = 0; i <= index; i++) copy.messages.add(J.copy(messages.get(i)));
        copy.save();
        JSONObject m = messages.get(index);
        if (m.optJSONObject("extra") == null) J.put(m, "extra", new JSONObject());
        JSONObject extra = m.optJSONObject("extra");
        if (extra.optJSONArray("branches") == null) J.put(extra, "branches", new JSONArray());
        extra.optJSONArray("branches").put(name);
        save();
        return name;
    }

    /** Starts a chat with the character's greeting and saves it. */
    public static Chat create(StClient client, JSONObject character, Setup setup) throws IOException {
        Chat c = new Chat(client, character, J.str(character, "name") + " - " + stamp("yyyy-MM-dd@HH'h'mm'm'ss's'SSS'ms'", TimeZone.getDefault()));
        c.fresh = true;
        c.header = J.of("chat_metadata", J.of("integrity", UUID.randomUUID().toString()), "user_name", "unused", "character_name", "unused");
        List<String> greetings = new ArrayList<String>();
        String first = J.str(character, "first_mes");
        if (!first.isEmpty()) greetings.add(first);
        for (String s : J.strings(J.arr(J.obj(character, "data"), "alternate_greetings"))) if (!s.isEmpty()) greetings.add(s);
        if (!greetings.isEmpty()) {
            String now = now();
            JSONObject m = J.of("name", J.str(character, "name"), "is_user", false, "is_system", false, "send_date", now, "mes", greetings.get(0), "extra", new JSONObject());
            if (greetings.size() > 1) {
                JSONArray info = new JSONArray();
                for (int i = 0; i < greetings.size(); i++) info.put(J.of("send_date", now, "extra", new JSONObject()));
                J.put(m, "swipe_id", 0);
                J.put(m, "swipes", new JSONArray(greetings));
                J.put(m, "swipe_info", info);
            }
            c.messages.add(m);
        }
        c.save();
        return c;
    }

    private JSONArray fetch() throws IOException { return client.postArray("/api/chats/get", J.of("avatar_url", avatar, "file_name", file)); }

    private void adopt(JSONArray a) {
        synced = a.toString();
        messages.clear();
        header = new JSONObject();
        List<JSONObject> rows = J.objects(a);
        for (int i = 0; i < rows.size(); i++) {
            if (i == 0 && (rows.get(i).has("chat_metadata") || !rows.get(i).has("mes"))) header = rows.get(i); else messages.add(rows.get(i));
        }
        if (J.str(metadata(), "integrity").isEmpty()) J.put(metadata(), "integrity", UUID.randomUUID().toString());
        fresh = false;
    }

    /** Takes over changes made elsewhere, such as in the web interface. Returns true when there were any. */
    public boolean refresh() throws IOException {
        JSONArray a = fetch();
        if (a.length() == 0 || a.toString().equals(synced)) return false;
        adopt(a);
        return true;
    }

    private void save() throws IOException {
        JSONArray a = new JSONArray();
        metadata();
        a.put(header);
        for (JSONObject m : messages) a.put(m);
        client.postObject("/api/chats/save", J.of("ch_name", J.str(character, "name"), "file_name", file, "chat", a, "avatar_url", avatar, "force", false, "new_chat", fresh));
        fresh = false;
        try { synced = new JSONArray(a.toString()).toString(); } catch (org.json.JSONException e) { synced = ""; }
    }

    /** Looks for changes made elsewhere before this app writes, because a save replaces the whole file. */
    private void check() throws IOException {
        if (refresh()) throw new StException(StException.CONFLICT, "This chat was changed on another device. The latest version is shown now, so try that again.");
    }

    public JSONObject last() { return messages.isEmpty() ? null : messages.get(messages.size() - 1); }

    public boolean lastIsReply() { return last() != null && !J.bool(last(), "is_user", false) && !J.bool(last(), "is_system", false); }

    /** Adds the person's message, keeping it on the server before any reply is asked for. */
    public void say(String text, Setup setup) throws IOException {
        check();
        Prompts p = new Prompts(setup, character, metadata(), messages, Prompts.NORMAL, new ArrayList<JSONObject>());
        JSONObject persona = setup.persona(metadata());
        JSONObject m = J.of("name", J.str(persona, "name"), "is_user", true, "is_system", false, "send_date", now(), "mes", p.macros().fill(text), "extra", new JSONObject());
        messages.add(m);
        try {
            save();
        } catch (IOException e) {
            messages.remove(m);
            throw e;
        }
    }

    /**
     * Asks the model for text. NORMAL adds a reply, SWIPE adds an alternative to the last one, CONTINUE lengthens it,
     * and IMPERSONATE only returns text. What arrived before a stop or a lost connection is kept.
     */
    public String generate(final String type, Setup setup, StClient.Cancel cancel, final Progress progress) throws IOException {
        String no = setup.unsupported();
        if (no != null) throw new StException(no);
        if (!type.equals(Prompts.NORMAL)) check();
        JSONObject persona = setup.persona(metadata());
        List<JSONObject> entries = Lore.entries(client, setup, character, metadata(), persona);
        Prompts p = new Prompts(setup, character, metadata(), messages, type, entries);
        Replies replies = new Replies(setup.showsThoughts(), progress == null ? null : new Replies.Listener() {
            @Override public void onText(String text, String reasoning) { progress.onText(text, reasoning); }
        });
        String started = now();
        IOException lost = null;
        try {
            if (setup.isChat()) {
                JSONArray prompt = p.chatMessages();
                client.generate("/api/backends/chat-completions/generate", Requests.chat(setup, p, prompt, type, J.str(character, "name"), file), cancel, replies);
            } else {
                String prompt = p.textPrompt();
                client.generate("/api/backends/text-completions/generate", Requests.text(setup, p, prompt), cancel, replies);
            }
        } catch (IOException e) {
            lost = e;
        }
        String[] parts = splitReasoning(replies.text.toString(), replies.reasoning.toString(), setup);
        String text = p.clean(parts[0]);
        if (text.isEmpty()) {
            if (lost != null) throw lost;
            if (cancel.isCancelled()) return "";
            throw new StException(parts[1].isEmpty() ? "The model sent an empty reply." : "The model sent only its reasoning and no reply. Try a longer response length in SillyTavern.");
        }
        if (type.equals(Prompts.IMPERSONATE)) return text;
        if (type.equals(Prompts.SWIPE)) addSwipe(text, parts[1], started, setup);
        else if (type.equals(Prompts.CONTINUE)) extend(text, parts[1], started, setup);
        else {
            JSONObject m = J.of("extra", extra(parts[1], setup), "name", J.str(character, "name"), "is_user", false, "send_date", now(), "mes", text, "title", "", "gen_started", started, "gen_finished", now(), "swipe_id", 0);
            J.put(m, "swipes", new JSONArray(java.util.Collections.singletonList(text)));
            J.put(m, "swipe_info", new JSONArray(java.util.Collections.singletonList(info(m))));
            messages.add(m);
        }
        save();
        if (lost != null) throw new StException(lost.getMessage() + " What had arrived was kept.");
        return text;
    }

    /** Separates a <think> block that arrived inside the text, when SillyTavern is set to do that. */
    private static String[] splitReasoning(String text, String reasoning, Setup setup) {
        JSONObject r = J.obj(setup.power, "reasoning");
        String prefix = J.str(r, "prefix", "<think>\n").trim(), suffix = J.str(r, "suffix", "\n</think>").trim();
        if (!J.bool(r, "auto_parse", false) || prefix.isEmpty() || suffix.isEmpty() || !text.trim().startsWith(prefix)) return new String[]{text, reasoning};
        String t = text.trim().substring(prefix.length());
        int end = t.indexOf(suffix);
        return end < 0 ? new String[]{"", t.trim()} : new String[]{t.substring(end + suffix.length()).trim(), t.substring(0, end).trim()};
    }

    private static JSONObject extra(String reasoning, Setup setup) {
        return J.of("api", setup.source(), "model", setup.model(), "reasoning", reasoning);
    }

    private static JSONObject info(JSONObject m) {
        return J.of("send_date", J.str(m, "send_date"), "gen_started", m.opt("gen_started"), "gen_finished", m.opt("gen_finished"), "extra", J.copy(m.optJSONObject("extra")));
    }

    private static void ensureSwipes(JSONObject m) {
        if (m.optJSONArray("swipes") == null || J.arr(m, "swipes").length() == 0) {
            J.put(m, "swipes", new JSONArray(java.util.Collections.singletonList(J.str(m, "mes"))));
            J.put(m, "swipe_id", 0);
        }
        if (m.optJSONArray("swipe_info") == null) J.put(m, "swipe_info", new JSONArray());
        JSONArray all = m.optJSONArray("swipe_info");
        while (all.length() < m.optJSONArray("swipes").length()) all.put(info(m));
        int id = J.integer(m, "swipe_id", 0);
        if (id < 0 || id >= m.optJSONArray("swipes").length()) J.put(m, "swipe_id", m.optJSONArray("swipes").length() - 1);
    }

    private static void set(JSONArray a, int i, Object v) { try { a.put(i, v); } catch (org.json.JSONException e) { throw new IllegalStateException(e); } }

    private void addSwipe(String text, String reasoning, String started, Setup setup) {
        JSONObject m = last();
        ensureSwipes(m);
        // An edit may have changed the text without its swipe.
        set(m.optJSONArray("swipes"), J.integer(m, "swipe_id", 0), J.str(m, "mes"));
        J.put(m, "mes", text);
        J.put(m, "gen_started", started);
        J.put(m, "gen_finished", now());
        J.put(m, "send_date", now());
        J.put(m, "extra", extra(reasoning, setup));
        m.optJSONArray("swipes").put(text);
        m.optJSONArray("swipe_info").put(info(m));
        J.put(m, "swipe_id", m.optJSONArray("swipes").length() - 1);
    }

    private void extend(String text, String reasoning, String started, Setup setup) {
        JSONObject m = last();
        String old = J.str(m, "mes");
        if (setup.isChat() && !old.endsWith(" ") && !old.endsWith("\n")) old += J.str(setup.oai, "continue_postfix", " ");
        J.put(m, "mes", old + text);
        J.put(m, "gen_started", started);
        J.put(m, "gen_finished", now());
        if (!J.bool(m, "is_user", false)) {
            JSONObject x = J.copy(m.optJSONObject("extra"));
            J.put(x, "api", setup.source());
            J.put(x, "model", setup.model());
            if (!reasoning.isEmpty()) J.put(x, "reasoning", (J.str(x, "reasoning") + "\n" + reasoning).trim());
            J.put(m, "extra", x);
            mirror(m);
        }
    }

    private static void mirror(JSONObject m) {
        if (m.optJSONArray("swipes") == null) return;
        ensureSwipes(m);
        int id = J.integer(m, "swipe_id", 0);
        set(m.optJSONArray("swipes"), id, J.str(m, "mes"));
        set(m.optJSONArray("swipe_info"), id, info(m));
    }

    /** Shows another saved alternative of the last message. */
    public void swipeTo(int id) throws IOException {
        check();
        JSONObject m = last();
        if (m == null) return;
        ensureSwipes(m);
        JSONArray all = m.optJSONArray("swipes");
        if (id < 0 || id >= all.length()) return;
        J.put(m, "swipe_id", id);
        J.put(m, "mes", all.optString(id));
        JSONObject i = m.optJSONArray("swipe_info").optJSONObject(id);
        if (i != null) {
            for (String k : new String[]{"send_date", "gen_started", "gen_finished"}) J.put(m, k, i.isNull(k) ? null : i.opt(k));
            J.put(m, "extra", J.copy(i.optJSONObject("extra")));
        }
        save();
    }

    public void edit(int index, String text) throws IOException {
        check();
        if (index < 0 || index >= messages.size()) return;
        J.put(messages.get(index), "mes", text);
        mirror(messages.get(index));
        save();
    }

    /** Deletes one message, or it and everything after it. */
    public void delete(int index, boolean andAfter) throws IOException {
        check();
        if (index < 0 || index >= messages.size()) return;
        if (andAfter) while (messages.size() > index) messages.remove(messages.size() - 1); else messages.remove(index);
        save();
    }

    static String now() { return stamp("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", TimeZone.getTimeZone("UTC")); }

    private static String stamp(String pattern, TimeZone zone) {
        SimpleDateFormat f = new SimpleDateFormat(pattern, Locale.US);
        f.setTimeZone(zone);
        return f.format(new Date());
    }

    /** Reads the time formats that SillyTavern has used: ISO text, milliseconds and two older texts. */
    public static long when(Object v) {
        if (v instanceof Number) return ((Number) v).longValue();
        String s = v == null ? "" : String.valueOf(v);
        String[] patterns = {"yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", "yyyy-MM-dd'T'HH:mm:ss'Z'", "MMMM d, yyyy h:mma", "yyyy-MM-dd@HH'h'mm'm'ss's'", "yyyy-M-d @HH'h' mm'm' ss's' SSS'ms'"};
        for (int i = 0; i < patterns.length; i++) {
            SimpleDateFormat f = new SimpleDateFormat(patterns[i], Locale.US);
            if (i < 2) f.setTimeZone(TimeZone.getTimeZone("UTC"));
            try { return f.parse(s).getTime(); } catch (java.text.ParseException ignored) { }
        }
        try { return Long.parseLong(s); } catch (NumberFormatException e) { return 0; }
    }
}
