package app.taproom;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.view.View;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONException;
import org.json.JSONObject;

import app.taproom.core.J;
import app.taproom.core.Length;

/** The message length that the person chose for a character. Kept on this phone, for each server and account. */
final class Lengths {
    /** The slider goes from short to long, with "no limit" at its right end. */
    private static final int[] ORDER = {1, 2, 3, 4, 0};

    private Lengths() { }

    private static String key() { return "lengths:" + App.vault().get("address") + "|" + App.vault().get("account"); }

    private static JSONObject all() {
        try { return new JSONObject(App.notes().getString(key(), "{}")); } catch (JSONException e) { return new JSONObject(); }
    }

    static int level(String avatar) { int l = J.integer(J.obj(all(), avatar), "level", 0); return l < 0 || l >= Length.NAMES.length ? 0 : l; }

    /** Whether a reply that runs on anyway is ended. */
    static boolean stops(String avatar) { return J.bool(J.obj(all(), avatar), "stop", true); }

    static void open(final Activity a, final String avatar, final String name) {
        LinearLayout box = Steering.box(a);
        Steering.add(a, box, Ui.text(a, "How long " + name + "'s messages may be, in all chats with " + name + ".", 14, Ui.MUTED));
        final TextView now = Ui.title(a, "", 20), about = Ui.text(a, "", 14, Ui.MUTED);
        now.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        box.addView(now);
        Steering.add(a, box, about);
        final SeekBar bar = new SeekBar(a);
        bar.setMax(ORDER.length - 1);
        bar.setContentDescription("Message length");
        bar.setMinimumHeight(Ui.dp(a, 48));
        int level = level(avatar), at = ORDER.length - 1;
        for (int i = 0; i < ORDER.length; i++) if (ORDER[i] == level) at = i;
        Steering.add(a, box, bar);
        final CheckBox stop = new CheckBox(a);
        stop.setText("End messages that still run on, after a full sentence");
        stop.setTextColor(Ui.TEXT);
        stop.setMinHeight(Ui.dp(a, 48));
        stop.setChecked(stops(avatar));
        Steering.add(a, box, stop);
        final Runnable show = new Runnable() {
            @Override public void run() {
                int l = ORDER[bar.getProgress()];
                now.setText(Length.NAMES[l]);
                about.setText(Length.ABOUT[l]);
                stop.setEnabled(l != 0);
            }
        };
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int i, boolean mine) { show.run(); }

            @Override public void onStartTrackingTouch(SeekBar b) { }

            @Override public void onStopTrackingTouch(SeekBar b) { }
        });
        bar.setProgress(at);
        show.run();
        new AlertDialog.Builder(a).setTitle("Message length").setView(Steering.scroll(a, box)).setPositiveButton("Save", new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface d, int w) {
                int l = ORDER[bar.getProgress()];
                JSONObject all = all();
                if (l == 0) all.remove(avatar); else J.put(all, avatar, J.of("level", l, "stop", stop.isChecked()));
                App.notes().edit().putString(key(), all.toString()).apply();
                Toast.makeText(a, l == 0 ? "No limit for " + name + "." : Length.NAMES[l] + ", from " + name + "'s next message on.", Toast.LENGTH_SHORT).show();
            }
        }).setNegativeButton("Cancel", null).show();
    }
}
