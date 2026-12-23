package app.taproom;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import app.taproom.core.Checkup;
import app.taproom.core.StClient;

/** Shows the connection test while it runs. */
final class Tester {
    private Tester() { }

    /** Tests the saved connection. */
    static void run(Activity a) {
        Vault v = App.vault();
        run(a, v.get("address"), v.get("home"), v.get("basicUser"), v.secret("basicPassword"), v.get("account"), v.secret("password"), v.get("accessId"), v.secret("accessSecret"));
    }

    static void run(final Activity a, final String address, final String home, final String basicUser, final String basicPassword, final String account, final String password, final String accessId, final String accessSecret) {
        final LinearLayout lines = Ui.column(a);
        int pad = Ui.dp(a, 24);
        lines.setPadding(pad, Ui.dp(a, 12), pad, 0);
        final TextView busy = Ui.text(a, "Testing…", 15, Ui.MUTED);
        busy.setAccessibilityLiveRegion(TextView.ACCESSIBILITY_LIVE_REGION_POLITE);
        lines.addView(busy);
        ScrollView scroll = new ScrollView(a);
        scroll.addView(lines);
        final StringBuffer report = new StringBuffer("Taproom " + App.VERSION + " connection test\n");
        final AlertDialog d = new AlertDialog.Builder(a).setTitle("Connection test").setView(scroll).setPositiveButton("Close", null)
                .setNeutralButton("Copy report", new DialogInterface.OnClickListener() { @Override public void onClick(DialogInterface x, int w) { Crash.copy(a, report.toString()); } }).show();
        final Checkup test = new Checkup(new Checkup.Report() {
            @Override public void step(final String name, final int result, final String detail) {
                report.append(result == Checkup.GOOD ? "OK: " : result == Checkup.WARN ? "Note: " : "Problem: ").append(name).append(". ").append(detail).append('\n');
                App.MAIN.post(new Runnable() { @Override public void run() { if (d.isShowing() && !a.isDestroyed()) line(a, lines, busy, name, result, detail); } });
            }
        });
        App.IO.execute(new Runnable() {
            @Override public void run() {
                String odd = "";
                try {
                    test.run(new StClient(address, basicUser, basicPassword, account, password, accessId, accessSecret), home.trim().isEmpty() ? null : new StClient(home, basicUser, basicPassword, account, password, "", ""), Switcher.choices());
                } catch (RuntimeException e) { odd = "That address can't be used. Check it for typing mistakes."; report.append(odd).append('\n'); }
                final String end = odd;
                App.MAIN.post(new Runnable() { @Override public void run() { busy.setText(end.isEmpty() ? "Test finished." : end); } });
            }
        });
    }

    private static void line(Activity a, LinearLayout lines, TextView busy, String name, int result, String detail) {
        LinearLayout row = Ui.row(a);
        row.setGravity(Gravity.TOP);
        row.setPadding(0, 0, 0, Ui.dp(a, 14));
        TextView mark = Ui.text(a, result == Checkup.GOOD ? "✓" : result == Checkup.WARN ? "!" : "✕", 17, result == Checkup.GOOD ? 0xFF8FE0A8 : result == Checkup.WARN ? Ui.SPEECH : Ui.ERROR);
        mark.setContentDescription(result == Checkup.GOOD ? "Works" : result == Checkup.WARN ? "Note" : "Problem");
        mark.setMinWidth(Ui.dp(a, 28));
        row.addView(mark);
        LinearLayout words = Ui.column(a);
        words.addView(Ui.title(a, name, 16));
        words.addView(Ui.text(a, detail, 14, Ui.MUTED));
        row.addView(words, Ui.grow(Ui.WRAP));
        lines.addView(row, lines.indexOfChild(busy));
    }
}
