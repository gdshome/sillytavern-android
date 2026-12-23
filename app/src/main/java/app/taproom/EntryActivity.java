package app.taproom;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.os.Bundle;
import android.text.InputType;
import android.text.TextUtils;
import android.view.View;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import app.taproom.core.Books;
import app.taproom.core.J;
import app.taproom.core.StClient;
import app.taproom.core.StException;

/** One lorebook entry. Values without a field here stay as they are. */
public class EntryActivity extends Activity {
    private static final String[] PLACES = {"Before the character's backstory", "After the character's backstory", "In the chat, near the end", "With the Author's Note, before it", "With the Author's Note, after it", "Before the example messages", "After the example messages"};
    private static final int[] PLACE = {0, 1, 4, 2, 3, 5, 6};

    private String book;
    private int uid;
    private LinearLayout form;
    private TextView note, save, retry;
    private EditText title, keys, more, content, depth, order;
    private CheckBox always;
    private Steering.Choice place;
    private String before;
    private boolean busy, odd;

    @Override protected void onCreate(final Bundle state) {
        super.onCreate(state);
        book = getIntent().getStringExtra("book");
        uid = getIntent().getIntExtra("uid", -1);
        LinearLayout page = Ui.column(this), top = Ui.row(this);
        top.setPadding(Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 12), Ui.dp(this, 4));
        ImageButton back = Ui.icon(this, R.drawable.ic_back, "Back", Ui.TEXT);
        back.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { onBackPressed(); } });
        top.addView(back);
        top.addView(Ui.title(this, uid < 0 ? "New entry" : "Edit entry", 20), Ui.grow(Ui.WRAP));
        if (uid >= 0) {
            ImageButton bin = Ui.icon(this, R.drawable.ic_delete, "Delete entry", Ui.TEXT);
            bin.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { remove(); } });
            top.addView(bin);
        }
        save = Ui.button(this, "Save", true);
        save.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { save(); } });
        top.addView(save);
        page.addView(top);
        LinearLayout all = Steering.box(this);
        note = Ui.text(this, "Loading…", 15, Ui.MUTED);
        note.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        all.addView(note);
        retry = Ui.button(this, "Try again", false);
        retry.setVisibility(View.GONE);
        retry.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { load(state); } });
        all.addView(retry, Ui.size(Ui.WRAP, Ui.WRAP));
        form = Ui.column(this);
        form.setVisibility(View.GONE);
        all.addView(form);
        page.addView(Steering.scroll(this, all), new LinearLayout.LayoutParams(Ui.FILL, 0, 1));
        setContentView(page);
        ready(false);
        load(state);
    }

    private void ready(boolean on) { busy = !on; save.setEnabled(on); save.setAlpha(on ? 1 : 0.45f); }

    private void load(final Bundle state) {
        if (uid < 0) { show(new JSONObject(), state); return; }
        note.setText("Loading…");
        note.setVisibility(View.VISIBLE);
        retry.setVisibility(View.GONE);
        Lorebooks.start(this, new Lorebooks.Work() {
            private JSONObject got;
            @Override void run(StClient c) throws IOException {
                for (JSONObject e : Books.entries(c, book)) if (J.integer(e, "uid", -1) == uid) got = e;
                if (got == null) throw new StException("This entry isn't in the lorebook any more.");
            }
            @Override void done() { show(got, state); }
            @Override void failed(String problem) { note.setText(problem); retry.setVisibility(View.VISIBLE); }
        });
    }

    private void label(String s, String detail) {
        TextView t = Ui.title(this, s, 16);
        t.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, detail.isEmpty() ? 6 : 0));
        form.addView(t);
        if (detail.isEmpty()) return;
        TextView d = Ui.text(this, detail, 13, Ui.MUTED);
        d.setPadding(0, 0, 0, Ui.dp(this, 6));
        form.addView(d);
    }

    private EditText line(String hint, String text) {
        EditText e = Ui.field(this, hint, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        e.setText(text);
        Steering.add(this, form, e);
        return e;
    }

    private void show(JSONObject e, Bundle state) {
        form.removeAllViews();
        label("Title", "Only for you. The AI doesn't see it.");
        title = line("", J.str(e, "comment"));
        label("Text", "What the AI should know");
        content = Steering.large(this, "", J.str(e, "content").replace("\r\n", "\n"), 6);
        Steering.add(this, form, content);
        label("Keywords", "Separate them with commas. The entry is sent when one of them comes up in the chat.");
        keys = line("harbour, boat", BookActivity.keys(e));
        // A comma inside a search pattern would be cut apart here, so such keywords are left alone.
        odd = false;
        List<String> known = new ArrayList<String>(J.strings(J.arr(e, "key")));
        known.addAll(J.strings(J.arr(e, "keysecondary")));
        for (String k : known) if (k.contains(",")) odd = true;
        label("Also needs", "Optional. The entry then waits for one of these words too.");
        more = line("", TextUtils.join(", ", J.strings(J.arr(e, "keysecondary"))));
        if (odd) {
            keys.setEnabled(false);
            more.setEnabled(false);
            Steering.add(this, form, Ui.text(this, "These keywords use patterns with commas. Change them in SillyTavern's web page.", 13, Ui.MUTED));
        }
        always = new CheckBox(this);
        always.setText("Always send it, whatever is said");
        always.setTextColor(Ui.TEXT);
        always.setMinHeight(Ui.dp(this, 48));
        always.setChecked(J.bool(e, "constant", false));
        Steering.add(this, form, always);
        int at = 0, now = J.integer(e, "position", 0);
        String[] names = PLACES;
        for (int i = 0; i < PLACE.length; i++) if (PLACE[i] == now) at = i;
        if (now > 6) { names = java.util.Arrays.copyOf(PLACES, PLACES.length + 1); at = PLACES.length; names[at] = "Outlet (set in SillyTavern)"; }
        final LinearLayout deep = Ui.column(this);
        final Steering.Choice[] c = new Steering.Choice[1];
        c[0] = new Steering.Choice(this, "Place", names, at, new Runnable() { @Override public void run() { deep.setVisibility(c[0].at == 2 ? View.VISIBLE : View.GONE); } });
        place = c[0];
        Steering.add(this, form, place.view);
        depth = Steering.number(this, deep, "Messages below it", J.integer(e, "depth", 4));
        deep.setVisibility(at == 2 ? View.VISIBLE : View.GONE);
        form.addView(deep);
        order = Steering.number(this, form, "Order (higher comes later and is kept first when space is short)", J.integer(e, "order", 100));
        before = values().toString();
        if (state != null && state.containsKey("title")) {
            title.setText(state.getString("title"));
            content.setText(state.getString("content"));
            if (!odd) { keys.setText(state.getString("keys")); more.setText(state.getString("more")); }
            always.setChecked(state.getBoolean("always"));
        }
        note.setVisibility(View.GONE);
        form.setVisibility(View.VISIBLE);
        ready(true);
    }

    @Override protected void onSaveInstanceState(Bundle b) {
        super.onSaveInstanceState(b);
        if (before == null || content.length() > 150000) return;
        b.putString("title", title.getText().toString());
        b.putString("content", content.getText().toString());
        b.putString("keys", keys.getText().toString());
        b.putString("more", more.getText().toString());
        b.putBoolean("always", always.isChecked());
    }

    private static JSONArray list(EditText e) {
        JSONArray out = new JSONArray();
        for (String s : e.getText().toString().split("[,\n]")) if (!s.trim().isEmpty()) out.put(s.trim());
        return out;
    }

    private JSONObject values() {
        String t = title.getText().toString().trim();
        JSONObject o = J.of("comment", t, "content", content.getText().toString(), "constant", always.isChecked(), "order", Steering.read(order, 100));
        if (!t.isEmpty()) J.put(o, "addMemo", true);
        if (!odd) {
            J.put(o, "key", list(keys));
            J.put(o, "keysecondary", list(more));
            if (J.arr(o, "keysecondary").length() > 0) J.put(o, "selective", true);
        }
        if (place.at < PLACE.length) J.put(o, "position", PLACE[place.at]);
        if (place.at == 2) J.put(o, "depth", Steering.read(depth, 4));
        return o;
    }

    private void save() {
        if (busy) return;
        final JSONObject now = values();
        if (now.toString().equals(before)) { finish(); return; }
        if (uid < 0 && content.getText().toString().trim().isEmpty()) { note.setText("Write a text first."); note.setVisibility(View.VISIBLE); return; }
        // Only what was changed is sent, so a change made elsewhere to another value stays.
        if (uid >= 0) try { JSONObject old = new JSONObject(before); for (String k : J.names(old)) if (String.valueOf(old.opt(k)).equals(String.valueOf(now.opt(k)))) now.remove(k); } catch (org.json.JSONException ignored) { }
        ready(false);
        Ui.hideKeyboard(this);
        Lorebooks.start(this, new Lorebooks.Work() {
            @Override void run(StClient c) throws IOException { Books.put(c, book, uid, now); }
            @Override void done() { finish(); }
            @Override void failed(String problem) { ready(true); note.setText("The entry wasn't saved. " + problem); note.setVisibility(View.VISIBLE); note.getParent().requestChildFocus(note, note); }
        });
    }

    private void remove() {
        new AlertDialog.Builder(this).setMessage("Delete this entry? This can't be undone.").setPositiveButton("Delete", new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface d, int w) {
                Lorebooks.start(EntryActivity.this, new Lorebooks.Work() {
                    @Override void run(StClient c) throws IOException { Books.remove(c, book, uid); }
                    @Override void done() { finish(); }
                });
            }
        }).setNegativeButton("Cancel", null).show();
    }

    @Override public void onBackPressed() {
        if (before == null || values().toString().equals(before)) { super.onBackPressed(); return; }
        new AlertDialog.Builder(this).setMessage("Leave without saving your changes?").setPositiveButton("Leave", new DialogInterface.OnClickListener() { @Override public void onClick(DialogInterface d, int w) { finish(); } })
                .setNegativeButton("Keep editing", null).show();
    }
}
