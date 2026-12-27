package app.taproom;

import android.content.Context;
import android.content.SharedPreferences;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

import app.taproom.core.Extras;
import app.taproom.core.J;
import app.taproom.core.Rewards;
import app.taproom.core.Setup;
import app.taproom.core.StClient;

/** Earns points for the Character Rewards extension and keeps the ones that couldn't be sent yet. */
final class Points {
    /** One at a time, because each save starts from what the one before it wrote. */
    private static final Executor QUEUE = Executors.newSingleThreadExecutor();
    private static final Object ONE = new Object();
    /** When and for what a character earned points last, for the extension's rule against spam. */
    private static final Map<String, Object[]> LAST = new HashMap<String, Object[]>();

    private Points() { }

    private static Rewards.Local local(StClient client) {
        final SharedPreferences p = App.context().getSharedPreferences("points", Context.MODE_PRIVATE);
        final String key = client.base() + "|" + App.vault().get("account");
        return new Rewards.Local() {
            @Override public String read() { return p.getString(key, "{}"); }
            // Written before going on, because the order of these steps is what prevents counting twice.
            @Override public void write(String text) { p.edit().putString(key, text).commit(); }
        };
    }

    /** Called when the server has a message of the person's. The reply doesn't wait for this. */
    static void sent(final Session s, final StClient client, final Setup setup, final JSONObject character, String message) {
        final String text = Rewards.trim(message);
        final long now = System.currentTimeMillis();
        QUEUE.execute(new Runnable() {
            @Override public void run() {
                try {
                    Rewards.Rules rules = Rewards.rules(client, setup);
                    if (rules == null) return;
                    String avatar = J.str(character, "avatar");
                    if (rules.server()) { report(s, client, setup, character, avatar, text, now); return; }
                    int worth = rules.worth(text);
                    Object[] last = LAST.get(avatar);
                    if (worth == 0 || last != null && (last[1].equals(text) || now - (Long) last[0] < rules.cooldown * 1000L)) return;
                    LAST.put(avatar, new Object[]{now, text});
                    Rewards r;
                    int before;
                    synchronized (ONE) {
                        Rewards.Local l = local(client);
                        Rewards.earn(l, avatar, worth);
                        try { Rewards.save(client, setup, l); } catch (IOException ignored) { /* They stay here and go with the next ones. */ }
                        r = Rewards.read(client, setup, character, l);
                    }
                    if (r == null) return;
                    before = r.points() - worth;
                    tell(s, r, news(s, r.opened(before)));
                } catch (IOException ignored) {
                    // Without the extension's rules nothing can be counted.
                } catch (RuntimeException ignored) { }
            }
        });
    }

    /** With the server plugin the server applies the rules, so every message goes there. */
    private static void report(Session s, StClient client, Setup setup, JSONObject character, String avatar, String text, long now) throws IOException {
        synchronized (ONE) {
            Rewards.Local l = local(client);
            // Read first, to notice what this message unlocks.
            Rewards.note(l, avatar, text, now);
            Rewards before = Rewards.read(client, setup, character, l);
            Rewards.report(client, l, System.currentTimeMillis());
            Rewards r = Rewards.read(client, setup, character, l);
            StringBuilder all = new StringBuilder(before == null || r == null ? "" : news(s, r.opened(before.points())));
            if (before != null) {
                String bonus = Extras.news(Extras.streak(client, avatar));
                if (!bonus.isEmpty()) all.append(all.length() > 0 ? "\n" : "").append(bonus);
                JSONObject notes = null;
                try { notes = Extras.notes(client, avatar); } catch (IOException ignored) { }
                int fresh = Extras.opened(notes, before.points());
                if (fresh > 0) all.append(all.length() > 0 ? "\n" : "").append(fresh == 1 ? "New note from " + s.name + " unlocked. Read it from the menu." : fresh + " new notes from " + s.name + " unlocked. Read them from the menu.");
            }
            tell(s, r, all.toString());
        }
    }

    private static String news(Session s, int opened) {
        return opened == 0 ? "" : opened == 1 ? "New image of " + s.name + " unlocked. It's in their gallery." : opened + " new images of " + s.name + " unlocked. They're in their gallery.";
    }

    /** Reads the points for the line above the chat. */
    static void look(final Session s, final StClient client, final Setup setup, final JSONObject character) {
        QUEUE.execute(new Runnable() {
            @Override public void run() {
                try { tell(s, now(client, setup, character), ""); } catch (IOException ignored) { } catch (RuntimeException ignored) { }
            }
        });
    }

    /** Sends what is still on this phone, then reads the points. Returns null without the extension. Not for the main thread. */
    static Rewards now(StClient client, Setup setup, JSONObject character) throws IOException {
        Rewards.Rules rules = Rewards.rules(client, setup);
        if (rules == null) return null;
        synchronized (ONE) {
            Rewards.Local l = local(client);
            try { if (rules.server()) Rewards.report(client, l, System.currentTimeMillis()); else Rewards.save(client, setup, l); } catch (IOException ignored) { }
            return Rewards.read(client, setup, character, l);
        }
    }

    private static void tell(final Session s, final Rewards r, final String news) {
        App.MAIN.post(new Runnable() {
            @Override public void run() {
                String points = r == null ? "" : String.valueOf(r.points());
                boolean same = points.equals(s.points);
                s.points = points;
                if (s.screen == null) return;
                if (!same) s.screen.changed();
                if (!news.isEmpty()) Toast.makeText(App.context(), news, Toast.LENGTH_LONG).show();
            }
        });
    }
}
