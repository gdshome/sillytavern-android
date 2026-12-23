package app.taproom;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import app.taproom.core.Books;
import app.taproom.core.StClient;

/** The list of lorebooks, and what its screens share. */
final class Lorebooks {
    private Lorebooks() { }

    abstract static class Work {
        abstract void run(StClient c) throws IOException;
        void done() { }
        void failed(String problem) { Toast.makeText(App.context(), problem, Toast.LENGTH_LONG).show(); }
    }

    /** Runs work away from the screen. done() and failed() come back to it, unless it is gone. */
    static void start(final Activity a, final Work w) {
        final StClient client = App.client();
        App.IO.execute(new Runnable() {
            @Override public void run() {
                String f = null;
                try { w.run(client); } catch (IOException e) { f = Ui.message(e); } catch (RuntimeException e) { f = "Something went wrong in the app: " + e; }
                final String problem = f;
                App.MAIN.post(new Runnable() { @Override public void run() { if (a.isDestroyed()) { if (problem != null) Toast.makeText(App.context(), problem, Toast.LENGTH_LONG).show(); } else if (problem != null) w.failed(problem); else w.done(); } });
            }
        });
    }

    static void list(final Activity a) {
        final Picker p = new Picker(a, "Lorebooks", "-", false, new Picker.Chosen() { @Override public void on(Picker.Option o) { if (o.value.isEmpty()) create(a); else open(a, o.value); } }).show();
        start(a, new Work() {
            private Books.Shelf s;
            @Override void run(StClient c) throws IOException { s = Books.list(c); }
            @Override void failed(String problem) { if (p.open()) p.fill(new ArrayList<Picker.Option>(), problem); }
            @Override void done() {
                if (!p.open()) return;
                List<Picker.Option> out = new ArrayList<Picker.Option>();
                out.add(new Picker.Option("", "+ New lorebook", ""));
                for (String n : s.names) out.add(new Picker.Option(n, n, s.everywhere.contains(n) ? "Used in every chat" : ""));
                p.fill(out, "");
            }
        });
    }

    static void open(Activity a, String book) { a.startActivity(new Intent(a, BookActivity.class).putExtra("book", book)); }

    private static void create(final Activity a) {
        final EditText e = Ui.field(a, "Name", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        e.setSingleLine(true);
        LinearLayout box = Steering.box(a);
        Steering.add(a, box, e);
        new AlertDialog.Builder(a).setTitle("New lorebook").setView(box).setPositiveButton("Create", new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface d, int w) {
                final String name = e.getText().toString().trim();
                if (name.isEmpty()) return;
                start(a, new Work() {
                    private String made;
                    @Override void run(StClient c) throws IOException { made = Books.create(c, name); }
                    @Override void done() { open(a, made); }
                });
            }
        }).setNegativeButton("Cancel", null).show();
    }
}
