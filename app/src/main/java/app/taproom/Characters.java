package app.taproom;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.text.InputType;
import android.text.TextUtils;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

import app.taproom.core.J;
import app.taproom.core.StClient;
import app.taproom.core.Tags;

/** The lists behind "Edit characters" and "Tags" in the settings. */
final class Characters {
    private Characters() { }

    static void edit(Activity a, String avatar, String name) { a.startActivity(new Intent(a, EditActivity.class).putExtra("avatar", avatar).putExtra("name", name)); }

    /** Characters as avatar and name, by name, and the tags. */
    private abstract static class Load {
        Load(final Activity a, final Picker p) {
            final StClient client = App.client();
            App.IO.execute(new Runnable() {
                @Override public void run() {
                    final List<String[]> all = new ArrayList<String[]>();
                    Tags t = null;
                    String failed = null;
                    try {
                        for (JSONObject c : J.objects(client.postArray("/api/characters/all", new JSONObject()))) all.add(new String[]{J.str(c, "avatar"), J.str(c, "name")});
                        Collections.sort(all, new Comparator<String[]>() { @Override public int compare(String[] x, String[] y) { return x[1].compareToIgnoreCase(y[1]); } });
                        t = Tags.load(client);
                    } catch (IOException e) { failed = Ui.message(e); }
                    final Tags tags = t;
                    final String problem = failed;
                    App.MAIN.post(new Runnable() {
                        @Override public void run() {
                            if (a.isDestroyed() || !p.open()) return;
                            if (problem != null) p.fill(new ArrayList<Picker.Option>(), problem); else got(all, tags);
                        }
                    });
                }
            });
        }

        abstract void got(List<String[]> all, Tags tags);
    }

    static void list(final Activity a) {
        final Picker p = new Picker(a, "Edit characters", "-", false, new Picker.Chosen() { @Override public void on(Picker.Option o) { edit(a, o.value, o.title); } }).show();
        new Load(a, p) {
            @Override void got(List<String[]> all, Tags tags) {
                List<Picker.Option> out = new ArrayList<Picker.Option>();
                for (String[] c : all) { List<String> on = tags.of(c[0]); out.add(new Picker.Option(c[0], c[1], on.isEmpty() ? "No tags" : TextUtils.join(", ", on))); }
                p.fill(out, out.isEmpty() ? "There are no characters yet." : "");
            }
        };
    }

    /** Who may show notifications. Only a change is saved, so characters that aren't in the list keep their setting. */
    static void notices(final Activity a, final Runnable done) {
        final Picker p = new Picker(a, "Notifications by character", "-", false, new Picker.Chosen() { @Override public void on(Picker.Option o) { } }).show();
        new Load(a, p) {
            @Override void got(final List<String[]> all, Tags tags) {
                if (all.isEmpty()) { p.fill(new ArrayList<Picker.Option>(), "There are no characters yet."); return; }
                p.close();
                final Set<String> muted = Notices.muted();
                String[] names = new String[all.size()];
                final boolean[] ticks = new boolean[all.size()];
                for (int i = 0; i < names.length; i++) { names[i] = all.get(i)[1]; ticks[i] = !muted.contains(all.get(i)[0]); }
                final AlertDialog d = new AlertDialog.Builder(a).setTitle("Who may notify you?").setMultiChoiceItems(names, ticks, new DialogInterface.OnMultiChoiceClickListener() { @Override public void onClick(DialogInterface x, int i, boolean yes) { ticks[i] = yes; } })
                        .setPositiveButton("Save", new DialogInterface.OnClickListener() {
                            @Override public void onClick(DialogInterface x, int w) {
                                List<String> on = new ArrayList<String>(), off = new ArrayList<String>();
                                for (int i = 0; i < ticks.length; i++) (ticks[i] ? on : off).add(all.get(i)[0]);
                                Notices.mute(on, false);
                                Notices.mute(off, true);
                                done.run();
                            }
                        }).setNegativeButton("Cancel", null).setNeutralButton("All or none", null).create();
                d.show();
                // Set by hand, so that the dialog stays open.
                d.getButton(DialogInterface.BUTTON_NEUTRAL).setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        boolean every = true;
                        for (boolean t : ticks) every &= t;
                        for (int i = 0; i < ticks.length; i++) { ticks[i] = !every; d.getListView().setItemChecked(i, !every); }
                    }
                });
            }
        };
    }

    // ---- Tags ----

    static void tags(final Activity a) {
        final List<String[]> people = new ArrayList<String[]>();
        final List<Tags.Tag> known = new ArrayList<Tags.Tag>();
        final Picker p = new Picker(a, "Tags", "-", false, new Picker.Chosen() {
            @Override public void on(Picker.Option o) {
                if (o.value.isEmpty()) { name(a, "New tag", "", new Named() { @Override public void on(String s) { members(a, s, people, find(known, s)); } }); return; }
                for (Tags.Tag t : known) if (t.id.equals(o.value)) one(a, t, people);
            }
        }).show();
        new Load(a, p) {
            @Override void got(List<String[]> all, Tags tags) {
                people.addAll(all);
                known.addAll(tags.all());
                List<Picker.Option> out = new ArrayList<Picker.Option>();
                out.add(new Picker.Option("", "+ New tag", ""));
                for (Tags.Tag t : known) { int n = here(t, all); out.add(new Picker.Option(t.id, t.name, n == 1 ? "1 character" : n + " characters")); }
                p.fill(out, "");
            }
        };
    }

    /** SillyTavern keeps the tags of deleted characters and of groups too, so those don't count. */
    private static int here(Tags.Tag t, List<String[]> people) { int n = 0; for (String[] c : people) if (t.on.contains(c[0])) n++; return n; }

    private static List<String> find(List<Tags.Tag> known, String name) {
        for (Tags.Tag t : known) if (t.name.trim().equalsIgnoreCase(name)) return t.on;
        return new ArrayList<String>();
    }

    private static void one(final Activity a, final Tags.Tag t, final List<String[]> people) {
        new AlertDialog.Builder(a).setTitle(t.name).setItems(new String[]{"Choose characters", "Rename", "Delete"}, new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface d, int i) {
                if (i == 0) members(a, t.name, people, t.on);
                else if (i == 1) name(a, "Rename tag", t.name, new Named() {
                    @Override public void on(final String s) { save(a, new Work() { @Override public void run(StClient c) throws IOException { Tags.rename(c, t.id, s); } }); }
                });
                else new AlertDialog.Builder(a).setMessage("Delete the tag “" + t.name + "”? It is removed from every character. The characters stay. This can't be undone.")
                        .setPositiveButton("Delete", new DialogInterface.OnClickListener() {
                            @Override public void onClick(DialogInterface x, int w) { save(a, new Work() { @Override public void run(StClient c) throws IOException { Tags.delete(c, t.id); } }); }
                        }).setNegativeButton("Cancel", null).show();
            }
        }).setNegativeButton("Close", null).show();
    }

    private static void members(final Activity a, final String tag, List<String[]> people, final List<String> on) {
        final List<String[]> order = new ArrayList<String[]>();
        for (String[] c : people) if (on.contains(c[0])) order.add(c);
        for (String[] c : people) if (!on.contains(c[0])) order.add(c);
        String[] names = new String[order.size()];
        final boolean[] ticks = new boolean[order.size()];
        for (int i = 0; i < names.length; i++) { names[i] = order.get(i)[1]; ticks[i] = on.contains(order.get(i)[0]); }
        new AlertDialog.Builder(a).setTitle("Who has “" + tag + "”?").setMultiChoiceItems(names, ticks, new DialogInterface.OnMultiChoiceClickListener() { @Override public void onClick(DialogInterface d, int i, boolean yes) { ticks[i] = yes; } })
                .setPositiveButton("Save", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        final List<String> add = new ArrayList<String>(), remove = new ArrayList<String>();
                        for (int i = 0; i < ticks.length; i++) if (ticks[i] != on.contains(order.get(i)[0])) (ticks[i] ? add : remove).add(order.get(i)[0]);
                        save(a, new Work() { @Override public void run(StClient c) throws IOException { Tags.members(c, tag, add, remove); } });
                    }
                }).setNegativeButton("Cancel", null).show();
    }

    private interface Named { void on(String s); }

    private static void name(Activity a, String title, String now, final Named then) {
        final EditText e = Ui.field(a, "Tag name", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        e.setSingleLine(true);
        e.setText(now);
        e.setSelection(e.length());
        FrameLayout box = new FrameLayout(a);
        box.setPadding(Ui.dp(a, 20), Ui.dp(a, 12), Ui.dp(a, 20), 0);
        box.addView(e);
        new AlertDialog.Builder(a).setTitle(title).setView(box).setPositiveButton("OK", new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface d, int w) { String s = e.getText().toString().trim(); if (!s.isEmpty()) then.on(s); }
        }).setNegativeButton("Cancel", null).show();
    }

    private interface Work { void run(StClient c) throws IOException; }

    private static void save(final Activity a, final Work w) {
        final StClient client = App.client();
        App.IO.execute(new Runnable() {
            @Override public void run() {
                String failed = null;
                try { w.run(client); } catch (IOException e) { failed = Ui.message(e); }
                final String problem = failed;
                App.MAIN.post(new Runnable() {
                    @Override public void run() {
                        Toast.makeText(App.context(), problem == null ? "Saved." : "The tags weren't changed. " + problem, problem == null ? Toast.LENGTH_SHORT : Toast.LENGTH_LONG).show();
                        if (problem == null && !a.isDestroyed()) tags(a);
                    }
                });
            }
        });
    }
}
