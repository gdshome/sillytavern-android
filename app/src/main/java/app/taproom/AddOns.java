package app.taproom;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.pm.PackageManager;
import android.os.Build;
import android.text.InputType;
import android.view.View;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.TimeZone;

import app.taproom.core.Extras;
import app.taproom.core.J;
import app.taproom.core.StClient;

/** Dialogs for the add-on plugins: reward notes, and characters that write first. */
final class AddOns {
    interface Bring { void on(String text); }

    interface Got { void on(JSONObject o); }

    private AddOns() { }

    // ---- Reward notes ----

    /** The notes of a character. Locked ones only show their price. */
    static void notes(final Activity a, final String name, final String user, JSONObject notes, final Bring bring) {
        final List<JSONObject> all = Extras.list(notes);
        final int points = J.integer(notes, "points", 0);
        if (all.isEmpty()) { new AlertDialog.Builder(a).setTitle("Notes from " + name).setMessage("There are no notes from " + name + " yet.").setPositiveButton("OK", null).show(); return; }
        List<String> rows = new ArrayList<String>();
        for (JSONObject n : all) {
            int cost = J.integer(n, "cost", 0);
            rows.add(J.bool(n, "open", false) ? title(n) : "Locked. " + cost + " points, " + (cost - points) + " to go");
        }
        new AlertDialog.Builder(a).setTitle(Extras.open(notes) + " of " + all.size() + " notes from " + name).setItems(rows.toArray(new String[0]), new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface d, int at) {
                JSONObject n = all.get(at);
                if (!J.bool(n, "open", false)) { Toast.makeText(a, "Keep chatting with " + name + " to unlock this note.", Toast.LENGTH_SHORT).show(); return; }
                final String text = J.str(n, "text").replaceAll("(?i)\\{\\{char\\}\\}", java.util.regex.Matcher.quoteReplacement(name)).replaceAll("(?i)\\{\\{user\\}\\}", java.util.regex.Matcher.quoteReplacement(user));
                TextView t = Ui.text(a, "", Appearance.textSize(), Ui.TEXT);
                t.setText(Rich.format(text));
                t.setTextIsSelectable(true);
                t.setLineSpacing(0, 1.15f);
                t.setPadding(Ui.dp(a, 24), Ui.dp(a, 12), Ui.dp(a, 24), Ui.dp(a, 12));
                ScrollView s = new ScrollView(a);
                s.addView(t);
                new AlertDialog.Builder(a).setTitle(title(n)).setView(s).setPositiveButton("Add to chat", new DialogInterface.OnClickListener() { @Override public void onClick(DialogInterface d, int w) { bring.on(text); } }).setNegativeButton("Close", null).show();
            }
        }).setNegativeButton("Close", null).show();
    }

    private static String title(JSONObject n) { return J.str(n, "title").isEmpty() ? "Note for " + J.integer(n, "cost", 0) + " points" : J.str(n, "title"); }

    /** Reads the notes first. For the menu in a chat. */
    static void notes(final Activity a, final Session s) {
        final StClient client = App.client();
        ask(a, new Ask() { @Override public JSONObject get() throws IOException { return Extras.notes(client, s.avatar); } }, new Got() {
            @Override public void on(JSONObject o) {
                if (o == null) { Toast.makeText(a, "This server doesn't have the Character Reward Notes plugin.", Toast.LENGTH_LONG).show(); return; }
                notes(a, s.name, s.user(), o, new Bring() { @Override public void on(String text) { s.bring(text); } });
            }
        });
    }

    private interface Ask { JSONObject get() throws IOException; }

    private static void ask(final Activity a, final Ask ask, final Got done) {
        App.IO.execute(new Runnable() {
            @Override public void run() {
                JSONObject o = null;
                String failed = null;
                try { o = ask.get(); } catch (IOException e) { failed = Ui.message(e); } catch (RuntimeException e) { failed = "Something went wrong in the app: " + e; }
                final JSONObject got = o;
                final String problem = failed;
                App.MAIN.post(new Runnable() {
                    @Override public void run() {
                        if (a.isDestroyed() || a.isFinishing()) return;
                        if (problem != null) Toast.makeText(a, problem, Toast.LENGTH_LONG).show(); else done.on(got);
                    }
                });
            }
        });
    }

    // ---- Characters that write first ----

    private static final String[] HOW_OFTEN = {"never", "sometimes", "always"}, WORDS = {"Never", "Sometimes", "Always"};

    static void messages(final Activity a, final String avatar, final String name, final JSONObject now, final Runnable done) {
        JSONObject wish = J.obj(now, "wish");
        JSONArray hours = J.arr(wish, "hours"), quiet = J.arr(now, "quiet");
        LinearLayout box = Ui.column(a);
        box.setPadding(Ui.dp(a, 24), Ui.dp(a, 8), Ui.dp(a, 24), 0);
        String trouble = J.str(now, "trouble");
        if (!trouble.isEmpty()) box.addView(Ui.text(a, trouble, 14, Ui.ERROR));
        final CheckBox on = new CheckBox(a);
        on.setText(name + " may write to me first");
        on.setTextColor(Ui.TEXT);
        on.setTextSize(16);
        on.setMinHeight(Ui.dp(a, 48));
        on.setChecked(J.bool(wish, "on", false));
        box.addView(on);
        final EditText min = number(a, Extras.hours(hours.optDouble(0, 6)), true), max = number(a, Extras.hours(hours.optDouble(1, 24)), true), from = number(a, String.valueOf(quiet.optInt(0, 23)), false), to = number(a, String.valueOf(quiet.optInt(1, 8)), false);
        pair(a, box, "Hours without a message", min, "to", max);
        pair(a, box, "Never between, for all characters (0 to 23 o'clock)", from, "and", to);
        final int[] often = {0};
        for (int i = 0; i < HOW_OFTEN.length; i++) if (HOW_OFTEN[i].equals(J.str(wish, "pictures"))) often[0] = i;
        // Older versions of the plugin don't know pictures.
        final boolean pictures = wish.has("pictures");
        if (pictures) {
            final TextView p = Ui.button(a, "Pictures with a message: " + WORDS[often[0]], false);
            p.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { often[0] = (often[0] + 1) % WORDS.length; p.setText("Pictures with a message: " + WORDS[often[0]]); } });
            LinearLayout.LayoutParams l = Ui.size(Ui.FILL, Ui.WRAP);
            l.topMargin = Ui.dp(a, 14);
            box.addView(p, l);
            String no = J.str(now, "pictureTrouble");
            TextView t = Ui.text(a, no.isEmpty() ? "Pictures use your Image Generation settings in SillyTavern." : "No pictures now. " + no, 13, Ui.MUTED);
            t.setPadding(0, Ui.dp(a, 6), 0, 0);
            box.addView(t);
        }
        ScrollView s = new ScrollView(a);
        s.addView(box);
        final AlertDialog d = new AlertDialog.Builder(a).setTitle("Messages from " + name).setView(s).setPositiveButton("Save", null).setNegativeButton("Cancel", null).create();
        d.show();
        // Set by hand, so that the dialog stays open when something is wrong.
        d.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(final View v) {
                final JSONObject o;
                try {
                    double least = Double.parseDouble(text(min)), most = Double.parseDouble(text(max));
                    int start = Integer.parseInt(text(from)), end = Integer.parseInt(text(to));
                    if (least < 0.25 || most < least || most > 1440) { Toast.makeText(a, "The first number of hours has to be at least 0.25 and not above the second.", Toast.LENGTH_LONG).show(); return; }
                    if (start > 23 || end > 23) { Toast.makeText(a, "Quiet hours go from 0 to 23.", Toast.LENGTH_LONG).show(); return; }
                    o = J.of("avatar", avatar, "on", on.isChecked(), "hours", new JSONArray().put(least).put(most), "quiet", new JSONArray().put(start).put(end), "timeZone", TimeZone.getDefault().getID());
                } catch (NumberFormatException e) { Toast.makeText(a, "Fill in all the hours as numbers.", Toast.LENGTH_LONG).show(); return; } catch (JSONException e) { return; }
                if (pictures) J.put(o, "pictures", HOW_OFTEN[often[0]]);
                v.setEnabled(false);
                final StClient client = App.client();
                App.IO.execute(new Runnable() {
                    @Override public void run() {
                        String failed = null;
                        try { Extras.saveMessages(client, o); } catch (IOException e) { failed = Ui.message(e); } catch (RuntimeException e) { failed = "Something went wrong in the app: " + e; }
                        final String problem = failed;
                        App.MAIN.post(new Runnable() {
                            @Override public void run() {
                                if (a.isDestroyed()) return;
                                v.setEnabled(true);
                                if (problem != null) { Toast.makeText(a, problem, Toast.LENGTH_LONG).show(); return; }
                                d.dismiss();
                                if (on.isChecked() && Notices.allowed(avatar)) askToNotify(a);
                                done.run();
                            }
                        });
                    }
                });
            }
        });
    }

    private static String text(EditText e) { return e.getText().toString().trim().replace(',', '.'); }

    private static EditText number(Context c, String value, boolean decimal) {
        EditText e = Ui.field(c, "", InputType.TYPE_CLASS_NUMBER | (decimal ? InputType.TYPE_NUMBER_FLAG_DECIMAL : 0));
        e.setText(value);
        return e;
    }

    private static void pair(Context c, LinearLayout box, String label, EditText a, String between, EditText b) {
        TextView t = Ui.text(c, label, 14, Ui.MUTED);
        t.setPadding(0, Ui.dp(c, 12), 0, Ui.dp(c, 6));
        box.addView(t);
        LinearLayout row = Ui.row(c);
        row.addView(a, Ui.grow(Ui.WRAP));
        TextView m = Ui.text(c, between, 15, Ui.TEXT);
        m.setPadding(Ui.dp(c, 12), 0, Ui.dp(c, 12), 0);
        row.addView(m);
        row.addView(b, Ui.grow(Ui.WRAP));
        a.setContentDescription(label + ", first");
        b.setContentDescription(label + ", second");
        box.addView(row);
    }

    /** Without leave the messages still arrive, but nothing tells about them. */
    private static void askToNotify(Activity a) {
        String p = "android.permission.POST_NOTIFICATIONS";
        if (Build.VERSION.SDK_INT < 33 || a.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED) return;
        App.notes().edit().putBoolean("askedToNotify", true).apply();
        a.requestPermissions(new String[]{p}, 2);
    }
}
