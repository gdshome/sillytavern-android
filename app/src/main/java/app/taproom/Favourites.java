package app.taproom;

import android.widget.ImageButton;
import android.widget.Toast;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

import app.taproom.core.Chat;
import app.taproom.core.StClient;

/** Marks characters as favourites. The mark is SillyTavern's own, so it shows there too. Used on the main thread. */
final class Favourites {
    private static final class Change { boolean on; /** When the server had it, or 0 before that. */ long saved; }

    private static final Map<String, Change> CHANGES = new HashMap<String, Change>();
    /** One at a time, so that a quick second tap can't arrive before the first. */
    private static final Executor QUEUE = Executors.newSingleThreadExecutor();

    private Favourites() { }

    /** Corrects what a list says when the list was asked for before the latest change was saved. */
    static boolean now(String avatar, boolean listed, long asked) {
        Change c = CHANGES.get(avatar);
        return c == null || c.saved != 0 && c.saved < asked ? listed : c.on;
    }

    /** Shows nothing when it works. undo runs when it didn't. */
    static void set(final String avatar, boolean on, final Runnable undo) {
        final Change c = new Change();
        c.on = on;
        CHANGES.put(avatar, c);
        final StClient client = App.client();
        QUEUE.execute(new Runnable() {
            @Override public void run() {
                String failed = null;
                try { Chat.favourite(client, avatar, c.on); } catch (IOException e) { failed = Ui.message(e); }
                final String problem = failed;
                App.MAIN.post(new Runnable() {
                    @Override public void run() {
                        c.saved = System.nanoTime();
                        if (problem == null || CHANGES.get(avatar) != c) return;
                        CHANGES.remove(avatar);
                        Toast.makeText(App.context(), "The favourite wasn't saved. " + problem, Toast.LENGTH_LONG).show();
                        undo.run();
                    }
                });
            }
        });
    }

    static void star(ImageButton b, String name, boolean on) {
        b.setImageResource(on ? R.drawable.ic_star : R.drawable.ic_star_off);
        b.setColorFilter(on ? Ui.SPEECH : Ui.TEXT);
        b.setContentDescription(on ? "Remove " + name + " from favourites" : "Add " + name + " to favourites");
    }
}
