package app.taproom;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import app.taproom.core.Books;
import app.taproom.core.Chat;
import app.taproom.core.J;
import app.taproom.core.StClient;
import app.taproom.core.StException;
import app.taproom.core.Tags;

/** Changes a character: tags, picture and texts. Nothing is sent before Save. */
public class EditActivity extends Activity {
    private static final int PICTURE = 11, SHOWN = 30;
    private static final String[] TITLES = {"Backstory", "First message", "Personality", "Scenario", "Example messages"};
    private static final String[] NOTES = {"", "Used when you start a new chat. Chats you already have stay as they are.", "", "", ""};

    private String avatar, name;
    private LinearLayout form;
    private Flow chips;
    private EditText find;
    private final EditText[] texts = new EditText[Chat.PARTS.length];
    private ImageView picture;
    private ProgressBar progress;
    private TextView save, note, retry;
    /** The card as it was when it was opened. Null until it is here. */
    private JSONObject card;
    /** Tag names: on the character when it was opened, chosen now, all that exist, and those written in the card itself. */
    private List<String> before = new ArrayList<String>(), chosen = new ArrayList<String>(), all = new ArrayList<String>(), inCard = new ArrayList<String>();
    private File newPicture;
    /** The lorebook on the card and the chosen one. INSIDE stands for the one that the card itself brings. */
    private String bookBefore = "", book = "";
    private static final String INSIDE = "\u0000";
    private TextView bookView;
    private boolean busy;
    private Bundle kept;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        kept = state;
        avatar = getIntent().getStringExtra("avatar");
        name = getIntent().getStringExtra("name");
        LinearLayout page = Ui.column(this);
        LinearLayout top = Ui.row(this);
        top.setPadding(Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 12), Ui.dp(this, 4));
        ImageButton back = Ui.icon(this, R.drawable.ic_back, "Back", Ui.TEXT);
        back.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { onBackPressed(); } });
        top.addView(back);
        TextView title = Ui.title(this, "Edit " + name, 20);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        title.setPadding(Ui.dp(this, 4), 0, Ui.dp(this, 8), 0);
        top.addView(title, Ui.grow(Ui.WRAP));
        save = Ui.button(this, "Save", true);
        save.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { save(false); } });
        top.addView(save);
        page.addView(top);

        int side = Ui.dp(this, 20);
        LinearLayout all = Ui.column(this);
        all.setPadding(side, Ui.dp(this, 8), side, Ui.dp(this, 32));
        progress = new ProgressBar(this);
        LinearLayout.LayoutParams pp = Ui.size(Ui.WRAP, Ui.WRAP);
        pp.gravity = Gravity.CENTER_HORIZONTAL;
        pp.topMargin = Ui.dp(this, 24);
        all.addView(progress, pp);
        note = Ui.text(this, "", 15, Ui.ERROR);
        note.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        note.setVisibility(View.GONE);
        all.addView(note);
        retry = Ui.button(this, "Try again", false);
        retry.setVisibility(View.GONE);
        retry.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { load(); } });
        LinearLayout.LayoutParams rp = Ui.size(Ui.WRAP, Ui.WRAP);
        rp.topMargin = Ui.dp(this, 12);
        all.addView(retry, rp);

        form = Ui.column(this);
        form.setVisibility(View.GONE);
        all.addView(form);
        LinearLayout face = Ui.row(this);
        picture = Ui.picture(this, 84, 126, 12);
        Images.show(picture, Images.FULL, avatar);
        face.addView(picture);
        TextView change = Ui.button(this, "Change picture", false);
        change.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { choose(); } });
        LinearLayout.LayoutParams cp = Ui.size(Ui.WRAP, Ui.WRAP);
        cp.leftMargin = Ui.dp(this, 16);
        face.addView(change, cp);
        form.addView(face);

        heading("Tags", "Tap a tag to add or remove it. These are the tabs on the home screen.");
        chips = new Flow(this, Ui.dp(this, 8));
        form.addView(chips, Ui.size(Ui.FILL, Ui.WRAP));
        find = Ui.field(this, "Find a tag or type a new one", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        find.setSingleLine(true);
        find.setImeOptions(EditorInfo.IME_ACTION_DONE);
        find.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int x, int y, int z) { }
            @Override public void onTextChanged(CharSequence s, int x, int y, int z) { }
            @Override public void afterTextChanged(Editable e) { chips(); }
        });
        find.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int action, KeyEvent e) {
                if (e != null && e.getAction() != KeyEvent.ACTION_DOWN) return true;
                addTyped();
                return true;
            }
        });
        LinearLayout.LayoutParams fp = Ui.size(Ui.FILL, Ui.WRAP);
        fp.topMargin = Ui.dp(this, 12);
        form.addView(find, fp);

        heading("Lorebook", "");
        bookView = Ui.text(this, "", 16, Ui.TEXT);
        bookView.setGravity(Gravity.CENTER_VERTICAL);
        bookView.setMinHeight(Ui.dp(this, 48));
        bookView.setBackground(Ui.press(this, Ui.round(this, Ui.RAISED, 14), 14));
        bookView.setPadding(Ui.dp(this, 16), Ui.dp(this, 10), Ui.dp(this, 16), Ui.dp(this, 10));
        bookView.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { books(); } });
        form.addView(bookView, Ui.size(Ui.FILL, Ui.WRAP));

        for (int i = 0; i < texts.length; i++) {
            heading(TITLES[i], NOTES[i]);
            texts[i] = Ui.field(this, "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
            texts[i].setBackground(Ui.round(this, Ui.RAISED, 14));
            texts[i].setGravity(Gravity.TOP | Gravity.START);
            texts[i].setMinLines(i == 0 ? 6 : 3);
            texts[i].setContentDescription(TITLES[i]);
            // The whole text is laid out, so the page scrolls and not the box inside it.
            form.addView(texts[i], Ui.size(Ui.FILL, Ui.WRAP));
        }
        TextView rest = Ui.text(this, "To change the name, use Rename in SillyTavern. It also moves the chats and pictures that belong to the name.", 14, Ui.MUTED);
        rest.setPadding(0, Ui.dp(this, 20), 0, 0);
        form.addView(rest);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(all);
        page.addView(scroll, new LinearLayout.LayoutParams(Ui.FILL, 0, 1));
        setContentView(page);
        load();
    }

    private void heading(String s, String detail) {
        TextView t = Ui.title(this, s, 17);
        t.setPadding(0, Ui.dp(this, 22), 0, Ui.dp(this, detail.isEmpty() ? 8 : 2));
        form.addView(t);
        if (detail.isEmpty()) return;
        TextView d = Ui.text(this, detail, 14, Ui.MUTED);
        d.setPadding(0, 0, 0, Ui.dp(this, 10));
        form.addView(d);
    }

    private void busy(boolean on) {
        busy = on;
        progress.setVisibility(on ? View.VISIBLE : View.GONE);
        save.setEnabled(!on && card != null);
        save.setAlpha(save.isEnabled() ? 1 : 0.45f);
    }

    private void load() {
        busy(true);
        note.setVisibility(View.GONE);
        retry.setVisibility(View.GONE);
        final StClient client = App.client();
        App.IO.execute(new Runnable() {
            @Override public void run() {
                JSONObject c = null;
                Tags t = null;
                String failed = null;
                try {
                    c = Chat.character(client, avatar);
                    if (J.str(c, "name").isEmpty()) throw new StException("This character isn't on the server any more.");
                    t = Tags.load(client);
                } catch (IOException e) { failed = Ui.message(e); }
                final JSONObject got = c;
                final Tags tags = t;
                final String problem = failed;
                App.MAIN.post(new Runnable() {
                    @Override public void run() {
                        if (isDestroyed()) return;
                        if (problem == null) show(got, tags);
                        busy(false);
                        if (problem != null) { say(problem); retry.setVisibility(View.VISIBLE); }
                    }
                });
            }
        });
    }

    private void say(String s) { note.setText(s); note.setVisibility(View.VISIBLE); }

    private static String part(JSONObject c, int i) {
        JSONObject data = c.optJSONObject("data");
        String key = Chat.PARTS[i];
        // The box shows line ends the way Android counts them, and an untouched text must not look changed.
        return (data != null && data.has(key) ? J.str(data, key) : J.str(c, key)).replace("\r\n", "\n");
    }

    private void show(JSONObject c, Tags t) {
        card = c;
        before = t.of(avatar);
        chosen = new ArrayList<String>(before);
        all.clear();
        for (Tags.Tag x : t.all()) all.add(x.name);
        inCard = J.strings(J.arr(J.obj(c, "data"), "tags"));
        for (int i = 0; i < texts.length; i++) {
            String was = kept == null ? null : kept.getString("text" + i);
            texts[i].setText(was != null ? was : part(c, i));
        }
        bookBefore = book = J.str(J.obj(J.obj(c, "data"), "extensions"), "world");
        if (kept != null && kept.getString("book") != null) book = kept.getString("book");
        bookLine();
        if (kept != null && kept.getStringArrayList("tags") != null) chosen = kept.getStringArrayList("tags");
        kept = null;
        form.setVisibility(View.VISIBLE);
        chips();
    }

    // ---- Lorebook ----

    private void bookLine() {
        bookView.setText(book.equals(INSIDE) ? "The one in this card (set up when you save)" : !book.isEmpty() ? book : Chat.bookWaits(card) ? "None. This card brings its own. Tap to set it up." : "None");
        bookView.setContentDescription("Lorebook: " + bookView.getText());
    }

    private void books() {
        if (busy) return;
        final Picker p = new Picker(this, "Lorebook", book.isEmpty() ? "-none" : book, false, new Picker.Chosen() { @Override public void on(Picker.Option o) { book = o.value.equals("-none") ? "" : o.value; bookLine(); } }).show();
        Lorebooks.start(this, new Lorebooks.Work() {
            private List<String> names;
            @Override void run(StClient c) throws IOException { names = Books.list(c).names; }
            @Override void failed(String problem) { if (p.open()) p.fill(new ArrayList<Picker.Option>(), problem); }
            @Override void done() {
                if (!p.open()) return;
                List<Picker.Option> out = new ArrayList<Picker.Option>();
                if (Chat.bookWaits(card)) out.add(new Picker.Option(INSIDE, "The one in this card", "Becomes a lorebook of its own"));
                out.add(new Picker.Option("-none", "None", ""));
                for (String n : names) out.add(new Picker.Option(n, n, ""));
                p.fill(out, "");
            }
        });
    }

    // ---- Tags ----

    private static boolean has(List<String> list, String name) {
        for (String s : list) if (s.trim().equalsIgnoreCase(name.trim())) return true;
        return false;
    }

    private static void remove(List<String> list, String name) { for (int i = list.size() - 1; i >= 0; i--) if (list.get(i).trim().equalsIgnoreCase(name.trim())) list.remove(i); }

    private void chips() {
        if (card == null) return;
        chips.removeAllViews();
        String typed = find.getText().toString().trim(), q = typed.toLowerCase(Locale.getDefault());
        Collections.sort(chosen, String.CASE_INSENSITIVE_ORDER);
        for (String s : chosen) chip(s, s, true);
        List<String> more = new ArrayList<String>();
        for (String s : all) if (!has(chosen, s) && !has(more, s) && s.toLowerCase(Locale.getDefault()).contains(q)) more.add(s);
        // What the card's author wrote is offered too. SillyTavern doesn't use it as a tag by itself.
        for (String s : inCard) if (!s.trim().isEmpty() && !has(chosen, s) && !has(more, s) && s.toLowerCase(Locale.getDefault()).contains(q)) more.add(s.trim());
        if (!typed.isEmpty() && !has(chosen, typed) && !has(more, typed)) chip("Add “" + typed + "”", typed, false);
        for (int i = 0; i < Math.min(SHOWN, more.size()); i++) chip(more.get(i), more.get(i), false);
        if (more.size() > SHOWN) {
            TextView t = Ui.text(this, "and " + (more.size() - SHOWN) + " more. Type to find them.", 14, Ui.MUTED);
            t.setGravity(Gravity.CENTER_VERTICAL);
            t.setMinHeight(Ui.dp(this, 44));
            chips.addView(t);
        }
    }

    private void chip(String label, final String tag, final boolean on) {
        TextView t = Ui.text(this, on ? label + "  ✕" : "+  " + label, 15, on ? Ui.TEXT : Ui.MUTED);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(Ui.dp(this, 44));
        t.setBackground(Ui.press(this, Ui.round(this, on ? Ui.FILLED : Ui.RAISED, 22), 22));
        t.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), Ui.dp(this, 8));
        t.setContentDescription(on ? "Remove tag " + tag : "Add tag " + tag);
        t.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (busy) return;
                if (on) remove(chosen, tag); else chosen.add(tag);
                if (find.length() > 0) find.setText(""); else chips();
            }
        });
        chips.addView(t);
    }

    private void addTyped() {
        String typed = find.getText().toString().trim();
        if (typed.isEmpty()) { Ui.hideKeyboard(this); return; }
        if (!has(chosen, typed)) {
            // An existing tag keeps the way it is written.
            for (String s : all) if (s.trim().equalsIgnoreCase(typed)) typed = s;
            chosen.add(typed);
        }
        find.setText("");
    }

    // ---- Picture ----

    private void choose() {
        try { startActivityForResult(new Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE), PICTURE); } catch (ActivityNotFoundException e) { Toast.makeText(this, "This phone has no app for choosing pictures.", Toast.LENGTH_LONG).show(); }
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        final Uri from = data == null ? null : data.getData();
        if (code != PICTURE || result != RESULT_OK || from == null) { super.onActivityResult(code, result, data); return; }
        App.IO.execute(new Runnable() {
            @Override public void run() {
                File f = null;
                Bitmap b = null;
                try {
                    f = Photos.avatar(from);
                    BitmapFactory.Options o = new BitmapFactory.Options();
                    o.inSampleSize = 4;
                    if (f != null) b = BitmapFactory.decodeFile(f.getPath(), o);
                } catch (IOException ignored) { } catch (RuntimeException ignored) { } catch (OutOfMemoryError ignored) { }
                final File got = f;
                final Bitmap shown = b;
                App.MAIN.post(new Runnable() {
                    @Override public void run() {
                        if (isDestroyed() || shown == null) {
                            if (got != null) got.delete();
                            if (!isDestroyed()) Toast.makeText(EditActivity.this, "That picture couldn't be opened. Try another one.", Toast.LENGTH_LONG).show();
                            return;
                        }
                        if (newPicture != null) newPicture.delete();
                        newPicture = got;
                        picture.setImageBitmap(shown);
                    }
                });
            }
        });
    }

    // ---- Saving ----

    private List<String> added() { List<String> out = new ArrayList<String>(); for (String s : chosen) if (!has(before, s)) out.add(s); return out; }

    private List<String> removed() { List<String> out = new ArrayList<String>(); for (String s : before) if (!has(chosen, s)) out.add(s); return out; }

    private JSONObject edited() {
        JSONObject o = new JSONObject();
        for (int i = 0; i < texts.length; i++) { String now = texts[i].getText().toString(); if (!now.equals(part(card, i))) J.put(o, Chat.PARTS[i], now); }
        return o;
    }

    private boolean changed() { return card != null && (edited().length() > 0 || !added().isEmpty() || !removed().isEmpty() || newPicture != null || !book.equals(bookBefore)); }

    private void save(final boolean anyway) {
        if (busy || card == null) return;
        // A tag that was typed but not added yet is meant too.
        if (find.getText().toString().trim().length() > 0) addTyped();
        if (!changed()) { finish(); return; }
        Ui.hideKeyboard(this);
        note.setVisibility(View.GONE);
        busy(true);
        final StClient client = App.client();
        final JSONObject texts = edited(), old = card;
        final List<String> add = added(), remove = removed(), wanted = new ArrayList<String>(chosen);
        final File face = newPicture;
        final String world = book, worldBefore = bookBefore;
        App.IO.execute(new Runnable() {
            @Override public void run() {
                String failed = null;
                boolean clash = false, wrote = false, drawn = false, tagged = false;
                String linked = null;
                try {
                    if (texts.length() > 0 && !anyway) {
                        JSONObject now = Chat.character(client, avatar);
                        for (int i = 0; i < Chat.PARTS.length; i++) if (texts.has(Chat.PARTS[i]) && !part(now, i).equals(part(old, i))) clash = true;
                    }
                    if (!clash) {
                        if (texts.length() > 0) Chat.edit(client, avatar, texts);
                        wrote = true;
                        if (face != null) Chat.avatar(client, avatar, face, face.getName().endsWith(".png") ? "png" : "jpg");
                        drawn = true;
                        if (!world.equals(worldBefore)) { if (world.equals(INSIDE)) linked = Books.unpack(client, Chat.character(client, avatar)); else { Books.link(client, avatar, world); linked = world; } }
                        if (!add.isEmpty() || !remove.isEmpty()) Tags.change(client, avatar, add, remove);
                        tagged = true;
                        Images.note(Collections.singletonList(Chat.character(client, avatar)));
                    }
                } catch (IOException e) { if (!tagged) failed = Ui.message(e); }
                final String problem = failed, joined = linked;
                final boolean conflict = clash, text = wrote, image = drawn, tag = tagged;
                App.MAIN.post(new Runnable() {
                    @Override public void run() {
                        // Open chats still know the old card. The next time they open they read the new one.
                        if (text) for (String k : new ArrayList<String>(App.SESSIONS.keySet())) { Session s = App.SESSIONS.get(k); if (!s.busy && s.avatar.equals(avatar)) App.SESSIONS.remove(k); }
                        if (image && face != null) { face.delete(); newPicture = null; }
                        if (isDestroyed()) return;
                        busy(false);
                        // What is saved already counts as the new starting point, so a second try sends only the rest.
                        if (text) for (int i = 0; i < Chat.PARTS.length; i++) if (texts.has(Chat.PARTS[i])) { J.put(card, Chat.PARTS[i], J.str(texts, Chat.PARTS[i])); if (card.optJSONObject("data") != null) J.put(J.obj(card, "data"), Chat.PARTS[i], J.str(texts, Chat.PARTS[i])); }
                        if (tag) before = wanted;
                        if (joined != null) { bookBefore = book = joined; J.put(J.obj(J.obj(card, "data"), "extensions"), "world", joined); bookLine(); }
                        if (conflict) { clash(); return; }
                        if (problem != null) { say((text && texts.length() > 0 || image && face != null || joined != null ? "Only a part was saved. " : "Nothing was saved. ") + problem); note.getParent().requestChildFocus(note, note); return; }
                        Toast.makeText(EditActivity.this, name + " was saved.", Toast.LENGTH_SHORT).show();
                        finish();
                    }
                });
            }
        });
    }

    private void clash() {
        new AlertDialog.Builder(this).setMessage("Someone changed this character in SillyTavern while you were editing. Saving replaces that change with your text.")
                .setPositiveButton("Save mine", new DialogInterface.OnClickListener() { @Override public void onClick(DialogInterface d, int w) { save(true); } })
                .setNegativeButton("Keep editing", null).show();
    }

    @Override public void onBackPressed() {
        if (busy && card != null) return;
        if (!changed() && find.getText().toString().trim().isEmpty()) { super.onBackPressed(); return; }
        new AlertDialog.Builder(this).setMessage("Leave without saving your changes?")
                .setPositiveButton("Leave", new DialogInterface.OnClickListener() { @Override public void onClick(DialogInterface d, int w) { finish(); } })
                .setNegativeButton("Keep editing", null).show();
    }

    @Override protected void onSaveInstanceState(Bundle b) {
        super.onSaveInstanceState(b);
        if (card == null) { if (kept != null) b.putAll(kept); return; }
        // Android refuses very large amounts here. Only what was changed is kept.
        int size = 0;
        for (int i = 0; i < texts.length; i++) {
            String now = texts[i].getText().toString();
            if (now.equals(part(card, i)) || (size += now.length()) > 150000) continue;
            b.putString("text" + i, now);
        }
        b.putString("book", book);
        b.putStringArrayList("tags", new ArrayList<String>(chosen));
    }

    @Override protected void onDestroy() { super.onDestroy(); if (isFinishing() && !busy && newPicture != null) newPicture.delete(); }
}
