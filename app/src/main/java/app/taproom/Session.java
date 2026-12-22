package app.taproom;

import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import app.taproom.core.Chat;
import app.taproom.core.J;
import app.taproom.core.Prompts;
import app.taproom.core.Setup;
import app.taproom.core.StClient;
import app.taproom.core.StException;

/**
 * One open chat. The chat itself is only touched on this class's own thread. Screens read the rows, which are copies
 * that are replaced on the main thread.
 */
final class Session {
    static final class Row {
        String name, text, thoughts;
        boolean mine, hidden;
        int swipe, swipes;
        long time;
    }

    interface Screen {
        void changed();
        void typing();
        void problem(String message, String unsent);
        void suggestion(String text);
    }

    private interface Job { void run() throws IOException; }

    final String avatar;
    String name;
    String file;
    String model = "";
    List<Row> rows = Collections.emptyList();
    boolean loaded, busy;
    /** What is being generated: a Prompts type, or empty. */
    String writing = "";
    volatile String liveText = "", liveThoughts = "";
    Screen screen;

    private final StClient client = App.client();
    private final ExecutorService thread = Executors.newSingleThreadExecutor();
    private final AtomicBoolean queued = new AtomicBoolean();
    private volatile StClient.Cancel cancel;
    private Chat chat;
    private Setup setup;

    Session(String avatar, String name, String file) { this.avatar = avatar; this.name = name; this.file = file; }

    /** Opens the chat, or the character's latest one, or starts the first one. */
    void open(final boolean startNew) {
        work("", null, new Job() {
            @Override public void run() throws IOException {
                setup = Setup.load(client);
                JSONObject character = Chat.character(client, avatar);
                if (J.str(character, "name").isEmpty()) throw new StException("This character isn't on the server any more.");
                String want = file;
                if (startNew) want = "";
                else if (want.isEmpty()) {
                    List<JSONObject> all = Chat.list(client, avatar);
                    if (!all.isEmpty()) want = J.str(all.get(0), "file_name");
                }
                chat = want.isEmpty() ? Chat.create(client, character, setup) : Chat.open(client, character, want);
            }
        });
    }

    /** Picks up changes made elsewhere when the person comes back to this chat. */
    void refresh() {
        if (busy || !loaded) return;
        thread.execute(new Runnable() {
            @Override public void run() {
                try {
                    Setup s = Setup.load(client);
                    boolean changed = chat.refresh();
                    boolean other = !s.model().equals(setup.model()) || !s.api.equals(setup.api);
                    setup = s;
                    if (changed || other) publish();
                } catch (IOException ignored) {
                    // The next action reports the problem if it is still there.
                }
            }
        });
    }

    void send(final String text) {
        work(Prompts.NORMAL, text, new Job() {
            @Override public void run() throws IOException {
                chat.say(text, setup);
                publish();
                accepted();
                reply(Prompts.NORMAL);
            }
        });
    }

    /** Answers the last message, or adds an alternative when the last message is a reply. */
    void retry() {
        final boolean swipe = !rows.isEmpty() && !rows.get(rows.size() - 1).mine;
        generate(swipe ? Prompts.SWIPE : Prompts.NORMAL);
    }

    void generate(final String type) {
        work(type, null, new Job() { @Override public void run() throws IOException { reply(type); } });
    }

    void swipeTo(final int id) { work("", null, new Job() { @Override public void run() throws IOException { chat.swipeTo(id); } }); }

    void edit(final int index, final String text) { work("", null, new Job() { @Override public void run() throws IOException { chat.edit(index, text); } }); }

    void delete(final int index, final boolean andAfter) { work("", null, new Job() { @Override public void run() throws IOException { chat.delete(index, andAfter); } }); }

    void stop() { StClient.Cancel c = cancel; if (c != null) c.cancel(); }

    private void reply(final String type) throws IOException {
        final String text = chat.generate(type, setup, cancel, new Chat.Progress() {
            @Override public void onText(String t, String r) {
                liveText = t;
                liveThoughts = r;
                if (queued.compareAndSet(false, true)) App.MAIN.postDelayed(new Runnable() {
                    @Override public void run() { queued.set(false); if (busy && screen != null) screen.typing(); }
                }, 50);
            }
        });
        if (type.equals(Prompts.IMPERSONATE) && !text.isEmpty()) App.MAIN.post(new Runnable() {
            @Override public void run() { if (screen != null) screen.suggestion(text); }
        });
    }

    private volatile boolean kept;

    /** The server has the person's message, so it must not go back into the text box if the reply fails. */
    private void accepted() { kept = true; }

    private void work(String type, final String unsent, final Job job) {
        if (busy) return;
        busy = true;
        writing = type;
        liveText = "";
        liveThoughts = "";
        kept = false;
        cancel = new StClient.Cancel();
        if (screen != null) screen.changed();
        thread.execute(new Runnable() {
            @Override public void run() {
                String problem = null;
                try { job.run(); } catch (IOException e) { problem = Ui.message(e); } catch (RuntimeException e) { problem = "Something went wrong in the app: " + e; }
                final String shown = problem;
                final List<Row> now = copy();
                final boolean ready = chat != null;
                final String back = kept ? null : unsent;
                App.MAIN.post(new Runnable() {
                    @Override public void run() {
                        busy = false;
                        writing = "";
                        loaded = ready;
                        take(now);
                        if (screen == null) return;
                        screen.changed();
                        if (shown != null) screen.problem(shown, back);
                    }
                });
            }
        });
    }

    private void publish() {
        final List<Row> now = copy();
        App.MAIN.post(new Runnable() { @Override public void run() { take(now); if (screen != null) screen.changed(); } });
    }

    private void take(List<Row> now) {
        rows = now;
        if (chat != null) file = chat.file;
        if (setup != null) model = setup.unsupported() != null ? "API not supported" : setup.model().isEmpty() ? setup.source() : setup.model();
    }

    private List<Row> copy() {
        List<Row> out = new ArrayList<Row>();
        if (chat == null) return out;
        for (JSONObject m : chat.messages) {
            Row r = new Row();
            r.name = J.str(m, "name");
            r.text = J.str(m, "mes");
            r.thoughts = J.str(J.obj(m, "extra"), "reasoning");
            r.mine = J.bool(m, "is_user", false);
            r.hidden = J.bool(m, "is_system", false);
            r.swipes = J.arr(m, "swipes").length();
            r.swipe = J.integer(m, "swipe_id", 0);
            r.time = Chat.when(m.opt("send_date"));
            out.add(r);
        }
        return out;
    }
}
