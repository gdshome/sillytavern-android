package app.taproom;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Text size, bubble colours and the picture behind chats. Kept on the phone. */
final class Appearance {
    static final int PHOTO = 7;
    private static final String CHARACTER = "character", OWN = "own", PLAIN = "plain";
    private static final String[] SIZES = {"14", "Small", "16", "Normal", "18", "Large", "21", "Very large"};
    private static final Object[] COLOURS = {"Violet", 0x4F3FA3, "Blue", 0x2B4F9E, "Teal", 0x17605F, "Green", 0x2C6038, "Red", 0x8A2F3F, "Pink", 0x8A2F73, "Brown", 0x6B4420, "Grey", 0x2A2733, "Black", 0x121016};

    private Appearance() { }

    static float textSize() { return Float.parseFloat(App.notes().getString("textSize", "16")); }

    static int theirs() { return App.notes().getInt("theirs", 0x4F3FA3) | Ui.THEIRS & 0xFF000000; }

    static int mine() { return App.notes().getInt("mine", 0x2A2733) | Ui.MINE & 0xFF000000; }

    /** Which picture belongs behind chats. "plain" is how earlier versions stored their one switch. */
    private static String backdrop() {
        SharedPreferences n = App.notes();
        return n.getString("backdrop", n.getBoolean("plain", false) ? PLAIN : CHARACTER);
    }

    /** Whether the row of buttons above the message box is shown. */
    static boolean quick() { return App.notes().getBoolean("quick", true); }

    static void flipQuick() { App.notes().edit().putBoolean("quick", !quick()).apply(); }

    static boolean plain() { return backdrop().equals(PLAIN); }

    static boolean own() { return backdrop().equals(OWN) && photo().exists(); }

    static File photo() { return new File(App.context().getFilesDir(), "background.jpg"); }

    /** forget removes the background that SillyTavern keeps for the open chat. It is null when there is none. */
    static void open(final Activity a, final Runnable changed, final Runnable forget) {
        List<Picker.Option> all = new ArrayList<Picker.Option>();
        all.add(new Picker.Option("size", "Text size", sizeName()));
        all.add(swatch("theirs", "Their messages", theirs()));
        all.add(swatch("mine", "Your messages", mine()));
        all.add(new Picker.Option("backdrop", "Background", backdropName()));
        all.add(new Picker.Option("quick", quick() ? "Hide the quick buttons" : "Show the quick buttons", "Continue, New version, Write for me and Make a picture, above the message box"));
        if (forget != null) all.add(new Picker.Option("forget", "Remove this chat's own background", "It was set by SillyTavern or by /sd background."));
        new Picker(a, "Appearance", "", false, new Picker.Chosen() {
            @Override public void on(Picker.Option o) {
                if (o.value.equals("size")) sizes(a, changed);
                else if (o.value.equals("backdrop")) backdrops(a, changed);
                else if (o.value.equals("quick")) { flipQuick(); changed.run(); }
                else if (o.value.equals("forget")) forget.run();
                else colours(a, o.value, o.title, changed);
            }
        }).show().fill(all, "");
    }

    private static Picker.Option swatch(String value, String title, int color) {
        Picker.Option o = new Picker.Option(value, title, "");
        o.color = color | 0xFF000000;
        return o;
    }

    static String sizeName() { return SIZES[Arrays.asList(SIZES).indexOf(App.notes().getString("textSize", "16")) + 1]; }

    static String backdropName() { return plain() ? "None" : own() ? "Your own picture" : "The character's picture"; }

    static void sizes(Activity a, final Runnable changed) {
        List<Picker.Option> all = new ArrayList<Picker.Option>();
        for (int i = 0; i < SIZES.length; i += 2) all.add(new Picker.Option(SIZES[i], SIZES[i + 1], ""));
        new Picker(a, "Text size", App.notes().getString("textSize", "16"), false, new Picker.Chosen() {
            @Override public void on(Picker.Option o) { App.notes().edit().putString("textSize", o.value).apply(); changed.run(); }
        }).show().fill(all, "");
    }

    static void colours(Activity a, final String which, String title, final Runnable changed) {
        List<Picker.Option> all = new ArrayList<Picker.Option>();
        for (int i = 0; i < COLOURS.length; i += 2) all.add(swatch(String.valueOf(COLOURS[i + 1]), (String) COLOURS[i], (Integer) COLOURS[i + 1]));
        int now = (which.equals("mine") ? mine() : theirs()) & 0xFFFFFF;
        new Picker(a, title, String.valueOf(now), false, new Picker.Chosen() {
            @Override public void on(Picker.Option o) { App.notes().edit().putInt(which, Integer.parseInt(o.value)).apply(); changed.run(); }
        }).show().fill(all, "");
    }

    static void backdrops(final Activity a, final Runnable changed) {
        List<Picker.Option> all = new ArrayList<Picker.Option>();
        all.add(new Picker.Option(CHARACTER, "The character's picture", ""));
        all.add(new Picker.Option(OWN, "Your own picture", "Choose one from this phone"));
        all.add(new Picker.Option(PLAIN, "None", ""));
        new Picker(a, "Background", own() ? OWN : plain() ? PLAIN : CHARACTER, false, new Picker.Chosen() {
            @Override public void on(Picker.Option o) {
                if (o.value.equals(OWN)) {
                    try { a.startActivityForResult(new Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE), PHOTO); } catch (ActivityNotFoundException e) { Toast.makeText(a, "This phone has no app for choosing pictures.", Toast.LENGTH_LONG).show(); }
                    return;
                }
                App.notes().edit().putString("backdrop", o.value).apply();
                changed.run();
            }
        }).show().fill(all, "");
    }

    /** Copies the chosen picture, so that it stays when the original is moved or deleted. */
    static void chosen(final Activity a, final Intent data, final Runnable changed) {
        final Uri from = data == null ? null : data.getData();
        if (from == null) return;
        App.IO.execute(new Runnable() {
            @Override public void run() {
                boolean ok = false;
                try { ok = keep(from); } catch (IOException ignored) { } catch (RuntimeException ignored) { } catch (OutOfMemoryError ignored) { }
                final boolean saved = ok;
                App.MAIN.post(new Runnable() {
                    @Override public void run() {
                        if (saved) App.notes().edit().putString("backdrop", OWN).apply();
                        if (a.isDestroyed()) return;
                        if (saved) changed.run(); else Toast.makeText(a, "That picture couldn't be opened. Try another one.", Toast.LENGTH_LONG).show();
                    }
                });
            }
        });
    }

    private static boolean keep(Uri from) throws IOException {
        File part = new File(App.context().getFilesDir(), "background.part");
        FileOutputStream to = new FileOutputStream(part);
        boolean whole;
        try { whole = Photos.jpeg(from, to, 1080); } finally { to.close(); }
        return whole && part.renameTo(photo());
    }
}
