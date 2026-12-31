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

    /** Changes only this mark. The rest of the card stays as it is. */
    public static void favourite(StClient client, String avatar, boolean on) throws IOException {
        client.call("/api/characters/merge-attributes", J.of("avatar", avatar, "fav", on, "data", J.of("extensions", J.of("fav", on))), new StClient.Cancel());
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
        Macros mac = new Macros();
        mac.user = J.str(setup.persona(c.metadata()), "name", "User");
        mac.character = J.str(character, "name");
        Regex regex = new Regex(setup, character, mac);
        for (int i = 0; i < greetings.size(); i++) greetings.set(i, regex.run(greetings.get(i), Regex.AI_OUTPUT, Regex.STORE, Regex.NO_DEPTH));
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
        text = p.stored(text, Regex.USER_INPUT, false);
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

    /** Adds something that the character says, without asking the model. */
    public void add(String text) throws IOException {
        check();
        JSONObject m = J.of("name", J.str(character, "name"), "is_user", false, "is_system", false, "send_date", now(), "mes", text, "extra", new JSONObject());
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
    /** One of the levels of Length, and whether a reply that runs on anyway is ended. */
    private int length;
    private boolean stops;

    public void length(int level, boolean stop) { length = level; stops = stop; }

    public String generate(final String type, Setup setup, StClient.Cancel cancel, final Progress progress) throws IOException {
        String no = setup.unsupported();
        if (no != null) throw new StException(no);
        if (!type.equals(Prompts.NORMAL)) check();
        JSONObject persona = setup.persona(metadata());
        List<JSONObject> entries = Lore.entries(client, setup, character, metadata(), persona);
        Prompts p = new Prompts(setup, character, metadata(), messages, type, entries);
        // "Continue" asks for more, so it doesn't get the instruction. The person's own message has no limit.
        if (type.equals(Prompts.NORMAL) || type.equals(Prompts.SWIPE)) p.last(Length.instruction(length));
        final int most = stops && !type.equals(Prompts.IMPERSONATE) ? length : 0;
        JSONObject thinking = J.obj(setup.power, "reasoning");
        final String opens = J.str(thinking, "prefix").trim(), closes = J.str(thinking, "suffix").trim();
        Replies replies = new Replies(setup.showsThoughts(), progress == null ? null : new Replies.Listener() {
            @Override public void onText(String text, String reasoning) { progress.onText(text, reasoning); }
        }) {
            @Override public void onData(String data, boolean streamed) throws IOException {
                super.onData(data, streamed);
                if (most == 0) return;
                int cut = Length.cut(text, Length.start(text, opens, closes), most);
                if (cut < 0) return;
                text.setLength(cut);
                throw new Length.Enough();
            }
        };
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
        } catch (Length.Enough e) {
            // The connection is closed by now, which also stops the model.
        } catch (IOException e) {
            lost = e;
        }
        String[] parts = splitReasoning(replies.text.toString(), replies.reasoning.toString(), setup);
        String text = p.clean(parts[0]);
        parts[1] = p.stored(parts[1], Regex.REASONING, false);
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

    /**
     * Makes a picture and puts it into the chat, as /sd does in the web interface. Returns a command for the person to
     * check when SillyTavern is set to show the prompt first, otherwise an empty text.
     */
    public String paint(Painter.Command command, Setup setup, StClient.Cancel cancel) throws IOException {
        if (command.subject.isEmpty()) throw new StException("Say what to draw, for example: /sd you, /sd face, /sd last, /sd background, or /sd a lighthouse at night.");
        check();
        Prompts p = new Prompts(setup, character, metadata(), messages, Prompts.QUIET, new ArrayList<JSONObject>());
        Painter painter = new Painter(client, setup, character, p.macros(), command);
        String subject = p.macros().fill(command.subject.replaceAll("(?i)\\{\\{charPrefix\\}\\}", "\u0003")).replace("\u0003", "{{charPrefix}}");
        int kind = painter.kind(subject);
        int wide = painter.width(), high = painter.height();
        String question = painter.question(kind, subject), prompt;
        String[] negative = {command.options.containsKey("negative") ? command.options.get("negative") : ""};
        if (question != null) {
            String no = setup.unsupported();
            if (no != null) throw new StException(no);
            p.macros().values.put("charprefix", "{{charPrefix}}");
            prompt = painter.fromReply(quiet(question, setup, cancel));
        } else prompt = kind == Painter.RAW_LAST ? painter.fromLast(messages) : subject;
        if (cancel.isCancelled()) return "";
        if (kind == Painter.FREE || kind == Painter.FREE_EXTENDED) prompt = painter.free(prompt, negative);
        if (painter.wantsReview(kind)) return painter.review(kind, prompt);

        Painter.Picture made = painter.paint(kind, prompt, negative[0], cancel);
        if (made == null || cancel.isCancelled()) return "";
        String name = J.str(character, "name"), folder = command.options.containsKey("gallery") && Painter.off(command.options.get("gallery")) ? "" : name;
        String stamp = stamp("yyyy-MM-dd@HH'h'mm'm'ss's'SSS'ms'", TimeZone.getDefault());
        String url = J.str(client.postObject("/api/images/upload", J.of("image", made.data, "format", made.format, "ch_name", folder, "filename", (folder.isEmpty() ? "" : folder + "_") + stamp.replace('.', '_'))), "path");
        if (url.isEmpty()) throw new StException("The picture was made, but SillyTavern couldn't save it.");

        // The chat may have changed while the picture was being made.
        refresh();
        if (kind == Painter.BACKGROUND) J.put(metadata(), "custom_background", "url(\"" + StClient.uri(url) + "\")");
        if (!command.options.containsKey("quiet") || Painter.off(command.options.get("quiet"))) {
            JSONObject sd = J.obj(J.obj(setup.root, "extension_settings"), "sd");
            String template = J.str(J.obj(sd, "prompts"), "-1", "{{prompt}}");
            p.macros().values.put("prompt", prompt);
            p.macros().values.put("prefixedprompt", painter.full);
            boolean video = made.format.matches("(?i)mp4|webm|mov|mkv|avi|wmv|flv|3gp|mpg|mpeg|ogv");
            JSONObject media = J.of("url", url, "type", video ? "video" : "image", "title", prompt, "generation_type", kind, "negative", negative[0], "source", "generated");
            if (command.options.containsKey("width") && command.options.containsKey("height")) { J.put(media, "width", wide); J.put(media, "height", high); }
            messages.add(J.of("name", name, "is_user", false, "is_system", !J.bool(sd, "command_visible", false), "send_date", now(), "mes", p.macros().fill(template),
                    "extra", J.of("media", new JSONArray(java.util.Collections.singletonList(media)), "media_display", "gallery", "media_index", 0, "inline_image", false)));
        }
        save();
        return "";
    }

    /** The picture that SillyTavern keeps behind this chat, as a path on the server, or empty. */
    public String background() {
        String s = J.str(metadata(), "custom_background").trim();
        if (s.startsWith("url(") && s.endsWith(")")) s = s.substring(4, s.length() - 1).trim();
        if (s.length() > 1 && (s.startsWith("\"") || s.startsWith("'"))) s = s.substring(1, s.length() - 1);
        return s;
    }

    public void clearBackground() throws IOException { check(); metadata().remove("custom_background"); save(); }

    /** Asks the model something in the background. The question and the answer don't become part of the chat. */
    private String quiet(String question, Setup setup, StClient.Cancel cancel) throws IOException { return quiet(question, setup, cancel, false); }

    private String quiet(String question, Setup setup, StClient.Cancel cancel, boolean bare) throws IOException {
        List<JSONObject> entries = bare ? new ArrayList<JSONObject>() : Lore.entries(client, setup, character, metadata(), setup.persona(metadata()));
        Prompts p = new Prompts(setup, character, metadata(), messages, Prompts.QUIET, entries, bare);
        p.macros().values.put("charprefix", "{{charPrefix}}");
        p.ask(question);
        Replies replies = new Replies(false, null);
        if (setup.isChat()) client.generate("/api/backends/chat-completions/generate", Requests.chat(setup, p, p.chatMessages(), Prompts.QUIET, J.str(character, "name"), file), cancel, replies);
        else client.generate("/api/backends/text-completions/generate", Requests.text(setup, p, p.textPrompt()), cancel, replies);
        return p.clean(splitReasoning(replies.text.toString(), "", setup)[0]);
    }

    // ---- Steering ----

    /** Hides a message from the model or shows it again. It stays in the chat. */
    public void hide(int index, boolean hidden) throws IOException {
        check();
        if (index < 0 || index >= messages.size()) return;
        JSONObject m = messages.get(index);
        boolean was = J.bool(m, "is_system", false);
        J.put(m, "is_system", hidden);
        try { save(); } catch (IOException e) { J.put(m, "is_system", was); throw e; }
    }

    /** Saves the author's note of this chat. The keys are SillyTavern's: note_prompt, note_position, note_depth, note_interval, note_role. */
    public void note(JSONObject values) throws IOException {
        check();
        JSONObject meta = metadata(), before = J.copy(meta);
        for (String k : J.names(values)) J.put(meta, k, values.opt(k));
        try { save(); } catch (IOException e) { for (String k : J.names(values)) { if (before.has(k)) J.put(meta, k, before.opt(k)); else meta.remove(k); } throw e; }
    }

    public boolean summaryDue(Setup setup) { return Memory.on(setup) && Memory.due(Memory.settings(setup), messages); }

    /** Lets the model write a new summary and keeps it in the chat. */
    public void summarize(Setup setup, StClient.Cancel cancel) throws IOException {
        String no = setup.unsupported();
        if (no != null) throw new StException(no);
        check();
        if (messages.isEmpty()) return;
        JSONObject s = Memory.settings(setup);
        Prompts plain = new Prompts(setup, character, metadata(), messages, Prompts.QUIET, new ArrayList<JSONObject>(), true);
        String question = Memory.prompt(s, plain.macros()), text;
        int size = messages.size(), at = Math.max(0, size - 2);
        Object longest = setup.replyLimit(J.integer(s, "overrideResponseLength", 0));
        try {
            if (J.integer(s, "prompt_builder", 0) != 0 && setup.isChat()) {
                int from = Memory.place(messages) + 1, last = -1, most = J.integer(s, "maxMessagesPerRequest", 0), count = 0;
                String old = Memory.latest(messages);
                StringBuilder said = new StringBuilder(old);
                for (int i = from; i < size - 1; i++) {
                    JSONObject m = messages.get(i);
                    if (J.bool(m, "is_system", false) || J.str(m, "mes").isEmpty()) continue;
                    String next = (said.length() > 0 ? "\n\n" : "") + J.str(m, "name") + ":\n" + J.str(m, "mes");
                    if (Tokens.count(question + "\n\n" + said + next) + 64 > setup.maxContext() - setup.maxReply()) break;
                    said.append(next);
                    last = i;
                    if (most > 0 && ++count >= most) break;
                }
                if (last < 0) throw new StException("There is nothing new to summarise yet.");
                at = last;
                JSONArray prompt = new JSONArray().put(J.of("role", "system", "content", question)).put(J.of("role", "user", "content", said.toString().trim()));
                Replies replies = new Replies(false, null);
                client.generate("/api/backends/chat-completions/generate", Requests.chat(setup, plain, prompt, Prompts.QUIET, J.str(character, "name"), file), cancel, replies);
                text = plain.clean(splitReasoning(replies.text.toString(), "", setup)[0]);
            } else text = quiet(question, setup, cancel, J.bool(s, "SkipWIAN", false));
        } finally { setup.restoreLimit(longest); }
        if (cancel.isCancelled()) return;
        if (text.trim().isEmpty()) throw new StException("The model sent an empty summary.");
        if (refresh() || messages.size() != size) throw new StException(StException.CONFLICT, "The chat was changed on another device in the meantime, so the summary wasn't kept.");
        remember(at, text);
    }

    /** Replaces the summary by the person's own words. An empty text removes it, and the one before it counts again. */
    public void setSummary(String text) throws IOException {
        check();
        if (messages.isEmpty()) return;
        int old = Memory.place(messages);
        if (!text.trim().isEmpty()) remember(Math.max(0, messages.size() - 2), text.trim());
        else if (old >= 0) remember(old, "");
    }

    private void remember(int at, String text) throws IOException {
        JSONObject m = messages.get(at), extra = m.optJSONObject("extra");
        if (extra == null) { extra = new JSONObject(); J.put(m, "extra", extra); }
        Object before = extra.opt("memory");
        if (text.isEmpty()) extra.remove("memory"); else J.put(extra, "memory", text);
        try { save(); } catch (IOException e) { if (before == null) extra.remove("memory"); else J.put(extra, "memory", before); throw e; }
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

    public void edit(int index, String text, Setup setup) throws IOException {
        check();
        if (index < 0 || index >= messages.size()) return;
        Prompts p = new Prompts(setup, character, metadata(), messages, Prompts.NORMAL, new ArrayList<JSONObject>());
        text = p.stored(text, J.bool(messages.get(index), "is_user", false) ? Regex.USER_INPUT : Regex.AI_OUTPUT, true);
        J.put(messages.get(index), "mes", text);
        mirror(messages.get(index));
        save();
    }

    /** What a deletion took away, to put it back. */
    public static final class Deleted {
        final int index, left;
        public final List<JSONObject> messages;
        Deleted(int index, List<JSONObject> messages, int left) { this.index = index; this.messages = messages; this.left = left; }
    }

    /** Deletes one message, or it and everything after it. Returns null when there was nothing to delete. */
    public Deleted delete(int index, boolean andAfter) throws IOException {
        check();
        if (index < 0 || index >= messages.size()) return null;
        List<JSONObject> gone = new ArrayList<JSONObject>(messages.subList(index, andAfter ? messages.size() : index + 1));
        messages.removeAll(gone);
        try { save(); } catch (IOException e) { messages.addAll(index, gone); throw e; }
        return new Deleted(index, gone, messages.size());
    }

    public void restore(Deleted d) throws IOException {
        if (refresh() || messages.size() != d.left) throw new StException(StException.CONFLICT, "The chat has changed since then, so the message can't be put back.");
        messages.addAll(d.index, d.messages);
        try { save(); } catch (IOException e) { messages.removeAll(d.messages); throw e; }
    }

    /** The parts of a card that can be edited: the name in the card, and what the app calls it. */
    public static final String[] PARTS = {"description", "first_mes", "personality", "scenario", "mes_example"};

    /** Changes some texts of a card. Everything else on it stays as it is. */
    public static void edit(StClient client, String avatar, JSONObject texts) throws IOException {
        JSONObject all = J.copy(texts);
        J.put(all, "data", J.copy(texts));
        J.put(all, "avatar", avatar);
        client.call("/api/characters/merge-attributes", all, new StClient.Cancel());
    }

    public static void avatar(StClient client, String avatar, java.io.File picture, String format) throws IOException {
        client.upload("/api/characters/edit-avatar", new String[]{"avatar_url", avatar}, "avatar", "avatar." + format, picture);
    }

    /** Adds a character card file. Returns the new character's avatar name. */
    public static String importCard(StClient client, Setup setup, java.io.File card, String format) throws IOException {
        String reply = client.upload("/api/characters/import", new String[]{"file_type", format, "user_name", J.str(setup.persona(new JSONObject()), "name", "User")}, "avatar", "card." + format, card);
        String name = "";
        try { name = J.str(new JSONObject(reply), "file_name"); } catch (org.json.JSONException ignored) { }
        if (name.isEmpty()) throw new StException("There is no character in this file, or it is damaged.");
        return name.endsWith(".png") ? name : name + ".png";
    }

    /** Whether a card brings world info that SillyTavern hasn't set up yet. It offers that in its web page. */
    public static boolean bookWaits(JSONObject character) {
        JSONObject data = J.obj(character, "data");
        return data.optJSONObject("character_book") != null && J.str(J.obj(data, "extensions"), "world").isEmpty();
    }

    static String now() { return stamp("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", TimeZone.getTimeZone("UTC")); }

    static String stamp(String pattern, TimeZone zone) {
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
