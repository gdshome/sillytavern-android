package app.taproom.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Builds the prompt. SillyTavern does this in its web page, not on the server, so the app has to do the same work:
 * this follows public/script.js, openai.js, instruct-mode.js and power-user.js.
 */
public class Prompts {
    public static final String NORMAL = "normal", SWIPE = "swipe", CONTINUE = "continue", IMPERSONATE = "impersonate", QUIET = "quiet";

    private static final String[] DEFAULT_ORDER = {"main", "worldInfoBefore", "personaDescription", "charDescription", "charPersonality",
            "scenario", "nsfw", "worldInfoAfter", "dialogueExamples", "chatHistory", "jailbreak"};
    private static final String[] ROLES = {"system", "user", "assistant"};

    private static class Inject {
        int position, depth, role;
        String text;

        Inject(int position, int depth, int role, String text) { this.position = position; this.depth = depth; this.role = role; this.text = text; }
    }

    private final Setup setup;
    private final JSONObject power, character, data, persona;
    private final String type, name1, name2;
    private final Macros macros;
    private final Lore lore;
    /** Chat messages that go into the prompt, oldest first. */
    private final List<JSONObject> core = new ArrayList<JSONObject>();
    /** Sorted by the names of the web client's extension prompts: note, character note, persona, lore. */
    private final List<Inject> injects = new ArrayList<Inject>();
    private final String description, personality, scenario, personaText, examples;
    private final int chatSize;
    private final Regex regex;
    /** An instruction for a background request, such as describing a picture. */
    private String quiet = "";

    public Prompts(Setup setup, JSONObject character, JSONObject metadata, List<JSONObject> chat, String type, List<JSONObject> entries) { this(setup, character, metadata, chat, type, entries, false); }

    /** bare leaves out the author's note and everything that comes with it. */
    Prompts(Setup setup, JSONObject character, JSONObject metadata, List<JSONObject> chat, String type, List<JSONObject> entries, boolean bare) {
        this.setup = setup;
        this.power = setup.power;
        this.character = character;
        this.data = J.obj(character, "data");
        this.persona = setup.persona(metadata);
        this.type = type;
        this.name1 = J.str(persona, "name", "User");
        this.name2 = J.str(character, "name");
        this.chatSize = chat.size();
        for (int i = 0; i < chat.size(); i++) {
            if (type.equals(SWIPE) && i == chat.size() - 1) break;
            if (!J.bool(chat.get(i), "is_system", false)) core.add(J.copy(chat.get(i)));
        }

        macros = new Macros();
        macros.user = name1;
        macros.character = name2;
        macros.messages = core;
        if (metadata.optJSONObject("variables") == null) J.put(metadata, "variables", new JSONObject());
        macros.local = metadata.optJSONObject("variables");
        macros.global = J.copy(setup.variables);

        description = field(J.str(character, "description"));
        macros.values.put("description", description);
        macros.values.put("chardescription", description);
        personality = field(J.str(character, "personality"));
        macros.values.put("personality", personality);
        macros.values.put("charpersonality", personality);
        scenario = field(either(J.str(metadata, "scenario"), J.str(character, "scenario")));
        macros.values.put("scenario", scenario);
        macros.values.put("charscenario", scenario);
        personaText = field(J.str(persona, "description"));
        macros.values.put("persona", personaText);
        examples = field(either(J.str(metadata, "mes_example"), J.str(character, "mes_example")));
        macros.values.put("mesexamplesraw", examples);
        macros.values.put("mesexamples", examples);
        macros.values.put("charprompt", field(J.str(data, "system_prompt")));
        macros.values.put("charinstruction", field(J.str(data, "post_history_instructions")));
        macros.values.put("charjailbreak", macros.values.get("charinstruction"));
        macros.values.put("charfirstmessage", J.str(character, "first_mes"));
        macros.values.put("char_version", J.str(data, "character_version"));
        macros.values.put("charversion", J.str(data, "character_version"));
        macros.values.put("model", setup.model());
        macros.values.put("maxprompt", String.valueOf(budget()));
        macros.values.put("maxcontext", String.valueOf(setup.maxContext()));
        macros.values.put("maxresponse", String.valueOf(setup.maxReply()));
        macros.values.put("system", field(J.str(J.obj(power, "sysprompt"), "content")));
        macros.values.put("systemprompt", macros.values.get("system"));

        JSONObject deep = J.obj(J.obj(data, "extensions"), "depth_prompt");
        String charNote = field(J.str(deep, "prompt"));
        macros.values.put("chardepthprompt", charNote);
        regex = new Regex(setup, character, macros);
        boolean on = type.equals(CONTINUE);
        for (int i = 0; i < core.size(); i++) {
            JSONObject m = core.get(i);
            int depth = core.size() - i - (on ? 2 : 1);
            String text = J.str(m, "mes");
            if (i == 0) text = macros.fill(text);
            J.put(m, "mes", regex.run(text, J.bool(m, "is_user", false) ? Regex.USER_INPUT : Regex.AI_OUTPUT, Regex.PROMPT, depth));
        }
        addReasoning(on);

        List<String> recent = new ArrayList<String>();
        boolean names = J.bool(setup.world, "world_info_include_names", true);
        for (int i = core.size() - 1; i >= 0; i--) recent.add((names ? J.str(core.get(i), "name") + ": " : "") + J.str(core.get(i), "mes"));

        JSONObject summing = Memory.settings(setup);
        String summary = Memory.on(setup) ? Memory.latest(chat) : "";
        macros.values.put("summary", summary);
        summary = Memory.shown(summing, summary);
        String note = bare ? null : authorsNote(metadata, chat);
        int notePosition = J.integer(metadata, "note_position", J.integer(setup.note, "defaultPosition", 1));
        int noteDepth = J.integer(metadata, "note_depth", J.integer(setup.note, "defaultDepth", 4));
        int noteRole = J.integer(metadata, "note_role", J.integer(setup.note, "defaultRole", 0));
        int personaPosition = J.integer(persona, "position", 0);

        List<String> scanned = new ArrayList<String>();
        if (J.bool(setup.note, "allowWIScan", false)) {
            if (note != null && !note.trim().isEmpty()) scanned.add(macros.fill(note));
            if (!charNote.isEmpty()) scanned.add(charNote);
        }
        if (J.bool(summing, "scan", false) && !summary.isEmpty()) scanned.add(macros.fill(summary));
        if (personaPosition == 4 && !personaText.isEmpty()) scanned.add(personaText);
        lore = Lore.scan(entries, recent, setup, macros, character, persona, type.equals(NORMAL) ? "normal" : type, chat.size(), budget(), scanned, regex);
        for (Map.Entry<String, String> o : lore.outlets.entrySet()) macros.values.put("outlet::" + o.getKey().toLowerCase(Locale.ROOT), o.getValue());

        add(J.integer(summing, "position", 0), J.integer(summing, "depth", 2), J.integer(summing, "role", 0), summary);
        if (note != null) {
            if (!lore.noteTop.isEmpty() || !lore.noteBottom.isEmpty()) {
                note = strip(J.join(lore.noteTop, "\n") + "\n" + note + "\n" + J.join(lore.noteBottom, "\n"));
            }
            if (!personaText.isEmpty() && personaPosition == 2) note = personaText + "\n" + note;
            if (!personaText.isEmpty() && personaPosition == 3) note = note + "\n" + personaText;
            add(notePosition, noteDepth, noteRole, note);
        }
        add(1, J.integer(deep, "depth", 4), role(J.str(deep, "role", "system")), charNote);
        if (personaPosition == 4) add(1, J.integer(persona, "depth", 2), J.integer(persona, "role", 0), personaText);
        for (Lore.Depth d : lore.depths) add(1, d.depth, d.role, d.text);
    }

    public Macros macros() { return macros; }

    public Prompts ask(String question) { quiet = macros.fill(question); return this; }

    /** Applies the scripts for text that is stored. */
    String stored(String text, int placement, boolean edit) { return regex.run(text, placement, edit ? Regex.EDIT : Regex.STORE, Regex.NO_DEPTH); }

    /** Adds an instruction below the last message. */
    void last(String text) { add(1, 0, 0, text); }

    public String userName() { return name1; }

    private void add(int position, int depth, int role, String text) {
        String t = macros.fill(text).trim();
        if (!t.isEmpty()) injects.add(new Inject(position, depth, role, t));
    }

    private static int role(String name) { return name.equals("user") ? 1 : name.equals("assistant") ? 2 : 0; }

    private static String either(String a, String b) { return a.isEmpty() ? b : a; }

    private static String strip(String s) {
        if (s.startsWith("\n")) s = s.substring(1);
        return s.endsWith("\n") ? s.substring(0, s.length() - 1) : s;
    }

    private String field(String s) { return collapse(macros.fill(s.trim())).replace("\r", ""); }

    private String collapse(String s) { return J.bool(power, "collapse_newlines", false) ? s.replaceAll("\\n+", "\n") : s; }

    private int budget() { return Math.max(256, setup.maxContext() - setup.maxReply()); }

    /** The note's text, empty when there is none, or null when its interval says to leave it out this time. */
    private String authorsNote(JSONObject metadata, List<JSONObject> chat) {
        int interval = J.integer(metadata, "note_interval", J.integer(setup.note, "defaultInterval", 1));
        int count = 0;
        for (JSONObject m : chat) if (J.bool(m, "is_user", false)) count++;
        if (interval == 1) count = 1;
        if (count <= 0 || interval <= 0 || count < interval || count % interval != 0) return null;
        String text = J.str(metadata, "note_prompt", J.str(setup.note, "default"));
        for (JSONObject n : J.objects(J.arr(setup.note, "chara"))) {
            if (!J.str(n, "name").equals(J.str(character, "avatar").replace(".png", "")) || !J.bool(n, "useChara", false)) continue;
            int at = J.integer(n, "position", 0);
            String own = J.str(n, "prompt");
            text = at == 1 ? own + "\n" + text : at == 2 ? text + "\n" + own : own;
        }
        return text;
    }

    private void addReasoning(boolean on) {
        JSONObject r = J.obj(power, "reasoning");
        if (!J.bool(r, "add_to_prompts", false)) return;
        int left = J.integer(r, "max_additions", 1);
        for (int i = core.size() - 1; i >= 0 && left > 0; i--) {
            String thought = J.str(J.obj(core.get(i), "extra"), "reasoning");
            thought = regex.run(thought, Regex.REASONING, Regex.PROMPT, core.size() - i - (on ? 2 : 1));
            if (thought.isEmpty()) continue;
            J.put(core.get(i), "mes", macros.fill(J.str(r, "prefix")) + thought + macros.fill(J.str(r, "suffix")) + macros.fill(J.str(r, "separator")) + J.str(core.get(i), "mes"));
            left--;
        }
    }

    private static boolean narrator(JSONObject m) { return J.str(J.obj(m, "extra"), "type").equals("narrator"); }

    private String joined(int position, int depth, int role) {
        List<String> out = new ArrayList<String>();
        for (Inject n : injects) if (n.position == position && (position != 1 || n.depth == depth && n.role == role)) out.add(n.text);
        return J.join(out, "\n");
    }

    // ---- Chat Completion ----

    private static class Msg {
        String role, content, name, id = "";
        boolean injected;

        Msg(String role, String content) { this.role = role; this.content = content; }

        Msg id(String id) { this.id = id; return this; }

        int cost() { return Tokens.count(content) + 4; }
    }

    private static class Slot {
        final String id;
        final List<Msg> messages = new ArrayList<Msg>();

        Slot(String id) { this.id = id; }
    }

    public JSONArray chatMessages() {
        final JSONObject oai = setup.oai;
        Map<String, JSONObject> known = new LinkedHashMap<String, JSONObject>();
        for (JSONObject p : J.objects(J.arr(oai, "prompts"))) known.put(J.str(p, "identifier"), p);
        List<String> order = new ArrayList<String>();
        Set<String> off = new HashSet<String>();
        List<JSONObject> saved = null;
        for (JSONObject list : J.objects(J.arr(oai, "prompt_order"))) if (J.str(list, "character_id").equals("100001")) saved = J.objects(J.arr(list, "order"));
        if (saved == null || saved.isEmpty()) order.addAll(Arrays.asList(DEFAULT_ORDER));
        else for (JSONObject e : saved) {
            String id = J.str(e, "identifier");
            order.add(id);
            if (!J.bool(e, "enabled", false)) off.add(id);
        }
        for (String id : new String[]{"worldInfoBefore", "worldInfoAfter", "charDescription", "charPersonality", "scenario", "personaDescription"}) {
            if (!order.contains(id)) order.add(id);
        }

        Map<String, String> markers = new LinkedHashMap<String, String>();
        String format = J.str(oai, "wi_format", "{0}");
        markers.put("worldInfoBefore", world(lore.before, format));
        markers.put("worldInfoAfter", world(lore.after, format));
        markers.put("charDescription", description);
        String personalityFormat = J.str(oai, "personality_format"), scenarioFormat = J.str(oai, "scenario_format");
        markers.put("charPersonality", personality.isEmpty() || personalityFormat.isEmpty() ? personality : macros.fill(personalityFormat));
        markers.put("scenario", scenario.isEmpty() || scenarioFormat.isEmpty() ? scenario : macros.fill(scenarioFormat));
        markers.put("personaDescription", J.integer(persona, "position", 0) == 0 ? personaText : "");

        List<Slot> slots = new ArrayList<Slot>();
        List<JSONObject> absolute = new ArrayList<JSONObject>();
        for (String id : order) {
            JSONObject p = known.get(id);
            boolean marker = markers.containsKey(id);
            if (p == null && !marker && !id.equals("chatHistory") && !id.equals("dialogueExamples")) continue;
            boolean on = !off.contains(id);
            List<String> triggers = J.strings(J.arr(p, "injection_trigger"));
            if (!triggers.isEmpty() && !triggers.contains(type)) on = false;
            if (!on && !id.equals("main")) continue;
            Slot slot = new Slot(id);
            if (id.equals("chatHistory") || id.equals("dialogueExamples")) { slots.add(slot); continue; }
            String content;
            if (marker) content = macros.fill(markers.get(id));
            else {
                content = !on ? "" : macros.fill(J.str(p, "content"));
                String own = id.equals("main") && J.bool(power, "prefer_character_prompt", true) ? J.str(data, "system_prompt")
                        : id.equals("jailbreak") && J.bool(power, "prefer_character_jailbreak", true) ? J.str(data, "post_history_instructions") : "";
                if (on && !own.trim().isEmpty() && !J.bool(p, "forbid_overrides", false)) content = macros.fill(own.trim(), content);
            }
            String role = J.str(p, "role", "system");
            if (J.integer(p, "injection_position", 0) == 1) {
                absolute.add(J.of("content", content, "role", role, "depth", J.integer(p, "injection_depth", 4), "order", J.integer(p, "injection_order", 100)));
                continue;
            }
            slot.messages.add(new Msg(role, content).id(id));
            if (id.equals("main")) {
                for (Inject n : injects) {
                    Msg m = new Msg(ROLES[clampRole(n.role)], n.text).id("authorsNote");
                    if (n.position == 2) slot.messages.add(0, m);
                    if (n.position == 0) slot.messages.add(m);
                }
            }
            slots.add(slot);
        }

        // Newest first, as the web client keeps them while it adds the in-chat prompts.
        List<Msg> history = new ArrayList<Msg>();
        int naming = J.integer(oai, "names_behavior", 0);
        for (int i = core.size() - 1; i >= 0; i--) {
            JSONObject c = core.get(i);
            boolean mine = J.bool(c, "is_user", false);
            String name = J.str(c, "name"), text = J.str(c, "mes");
            boolean forced = naming == 0 && !J.str(c, "force_avatar").isEmpty() && !name.equals(name1);
            if (!narrator(c) && (naming == 2 || forced)) text = name + ": " + text;
            Msg m = new Msg(narrator(c) ? "system" : mine ? "user" : "assistant", macros.fill(text.replace("\r", "")));
            if (naming == 1 && !name.isEmpty()) m.name = name.matches("[a-zA-Z0-9_-]{1,64}") ? name : name.replaceAll("[^a-zA-Z0-9_]", "_").substring(0, Math.min(64, name.length()));
            history.add(m);
        }

        boolean going = type.equals(CONTINUE) && !history.isEmpty();
        boolean prefill = J.bool(oai, "continue_prefill", false);
        List<Msg> tail = new ArrayList<Msg>();
        if (going) {
            Msg last = history.remove(0);
            if (prefill) {
                String lead = last.role.equals("assistant") && setup.source().equals("claude") ? macros.fill(J.str(oai, "assistant_prefill")) : "";
                if (!lead.isEmpty()) last.content = lead + "\n\n" + last.content;
                tail.add(last);
            } else {
                String nudge = J.str(oai, "continue_nudge_prompt");
                macros.values.put("lastchatmessage", last.content.trim());
                tail.add(last);
                tail.add(new Msg("system", macros.fill(nudge)).id("continueNudge"));
            }
        }
        if (type.equals(IMPERSONATE)) tail.add(new Msg("system", macros.fill(J.str(oai, "impersonation_prompt"))).id("impersonate"));
        if (!quiet.isEmpty()) tail.add(new Msg("system", quiet).id("quietPrompt"));

        injectChat(history, absolute, going && !prefill ? 1 : 0);
        Collections.reverse(history);

        int left = budget() - 3;
        Msg start = new Msg("system", macros.fill(J.str(oai, "new_chat_prompt"))).id("newMainChat");
        left -= start.cost();
        for (Slot s : slots) for (Msg m : s.messages) if (!m.content.isEmpty()) left -= m.cost();
        for (Msg m : tail) left -= m.cost();

        List<List<Msg>> blocks = new ArrayList<List<Msg>>();
        String heading = macros.fill(J.str(oai, "new_example_chat_prompt"));
        for (String block : exampleBlocks("<START>\n")) {
            List<Msg> b = new ArrayList<Msg>();
            b.add(new Msg("system", heading).id("newChat"));
            for (String[] line : lines(block)) {
                Msg m = new Msg("system", line[1]).id("example");
                m.name = line[0];
                b.add(m);
            }
            blocks.add(b);
        }
        Slot historySlot = find(slots, "chatHistory"), exampleSlot = find(slots, "dialogueExamples");
        boolean pin = J.bool(power, "pin_examples", false);
        if (pin) left = putExamples(exampleSlot, blocks, left);
        if (historySlot != null) {
            Msg empty = new Msg("user", J.str(oai, "send_if_empty"));
            if (!empty.content.isEmpty() && !history.isEmpty() && history.get(history.size() - 1).role.equals("assistant")) { historySlot.messages.add(empty); left -= empty.cost(); }
            for (int i = history.size() - 1; i >= 0; i--) {
                left -= history.get(i).cost();
                if (left < 0) break;
                historySlot.messages.add(0, history.get(i));
            }
            historySlot.messages.add(0, start);
        }
        if (!pin) putExamples(exampleSlot, blocks, left);

        List<Msg> all = new ArrayList<Msg>();
        for (Slot s : slots) all.addAll(s.messages);
        all.addAll(tail);
        if (J.bool(oai, "squash_system_messages", false)) all = squash(all);
        JSONArray out = new JSONArray();
        for (Msg m : all) {
            if (m.content.isEmpty()) continue;
            JSONObject o = J.of("role", m.role, "content", m.content);
            if (m.name != null) J.put(o, "name", m.name);
            out.put(o);
        }
        return out;
    }

    private static int clampRole(int r) { return r < 0 || r > 2 ? 0 : r; }

    private static Slot find(List<Slot> slots, String id) {
        for (Slot s : slots) if (s.id.equals(id)) return s;
        return null;
    }

    private static int putExamples(Slot slot, List<List<Msg>> blocks, int left) {
        if (slot == null) return left;
        for (List<Msg> b : blocks) {
            int cost = 0;
            for (Msg m : b) cost += m.cost();
            if (cost > left) break;
            left -= cost;
            slot.messages.addAll(b);
        }
        return left;
    }

    private static List<Msg> squash(List<Msg> in) {
        List<Msg> out = new ArrayList<Msg>();
        Msg last = null;
        for (Msg m : in) {
            if (m.role.equals("system") && m.content.isEmpty()) continue;
            if (joins(m) && last != null && joins(last)) { last.content += "\n" + m.content; continue; }
            out.add(m);
            last = m;
        }
        return out;
    }

    private static boolean joins(Msg m) { return m.role.equals("system") && m.name == null && !m.id.equals("newMainChat") && !m.id.equals("newChat"); }

    private String world(String text, String format) {
        if (text.isEmpty()) return "";
        return format.trim().isEmpty() ? text : format.replace("{0}", text);
    }

    /** Adds prompts that belong a set number of messages above the end. The list is newest first. */
    private void injectChat(List<Msg> history, List<JSONObject> absolute, int shift) {
        int added = 0;
        for (int depth = 0; depth <= deepest(absolute); depth++) {
            List<Integer> orders = new ArrayList<Integer>();
            orders.add(100);
            for (JSONObject p : absolute) if (J.integer(p, "depth", 4) == depth && !orders.contains(J.integer(p, "order", 100))) orders.add(J.integer(p, "order", 100));
            Collections.sort(orders, Collections.reverseOrder());
            List<Msg> here = new ArrayList<Msg>();
            for (int order : orders) {
                for (int r = 0; r < 3; r++) {
                    List<String> parts = new ArrayList<String>();
                    for (JSONObject p : absolute) {
                        if (J.integer(p, "depth", 4) == depth && J.integer(p, "order", 100) == order && J.str(p, "role").equals(ROLES[r]) && !J.str(p, "content").trim().isEmpty()) parts.add(J.str(p, "content"));
                    }
                    String own = J.join(parts, "\n").trim(), ext = order == 100 ? joined(1, depth, r) : "";
                    String text = own.isEmpty() ? ext : ext.isEmpty() ? own : own + "\n" + ext;
                    if (!text.isEmpty()) { Msg m = new Msg(ROLES[r], text).id("injection"); m.injected = true; here.add(m); }
                }
            }
            if (here.isEmpty()) continue;
            // While continuing, the message being continued was taken out of the list but still counts.
            int at = Math.max(0, (shift > 0 && depth > 0 ? depth - shift : depth)) + added;
            history.addAll(Math.min(at, history.size()), here);
            added += here.size();
        }
    }

    private int deepest(List<JSONObject> absolute) {
        int d = 0;
        for (Inject n : injects) if (n.position == 1) d = Math.max(d, n.depth);
        for (JSONObject p : absolute) d = Math.max(d, J.integer(p, "depth", 4));
        return Math.min(d, 10000);
    }

    // ---- Example messages ----

    private List<String> exampleBlocks(String heading) {
        List<String> source = new ArrayList<String>(lore.examplesTop);
        List<String> out = new ArrayList<String>();
        source.add(examples);
        source.addAll(lore.examplesBottom);
        for (String text : source) {
            String s = text.trim();
            if (s.isEmpty() || s.equals("<START>")) continue;
            if (!s.startsWith("<START>")) s = "<START>\n" + s;
            String[] parts = Macros.swap(s, "<START>", "\u0002").split("\u0002", -1);
            for (int i = 1; i < parts.length; i++) out.add(heading + parts[i].trim() + "\n");
        }
        return out;
    }

    /** Splits one example block into {speaker, text} pairs. The first line is its heading. */
    private List<String[]> lines(String block) {
        List<String[]> out = new ArrayList<String[]>();
        String[] rows = block.replace("\r", "").split("\n", -1);
        List<String> now = new ArrayList<String>();
        String who = null;
        for (int i = 1; i < rows.length; i++) {
            String next = rows[i].startsWith(name1 + ":") ? "example_user" : rows[i].startsWith(name2 + ":") ? "example_assistant" : null;
            if (next != null) {
                if (who != null && !who.equals(next)) { out.add(line(who, now)); now.clear(); }
                who = next;
            }
            now.add(rows[i]);
        }
        if (who != null) out.add(line(who, now));
        return out;
    }

    private String[] line(String who, List<String> rows) {
        String text = J.join(rows, "\n"), prefix = (who.equals("example_user") ? name1 : name2) + ":";
        int at = text.indexOf(prefix);
        if (at >= 0) text = text.substring(0, at) + text.substring(at + prefix.length());
        return new String[]{who, text.trim()};
    }

    // ---- Text Completion ----

    private boolean instruct() { return J.bool(J.obj(power, "instruct"), "enabled", false); }

    public String textPrompt() {
        JSONObject in = J.obj(power, "instruct"), context = J.obj(power, "context"), sys = J.obj(power, "sysprompt");
        boolean instruct = instruct(), wrap = J.bool(in, "wrap", false), going = type.equals(CONTINUE) && !core.isEmpty();
        String system = "", post = "";
        if (J.bool(sys, "enabled", false)) {
            String own = J.bool(power, "prefer_character_prompt", true) ? J.str(data, "system_prompt").trim() : "";
            String base = field(J.str(sys, "content"));
            system = own.isEmpty() ? base : macros.fill(own, base);
            String ownPost = J.bool(power, "prefer_character_jailbreak", true) ? J.str(data, "post_history_instructions").trim() : "";
            String basePost = field(J.str(sys, "post_history"));
            post = ownPost.isEmpty() ? basePost : macros.fill(ownPost, basePost);
        }

        List<String> blocks = instruct ? instructExamples(in, context) : exampleBlocks(separator(context));
        Map<String, String> v = new LinkedHashMap<String, String>();
        v.put("system", system);
        v.put("description", description);
        v.put("personality", personality);
        v.put("persona", J.integer(persona, "position", 0) == 0 ? personaText : "");
        v.put("scenario", scenario);
        v.put("char", name2);
        v.put("user", name1);
        v.put("wiBefore", lore.before);
        v.put("loreBefore", lore.before);
        v.put("wiAfter", lore.after);
        v.put("loreAfter", lore.after);
        v.put("anchorBefore", joined(2, 0, 0));
        v.put("anchorAfter", joined(0, 0, 0));
        v.put("mesExamples", J.join(blocks, ""));
        v.put("mesExamplesRaw", J.join(instruct ? exampleBlocks("<START>\n") : blocks, ""));
        int storyAt = J.integer(context, "story_string_position", 0);
        String story = macros.fill(new Template(v).render(repaired(context))).replaceAll("^\\n+", "");
        if (!story.isEmpty() && !story.endsWith("\n") && storyAt != 1 && (!instruct || wrap && J.str(in, "story_string_suffix").isEmpty())) story += "\n";
        if (instruct && !story.isEmpty() && storyAt != 1) {
            String before = Macros.swap(macros.fill(J.str(in, "story_string_prefix")), "{{name}}", "System");
            if (!before.isEmpty()) story = before + (wrap ? "\n" : "") + story;
            story += macros.fill(J.str(in, "story_string_suffix"));
        }
        if (storyAt == 1) {
            if (!story.trim().isEmpty()) injects.add(new Inject(1, J.integer(context, "story_string_depth", 1), J.integer(context, "story_string_role", 0), story.trim()));
            story = "";
        }
        if (J.bool(power, "strip_examples", false)) blocks.clear();

        // Newest first, with the in-chat prompts added.
        List<JSONObject> chat = new ArrayList<JSONObject>(core);
        Collections.reverse(chat);
        Set<JSONObject> fixed = new HashSet<JSONObject>();
        int added = 0;
        for (int depth = 0; depth <= deepest(new ArrayList<JSONObject>()); depth++) {
            List<JSONObject> here = new ArrayList<JSONObject>();
            for (int r = 0; r < 3; r++) {
                String text = joined(1, depth, r);
                if (text.isEmpty()) continue;
                here.add(J.of("name", r == 1 ? name1 : r == 2 ? name2 : "", "is_user", r == 1, "mes", text, "extra", J.of("type", r == 0 ? "narrator" : null)));
            }
            int at = Math.min((going && depth == 0 ? 1 : depth) + added, chat.size());
            chat.addAll(at, here);
            fixed.addAll(here);
            added += here.size();
        }
        if (!post.isEmpty()) {
            JSONObject p = J.of("mes", post, "is_user", true);
            chat.add(going ? 1 : 0, p);
            fixed.add(p);
        }

        int lastUser = -1;
        for (int i = chat.size() - 1; i >= 0; i--) if (J.bool(chat.get(i), "is_user", false)) lastUser = i;
        List<String> texts = new ArrayList<String>();
        for (int i = 0; i < chat.size(); i++) {
            int force = 0;
            if (i == chat.size() - 1) force = 1;
            if (i == lastUser && !type.equals(IMPERSONATE)) force = 2;
            texts.add(format(chat.get(i), instruct, going && i == 0 && instruct ? 2 : force, going && i == 0));
        }
        String cycle = "";
        if (going && texts.size() > 1) { cycle = texts.remove(0); chat.remove(0); }

        String align = instruct ? J.str(in, "user_alignment_message") : "";
        if (!align.isEmpty()) align = format(J.of("name", name1, "mes", macros.fill(align), "is_user", true), true, 1, false);

        String chatStart = J.str(context, "chat_start");
        chatStart = chatStart.isEmpty() ? "" : macros.fill(chatStart + "\n");
        String ending = lastLine("", going);
        int left = budget() - Tokens.count(story + chatStart + ending + cycle + align) - J.integer(power, "token_padding", 64);
        boolean pin = J.bool(power, "pin_examples", false);
        if (pin) left -= Tokens.count(J.join(blocks, ""));
        for (int i = 0; i < texts.size(); i++) if (fixed.contains(chat.get(i))) left -= Tokens.count(texts.get(i));
        List<String> kept = new ArrayList<String>();
        boolean room = true, stoppedAtUser = false;
        for (int i = 0; i < texts.size(); i++) {
            boolean must = fixed.contains(chat.get(i));
            if (!must && room) { left -= Tokens.count(texts.get(i)); if (left < 0) room = false; }
            if (must || room) { kept.add(0, texts.get(i)); stoppedAtUser = J.bool(chat.get(i), "is_user", false); }
        }
        if (!align.isEmpty() && !stoppedAtUser) kept.add(0, align);
        StringBuilder shown = new StringBuilder();
        for (String b : blocks) {
            if (!pin) { left -= Tokens.count(b); if (left < 0) break; }
            shown.append(b);
        }

        if (kept.isEmpty()) kept.add("");
        int end = kept.size() - 1;
        String last = kept.get(end);
        if (!type.equals(CONTINUE) && (!instruct || wrap && quiet.isEmpty()) && last.endsWith("\n")) last = last.substring(0, last.length() - 1);
        kept.set(end, lastLine(last, going));
        return collapse((story + shown + chatStart + J.join(kept, "") + cycle).replace("\r", ""));
    }

    /** Old templates have no place for the summary and the note. SillyTavern's page adds it when it loads them. */
    private static String repaired(JSONObject context) {
        String s = J.str(context, "story_string");
        if (context.has("story_string_position")) return s;
        if (!s.contains("{{anchorBefore}}")) {
            int at = Math.max(0, s.indexOf("{{"));
            s = s.substring(0, at) + "{{#if anchorBefore}}{{anchorBefore}}\n{{/if}}" + s.substring(at);
        }
        if (!s.contains("{{anchorAfter}}")) {
            int at = s.lastIndexOf("}}") < 0 ? s.length() : s.lastIndexOf("}}") + 2, trim = s.lastIndexOf("{{trim}}");
            if (trim >= 0) at = Math.min(at, trim);
            s = s.substring(0, at) + "{{#if anchorAfter}}{{anchorAfter}}\n{{/if}}" + s.substring(at);
        }
        return s;
    }

    private String separator(JSONObject context) {
        String s = J.str(context, "example_separator");
        return s.isEmpty() ? "" : macros.fill(s) + "\n";
    }

    /** What goes after the last message to hand the turn over. */
    private String lastLine(String text, boolean going) {
        JSONObject in = J.obj(power, "instruct");
        boolean me = type.equals(IMPERSONATE);
        if (!quiet.isEmpty()) {
            if (!instruct()) return text + "\n" + quiet;
            String sep = J.bool(in, "wrap", false) ? "\n" : "";
            return text + format(J.of("name", name1, "mes", quiet, "extra", J.of("type", "narrator")), true, 0, false)
                    + named(either(J.str(in, "last_system_sequence"), J.str(in, "output_sequence")), in, "System") + sep;
        }
        if (instruct()) {
            if (going) return text;
            boolean named = J.str(in, "names_behavior").equals("always"), wrap = J.bool(in, "wrap", false);
            String out = J.str(in, "output_sequence"), lastOut = J.str(in, "last_output_sequence");
            String seq = me ? either(J.str(in, "last_input_sequence"), J.str(in, "input_sequence")) : either(lastOut, out);
            String filler = named && !me && !lastOut.isEmpty() && blankEnd(out) && !blankEnd(lastOut) ? out.substring(out.length() - 1) : "";
            String name = me ? name1 : name2, sep = wrap ? "\n" : "";
            seq = named(seq, in, name);
            String t = named ? sep + seq + sep + filler + name + ":" : sep + seq;
            if (wrap) t = t.replaceAll("\\s+$", "");
            return text + t + (named ? "" : sep);
        }
        boolean force = !me && J.bool(power, "always_force_name2", true);
        if (going) return force && !(chatSize == 1) && !lastIsUser() ? line(text) + name2 + ":" : text;
        if (me) return line(text) + name1 + ":";
        return force ? line(text) + name2 + ":" : text;
    }

    private boolean lastIsUser() { return !core.isEmpty() && J.bool(core.get(core.size() - 1), "is_user", false); }

    private static String line(String s) { return s.endsWith("\n") ? s : s + "\n"; }

    private static boolean blankEnd(String s) { return !s.isEmpty() && Character.isWhitespace(s.charAt(s.length() - 1)); }

    private String named(String s, JSONObject in, String name) {
        if (!J.bool(in, "macro", true)) return s;
        return Macros.swap(macros.fill(s), "{{name}}", name.isEmpty() ? "System" : name);
    }

    private String format(JSONObject m, boolean instruct, int force, boolean open) {
        boolean mine = J.bool(m, "is_user", false), narrator = narrator(m);
        String name = mine ? J.str(m, "name") : either(J.str(m, "name"), name2), mes = macros.fill(J.str(m, "mes"));
        if (!instruct) {
            String t = !J.str(m, "name").isEmpty() && !narrator ? name + ": " + mes : mes;
            return open ? t : t + "\n";
        }
        JSONObject in = J.obj(power, "instruct");
        String style = J.str(in, "names_behavior");
        boolean named = !narrator && (style.equals("always") || style.equals("force") && !J.str(m, "force_avatar").isEmpty() && !name.equals(name1));
        String prefix, suffix;
        if (narrator) {
            boolean same = J.bool(in, "system_same_as_user", false);
            prefix = J.str(in, same ? "input_sequence" : "system_sequence");
            suffix = J.str(in, same ? "input_suffix" : "system_suffix");
        } else {
            String kind = mine ? "input" : "output";
            String special = force == 1 ? J.str(in, "first_" + kind + "_sequence") : force == 2 ? J.str(in, "last_" + kind + "_sequence") : "";
            prefix = either(special, J.str(in, kind + "_sequence"));
            suffix = J.str(in, kind + "_suffix");
        }
        prefix = named(prefix, in, name);
        suffix = named(suffix, in, name);
        boolean wrap = J.bool(in, "wrap", false);
        if (suffix.isEmpty() && wrap) suffix = "\n";
        String body = (named && !name.isEmpty() ? name + ": " : "") + mes + (open ? "" : suffix);
        return prefix.isEmpty() ? body : prefix + (wrap ? "\n" : "") + body;
    }

    private List<String> instructExamples(JSONObject in, JSONObject context) {
        String heading = separator(context);
        List<String> raw = exampleBlocks("<START>\n"), out = new ArrayList<String>();
        List<String> plain = new ArrayList<String>();
        for (String b : raw) plain.add(heading + b.substring("<START>\n".length()));
        if (J.bool(in, "skip_examples", false)) return plain;
        String style = J.str(in, "names_behavior");
        boolean wrap = J.bool(in, "wrap", false);
        for (String b : raw) {
            List<String[]> rows = lines(b);
            if (rows.isEmpty()) continue;
            if (!heading.isEmpty()) out.add(heading);
            for (String[] r : rows) {
                boolean mine = r[0].equals("example_user");
                String name = mine ? name1 : name2, kind = mine ? "input" : "output";
                String prefix = named(J.str(in, kind + "_sequence"), in, name), suffix = named(J.str(in, kind + "_suffix"), in, name);
                if (suffix.isEmpty() && wrap && J.bool(in, "macro", true)) suffix = "\n";
                String text = (style.equals("always") || style.equals("force") && mine ? name + ": " : "") + r[1] + suffix;
                out.add(prefix.isEmpty() ? text : prefix + (wrap ? "\n" : "") + text);
            }
        }
        return out.isEmpty() ? plain : out;
    }

    // ---- Stop strings ----

    public List<String> stops() {
        List<String> out = new ArrayList<String>();
        if (setup.isText()) {
            JSONObject in = J.obj(power, "instruct"), context = J.obj(power, "context");
            if (J.bool(power, "single_line", false)) out.add("\n");
            if (J.bool(context, "names_as_stop_strings", true)) {
                boolean both = type.equals(CONTINUE) && lastIsUser();
                if (type.equals(IMPERSONATE)) out.add("\n" + name2 + ":");
                out.add("\n" + name1 + ":");
                if (both) out.add("\n" + name2 + ":");
            }
            if (instruct()) {
                List<String> seqs = new ArrayList<String>();
                seqs.add(J.str(in, "stop_sequence"));
                if (J.bool(in, "sequences_as_stop_strings", true)) {
                    seqs.add(Macros.swap(J.str(in, "input_sequence"), "{{name}}", name1));
                    for (String k : new String[]{"output_sequence", "first_output_sequence", "last_output_sequence"}) seqs.add(Macros.swap(J.str(in, k), "{{name}}", name2));
                    for (String k : new String[]{"system_sequence", "last_system_sequence"}) seqs.add(Macros.swap(J.str(in, k), "{{name}}", "System"));
                }
                for (String s : J.join(seqs, "\n").split("\n")) {
                    if (s.trim().isEmpty()) continue;
                    String w = J.bool(in, "wrap", false) ? "\n" + s : s;
                    out.add(J.bool(in, "macro", true) ? macros.fill(w) : w);
                }
            }
            if (J.bool(context, "use_stop_strings", false)) {
                for (String k : new String[]{"chat_start", "example_separator"}) if (!J.str(context, k).isEmpty()) out.add("\n" + macros.fill(J.str(context, k)));
            }
        }
        String custom = J.str(power, "custom_stopping_strings");
        if (!custom.isEmpty()) {
            try {
                for (String s : J.strings(new JSONArray(custom))) if (!s.isEmpty()) out.add(J.bool(power, "custom_stopping_strings_macro", true) ? macros.fill(s) : s);
            } catch (org.json.JSONException ignored) { }
        }
        List<String> unique = new ArrayList<String>();
        for (String s : out) if (!s.isEmpty() && !unique.contains(s)) unique.add(s);
        return unique;
    }

    /** Tidies a finished reply the way the web client does before it saves one. */
    public String clean(String text) {
        for (String stop : stops()) {
            for (int j = Math.min(stop.length(), text.length()); j > 0; j--) {
                if (text.endsWith(stop.substring(0, j))) { text = text.substring(0, text.length() - j); break; }
            }
        }
        text = regex.run(text, type.equals(IMPERSONATE) ? Regex.USER_INPUT : Regex.AI_OUTPUT, Regex.STORE, Regex.NO_DEPTH);
        text = collapse(text).replaceAll("[ \\t\\u00A0]+(?=\\n|$)", "");
        String wrong = type.equals(IMPERSONATE) ? (J.bool(power, "allow_name2_display", false) ? "" : name2) : J.bool(power, "allow_name1_display", false) ? "" : name1;
        String right = type.equals(IMPERSONATE) ? name1 : name2;
        if (!wrong.isEmpty()) {
            if (text.startsWith(wrong + ":")) text = "";
            int at = text.indexOf("\n" + wrong + ":");
            if (at >= 0) text = text.substring(0, at);
        }
        int eot = text.indexOf("<|endoftext|>");
        if (eot >= 0) text = text.substring(0, eot);
        if (setup.isText() && instruct()) {
            for (String k : new String[]{"stop_sequence", "input_sequence"}) {
                String s = J.str(J.obj(power, "instruct"), k);
                int at = s.trim().isEmpty() ? -1 : text.indexOf(s);
                if (at >= 0) text = text.substring(0, at);
            }
        }
        if (!type.equals(CONTINUE) && !right.isEmpty() && text.trim().startsWith(right + ":")) text = text.trim().substring(right.length() + 1).trim();
        return type.equals(CONTINUE) ? text : text.trim();
    }

    /** The part of Handlebars that story strings use: {{#if}}, {{#unless}}, {{else}} and plain values. */
    static class Template {
        private final Map<String, String> values;
        private String s;
        private int i;

        Template(Map<String, String> values) { this.values = values; }

        String render(String template) {
            s = template;
            i = 0;
            StringBuilder b = new StringBuilder();
            while (i < s.length()) { block(b, true); if (i < s.length()) tag(); }
            return b.toString();
        }

        /** Renders up to the {{else}} or {{/…}} that ends this block and leaves the position there. */
        private void block(StringBuilder out, boolean show) {
            while (i < s.length()) {
                int open = s.indexOf("{{", i);
                if (open < 0) { if (show) out.append(s, i, s.length()); i = s.length(); return; }
                if (show) out.append(s, i, open);
                i = open;
                int close = s.indexOf("}}", open);
                if (close < 0) { if (show) out.append(s, open, s.length()); i = s.length(); return; }
                String body = s.substring(open + 2, close).trim();
                boolean triple = body.startsWith("{");
                if (triple) { body = body.substring(1).trim(); close++; }
                if (body.startsWith("/") || body.equals("else")) return;
                if (body.startsWith("#if ") || body.startsWith("#unless ")) {
                    boolean unless = body.startsWith("#u");
                    String v = values.get(body.substring(body.indexOf(' ')).trim());
                    boolean yes = (v != null && !v.isEmpty()) != unless;
                    alone(out, show, tag());
                    block(out, show && yes);
                    if (peekElse()) { alone(out, show && yes, tag()); block(out, show && !yes); }
                    alone(out, show, tag());
                    continue;
                }
                i = close + 2;
                if (!show) continue;
                String v = values.get(body);
                // Anything else is one of the {{macros}}, which are filled in afterwards.
                if (v != null) out.append(v); else out.append(s, open, i);
            }
        }

        private boolean peekElse() {
            int close = s.indexOf("}}", i);
            return close > 0 && s.substring(i + 2, close).trim().equals("else");
        }

        /** Steps over one tag. Returns true when it stood on a line of its own, whose line break then goes too. */
        private boolean tag() {
            int from = i, close = s.indexOf("}}", i);
            i = close < 0 ? s.length() : close + 2;
            int a = from - 1, b = i;
            while (a >= 0 && (s.charAt(a) == ' ' || s.charAt(a) == '\t')) a--;
            while (b < s.length() && (s.charAt(b) == ' ' || s.charAt(b) == '\t' || s.charAt(b) == '\r')) b++;
            boolean single = (a < 0 || s.charAt(a) == '\n') && (b >= s.length() || s.charAt(b) == '\n');
            if (single) i = Math.min(b + 1, s.length());
            return single;
        }

        private void alone(StringBuilder out, boolean show, boolean single) {
            if (!single || !show) return;
            while (out.length() > 0 && (out.charAt(out.length() - 1) == ' ' || out.charAt(out.length() - 1) == '\t')) out.setLength(out.length() - 1);
        }
    }
}
