package app.taproom;

import android.app.Activity;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/** Everything that can be set, in one place. */
public class SettingsActivity extends Activity {
    private LinearLayout rows;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout page = Ui.column(this);
        LinearLayout top = Ui.row(this);
        top.setPadding(Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 16), Ui.dp(this, 4));
        ImageButton back = Ui.icon(this, R.drawable.ic_back, "Back", Ui.TEXT);
        back.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { finish(); } });
        top.addView(back);
        TextView title = Ui.title(this, "Settings", 20);
        title.setPadding(Ui.dp(this, 4), 0, 0, 0);
        top.addView(title);
        page.addView(top);
        rows = Ui.column(this);
        rows.setPadding(0, 0, 0, Ui.dp(this, 24));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(rows);
        page.addView(scroll, new LinearLayout.LayoutParams(Ui.FILL, 0, 1));
        setContentView(page);
    }

    /** The lock and the connection are set on screens of their own, so the lines are read again on the way back. */
    @Override protected void onResume() { super.onResume(); build.run(); }

    @Override protected void onRestart() { super.onRestart(); Lock.shield(this); }

    @Override protected void onActivityResult(int code, int result, Intent data) { if (code == Appearance.PHOTO && result == RESULT_OK) Appearance.chosen(this, data, build); else super.onActivityResult(code, result, data); }

    @Override public void onWindowFocusChanged(boolean has) {
        super.onWindowFocusChanged(has);
        // A dialog that closes may have changed something.
        if (has) build.run();
    }

    private final Runnable build = new Runnable() { @Override public void run() { build(); } };

    private void build() {
        final Activity a = this;
        rows.removeAllViews();
        heading("AI");
        row("Model, preset and persona", "Used in Taproom only", 0, new Runnable() { @Override public void run() { Switcher.open(a, "", null); } });
        heading("Characters");
        row("Edit characters", "Tags, picture, backstory, lorebook and more", 0, new Runnable() { @Override public void run() { Characters.list(a); } });
        row("Tags", "Create, rename or delete tags, and choose who has them", 0, new Runnable() { @Override public void run() { Characters.tags(a); } });
        row("Lorebooks", "Places, people and facts that the AI gets when they come up", 0, new Runnable() { @Override public void run() { Lorebooks.list(a); } });
        heading("Chats");
        row("Text size", Appearance.sizeName(), 0, new Runnable() { @Override public void run() { Appearance.sizes(a, build); } });
        row("Their messages", "", Appearance.theirs(), new Runnable() { @Override public void run() { Appearance.colours(a, "theirs", "Their messages", build); } });
        row("Your messages", "", Appearance.mine(), new Runnable() { @Override public void run() { Appearance.colours(a, "mine", "Your messages", build); } });
        row("Background", Appearance.backdropName(), 0, new Runnable() { @Override public void run() { Appearance.backdrops(a, build); } });
        row("Quick buttons", Appearance.quick() ? "Shown above the message box. Tap to hide them." : "Hidden. Tap to show them above the message box.", 0, new Runnable() { @Override public void run() { Appearance.flipQuick(); build(); } });
        heading("Notifications");
        final boolean on = Notices.on(), blocked = Notices.blocked();
        row("Notifications", on ? "On, for replies, pictures and messages that characters write first. Tap to switch them all off." : "Off for all characters. Tap to switch them on.", 0, new Runnable() { @Override public void run() { Notices.flip(); build(); } });
        if (on && blocked) row("Blocked by Android", "Android doesn't let Taproom show notifications. Tap to change that.", 0, new Runnable() { @Override public void run() { Notices.system(a); } });
        int quiet = Notices.muted().size();
        row("Notifications by character", quiet == 0 ? "On for every character" : quiet == 1 ? "Off for 1 character" : "Off for " + quiet + " characters", 0, new Runnable() { @Override public void run() { Characters.notices(a, build); } });
        heading("Privacy");
        row("App lock", Lock.summary(), 0, new Runnable() { @Override public void run() { Lock.settings(a); } });
        row("Clear saved copies", "Lists, chats and pictures that this phone keeps to open them faster. Nothing is removed from SillyTavern.", 0, new Runnable() {
            @Override public void run() { Images.forget(); Toast.makeText(a, "The saved copies are gone.", Toast.LENGTH_SHORT).show(); }
        });
        heading("Connection");
        row("Connection settings", App.vault().get("address"), 0, new Runnable() { @Override public void run() { startActivity(new Intent(a, ConnectActivity.class)); } });
        row("Test connection", "Shows which step fails, and how to fix it", 0, new Runnable() { @Override public void run() { Tester.run(a); } });
        heading("Updates");
        row("Check for a new version", "This is Taproom " + App.VERSION, 0, new Runnable() { @Override public void run() { Updates.look(a, true); } });
        row("Daily check", Updates.daily() ? "On. Taproom asks GitHub once a day and tells you. Tap to switch it off." : "Off. Tap to switch it on.", 0, new Runnable() { @Override public void run() { Updates.flip(); build(); } });
        TextView version = Ui.text(this, "Taproom " + App.VERSION, 13, Ui.MUTED);
        version.setPadding(Ui.dp(this, 20), Ui.dp(this, 24), Ui.dp(this, 20), 0);
        rows.addView(version);
    }

    private void heading(String s) {
        TextView t = Ui.text(this, s, 14, Ui.ACCENT);
        t.setPadding(Ui.dp(this, 20), Ui.dp(this, 20), Ui.dp(this, 20), Ui.dp(this, 4));
        rows.addView(t);
    }

    private void row(String title, String detail, int color, final Runnable does) {
        LinearLayout r = Ui.row(this);
        r.setMinimumHeight(Ui.dp(this, 56));
        r.setPadding(Ui.dp(this, 20), Ui.dp(this, 10), Ui.dp(this, 20), Ui.dp(this, 10));
        r.setBackground(Ui.press(this, null, 0));
        LinearLayout words = Ui.column(this);
        words.addView(Ui.text(this, title, 16, Ui.TEXT));
        if (!detail.isEmpty()) words.addView(Ui.text(this, detail, 14, Ui.MUTED));
        r.addView(words, Ui.grow(Ui.WRAP));
        if (color != 0) {
            View dot = new View(this);
            GradientDrawable d = (GradientDrawable) Ui.round(this, color | 0xFF000000, 14);
            d.setStroke(Ui.dp(this, 1), 0x66FFFFFF);
            dot.setBackground(d);
            LinearLayout.LayoutParams p = Ui.size(Ui.dp(this, 28), Ui.dp(this, 28));
            p.leftMargin = Ui.dp(this, 16);
            p.gravity = Gravity.CENTER_VERTICAL;
            r.addView(dot, p);
        }
        r.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { does.run(); } });
        rows.addView(r, Ui.size(Ui.FILL, Ui.WRAP));
    }
}
