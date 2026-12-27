package app.taproom.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Which characters are new to the person: they turned up on the server since the last look and haven't been opened yet.
 * SillyTavern's own date can't tell, because it also changes when a card is edited.
 */
public final class Arrivals {
    private final Set<String> known = new HashSet<String>();
    private final Set<String> fresh = new LinkedHashSet<String>();
    /** Nothing is new on the very first look. */
    private boolean started;

    public Arrivals(String saved) {
        if (saved.isEmpty()) return;
        try {
            JSONObject o = new JSONObject(saved);
            known.addAll(J.strings(J.arr(o, "known")));
            fresh.addAll(J.strings(J.arr(o, "fresh")));
            started = true;
        } catch (JSONException ignored) { }
    }

    public String save() { return J.of("known", new JSONArray(known), "fresh", new JSONArray(fresh)).toString(); }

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
