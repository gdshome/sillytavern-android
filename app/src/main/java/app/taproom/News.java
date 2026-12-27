package app.taproom;

import java.util.Collection;

import app.taproom.core.Arrivals;
import app.taproom.core.StClient;

/** Remembers on this phone which characters are new, for each server and account. Used on the main thread. */
final class News {
    private static String key = "";
    private static Arrivals now;

    private News() { }

    private static Arrivals now() {
        StClient c = App.client();
        String k = "new:" + (c == null ? "" : c.base()) + "|" + App.vault().get("account");
        if (now == null || !k.equals(key)) { key = k; now = new Arrivals(App.notes().getString(k, "")); }
        return now;
    }

    private static void save() { App.notes().edit().putString(key, now.save()).apply(); }

    static void update(Collection<String> before, Collection<String> all, Collection<String> chatted) { now().update(before, all, chatted); save(); }

    /** Returns the characters that have had the tag "New" for a week. */
    static java.util.List<String> tagged(Collection<String> have) { java.util.List<String> due = now().tagged(have, System.currentTimeMillis()); save(); return due; }

    static void seen(String avatar) { if (avatar != null && now().seen(avatar)) save(); }

    static void allSeen() { now().allSeen(); save(); }

    static boolean is(String avatar) { return now().fresh(avatar); }

    static int count() { return now().count(); }
}
