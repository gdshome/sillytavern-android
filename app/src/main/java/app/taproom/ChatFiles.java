package app.taproom;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.text.InputType;
import android.text.format.DateUtils;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;

import app.taproom.core.Chat;
import app.taproom.core.J;
import app.taproom.core.StClient;

/** Renaming and deleting chat files. */
final class ChatFiles {
    interface Done { /** The new name, or null when the chat was deleted. */ void changed(String name); }

    private ChatFiles() { }

    /** A chat file as a line in a list. */
    static Picker.Option option(android.content.Context a, JSONObject c) {
        String file = Chat.plainName(J.str(c, "file_name")), last = J.str(c, "mes").replaceAll("[*#`\\s]+", " ").trim();
        long t = Chat.when(c.opt("last_mes"));
        return new Picker.Option(file, file, (t > 0 ? DateUtils.formatDateTime(a, t, DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_SHOW_TIME | DateUtils.FORMAT_ABBREV_ALL) + " · " : "") + J.integer(c, "chat_items", 0) + " messages · " + last);
    }

    static void menu(final Activity a, final String avatar, final String file, final Done done) {
        final String name = Chat.plainName(file);
        for (Session s : App.SESSIONS.values()) if (s.busy && s.avatar.equals(avatar) && s.file.equals(name)) { Toast.makeText(a, "Wait for the reply in this chat, or stop it first.", Toast.LENGTH_SHORT).show(); return; }
        new AlertDialog.Builder(a).setTitle(name).setItems(new String[]{"Rename", "Delete"}, new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface d, int i) { if (i == 0) rename(a, avatar, name, done); else delete(a, avatar, name, done); }
        }).show();
    }

    private static void rename(final Activity a, final String avatar, final String name, final Done done) {
        final EditText e = Ui.field(a, "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        e.setText(name);
        e.setSelectAllOnFocus(true);
        FrameLayout box = new FrameLayout(a);
        box.setPadding(Ui.dp(a, 16), Ui.dp(a, 8), Ui.dp(a, 16), 0);
        box.addView(e);
        new AlertDialog.Builder(a).setTitle("Rename chat").setView(box).setNegativeButton("Cancel", null).setPositiveButton("Rename", new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface d, int w) { run(a, avatar, name, e.getText().toString(), done); }
        }).show();
    }

    private static void delete(final Activity a, final String avatar, final String name, final Done done) {
        new AlertDialog.Builder(a).setTitle("Delete this chat?").setMessage("“" + name + "” will be deleted from SillyTavern too. You can't undo this here.").setNegativeButton("Cancel", null)
                .setPositiveButton("Delete", new DialogInterface.OnClickListener() { @Override public void onClick(DialogInterface d, int w) { run(a, avatar, name, null, done); } }).show();
    }

    private static void run(final Activity a, final String avatar, final String name, final String wanted, final Done done) {
        final StClient client = App.client();
        App.IO.execute(new Runnable() {
            @Override public void run() {
                String now = null, failed = null;
                try { if (wanted == null) Chat.remove(client, avatar, name); else now = Chat.rename(client, avatar, name, wanted); } catch (IOException e) { failed = Ui.message(e); }
                final String result = now, problem = failed;
                if (failed == null) Shelf.drop(avatar, name);
                App.MAIN.post(new Runnable() {
                    @Override public void run() {
                        if (problem != null) { if (!a.isDestroyed()) new AlertDialog.Builder(a).setMessage(problem).setPositiveButton("OK", null).show(); return; }
                        for (String k : new ArrayList<String>(App.SESSIONS.keySet())) { Session s = App.SESSIONS.get(k); if (!s.busy && s.avatar.equals(avatar) && s.file.equals(name)) App.SESSIONS.remove(k); }
                        if (!a.isDestroyed()) done.changed(result);
                    }
                });
            }
        });
    }
}
