package app.taproom;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** A dialog with a list to choose from. Long lists get a search box, and models can also be typed. */
final class Picker {
    static final class Option {
        final String value, title, detail;
        /** A colour to show next to the title, or 0. */
        int color;

        Option(String value, String title, String detail) { this.value = value; this.title = title; this.detail = detail; }
    }

    interface Chosen { void on(Option o); }

    private final Activity activity;
    private final List<Option> all = new ArrayList<Option>(), shown = new ArrayList<Option>();
    private final EditText search;
    private final TextView note;
    private final boolean typed;
    private final AlertDialog dialog;
    private final String current;
    private Chosen more;

    Picker(final Activity a, String title, String current, boolean typed, final Chosen chosen) {
        activity = a;
        this.current = current;
        this.typed = typed;
        LinearLayout box = Ui.column(a);
        box.setPadding(0, Ui.dp(a, 8), 0, 0);
        search = Ui.field(a, typed ? "Search or type a name" : "Search", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        search.setSingleLine(true);
        search.setVisibility(View.GONE);
        LinearLayout.LayoutParams sp = Ui.size(Ui.FILL, Ui.WRAP);
        sp.setMargins(Ui.dp(a, 20), Ui.dp(a, 4), Ui.dp(a, 20), Ui.dp(a, 4));
        box.addView(search, sp);
        note = Ui.text(a, "Loading…", 14, Ui.MUTED);
        note.setPadding(Ui.dp(a, 24), Ui.dp(a, 8), Ui.dp(a, 24), Ui.dp(a, 8));
        box.addView(note);
        ListView list = new ListView(a);
        list.setDivider(null);
        list.setAdapter(rows);
        box.addView(list, new LinearLayout.LayoutParams(Ui.FILL, Ui.WRAP, 1));
        dialog = new AlertDialog.Builder(a).setTitle(title).setView(box).setNegativeButton("Close", (DialogInterface.OnClickListener) null).create();
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override public void onItemClick(AdapterView<?> p, View v, int i, long id) { if (i < shown.size()) { Option o = shown.get(i); dialog.dismiss(); chosen.on(o); } }
        });
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int x, int y, int z) { }
            @Override public void onTextChanged(CharSequence s, int x, int y, int z) { }
            @Override public void afterTextChanged(Editable e) { filter(); }
        });
    }

    /** Gives every row a menu button. */
    Picker withMenu(Chosen more) { this.more = more; return this; }

    Picker show() { dialog.show(); return this; }

    void close() { dialog.dismiss(); }

    boolean open() { return dialog.isShowing() && !activity.isDestroyed(); }

    void fill(List<Option> options, String message) {
        all.clear();
        all.addAll(options);
        note.setText(message);
        note.setVisibility(message.isEmpty() ? View.GONE : View.VISIBLE);
        search.setVisibility(typed || all.size() > 12 ? View.VISIBLE : View.GONE);
        filter();
    }

    private void filter() {
        String text = search.getText().toString().trim(), q = text.toLowerCase(Locale.getDefault());
        shown.clear();
        boolean exact = false;
        for (Option o : all) {
            if (o.value.equals(text)) exact = true;
            if (q.isEmpty() || (o.title + "\n" + o.detail + (typed ? "\n" + o.value : "")).toLowerCase(Locale.getDefault()).contains(q)) shown.add(o);
        }
        if (typed && !text.isEmpty() && !exact) shown.add(new Option(text, "Use “" + text + "”", ""));
        rows.notifyDataSetChanged();
    }

    private final BaseAdapter rows = new BaseAdapter() {
        @Override public int getCount() { return shown.size(); }

        @Override public Object getItem(int i) { return shown.get(i); }

        @Override public long getItemId(int i) { return i; }

        @Override public View getView(int i, View old, ViewGroup parent) {
            final Option o = shown.get(i);
            LinearLayout row = Ui.row(activity);
            row.setPadding(Ui.dp(activity, 24), 0, Ui.dp(activity, 8), 0);
            row.setMinimumHeight(Ui.dp(activity, 52));
            // A button inside a row would otherwise take the row's own taps away.
            row.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
            LinearLayout words = Ui.column(activity);
            words.setPadding(0, Ui.dp(activity, 8), Ui.dp(activity, 8), Ui.dp(activity, 8));
            boolean on = o.value.equals(current);
            TextView title = Ui.text(activity, (on ? "✓  " : "") + o.title, 16, on ? Ui.ACCENT : Ui.TEXT);
            words.addView(title);
            if (!o.detail.isEmpty()) {
                TextView d = Ui.text(activity, o.detail, 13, Ui.MUTED);
                d.setMaxLines(2);
                d.setEllipsize(TextUtils.TruncateAt.END);
                words.addView(d);
            }
            if (o.color != 0) {
                View dot = new View(activity);
                android.graphics.drawable.GradientDrawable d = (android.graphics.drawable.GradientDrawable) Ui.round(activity, o.color, 14);
                d.setStroke(Ui.dp(activity, 1), 0x66FFFFFF);
                dot.setBackground(d);
                LinearLayout.LayoutParams dp = Ui.size(Ui.dp(activity, 28), Ui.dp(activity, 28));
                dp.rightMargin = Ui.dp(activity, 16);
                row.addView(dot, dp);
            }
            row.addView(words, Ui.grow(Ui.WRAP));
            if (more != null) {
                ImageButton b = Ui.icon(activity, R.drawable.ic_more, "Options for " + o.title, Ui.MUTED);
                b.setFocusable(false);
                b.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { more.on(o); } });
                row.addView(b);
            }
            return row;
        }
    };
}
