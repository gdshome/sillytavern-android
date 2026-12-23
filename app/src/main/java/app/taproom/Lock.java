package app.taproom;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Application;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.WindowManager;

import java.util.ArrayList;
import java.util.List;

/** The app lock: decides when the app is locked, and puts the lock screen over every other screen. */
final class Lock implements Application.ActivityLifecycleCallbacks {
    static final String OFF = "", PHONE = "phone", PIN = "pin";

    private static boolean locked;
    private static int started;
    /** When the last screen went away, or -1. */
    private static long left = -1;

    Lock() { locked = !mode().equals(OFF); }

    static String mode() { return App.notes().getString("lock", OFF); }

    static boolean on() { return !mode().equals(OFF); }

    static boolean isLocked() { return locked; }

    static void unlock() { locked = false; left = -1; }

    static void set(String mode, String pin) {
        App.notes().edit().putString("lock", mode).putString("pin", pin).putInt("wrongPins", 0).putLong("pinWait", 0).apply();
        unlock();
    }

    private static boolean ours(Activity a) { return a instanceof LockActivity; }

    @Override public void onActivityCreated(Activity a, Bundle b) { shield(a); }

    @Override public void onActivityStarted(Activity a) {
        if (started++ == 0 && left >= 0) {
            if (on() && SystemClock.elapsedRealtime() - left >= App.notes().getInt("lockAfter", 0) * 1000L) locked = true;
            left = -1;
        }
        cover(a);
    }

    @Override public void onActivityResumed(Activity a) {
        cover(a);
        if (locked && !ours(a) && !a.isFinishing()) a.startActivity(new Intent(a, LockActivity.class).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION | Intent.FLAG_ACTIVITY_SINGLE_TOP));
    }

    @Override public void onActivityPaused(Activity a) { }

    @Override public void onActivityStopped(Activity a) {
        started = Math.max(0, started - 1);
        // Turning the phone or changing its font restarts a screen. That isn't leaving the app.
        if (started == 0 && !a.isChangingConfigurations()) left = SystemClock.elapsedRealtime();
    }

    @Override public void onActivitySaveInstanceState(Activity a, Bundle b) { }

    @Override public void onActivityDestroyed(Activity a) { }

    /** Blanks a screen in the moment before the lock screen is over it. */
    private static void cover(Activity a) { a.getWindow().getDecorView().setAlpha(locked && !ours(a) ? 0 : 1); }

    /** Keeps chats out of the picture that Android shows in the list of recent apps. */
    static void shield(Activity a) {
        boolean on = on();
        if (Build.VERSION.SDK_INT >= 33) {
            try { Activity.class.getMethod("setRecentsScreenshotEnabled", boolean.class).invoke(a, !on); return; } catch (Exception ignored) { }
        }
        // Older versions can only do this by blocking all screenshots of the app.
        if (on) a.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE); else a.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
    }

    // ---- Settings ----

    private static final int[] SECONDS = {0, 60, 300, 900};
    private static final String[] TIMES = {"As soon as you leave", "After 1 minute", "After 5 minutes", "After 15 minutes"};

    static String summary() { return mode().equals(PHONE) ? "Phone's screen lock" : mode().equals(PIN) ? "Taproom PIN" : "Off"; }

    static void settings(final Activity a) {
        final String now = mode();
        List<Picker.Option> all = new ArrayList<Picker.Option>();
        all.add(new Picker.Option(OFF, "Off", ""));
        all.add(new Picker.Option(PHONE, "Phone's screen lock", "Your fingerprint, face, PIN, pattern or password"));
        all.add(new Picker.Option(PIN, now.equals(PIN) ? "Taproom PIN (tap to change)" : "Taproom PIN", "A separate PIN, only for this app"));
        int after = App.notes().getInt("lockAfter", 0);
        String time = TIMES[0];
        for (int i = 0; i < SECONDS.length; i++) if (SECONDS[i] == after) time = TIMES[i];
        if (on()) all.add(new Picker.Option("time", "Lock again", time));
        new Picker(a, "App lock", now, false, new Picker.Chosen() {
            @Override public void on(Picker.Option o) {
                if (o.value.equals("time")) times(a);
                else if (o.value.equals(PIN)) a.startActivity(new Intent(a, LockActivity.class).putExtra("choose", true));
                else if (o.value.equals(PHONE) && !((KeyguardManager) a.getSystemService(Context.KEYGUARD_SERVICE)).isDeviceSecure()) {
                    new AlertDialog.Builder(a).setMessage("This phone has no screen lock. Set one in Android's settings first, or choose a Taproom PIN.").setPositiveButton("OK", null).show();
                } else if (!o.value.equals(now)) { set(o.value, ""); shield(a); if (Lock.on()) settings(a); }
            }
        }).show().fill(all, "");
    }

    private static void times(final Activity a) {
        List<Picker.Option> all = new ArrayList<Picker.Option>();
        for (int i = 0; i < SECONDS.length; i++) all.add(new Picker.Option(String.valueOf(SECONDS[i]), TIMES[i], ""));
        new Picker(a, "Lock again", String.valueOf(App.notes().getInt("lockAfter", 0)), false, new Picker.Chosen() {
            @Override public void on(Picker.Option o) { App.notes().edit().putInt("lockAfter", Integer.parseInt(o.value)).apply(); }
        }).show().fill(all, "It always locks when Android closes the app.");
    }
}
