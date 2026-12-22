package app.taproom;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import app.taproom.core.Pin;

/** The lock screen. With "choose" it sets a new Taproom PIN instead. */
public class LockActivity extends Activity {
    private boolean choosing, waiting, asked, checking;
    private String typed = "", first;
    private TextView message;
    private LinearLayout dots;
    private final Runnable tick = new Runnable() { @Override public void run() { countdown(); } };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        choosing = getIntent().getBooleanExtra("choose", false);
        waiting = state != null && state.getBoolean("waiting");
        getWindow().setBackgroundDrawable(new Cover(null));
        getWindow().setStatusBarColor(0);
        getWindow().setNavigationBarColor(0);
        int side = Ui.dp(this, 24);
        LinearLayout page = Ui.column(this);
        page.setGravity(Gravity.CENTER);
        page.setPadding(side, side, side, side);
        ImageView mug = new ImageView(this);
        mug.setImageResource(R.drawable.ic_mug);
        page.addView(mug, Ui.size(Ui.dp(this, 128), Ui.dp(this, 128)));
        TextView title = Ui.title(this, choosing ? "Choose a Taproom PIN" : "Taproom is locked", 22);
        title.setGravity(Gravity.CENTER);
        page.addView(title);
        message = Ui.text(this, "", 15, Ui.MUTED);
        message.setGravity(Gravity.CENTER);
        message.setMinLines(2);
        message.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
        message.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        page.addView(message);
        if (choosing || Lock.mode().equals(Lock.PIN)) keypad(page);
        else {
            TextView open = Ui.button(this, "Unlock", true);
            open.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { askPhone(); } });
            page.addView(open, Ui.size(Ui.dp(this, 200), Ui.WRAP));
        }
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(page);
        setContentView(scroll);
        prompt();
    }

    private void prompt() { message.setText(choosing ? "Use " + Pin.SHORTEST + " to " + Pin.LONGEST + " digits, then tap the tick." : Lock.mode().equals(Lock.PIN) ? "Enter your PIN" : "Unlock it the way you unlock your phone."); }

    @Override protected void onSaveInstanceState(Bundle b) { super.onSaveInstanceState(b); b.putBoolean("waiting", waiting); }

    @Override protected void onResume() {
        super.onResume();
        if (choosing) return;
        if (!Lock.isLocked()) { finish(); return; }
        if (Lock.mode().equals(Lock.PIN)) countdown();
        // Ask once by itself. After a cancel the person uses the button, so that they aren't asked in a loop.
        else {
            // An answer from Android arrives before this, so none can be outstanding here.
            waiting = false;
            if (!asked) askPhone();
        }
    }

    @Override protected void onPause() { super.onPause(); App.MAIN.removeCallbacks(tick); }

    @Override protected void onStop() {
        super.onStop();
        if (!waiting) asked = false;
        // Someone else must not find the phone with a new PIN half chosen.
        if (choosing && !isChangingConfigurations()) finish();
    }

    @Override public void onBackPressed() { if (choosing) super.onBackPressed(); else moveTaskToBack(true); }

    private void open() {
        Lock.unlock();
        finish();
        overridePendingTransition(0, android.R.anim.fade_out);
    }

    // ---- The phone's own lock ----

    @SuppressWarnings("deprecation")
    private void askPhone() {
        if (waiting) return;
        asked = true;
        KeyguardManager k = (KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
        Intent i = k.createConfirmDeviceCredentialIntent("Unlock Taproom", "");
        if (i == null) {
            // Android only lets the owner remove the screen lock, and without one there is nothing left to ask for.
            Lock.set(Lock.OFF, "");
            Toast.makeText(this, "This phone no longer has a screen lock, so Taproom's lock is off.", Toast.LENGTH_LONG).show();
            open();
            return;
        }
        waiting = true;
        try { startActivityForResult(i, 1); } catch (RuntimeException e) { waiting = false; message.setText("Android couldn't show its unlock screen. Try again."); }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        waiting = false;
        if (request == 1 && result == RESULT_OK) open();
    }

    // ---- Taproom PIN ----

    private void keypad(LinearLayout page) {
        dots = Ui.row(this);
        dots.setGravity(Gravity.CENTER);
        page.addView(dots, Ui.size(Ui.FILL, Ui.dp(this, 32)));
        String[] keys = {"1", "2", "3", "4", "5", "6", "7", "8", "9", "<", "0", "ok"};
        LinearLayout row = null;
        int size = Ui.dp(this, 68), gap = Ui.dp(this, 8);
        for (int i = 0; i < keys.length; i++) {
            if (i % 3 == 0) { row = Ui.row(this); row.setGravity(Gravity.CENTER); page.addView(row); }
            final String key = keys[i];
            View v;
            if (key.equals("<") || key.equals("ok")) {
                boolean ok = key.equals("ok");
                ImageButton b = Ui.icon(this, ok ? R.drawable.ic_tick : R.drawable.ic_left, ok ? "Done" : "Delete a digit", Ui.TEXT);
                b.setBackground(Ui.press(this, ok ? Ui.round(this, Ui.FILLED, 34) : null, 34));
                v = b;
            } else {
                TextView t = Ui.text(this, key, 26, Ui.TEXT);
                t.setGravity(Gravity.CENTER);
                t.setBackground(Ui.press(this, Ui.round(this, Ui.RAISED, 34), 34));
                v = t;
            }
            v.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View w) { key(key); } });
            LinearLayout.LayoutParams p = Ui.size(size, size);
            p.setMargins(gap, gap / 2, gap, gap / 2);
            row.addView(v, p);
        }
        dots();
    }

    private void dots() {
        dots.removeAllViews();
        for (int i = 0; i < typed.length(); i++) {
            View d = new View(this);
            d.setBackground(Ui.round(this, Ui.ACCENT, 7));
            LinearLayout.LayoutParams p = Ui.size(Ui.dp(this, 14), Ui.dp(this, 14));
            p.setMargins(Ui.dp(this, 6), 0, Ui.dp(this, 6), 0);
            dots.addView(d, p);
        }
        dots.setContentDescription(typed.length() + " digits entered");
    }

    private void key(String key) {
        if (checking || !choosing && left() > 0) return;
        if (key.equals("ok")) { done(); return; }
        if (key.equals("<")) { if (!typed.isEmpty()) typed = typed.substring(0, typed.length() - 1); }
        else if (typed.length() < Pin.LONGEST) typed += key;
        dots();
    }

    private void done() {
        if (typed.length() < Pin.SHORTEST) { message.setText("A PIN has at least " + Pin.SHORTEST + " digits."); return; }
        final String pin = typed;
        typed = "";
        dots();
        if (choosing) {
            if (first == null) { first = pin; message.setText("Enter it once more."); return; }
            if (!first.equals(pin)) { first = null; message.setText("Those two were different. Choose a PIN again."); return; }
        }
        checking = true;
        message.setText(choosing ? "Saving…" : "Checking…");
        final String saved = App.notes().getString("pin", "");
        // The hash is slow on purpose, so it is kept off the main thread.
        App.IO.execute(new Runnable() {
            @Override public void run() {
                final String made = choosing ? Pin.seal(pin) : "";
                final boolean right = !choosing && Pin.opens(pin, saved);
                App.MAIN.post(new Runnable() { @Override public void run() { checked(made, right); } });
            }
        });
    }

    private void checked(String made, boolean right) {
        checking = false;
        if (isFinishing() || isDestroyed()) return;
        if (choosing) {
            Lock.set(Lock.PIN, made);
            Toast.makeText(this, "Taproom's lock is on.", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        if (right) {
            App.notes().edit().putInt("wrongPins", 0).putLong("pinWait", 0).apply();
            open();
            return;
        }
        int wrong = App.notes().getInt("wrongPins", 0) + 1;
        // Saved at once, so that closing the app doesn't give more tries.
        App.notes().edit().putInt("wrongPins", wrong).putLong("pinWait", Pin.wait(wrong) == 0 ? 0 : System.currentTimeMillis() + Pin.wait(wrong) * 1000L).commit();
        message.setText("That PIN isn't right.");
        if (Pin.wait(wrong) > 0) countdown();
    }

    /** Seconds until another try is allowed. A changed clock can't make it longer than the longest wait. */
    private int left() {
        long until = App.notes().getLong("pinWait", 0), ms = until - System.currentTimeMillis();
        return ms <= 0 ? 0 : (int) Math.min(Pin.wait(App.notes().getInt("wrongPins", 0)), (ms + 999) / 1000);
    }

    private void countdown() {
        App.MAIN.removeCallbacks(tick);
        int s = left();
        if (s == 0) { if (App.notes().getLong("pinWait", 0) > 0) { App.notes().edit().putLong("pinWait", 0).apply(); prompt(); } return; }
        message.setText("Too many wrong tries. Try again in " + (s >= 60 ? s / 60 + " min " + s % 60 + " s." : s + " s."));
        App.MAIN.postDelayed(tick, 1000);
    }
}
