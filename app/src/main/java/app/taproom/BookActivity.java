package app.taproom;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import app.taproom.core.Books;
import app.taproom.core.J;
import app.taproom.core.StClient;

/** One lorebook and its entries. */
public class BookActivity extends Activity {
    private String book;
    private List<JSONObject> all = new ArrayList<JSONObject>();
    private final List<JSONObject> shown = new ArrayList<JSONObject>();
    private final Rows rows = new Rows();
    private CheckBox everywhere;
    private EditText search;
    private TextView note, retry;
    private boolean setting;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        book = getIntent().getStringExtra("book");
        LinearLayout page = Ui.column(this), top = Ui.row(this);
        top.setPadding(Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4));
        ImageButton back = Ui.icon(this, R.drawable.ic_back, "Back", Ui.TEXT);
        back.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { finish(); } });
        top.addView(back);
        TextView title = Ui.title(this, book, 20);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        top.addView(title, Ui.grow(Ui.WRAP));
        ImageButton bin = Ui.icon(this, R.drawable.ic_delete, "Delete lorebook", Ui.TEXT);
        bin.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { remove(); } });
        top.addView(bin);
        page.addView(top);

        int side = Ui.dp(this, 20);
        LinearLayout head = Ui.column(this);
        head.setPadding(side, Ui.dp(this, 4), side, Ui.dp(this, 8));
        head.addView(Ui.text(this, "The AI gets an entry only when one of its keywords comes up in the chat. To use this book for one character, choose it on their edit screen.", 14, Ui.MUTED));
        everywhere = new CheckBox(this);
        everywhere.setText("Use in every chat");
        everywhere.setTextColor(Ui.TEXT);
        everywhere.setMinHeight(Ui.dp(this, 48));
        everywhere.setEnabled(false);
        everywhere.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { use(everywhere.isChecked()); } });
        head.addView(everywhere);
        search = Ui.field(this, "Search entries", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        search.setSingleLine(true);
        search.setVisibility(View.GONE);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int x, int y, int z) { }
            @Override public void onTextChanged(CharSequence s, int x, int y, int z) { }
            @Override public void afterTextChanged(Editable e) { filter(); }
        });
        head.addView(search, Ui.size(Ui.FILL, Ui.WRAP));
        note = Ui.text(this, "Loading…", 15, Ui.MUTED);
        note.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 6));
        note.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        head.addView(note);
        retry = Ui.button(this, "Try again", false);
        retry.setVisibility(View.GONE);
        retry.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { load(); } });
        head.addView(retry, Ui.size(Ui.WRAP, Ui.WRAP));
        page.addView(head);

        ListView list = new ListView(this);
        list.setDivider(null);
        list.setSelector(android.R.color.transparent);
        list.setAdapter(rows);
        page.addView(list, new LinearLayout.LayoutParams(Ui.FILL, 0, 1));
        TextView add = Ui.button(this, "Add entry", true);
        add.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { edit(null); } });
        LinearLayout.LayoutParams p = Ui.size(Ui.FILL, Ui.WRAP);
        p.setMargins(side, Ui.dp(this, 8), side, Ui.dp(this, 12));
        page.addView(add, p);
        setContentView(page);
    }

    @Override protected void onResume() { super.onResume(); load(); }

    private void load() {
        retry.setVisibility(View.GONE);
        Lorebooks.start(this, new Lorebooks.Work() {
            private List<JSONObject> got;
            private boolean on;
            @Override void run(StClient c) throws IOException { got = Books.entries(c, book); on = Books.list(c).everywhere.contains(book); }
            @Override void failed(String problem) { note.setText(problem); note.setVisibility(View.VISIBLE); retry.setVisibility(View.VISIBLE); }
            @Override void done() {
                all = got;
                if (!setting) { everywhere.setChecked(on); everywhere.setEnabled(true); }
                search.setVisibility(all.size() > 8 || search.length() > 0 ? View.VISIBLE : View.GONE);
                filter();
            }
        });
    }

    private void filter() {
        String q = search.getText().toString().trim().toLowerCase(Locale.getDefault());
        shown.clear();
        for (JSONObject e : all) if ((J.str(e, "comment") + "\n" + keys(e) + "\n" + J.str(e, "content")).toLowerCase(Locale.getDefault()).contains(q)) shown.add(e);
        note.setText(all.isEmpty() ? "No entries yet." : shown.isEmpty() ? "Nothing found." : all.size() == 1 ? "1 entry" : all.size() + " entries");
        rows.notifyDataSetChanged();
    }

    static String keys(JSONObject e) { return TextUtils.join(", ", J.strings(J.arr(e, "key"))); }

    private void use(final boolean on) {
        setting = true;
        everywhere.setEnabled(false);
        Lorebooks.start(this, new Lorebooks.Work() {
            @Override void run(StClient c) throws IOException { Books.everywhere(c, book, on); }
            @Override void done() { setting = false; everywhere.setEnabled(true); }
            @Override void failed(String problem) { super.failed(problem); setting = false; everywhere.setChecked(!on); everywhere.setEnabled(true); }
        });
    }

    private void remove() {
        new AlertDialog.Builder(this).setMessage("Delete the lorebook “" + book + "” and all its entries? Characters that use it go on without it. This can't be undone.")
                .setPositiveButton("Delete", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        Lorebooks.start(BookActivity.this, new Lorebooks.Work() {
                            @Override void run(StClient c) throws IOException { Books.delete(c, book); }
                            @Override void done() { finish(); }
                        });
                    }
                }).setNegativeButton("Cancel", null).show();
    }

    private void edit(JSONObject e) { startActivity(new Intent(this, EntryActivity.class).putExtra("book", book).putExtra("uid", e == null ? -1 : J.integer(e, "uid", -1))); }

    private final class Rows extends BaseAdapter {
        @Override public int getCount() { return shown.size(); }

        @Override public Object getItem(int i) { return shown.get(i); }

        @Override public long getItemId(int i) { return i; }

        @Override public View getView(int i, View old, ViewGroup parent) {
            final BookActivity c = BookActivity.this;
            final JSONObject e = shown.get(i);
            LinearLayout outer = Ui.row(c), row = Ui.row(c);
            outer.setPadding(Ui.dp(c, 16), Ui.dp(c, 4), Ui.dp(c, 16), Ui.dp(c, 4));
            row.setPadding(Ui.dp(c, 14), Ui.dp(c, 8), Ui.dp(c, 6), Ui.dp(c, 8));
            row.setBackground(Ui.press(c, Ui.round(c, Ui.RAISED, 12), 12));
            final boolean on = !J.bool(e, "disable", false);
            final String name = title(e);
            LinearLayout words = Ui.column(c);
            TextView t = Ui.text(c, name, 16, on ? Ui.TEXT : Ui.MUTED), k = Ui.text(c, J.bool(e, "constant", false) ? "Always sent" : keys(e).isEmpty() ? "No keywords, so it is never sent" : keys(e), 13, Ui.ACCENT), x = Ui.text(c, J.str(e, "content").trim(), 13, Ui.MUTED);
            for (TextView v : new TextView[]{t, k}) { v.setSingleLine(true); v.setEllipsize(TextUtils.TruncateAt.END); words.addView(v); }
            x.setMaxLines(2);
            x.setEllipsize(TextUtils.TruncateAt.END);
            words.addView(x);
            row.addView(words, Ui.grow(Ui.WRAP));
            CheckBox box = new CheckBox(c);
            box.setChecked(on);
            box.setMinHeight(Ui.dp(c, 48));
            box.setMinWidth(Ui.dp(c, 48));
            box.setGravity(Gravity.CENTER);
            box.setContentDescription("Use “" + name + "”");
            box.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    J.put(e, "disable", on);
                    rows.notifyDataSetChanged();
                    Lorebooks.start(c, new Lorebooks.Work() {
                        @Override void run(StClient cl) throws IOException { Books.put(cl, book, J.integer(e, "uid", -2), J.of("disable", on)); }
                        @Override void failed(String problem) { super.failed(problem); load(); }
                    });
                }
            });
            row.addView(box);
            row.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { edit(e); } });
            outer.addView(row, Ui.grow(Ui.WRAP));
            return outer;
        }
    }

    static String title(JSONObject e) { String s = J.str(e, "comment").trim(); return s.isEmpty() ? keys(e).isEmpty() ? "Untitled" : keys(e) : s; }
}
