package app.taproom;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;

/** After a crash, offers the details on the next start so that they can be reported. */
final class Crash {
    private Crash() { }

    static void offer(final Activity a, final String details) {
        App.notes().edit().remove("crash").apply();
        new AlertDialog.Builder(a).setTitle("Taproom closed unexpectedly last time").setMessage("Copy the details if you want to get it fixed. They contain your phone model and the error, but no messages or passwords.")
                .setPositiveButton("Copy details", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) { copy(a, details); }
                }).setNegativeButton("Close", null).show();
    }

    static void copy(Context c, String text) {
        ((ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("Taproom", text));
    }
}
