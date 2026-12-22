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
                fresh = true;
                setup = Setup.load(client, Switcher.choices());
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
                    fresh = true;
                    Setup s = Setup.load(client, Switcher.choices());
                    boolean changed = chat.refresh();
                    String before = label();
                    setup = s;
                    if (changed || !before.equals(label())) publish();
                } catch (IOException ignored) {
                    fresh = false;
                    // The next action reports the problem if it is still there.
                }
            }
        });
    }

    private volatile boolean fresh;

    /** The person picked another model, preset or persona, so the next message must read the setup again. */
    void stale() { fresh = false; }

    private void current() throws IOException {
        if (fresh) return;
        // Set first, so that a choice made while this loads is noticed next time.
        fresh = true;
        try { setup = Setup.load(client, Switcher.choices()); } catch (IOException e) { fresh = false; throw e; }
    }

    /** What the header shows. Runs on the chat's thread. */
    private String label() {
        if (setup == null) return "";
        if (setup.unsupported() != null) return "API not supported";
        String name = chat == null ? "" : J.str(setup.persona(chat.metadata()), "name");
        return (setup.model().isEmpty() ? setup.source() : setup.model()) + (name.isEmpty() ? "" : " · " + name);
    }

    interface Branched { void to(String file); }

    void branch(final int index, final Branched done) {
        work("", null, new Job() {
            @Override public void run() throws IOException {
                final String name = chat.branch(index);
                App.MAIN.post(new Runnable() { @Override public void run() { done.to(name); } });
            }
        });
    }

    void send(final String text) {
        work(Prompts.NORMAL, text, new Job() {
            @Override public void run() throws IOException {
                current();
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
        work(type, null, new Job() { @Override public void run() throws IOException { current(); reply(type); } });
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
            @Override public void run() { if (screen != null) screen.suggestion(text); else suggested = text; }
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
        missed = null;
        final boolean asked = !type.isEmpty();
        if (asked) Keeper.begin(App.context(), this);
        if (screen != null) screen.changed();
        thread.execute(new Runnable() {
            @Override public void run() {
                String problem = null;
                try { job.run(); } catch (IOException e) { problem = Ui.message(e); } catch (RuntimeException e) { problem = "Something went wrong in the app: " + e; }
                final String shown = problem;
                final List<Row> now = copy();
                final boolean ready = chat != null;
                final String back = kept ? null : unsent, title = label(), from = chat == null ? "" : J.str(chat.metadata(), "main_chat"), tied = chat == null ? "" : J.str(chat.metadata(), "persona");
                App.MAIN.post(new Runnable() {
                    @Override public void run() {
                        String kind = writing;
                        busy = false;
                        writing = "";
                        loaded = ready;
                        parent = from;
                        locked = tied;
                        take(now, title);
                        if (asked) Keeper.end(App.context(), Session.this);
                        if (screen == null) {
                            missed = shown;
                            unsentText = back;
                            if (asked && !cancel.isCancelled()) announce(kind, shown);
                            return;
                        }
                        screen.changed();
                        if (shown != null) screen.problem(shown, back);
                    }
                });
            }
        });
    }

    private void publish() {
        final List<Row> now = copy();
        final String title = label();
        App.MAIN.post(new Runnable() { @Override public void run() { take(now, title); if (screen != null) screen.changed(); } });
    }

    /** What happened while no screen was watching. The screen shows it when it comes back. */
    private String missed, unsentText, suggested;
    /** The chat that this one was branched from, or empty. */
    String parent = "";
    /** The persona that SillyTavern tied to this chat, or empty. */
    String locked = "";

    void catchUp() {
        Keeper.seen(App.context(), this);
        String s = suggested, m = missed, u = unsentText;
        suggested = null;
        missed = null;
        unsentText = null;
        if (s != null) screen.suggestion(s);
        if (m != null) screen.problem(m, u);
    }

    private void announce(String kind, String problem) {
        if (problem != null) Keeper.tell(App.context(), this, "No reply from " + name, problem);
        else if (kind.equals(Prompts.IMPERSONATE)) Keeper.tell(App.context(), this, "Your message to " + name + " is ready", suggested == null ? "" : suggested);
        else if (!rows.isEmpty()) Keeper.tell(App.context(), this, name, rows.get(rows.size() - 1).text);
    }

    private void take(List<Row> now, String title) {
        rows = now;
        if (chat != null) file = chat.file;
        if (!title.isEmpty()) model = title;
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
