package app.taproom.core;

import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/** Lorebooks: finds the entries whose keywords appear in the recent chat. */
public class Lore {
    public static class Depth { public int depth, role; public String text; }

    public String before = "", after = "";
    public final List<String> noteTop = new ArrayList<String>(), noteBottom = new ArrayList<String>();
    public final List<String> examplesTop = new ArrayList<String>(), examplesBottom = new ArrayList<String>();
    public final List<Depth> depths = new ArrayList<Depth>();
    public final Map<String, String> outlets = new LinkedHashMap<String, String>();

    private static final Comparator<JSONObject> BY_ORDER = new Comparator<JSONObject>() {
        @Override public int compare(JSONObject a, JSONObject b) { return Double.compare(J.num(b, "order", 100), J.num(a, "order", 100)); }
    };

    /** Collects the entries in play, in the web client's order: chat, persona, then character and global. */
    public static List<JSONObject> entries(StClient client, Setup setup, JSONObject character, JSONObject metadata, JSONObject persona) throws IOException {
        List<String> global = J.strings(setup.globalBooks());
        Set<String> used = new HashSet<String>(global);
        String chatBook = J.str(metadata, "world_info");
        List<JSONObject> chat = new ArrayList<JSONObject>();
        if (!chatBook.isEmpty() && used.add(chatBook)) chat = book(client, chatBook);
        String personaBook = J.str(persona, "lorebook");
        List<JSONObject> own = new ArrayList<JSONObject>();
        if (!personaBook.isEmpty() && used.add(personaBook)) own = book(client, personaBook);
        Set<String> books = new LinkedHashSet<String>();
        String main = J.str(J.obj(J.obj(character, "data"), "extensions"), "world");
        if (!main.isEmpty()) books.add(main);
        String file = J.str(character, "avatar").replace(".png", "");
        for (JSONObject extra : J.objects(J.arr(J.obj(setup.world, "world_info"), "charLore"))) {
            if (J.str(extra, "name").equals(file)) books.addAll(J.strings(J.arr(extra, "extraBooks")));
        }
        List<JSONObject> chars = new ArrayList<JSONObject>();
        for (String b : books) if (used.add(b)) chars.addAll(book(client, b));
        List<JSONObject> globals = new ArrayList<JSONObject>();
        for (String b : global) globals.addAll(book(client, b));

        List<JSONObject> rest = new ArrayList<JSONObject>();
        int strategy = J.integer(setup.world, "world_info_character_strategy", 1);
        Collections.sort(chat, BY_ORDER);
        Collections.sort(own, BY_ORDER);
        if (strategy == 1 || strategy == 2) {
            Collections.sort(chars, BY_ORDER);
            Collections.sort(globals, BY_ORDER);
            rest.addAll(strategy == 1 ? chars : globals);
            rest.addAll(strategy == 1 ? globals : chars);
        } else {
            rest.addAll(globals);
            rest.addAll(chars);
            Collections.sort(rest, BY_ORDER);
        }
        chat.addAll(own);
        chat.addAll(rest);
        return chat;
    }

    private static List<JSONObject> book(StClient client, String name) {
        List<JSONObject> out = new ArrayList<JSONObject>();
        try {
            for (JSONObject e : J.values(J.obj(client.postObject("/api/worldinfo/get", J.of("name", name)), "entries"))) {
                J.put(e, "world", name);
                out.add(e);
            }
        } catch (IOException ignored) {
            // A book that was deleted must not stop the chat.
        }
        return out;
    }

    /** recent holds the chat's texts, newest first. */
    public static Lore scan(List<JSONObject> entries, List<String> recent, Setup setup, Macros macros, JSONObject character,
                            JSONObject persona, String trigger, int chatLength, int maxContext, List<String> alwaysScan, Regex regex) {
        Lore lore = new Lore();
        JSONObject w = setup.world;
        int budget = (int) Math.round(J.num(w, "world_info_budget", 25) * maxContext / 100);
        if (budget < 1) budget = 1;
        int cap = J.integer(w, "world_info_budget_cap", 0);
        if (cap > 0 && budget > cap) budget = cap;
        boolean recursive = J.bool(w, "world_info_recursive", false);
        int maxSteps = J.integer(w, "world_info_max_recursion_steps", 0);
        int scanDepth = J.integer(w, "world_info_depth", 2);
        Random random = new Random();

        Set<JSONObject> active = new LinkedHashSet<JSONObject>();
        Set<JSONObject> failed = new HashSet<JSONObject>();
        List<String> recursed = new ArrayList<String>();
        List<Integer> levels = new ArrayList<Integer>();
        for (JSONObject e : entries) { int l = delay(e); if (l > 0 && !levels.contains(l)) levels.add(l); }
        Collections.sort(levels);
        int level = levels.isEmpty() ? 0 : levels.remove(0);
        int spent = 0;
        boolean full = false, recursing = false;

        for (int step = 0; step < 100 && (maxSteps == 0 || step < maxSteps); step++) {
            List<JSONObject> found = new ArrayList<JSONObject>();
            for (JSONObject e : entries) {
                if (active.contains(e) || failed.contains(e) || J.bool(e, "disable", false)) continue;
                List<String> triggers = J.strings(J.arr(e, "triggers"));
                if (!triggers.isEmpty() && !triggers.contains(trigger)) continue;
                if (!allowed(J.obj(e, "characterFilter"), setup, character)) continue;
                if (chatLength < J.integer(e, "delay", 0)) continue;
                if (delay(e) > 0 && (!recursing || delay(e) > level)) continue;
                if (recursing && recursive && J.bool(e, "excludeRecursion", false)) continue;
                String content = J.str(e, "content");
                if (content.startsWith("@@dont_activate")) continue;
                if (J.bool(e, "constant", false) || content.startsWith("@@activate")) { found.add(e); continue; }
                StringBuilder text = new StringBuilder();
                int depth = J.integer(e, "scanDepth", scanDepth);
                for (int i = 0; i < Math.min(depth, recent.size()); i++) text.append('\n').append('\u0001').append(recent.get(i));
                if (depth > 0) {
                    also(text, e, "matchPersonaDescription", J.str(persona, "description"));
                    also(text, e, "matchCharacterDescription", J.str(character, "description"));
                    also(text, e, "matchCharacterPersonality", J.str(character, "personality"));
                    also(text, e, "matchScenario", J.str(character, "scenario"));
                    also(text, e, "matchCreatorNotes", J.str(J.obj(character, "data"), "creator_notes"));
                    for (String s : alwaysScan) text.append('\n').append('\u0001').append(s);
                    for (String s : recursed) text.append('\n').append('\u0001').append(s);
                }
                if (matches(e, text.toString(), w, macros)) found.add(e);
            }
            groups(found, active, random);
            List<String> next = new ArrayList<String>();
            for (JSONObject e : found) {
                boolean free = J.bool(e, "ignoreBudget", false);
                if (full && !free) continue;
                if (J.bool(e, "useProbability", false) && random.nextDouble() * 100 > J.num(e, "probability", 100)) { failed.add(e); continue; }
                String content = J.str(e, "content");
                while (content.startsWith("@@")) { int nl = content.indexOf('\n'); content = nl < 0 ? "" : content.substring(nl + 1); }
                content = macros.fill(content);
                if (regex != null) content = regex.run(content, Regex.WORLD_INFO, Regex.PROMPT, J.integer(e, "position", 0) == 4 ? J.integer(e, "depth", 4) : Regex.NO_DEPTH);
                int cost = Tokens.count(content + "\n");
                if (!free && spent + cost >= budget) { full = true; continue; }
                spent += cost;
                JSONObject kept = e;
                J.put(kept, "taproom_text", content);
                active.add(kept);
                if (!J.bool(e, "preventRecursion", false)) next.add(content);
            }
            if (recursive && !full && !next.isEmpty()) { recursed.addAll(next); recursing = true; continue; }
            if (!levels.isEmpty() && !full) { level = levels.remove(0); recursing = true; recursed.addAll(next); continue; }
            if (!recursing && level > 0) { recursing = true; continue; }
            break;
        }
        lore.place(new ArrayList<JSONObject>(active));
        return lore;
    }

    private static int delay(JSONObject e) {
        Object d = e.opt("delayUntilRecursion");
        return d instanceof Boolean ? ((Boolean) d ? 1 : 0) : J.integer(e, "delayUntilRecursion", 0);
    }

    private static void also(StringBuilder b, JSONObject e, String flag, String text) {
        if (J.bool(e, flag, false) && !text.isEmpty()) b.append('\n').append('\u0001').append(text);
    }

    private void place(List<JSONObject> active) {
        Collections.sort(active, BY_ORDER);
        List<String> b = new ArrayList<String>(), a = new ArrayList<String>();
        Map<String, List<String>> out = new LinkedHashMap<String, List<String>>();
        Map<String, List<String>> deep = new LinkedHashMap<String, List<String>>();
        for (JSONObject e : active) {
            String text = J.str(e, "taproom_text");
            if (text.isEmpty()) continue;
            switch (J.integer(e, "position", 0)) {
                case 0: b.add(0, text); break;
                case 1: a.add(0, text); break;
                case 2: noteTop.add(0, text); break;
                case 3: noteBottom.add(0, text); break;
                case 4: push(deep, J.integer(e, "depth", 4) + "/" + J.integer(e, "role", 0), text); break;
                case 5: examplesTop.add(0, text); break;
                case 6: examplesBottom.add(0, text); break;
                case 7: if (!J.str(e, "outletName").isEmpty()) push(out, J.str(e, "outletName"), text); break;
                default: break;
            }
        }
        before = J.join(b, "\n");
        after = J.join(a, "\n");
        for (Map.Entry<String, List<String>> e : out.entrySet()) outlets.put(e.getKey(), J.join(e.getValue(), "\n"));
        for (Map.Entry<String, List<String>> e : deep.entrySet()) {
            Depth d = new Depth();
            d.depth = Integer.parseInt(e.getKey().split("/")[0]);
            d.role = Integer.parseInt(e.getKey().split("/")[1]);
            d.text = J.join(e.getValue(), "\n");
            depths.add(d);
        }
    }

    private static void push(Map<String, List<String>> m, String key, String text) {
        if (!m.containsKey(key)) m.put(key, new ArrayList<String>());
        m.get(key).add(0, text);
    }

    /** Keeps one entry of each inclusion group: the highest order if marked so, otherwise one by weight. */
    private static void groups(List<JSONObject> found, Set<JSONObject> active, Random random) {
        Map<String, List<JSONObject>> all = new LinkedHashMap<String, List<JSONObject>>();
        for (JSONObject e : found) {
            for (String g : J.str(e, "group").split(",")) {
                if (g.trim().isEmpty()) continue;
                if (!all.containsKey(g.trim())) all.put(g.trim(), new ArrayList<JSONObject>());
                all.get(g.trim()).add(e);
            }
        }
        for (Map.Entry<String, List<JSONObject>> group : all.entrySet()) {
            List<JSONObject> in = group.getValue();
            in.retainAll(found);
            boolean taken = false;
            for (JSONObject e : active) for (String g : J.str(e, "group").split(",")) if (g.trim().equals(group.getKey())) taken = true;
            if (taken) { found.removeAll(in); continue; }
            if (in.size() < 2) continue;
            JSONObject winner = null;
            for (JSONObject e : in) if (J.bool(e, "groupOverride", false) && (winner == null || BY_ORDER.compare(e, winner) < 0)) winner = e;
            if (winner == null) {
                double total = 0;
                for (JSONObject e : in) total += J.num(e, "groupWeight", 100);
                double roll = random.nextDouble() * total;
                for (JSONObject e : in) { roll -= J.num(e, "groupWeight", 100); if (roll <= 0) { winner = e; break; } }
                if (winner == null) winner = in.get(in.size() - 1);
            }
            in.remove(winner);
            found.removeAll(in);
        }
    }

    private static boolean allowed(JSONObject filter, Setup setup, JSONObject character) {
        List<String> names = J.strings(J.arr(filter, "names")), tags = J.strings(J.arr(filter, "tags"));
        if (names.isEmpty() && tags.isEmpty()) return true;
        String avatar = J.str(character, "avatar");
        boolean hit = names.contains(avatar.replace(".png", ""));
        for (String t : J.strings(J.arr(J.obj(setup.root, "tag_map"), avatar))) if (tags.contains(t)) hit = true;
        return hit != J.bool(filter, "isExclude", false);
    }

    private static boolean matches(JSONObject e, String text, JSONObject world, Macros macros) {
        boolean first = false;
        for (String k : J.strings(J.arr(e, "key"))) if (hit(k, text, e, world, macros)) { first = true; break; }
        if (!first) return false;
        List<String> more = J.strings(J.arr(e, "keysecondary"));
        if (!J.bool(e, "selective", false) || more.isEmpty()) return true;
        boolean any = false, every = true;
        for (String k : more) { if (hit(k, text, e, world, macros)) any = true; else every = false; }
        switch (J.integer(e, "selectiveLogic", 0)) {
            case 1: return !every;
            case 2: return !any;
            case 3: return every;
            default: return any;
        }
    }

    private static boolean hit(String key, String text, JSONObject e, JSONObject world, Macros macros) {
        String k = macros.fill(key).trim();
        if (k.isEmpty()) return false;
        int slash = k.lastIndexOf('/');
        if (k.startsWith("/") && slash > 1 && k.substring(slash + 1).matches("[gimsuy]*")) {
            int flags = 0;
            String f = k.substring(slash + 1);
            if (f.contains("i")) flags |= Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
            if (f.contains("m")) flags |= Pattern.MULTILINE;
            if (f.contains("s")) flags |= Pattern.DOTALL;
            try { return Pattern.compile(k.substring(1, slash).replace("\\/", "/"), flags).matcher(text).find(); } catch (PatternSyntaxException x) { return false; }
        }
        if (!J.bool(e, "caseSensitive", J.bool(world, "world_info_case_sensitive", false))) {
            k = k.toLowerCase(Locale.ROOT);
            text = text.toLowerCase(Locale.ROOT);
        }
        boolean whole = J.bool(e, "matchWholeWords", J.bool(world, "world_info_match_whole_words", false));
        boolean several = false;
        for (int i = 0; i < k.length(); i++) if (Character.isWhitespace(k.charAt(i))) several = true;
        if (!whole || several) return text.contains(k);
        for (int at = text.indexOf(k); at >= 0; at = text.indexOf(k, at + 1)) {
            if ((at == 0 || !word(text.charAt(at - 1))) && (at + k.length() == text.length() || !word(text.charAt(at + k.length())))) return true;
        }
        return false;
    }

    private static boolean word(char c) { return c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9' || c == '_'; }
}
