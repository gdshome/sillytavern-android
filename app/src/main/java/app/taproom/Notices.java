package app.taproom;

import android.app.Activity;
import android.app.NotificationManager;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.widget.ImageButton;
import android.widget.Toast;

import java.util.Collection;
import java.util.HashSet;
import java.util.Set;

/** Which notifications the person wants: a switch for all of them, and one for each character. Kept on this phone. */
final class Notices {
    private static final String ALL = "notices";

    private Notices() { }

    static boolean on() { return App.notes().getBoolean(ALL, true); }

    /** Whether a notification about this character may be shown. */
    static boolean allowed(String avatar) { return on() && !muted(avatar); }

    static void flip() {
        boolean on = !on();
        App.notes().edit().putBoolean(ALL, on).apply();
        if (!on) Keeper.clear(App.context(), null);
        Inbox.changed();
    }

    /** Each server and account has characters of its own. */
    private static String key() { return "muted:" + App.vault().get("address") + "|" + App.vault().get("account"); }

    /** A copy, because Android's own set must not be changed. */
    static Set<String> muted() { return new HashSet<String>(App.notes().getStringSet(key(), new HashSet<String>())); }

    static boolean muted(String avatar) { return muted().contains(avatar); }

    static void mute(Collection<String> avatars, boolean mute) {
        Set<String> all = muted();
        if (mute) all.addAll(avatars); else all.removeAll(avatars);
        App.notes().edit().putStringSet(key(), all).apply();
        if (mute) for (String a : avatars) Keeper.clear(App.context(), a);
    }

    static void bell(ImageButton b, String name, boolean muted) {
        b.setImageResource(muted ? R.drawable.ic_bell_off : R.drawable.ic_bell);
        b.setColorFilter(muted ? Ui.MUTED : Ui.TEXT);
        b.setContentDescription(muted ? "Switch notifications from " + name + " on" : "Switch notifications from " + name + " off");
    }

    /** Whether Android itself holds them back. Android 7 can tell, and is asked by name because the build tools only know Android 6. */
    static boolean blocked() {
        if (Build.VERSION.SDK_INT < 24) return false;
        try {
            return Boolean.FALSE.equals(NotificationManager.class.getMethod("areNotificationsEnabled").invoke(App.context().getSystemService(Context.NOTIFICATION_SERVICE)));
        } catch (Exception e) { return false; }
    }

    static void system(Activity a) {
        Intent i = Build.VERSION.SDK_INT >= 26 ? new Intent("android.settings.APP_NOTIFICATION_SETTINGS").putExtra("android.provider.extra.APP_PACKAGE", a.getPackageName())
                : new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + a.getPackageName()));
        try { a.startActivity(i); } catch (ActivityNotFoundException e) { Toast.makeText(a, "Open Android's settings, then Apps, Taproom, Notifications.", Toast.LENGTH_LONG).show(); }
    }
}
