package app.taproom;

import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import app.taproom.core.Chat;
import app.taproom.core.Display;
import app.taproom.core.J;
import app.taproom.core.Memory;
import app.taproom.core.Models;
import app.taproom.core.Painter;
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
        /** text is what is stored and edited, shown is what regex scripts make of it on the screen. */
        String name, text, shown, thoughts, draw = "";
        boolean mine, hidden, video;
        List<String> pictures = new ArrayList<String>();
        int swipe, swipes;
        long time;
    }

    interface Screen {
        void changed();
        void typing();
        void problem(String message, String unsent);
        void suggestion(String text);
        void deleted(int messages);
    }

    private interface Job { void run() throws IOException; }

    final String avatar;
    String name;
    String file;
    String model = "";
    List<Row> rows = Collections.emptyList();
    boolean loaded, busy;
    static final String PICTURE = "picture", MEMORY = "memory";
    /** What is being generated: a Prompts type, PICTURE, or empty. */
    String writing = "";
    volatile String liveText = "", liveThoughts = "";
    Screen screen;

    private final StClient client = App.client();
    private final ExecutorService thread = Executors.newSingleThreadExecutor();
    private final AtomicBoolean queued = new AtomicBoolean();
    private volatile StClient.Cancel cancel;
    private Chat chat;
    private Setup setup, lookFor;
    private Display look;
    /** The picture that SillyTavern keeps behind this chat, or empty. */
    String background = "";

    Session(String avatar, String name, String file) { this.avatar = avatar; this.name = name; this.file = file; }

    /** Opens the chat, or the character's latest one, or starts the first one. */
    void open(final boolean startNew) {
        final File dir = Images.folder();
        work("", null, new Job() {
            @Override public void run() throws IOException {
                if (!startNew) shelved(dir);
                fresh = true;
                setup = Setup.load(client, Switcher.choices());
                JSONObject character = Chat.character(client, avatar);
                Images.note(java.util.Collections.singletonList(character));
                if (J.str(character, "name").isEmpty()) throw new StException("This character isn't on the server any more.");
                if (!startNew) Inbox.deliver(client, avatar);
                String want = file;
                if (startNew) want = "";
                else if (want.isEmpty()) {
                    List<JSONObject> all = Chat.list(client, avatar);
                    if (!all.isEmpty()) want = J.str(all.get(0), "file_name");
                }
                latest = startNew || file.isEmpty();
                chat = want.isEmpty() ? Chat.create(client, character, setup) : Chat.open(client, character, want);
                Points.look(Session.this, client, setup, character);
            }
        });
    }

    /** Whether this is the chat that opens when the person only picks the character. */
    private volatile boolean latest;

    /** Shows the copy on this phone while the real chat is on its way. */
    private void shelved(File dir) {
        final Shelf.Copy c = Shelf.take(dir, avatar, file);
        if (c == null) return;
        App.MAIN.post(new Runnable() {
            @Override public void run() {
                if (loaded || !rows.isEmpty()) return;
                rows = c.rows;
                background = c.background;
                model = c.model;
                if (screen != null) screen.changed();
            }
        });
    }

    /** Keeps a copy on this phone. Runs on the chat's thread. */
    private void shelve(List<Row> now, String title) {
        try { if (client == App.client()) Shelf.put(Images.folder(), avatar, chat.file, latest, new Shelf.Copy(now, title, chat.background())); } catch (RuntimeException ignored) { } catch (OutOfMemoryError ignored) { }
    }

    /** Picks up changes made elsewhere when the person comes back to this chat. */
    void refresh() {
        if (busy || !loaded) return;
        thread.execute(new Runnable() {
            @Override public void run() {
                try {
                    fresh = true;
                    Setup s = Setup.load(client, Switcher.choices());
                    Inbox.deliver(client, avatar);
                    boolean changed = chat.refresh();
                    String before = label();
                    setup = s;
                    Points.look(Session.this, client, setup, chat.character);
                    if (changed || !before.equals(label())) { publish(); shelve(copy(), label()); }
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
        return (setup.model().isEmpty() ? setup.source() : Models.shown(setup.model())) + (name.isEmpty() ? "" : " · " + name);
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
                Points.sent(Session.this, client, setup, chat.character, J.str(chat.messages.get(chat.messages.size() - 1), "mes"));
                publish();
                accepted();
                reply(Prompts.NORMAL);
            }
        });
    }

    /** A note that comes into the chat as soon as it is open. */
    private String brought;

    void bring(final String text) {
        if (busy || !loaded) { brought = text; return; }
        work("", null, new Job() { @Override public void run() throws IOException { current(); chat.add(text); latest = true; } });
    }

    /** The person's name in this chat. */
    String user() {
        Setup s = setup;
        String n = s == null ? "" : J.str(s.persona(chat == null ? new JSONObject() : chat.metadata()), "name");
        return n.isEmpty() ? "you" : n;
    }

    /** Answers the last message, or adds an alternative when the last message is a reply. */
    void retry() {
        final boolean swipe = !rows.isEmpty() && !waiting();
        generate(swipe ? Prompts.SWIPE : Prompts.NORMAL);
    }

    void generate(final String type) {
        work(type, null, new Job() { @Override public void run() throws IOException { current(); reply(type); } });
    }

    void swipeTo(final int id) { work("", null, new Job() { @Override public void run() throws IOException { chat.swipeTo(id); } }); }

    void edit(final int index, final String text) { work("", null, new Job() { @Override public void run() throws IOException { chat.edit(index, text, setup); } }); }

    /** The last deletion, while nothing else has happened in the chat. */
    private Chat.Deleted undo;

    boolean canUndo() { return undo != null; }

    void delete(final int index, final boolean andAfter) {
        work("", null, new Job() {
            @Override public void run() throws IOException {
                final Chat.Deleted d = chat.delete(index, andAfter);
                if (d != null) App.MAIN.post(new Runnable() { @Override public void run() { undo = d; if (screen != null) screen.deleted(d.messages.size()); } });
            }
        });
    }

    void undo() {
        final Chat.Deleted d = undo;
        if (d != null) work("", null, new Job() { @Override public void run() throws IOException { chat.restore(d); } });
    }

    /** Runs a /sd command. */
    void paint(final String command) {
        work(PICTURE, command, new Job() {
            @Override public void run() throws IOException {
                current();
                String check = chat.paint(Painter.Command.read(command), setup, cancel);
                accepted();
                suggest(check);
            }
        });
    }

    // ---- Steering ----

    /** The author's note of this chat under SillyTavern's names, and memory, memory_on, memory_auto and memory_every. */
    JSONObject steer = new JSONObject();

    private JSONObject steering() {
        if (chat == null || setup == null) return new JSONObject();
        JSONObject m = chat.metadata(), n = setup.note;
        return J.of("note_prompt", J.str(m, "note_prompt", J.str(n, "default")), "note_position", J.integer(m, "note_position", J.integer(n, "defaultPosition", 1)), "note_depth", J.integer(m, "note_depth", J.integer(n, "defaultDepth", 4)),
                "note_interval", J.integer(m, "note_interval", J.integer(n, "defaultInterval", 1)), "note_role", J.integer(m, "note_role", J.integer(n, "defaultRole", 0)),
                "memory", Memory.latest(chat.messages), "memory_on", Memory.on(setup), "memory_auto", automatic(), "memory_every", J.integer(Memory.settings(setup), "promptInterval", 10));
    }

    /** The person's choice in this app, or else what SillyTavern is set to. */
    /** The number of points with this character as text, or empty without the Character Rewards extension. */
    String points = "";

    private boolean automatic() { return Memory.on(setup) && App.notes().getBoolean("memoryAuto", Memory.automatic(setup)); }

    /** The choice about automatic updates was changed. */
    void steered() { J.put(steer, "memory_auto", App.notes().getBoolean("memoryAuto", false)); }

    void hide(final int index, final boolean hidden) { work("", null, new Job() { @Override public void run() throws IOException { chat.hide(index, hidden); } }); }

    void note(final JSONObject values) { work("", null, new Job() { @Override public void run() throws IOException { chat.note(values); } }); }

    void summary(final String text) { work("", null, new Job() { @Override public void run() throws IOException { chat.setSummary(text); } }); }

    /** silent is for updates that nobody asked for. When one fails, the next reply tries again. */
    void summarize(final boolean silent) {
        work(MEMORY, null, new Job() {
            @Override public void run() throws IOException {
                try { current(); chat.summarize(setup, cancel); } catch (IOException e) { if (!silent) throw e; }
            }
        });
    }

    void clearBackground() { work("", null, new Job() { @Override public void run() throws IOException { chat.clearBackground(); } }); }

    /** Whether the person spoke last. Pictures and other messages that the model doesn't see don't count. */
    boolean waiting() {
        for (int i = rows.size() - 1; i >= 0; i--) if (!rows.get(i).hidden) return rows.get(i).mine;
        return false;
    }

    private void suggest(final String text) {
        if (!text.isEmpty()) App.MAIN.post(new Runnable() {
            @Override public void run() { if (screen != null) screen.suggestion(text); else suggested = text; }
        });
    }

    void stop() { StClient.Cancel c = cancel; if (c != null) c.cancel(); }

    private void reply(final String type) throws IOException {
        display();
        chat.length(Lengths.level(avatar), Lengths.stops(avatar));
        final String text = chat.generate(type, setup, cancel, new Chat.Progress() {
            private long last;

            @Override public void onText(String t, String r) {
                // Scripts can be slow, so they don't run for every single word.
                long now = System.nanoTime();
                if (now - last < 60000000L) return;
                liveText = look == null ? t : look.live(t);
                last = System.nanoTime();
                liveThoughts = r;
                if (queued.compareAndSet(false, true)) App.MAIN.postDelayed(new Runnable() {
                    @Override public void run() { queued.set(false); if (busy && screen != null) screen.typing(); }
                }, 50);
            }
        });
        if (type.equals(Prompts.IMPERSONATE)) suggest(text);
    }

    private volatile boolean kept;

    /** The server has the person's message, so it must not go back into the text box if the reply fails. */
    private void accepted() { kept = true; }

    private void work(final String type, final String unsent, final Job job) {
        if (busy) return;
        busy = true;
        undo = null;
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
                final JSONObject steered = steering();
                final boolean due = ready && problem == null && !cancel.isCancelled() && (type.equals(Prompts.NORMAL) || type.equals(Prompts.SWIPE) || type.equals(Prompts.CONTINUE)) && automatic() && chat.summaryDue(setup);
                final String behind = ready ? chat.background() : "";
                final String back = kept ? null : unsent, title = label(), from = chat == null ? "" : J.str(chat.metadata(), "main_chat"), tied = chat == null ? "" : J.str(chat.metadata(), "persona");
                App.MAIN.post(new Runnable() {
                    @Override public void run() {
                        String kind = writing;
                        busy = false;
                        writing = "";
                        loaded = ready;
                        // Without a connection the copy from this phone stays on the screen.
                        if (ready) {
                            parent = from;
                            background = behind;
                            steer = steered;
                            locked = tied;
                            take(now, title);
                        }
                        if (asked) Keeper.end(App.context(), Session.this);
                        if (ready && brought != null) { String b = brought; brought = null; bring(b); if (screen == null) return; }
                        if (screen == null) {
                            missed = shown;
                            unsentText = back;
                            if (asked && !cancel.isCancelled() && !kind.equals(MEMORY)) announce(kind, shown);
                            if (due) summarize(true);
                            return;
                        }
                        screen.changed();
                        if (shown != null) screen.problem(shown, back);
                        else if (due) summarize(true);
                    }
                });
                if (ready && problem == null) { if (asked) latest = true; shelve(now, title); }
            }
        });
    }

    private void publish() {
        final List<Row> now = copy();
        final String title = label(), behind = chat == null ? "" : chat.background();
        final JSONObject steered = steering();
        App.MAIN.post(new Runnable() { @Override public void run() { background = behind; steer = steered; take(now, title); if (screen != null) screen.changed(); } });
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
        if (problem != null) Keeper.tell(App.context(), this, kind.equals(PICTURE) ? "No picture of " + name : "No reply from " + name, problem);
        else if (kind.equals(PICTURE)) Keeper.tell(App.context(), this, suggested == null ? "Your picture is ready" : "Check the prompt for your picture", suggested == null ? name : suggested);
        else if (kind.equals(Prompts.IMPERSONATE)) Keeper.tell(App.context(), this, "Your message to " + name + " is ready", suggested == null ? "" : suggested);
        else if (!rows.isEmpty()) Keeper.tell(App.context(), this, name, rows.get(rows.size() - 1).shown);
    }

    private void take(List<Row> now, String title) {
        rows = now;
        if (chat != null) file = chat.file;
        if (!title.isEmpty()) model = title;
    }

    private void display() {
        if (chat == null || setup == null || look != null && lookFor == setup) return;
        look = new Display(setup, chat.character, chat.metadata());
        lookFor = setup;
    }

    private static void pictures(Row r, JSONObject extra) {
        List<JSONObject> all = J.objects(J.arr(extra, "media"));
        int at = J.integer(extra, "media_index", 0);
        // A gallery shows one of its pictures at a time.
        if (all.size() > 1 && J.str(extra, "media_display").equals("gallery") && at >= 0 && at < all.size()) all = Collections.singletonList(all.get(at));
        for (JSONObject m : all) {
            String type = J.str(m, "type", "image");
            if (type.equals("image") && !J.str(m, "url").isEmpty()) { r.pictures.add(J.str(m, "url")); r.draw = J.str(m, "title"); }
            if (type.equals("video")) r.video = true;
        }
        // Chats from before SillyTavern 1.13.3 keep one picture here.
        if (all.isEmpty() && !J.str(extra, "image").isEmpty()) { r.pictures.add(J.str(extra, "image")); r.draw = J.str(extra, "title"); }
        if ((!r.pictures.isEmpty() || r.video) && !J.bool(extra, "inline_image", false)) r.shown = r.video && r.pictures.isEmpty() ? "This is a video. Open the chat in SillyTavern to watch it." : "";
    }

    private List<Row> copy() {
        List<Row> out = new ArrayList<Row>();
        if (chat == null) return out;
        display();
        int depth = 0;
        for (JSONObject m : chat.messages) if (!J.bool(m, "is_system", false)) depth++;
        for (int i = 0; i < chat.messages.size(); i++) {
            JSONObject m = chat.messages.get(i);
            Row r = new Row();
            if (!J.bool(m, "is_system", false)) depth--;
            r.name = J.str(m, "name");
            r.text = J.str(m, "mes");
            r.shown = look == null ? r.text : look.message(m, depth, i == 0);
            r.thoughts = J.str(J.obj(m, "extra"), "reasoning");
            if (look != null && !r.thoughts.isEmpty()) r.thoughts = look.thoughts(r.thoughts, depth);
            pictures(r, J.obj(m, "extra"));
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
