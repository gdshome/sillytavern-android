package app.taproom;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import app.taproom.core.J;

/** The author's note and the memory of a chat. */
final class Steering {
    private Steering() { }

    private static final String[] PLACES = {"In the chat, near the end", "After the main prompt", "Before the main prompt"};
    private static final int[] PLACE = {1, 0, 2};
    static final String[] ROLES = {"System", "You", "Character"};

    /** A line that shows a choice and opens a list when it is tapped. */
    static final class Choice {
        int at;
        final TextView view;

        Choice(final Activity a, final String title, final String[] names, int now, final Runnable changed) {
            at = Math.max(0, now);
            view = Ui.text(a, "", 15, Ui.TEXT);
            view.setGravity(Gravity.CENTER_VERTICAL);
            view.setMinHeight(Ui.dp(a, 48));
            view.setBackground(Ui.press(a, Ui.round(a, Ui.RAISED, 14), 14));
            view.setPadding(Ui.dp(a, 16), Ui.dp(a, 8), Ui.dp(a, 16), Ui.dp(a, 8));
            write(title, names);
            view.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    new AlertDialog.Builder(a).setTitle(title).setSingleChoiceItems(names, at, new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface d, int i) { at = i; write(title, names); d.dismiss(); if (changed != null) changed.run(); }
                    }).setNegativeButton("Close", null).show();
                }
            });
        }

        private void write(String title, String[] names) { view.setText(title + ": " + names[at]); }
    }

    static LinearLayout box(Activity a) {
        LinearLayout box = Ui.column(a);
        int side = Ui.dp(a, 20);
        box.setPadding(side, Ui.dp(a, 12), side, Ui.dp(a, 8));
        return box;
    }

    static View scroll(Activity a, View box) { ScrollView s = new ScrollView(a); s.addView(box); return s; }

    static void add(Activity a, LinearLayout to, View v) {
        LinearLayout.LayoutParams p = Ui.size(Ui.FILL, Ui.WRAP);
        p.bottomMargin = Ui.dp(a, 10);
        to.addView(v, p);
    }

    static EditText large(Activity a, String hint, String text, int lines) {
        EditText e = Ui.field(a, hint, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        e.setBackground(Ui.round(a, Ui.RAISED, 14));
        e.setGravity(Gravity.TOP | Gravity.START);
        e.setMinLines(lines);
        e.setText(text);
        return e;
    }

    /** A number with its label in front. */
    static EditText number(Activity a, LinearLayout to, String label, int now) {
        LinearLayout row = Ui.row(a);
        TextView t = Ui.text(a, label, 15, Ui.TEXT);
        t.setPadding(0, 0, Ui.dp(a, 12), 0);
        row.addView(t, Ui.grow(Ui.WRAP));
        EditText e = Ui.field(a, "", InputType.TYPE_CLASS_NUMBER);
        e.setText(String.valueOf(now));
        e.setContentDescription(label);
        e.setGravity(Gravity.CENTER);
        row.addView(e, Ui.size(Ui.dp(a, 84), Ui.WRAP));
        add(a, to, row);
        return e;
    }

    static int read(EditText e, int otherwise) { try { return Math.min(10000, Integer.parseInt(e.getText().toString().trim())); } catch (NumberFormatException x) { return otherwise; } }

    static void note(final Activity a, final Session s) {
        final JSONObject now = s.steer;
        LinearLayout box = box(a);
        add(a, box, Ui.text(a, "An instruction that goes along with your messages in this chat, such as the mood or what should happen next.", 14, Ui.MUTED));
        final EditText text = large(a, "For example: It's raining and " + s.name + " is in a hurry.", J.str(now, "note_prompt"), 4);
        add(a, box, text);
        int at = 0;
        for (int i = 0; i < PLACE.length; i++) if (PLACE[i] == J.integer(now, "note_position", 1)) at = i;
        final LinearLayout deep = Ui.column(a);
        final EditText depth = number(a, deep, "Messages below it", J.integer(now, "note_depth", 4));
        final Choice role = new Choice(a, "Written as", ROLES, J.integer(now, "note_role", 0), null);
        add(a, deep, role.view);
        final Choice[] place = new Choice[1];
        place[0] = new Choice(a, "Place", PLACES, at, new Runnable() { @Override public void run() { deep.setVisibility(place[0].at == 0 ? View.VISIBLE : View.GONE); } });
        deep.setVisibility(at == 0 ? View.VISIBLE : View.GONE);
        add(a, box, place[0].view);
        box.addView(deep);
        final EditText every = number(a, box, "Send it with every … message of yours (0 = never)", J.integer(now, "note_interval", 1));
        new AlertDialog.Builder(a).setTitle("Author's Note").setView(scroll(a, box)).setPositiveButton("Save", new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface d, int w) {
                if (s.busy) { Toast.makeText(a, "Wait for the reply, then save the note again.", Toast.LENGTH_LONG).show(); return; }
                s.note(J.of("note_prompt", text.getText().toString(), "note_position", PLACE[place[0].at], "note_depth", read(depth, 4), "note_interval", read(every, 1), "note_role", role.at));
            }
        }).setNegativeButton("Cancel", null).show();
    }

    static void memory(final Activity a, final Session s) {
        final JSONObject now = s.steer;
        final boolean on = J.bool(now, "memory_on", true);
        final String old = J.str(now, "memory");
        LinearLayout box = box(a);
        add(a, box, Ui.text(a, on ? "A summary of the story so far. The AI gets it with every message, so it still knows what happened when old messages no longer fit."
                : "The Summarize extension is switched off in SillyTavern, so the AI doesn't get this summary. Switch it on there first.", 14, on ? Ui.MUTED : Ui.ERROR));
        final EditText text = large(a, "No summary yet. Write one, or let the AI do it.", old, 5);
        add(a, box, text);
        final CheckBox auto = new CheckBox(a);
        auto.setText("Update it by itself about every " + J.integer(now, "memory_every", 10) + " messages");
        auto.setTextColor(Ui.TEXT);
        auto.setMinHeight(Ui.dp(a, 48));
        auto.setChecked(J.bool(now, "memory_auto", false));
        auto.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() { @Override public void onCheckedChanged(CompoundButton b, boolean yes) { App.notes().edit().putBoolean("memoryAuto", yes).apply(); s.steered(); } });
        if (on) {
            add(a, box, auto);
            add(a, box, Ui.text(a, "Each update is one more request to your AI service. This choice counts for all chats in Taproom.", 13, Ui.MUTED));
        }
        AlertDialog.Builder b = new AlertDialog.Builder(a).setTitle("Memory").setView(scroll(a, box)).setPositiveButton("Save", new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface d, int w) {
                String t = text.getText().toString().trim();
                if (t.equals(old.trim())) return;
                if (s.busy) Toast.makeText(a, "Wait for the reply, then save the summary again.", Toast.LENGTH_LONG).show(); else s.summary(t);
            }
        }).setNegativeButton("Cancel", null);
        if (on) b.setNeutralButton("Summarise now", new DialogInterface.OnClickListener() { @Override public void onClick(DialogInterface d, int w) { if (!s.busy) s.summarize(false); } });
        b.show();
    }
}
