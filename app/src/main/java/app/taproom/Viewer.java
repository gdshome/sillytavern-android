package app.taproom;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Bitmap;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.util.Collections;
import java.util.List;

/** Shows pictures on the whole screen. A tap closes it, and a swipe goes to the next one. */
final class Viewer {
    interface Delete { boolean can(String path); void on(String path); }

    private final Dialog dialog;
    private final List<String> paths;
    private final ImageView image;
    private final ProgressBar wait;
    private final TextView count;
    private final String title;
    private int at;
    private ImageButton bin;
    private Delete delete;

    static Viewer one(Activity a, String path, String title) { return new Viewer(a, Collections.singletonList(path), 0, title, null); }

    Viewer(Activity a, List<String> paths, int start, String title, final Delete delete) {
        this.paths = paths;
        this.title = title;
        at = start;
        dialog = new Dialog(a, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        FrameLayout box = new FrameLayout(a);
        wait = new ProgressBar(a);
        image = new ImageView(a);
        box.addView(image, new FrameLayout.LayoutParams(Ui.FILL, Ui.FILL));
        box.addView(wait, new FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.CENTER));
        image.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View w) { close(); } });
        final int far = Ui.dp(a, 48);
        final boolean[] moved = {false};
        final GestureDetector swipes = new GestureDetector(a, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) { moved[0] = false; return false; }

            @Override public boolean onScroll(MotionEvent from, MotionEvent to, float dx, float dy) { moved[0] = true; return false; }

            @Override public boolean onFling(MotionEvent from, MotionEvent to, float vx, float vy) {
                if (from == null || to == null || Math.abs(to.getX() - from.getX()) < far || Math.abs(vx) < Math.abs(vy)) return false;
                step(to.getX() < from.getX() ? 1 : -1);
                return true;
            }
        });
        image.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View v, MotionEvent e) {
                boolean done = swipes.onTouchEvent(e);
                if (!done && !(moved[0] && e.getActionMasked() == MotionEvent.ACTION_UP)) return false;
                // A swipe must not count as a tap as well.
                MotionEvent c = MotionEvent.obtain(e);
                c.setAction(MotionEvent.ACTION_CANCEL);
                v.onTouchEvent(c);
                c.recycle();
                return true;
            }
        });

        LinearLayout top = Ui.row(a);
        top.setBackgroundColor(0x99121016);
        ImageButton shut = Ui.icon(a, R.drawable.ic_close, "Close", Ui.TEXT);
        shut.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { close(); } });
        top.addView(shut);
        count = Ui.text(a, "", 15, Ui.TEXT);
        count.setGravity(Gravity.CENTER);
        top.addView(count, Ui.grow(Ui.WRAP));
        if (paths.size() > 1) {
            ImageButton left = Ui.icon(a, R.drawable.ic_left, "Previous picture", Ui.TEXT), right = Ui.icon(a, R.drawable.ic_right, "Next picture", Ui.TEXT);
            left.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { step(-1); } });
            right.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { step(1); } });
            top.addView(left);
            top.addView(right);
        }
        if (delete != null) {
            ImageButton bin = Ui.icon(a, R.drawable.ic_delete, "Delete picture", Ui.TEXT);
            bin.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { delete.on(Viewer.this.paths.get(at)); } });
            top.addView(bin);
            this.bin = bin;
            this.delete = delete;
        }
        box.addView(top, new FrameLayout.LayoutParams(Ui.FILL, Ui.WRAP, Gravity.TOP));
        dialog.setContentView(box);
        // The app lock hides screens, but a dialog has a window of its own.
        if (Lock.on()) dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        load();
        dialog.show();
    }

    void close() { dialog.dismiss(); }

    /** Called when the screen under it goes away, so that no picture stays above the app lock. */
    void left(Activity a) { if (Lock.on() || a.isFinishing()) close(); }

    private void step(int by) {
        if (paths.size() < 2) return;
        at = (at + by + paths.size()) % paths.size();
        load();
    }

    private void load() {
        final int now = at;
        String path = paths.get(at);
        if (bin != null) bin.setVisibility(delete.can(path) ? View.VISIBLE : View.GONE);
        count.setText(paths.size() > 1 ? (at + 1) + " / " + paths.size() : "");
        image.setContentDescription((title.isEmpty() ? "Picture" + (paths.size() > 1 ? " " + (at + 1) : "") : title) + ". Tap to close.");
        image.setImageDrawable(null);
        wait.setVisibility(View.VISIBLE);
        final boolean[] sharp = {false};
        // A smaller copy that is already here shows at once and is replaced by the sharp one.
        Images.load(paths.size() > 1 ? Images.TILE : Images.CHAT, path, new Images.Done() { @Override public void got(Bitmap b) { if (now == at && !sharp[0]) image.setImageBitmap(b); } });
        Images.load(Images.VIEW, path, new Images.Done() { @Override public void got(Bitmap b) { if (now != at) return; sharp[0] = true; wait.setVisibility(View.GONE); image.setImageBitmap(b); } });
    }
}
