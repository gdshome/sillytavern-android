package app.taproom;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.widget.Toast;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;

import app.taproom.core.J;
import app.taproom.core.Models;
import app.taproom.core.Setup;
import app.taproom.core.StClient;

/**
 * Changes the model, preset and persona. The choices are kept in this app and sent with each request. They are not
 * written to SillyTavern's settings, because an open browser tab would overwrite them or be overwritten.
 */
final class Switcher {
    private Switcher() { }

    static JSONObject choices() {
        try { return new JSONObject(App.notes().getString("choices", "{}")); } catch (JSONException e) { return new JSONObject(); }
    }

    private static void choose(Activity a, Setup s, String kind, String value, Runnable changed) {
        JSONObject c = choices();
        if (value.isEmpty()) c.remove(s.slot(kind)); else J.put(c, s.slot(kind), value);
        App.notes().edit().putString("choices", c.toString()).apply();
        for (Session o : App.SESSIONS.values()) o.stale();
        if (changed != null) changed.run();
    }

    /** lockedPersona is the persona that SillyTavern tied to the open chat, or empty. */
    static void open(final Activity a, final String lockedPersona, final Runnable changed) {
        final StClient client = App.client();
        final AlertDialog wait = new AlertDialog.Builder(a).setMessage("Loading…").setNegativeButton("Cancel", null).show();
        App.IO.execute(new Runnable() {
            @Override public void run() {
                Setup got = null;
                String failed = null;
                try { got = Setup.load(client, choices()); } catch (IOException e) { failed = Ui.message(e); }
                final Setup s = got;
                final String problem = failed;
                App.MAIN.post(new Runnable() {
                    @Override public void run() {
                        if (a.isDestroyed() || !wait.isShowing()) return;
                        wait.dismiss();
                        if (s == null) { Toast.makeText(a, problem, Toast.LENGTH_LONG).show(); return; }
                        if (s.unsupported() != null) { new AlertDialog.Builder(a).setMessage(s.unsupported()).setPositiveButton("OK", null).show(); return; }
                        menu(a, client, s, lockedPersona, changed);
                    }
                });
            }
        });
    }

    private static void menu(final Activity a, final StClient client, final Setup s, final String locked, final Runnable changed) {
        final String persona = J.str(s.root, "user_avatar");
        List<Picker.Option> rows = new ArrayList<Picker.Option>();
        rows.add(new Picker.Option("model", "Model", s.canChooseModel() ? s.model().isEmpty() ? "Chosen by " + s.source() : Models.shown(s.model()) : "Your " + s.source() + " server uses the model it has loaded"));
        rows.add(new Picker.Option("preset", "Preset", s.preset.isEmpty() ? "None" : s.preset));
        rows.add(new Picker.Option("persona", "Persona", J.str(s.persona(J.of("persona", locked)), "name")));
        final JSONObject mine = choices();
        boolean own = false;
        for (String k : new String[]{"model", "preset", "persona"}) if (mine.has(s.slot(k))) own = true;
        if (own) rows.add(new Picker.Option("reset", "Use SillyTavern's choices", "Drops what you picked here"));
        new Picker(a, "Chat setup", "", false, new Picker.Chosen() {
            @Override public void on(Picker.Option o) {
                if (o.value.equals("model")) { if (s.canChooseModel()) models(a, client, s, changed); }
                else if (o.value.equals("preset")) presets(a, s, changed);
                else if (o.value.equals("persona")) personas(a, s, persona, locked, changed);
                else {
                    for (String k : new String[]{"model", "preset", "persona"}) mine.remove(s.slot(k));
                    App.notes().edit().putString("choices", mine.toString()).apply();
                    for (Session x : App.SESSIONS.values()) x.stale();
                    if (changed != null) changed.run();
                }
            }
        }).show().fill(rows, "Changes here apply to this app only.");
    }

    private static Picker.Option server(String name) { return new Picker.Option("", "Same as SillyTavern", name.isEmpty() ? "" : "Now " + name); }

    private static void models(final Activity a, final StClient client, final Setup s, final Runnable changed) {
        boolean own = choices().has(s.slot("model"));
        final Picker p = new Picker(a, "Model", own ? s.model() : "", true, new Picker.Chosen() {
            @Override public void on(Picker.Option o) { choose(a, s, "model", o.value, changed); }
        }).show();
        App.IO.execute(new Runnable() {
            @Override public void run() {
                final List<Picker.Option> all = new ArrayList<Picker.Option>();
                final List<String> names = Models.sorted(Models.list(client, s));
                String other = Models.difference(s.serverModel, names);
                all.add(server(Models.shown(s.serverModel) + (other.isEmpty() ? "" : " (" + other + ")")));
                for (String n : names) all.add(new Picker.Option(n, Models.shown(n), Models.difference(n, names)));
                App.MAIN.post(new Runnable() {
                    @Override public void run() { if (p.open()) p.fill(all, names.isEmpty() ? "No list came from " + s.source() + ". You can type a model's name." : ""); }
                });
            }
        });
    }

    private static void presets(final Activity a, final Setup s, final Runnable changed) {
        List<Picker.Option> all = new ArrayList<Picker.Option>();
        all.add(server(s.serverPreset));
        for (String n : s.presets()) all.add(new Picker.Option(n, n, ""));
        new Picker(a, "Preset", choices().has(s.slot("preset")) ? s.preset : "", false, new Picker.Chosen() {
            @Override public void on(Picker.Option o) { choose(a, s, "preset", o.value, changed); }
        }).show().fill(all, "");
    }

    private static void personas(final Activity a, final Setup s, String now, String locked, final Runnable changed) {
        final List<Picker.Option> all = new ArrayList<Picker.Option>();
        JSONObject names = s.personaNames();
        for (Iterator<String> it = names.keys(); it.hasNext(); ) {
            String k = it.next();
            all.add(new Picker.Option(k, J.str(names, k), s.personaDescription(k).replaceAll("\\s+", " ").trim()));
        }
        Collections.sort(all, new Comparator<Picker.Option>() { @Override public int compare(Picker.Option x, Picker.Option y) { return x.title.compareToIgnoreCase(y.title); } });
        all.add(0, server(J.str(names, s.serverPersona)));
        String note = !locked.isEmpty() && names.has(locked) ? "This chat is locked to " + J.str(names, locked) + " in SillyTavern. Your choice applies to other chats." : "";
        new Picker(a, "Persona", choices().has("persona") ? now : "", false, new Picker.Chosen() {
            @Override public void on(Picker.Option o) { choose(a, s, "persona", o.value, changed); }
        }).show().fill(all, note);
    }
}
