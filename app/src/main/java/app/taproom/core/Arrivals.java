package app.taproom.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Which characters are new to the person: they turned up on the server since the last look and haven't been opened yet.
 * SillyTavern's own date can't tell, because it also changes when a card is edited.
 */
public final class Arrivals {
    public static final String TAG = "New";
    static final long WEEK = 7L * 24 * 60 * 60 * 1000;

    private final Set<String> known = new HashSet<String>();
    private final Set<String> fresh = new LinkedHashSet<String>();
    /** When the app first saw the tag "New" on a character. SillyTavern doesn't note when a tag was given. */
    private final Map<String, Long> tagged = new HashMap<String, Long>();
    /** Nothing is new on the very first look. */
    private boolean started;

    public Arrivals(String saved) {
        if (saved.isEmpty()) return;
        try {
            JSONObject o = new JSONObject(saved);
            known.addAll(J.strings(J.arr(o, "known")));
            fresh.addAll(J.strings(J.arr(o, "fresh")));
            JSONObject t = J.obj(o, "tagged");
            for (String a : J.names(t)) tagged.put(a, t.optLong(a));
            started = o.has("known") && o.optBoolean("started", true);
        } catch (JSONException ignored) { }
    }

    public String save() {
        JSONObject t = new JSONObject();
        for (Map.Entry<String, Long> e : tagged.entrySet()) J.put(t, e.getKey(), e.getValue());
        return J.of("known", new JSONArray(known), "fresh", new JSONArray(fresh), "tagged", t, "started", started).toString();
    }

    public static boolean isTag(String name) { return name.trim().equalsIgnoreCase(TAG); }

    /** Takes the characters that have the tag now, and returns the ones that have had it for a week. */
    public List<String> tagged(Collection<String> have, long now) {
        List<String> due = new ArrayList<String>();
        // When a tag was taken away and is given again, its week starts again.
        tagged.keySet().retainAll(have);
        for (String a : have) {
            Long since = tagged.get(a);
            if (since == null || since > now) tagged.put(a, now); else if (now - since >= WEEK) due.add(a);
        }
        return due;
    }

    /**
     * Takes the server's list. before is the list that the app showed until now, for the first time.
     * A character with chats isn't new. That also covers one that was renamed, which gives it another file.
     */
    public void update(Collection<String> before, Collection<String> all, Collection<String> chatted) {
        if (all.isEmpty()) return;
        if (!started) known.addAll(before.isEmpty() ? all : before);
        started = true;
        for (String a : all) if (!known.contains(a)) fresh.add(a);
        // One that was deleted counts as new when it comes back.
        known.clear();
        known.addAll(all);
        fresh.retainAll(all);
        fresh.removeAll(chatted);
    }

    /** Returns whether this changed anything. */
    public boolean seen(String avatar) { return known.add(avatar) | fresh.remove(avatar); }

    public void allSeen() { fresh.clear(); }

    public boolean fresh(String avatar) { return fresh.contains(avatar); }

    public int count() { return fresh.size(); }
}
