package app.taproom;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Colours and small view builders shared by the screens. */
final class Ui {
    static final int GROUND = 0xFF121016, SURFACE = 0xFF211E2A, RAISED = 0xFF2E2A3B, ACCENT = 0xFFB3A3FF, FILLED = 0xFF6A52D0, TEXT = 0xFFFFFFFF, MUTED = 0xFFB4AFC2, ERROR = 0xFFFFA59A;
    /** Chat bubbles let some of the picture through. */
    static final int THEIRS = 0xE64F3FA3, MINE = 0xD92A2733, SPEECH = 0xFFFFE2A6, ACTION = 0xFFD6D0F0;
    static final int FILL = ViewGroup.LayoutParams.MATCH_PARENT, WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    private Ui() { }

    static final int HEART = 0xFFFF5C7A;

    static int dp(Context c, float v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }

    static LinearLayout column(Context c) { LinearLayout l = new LinearLayout(c); l.setOrientation(LinearLayout.VERTICAL); return l; }

    static LinearLayout row(Context c) { LinearLayout l = new LinearLayout(c); l.setGravity(Gravity.CENTER_VERTICAL); return l; }

    static LinearLayout.LayoutParams size(int w, int h) { return new LinearLayout.LayoutParams(w, h); }

    static LinearLayout.LayoutParams grow(int h) { return new LinearLayout.LayoutParams(0, h, 1); }

    static TextView text(Context c, String s, float sp, int color) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        return t;
    }

    static TextView title(Context c, String s, float sp) {
        TextView t = text(c, s, sp, TEXT);
        t.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        return t;
    }

    static Drawable round(Context c, int color, float radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(c, radius));
        return d;
    }

    static Drawable press(Context c, Drawable content, float radius) {
        return new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), content, round(c, 0xFFFFFFFF, radius));
    }

    static Drawable heart(Context c, int size) {
        Drawable d = c.getDrawable(R.drawable.ic_heart).mutate();
        d.setTint(HEART);
        d.setBounds(0, 0, dp(c, size), dp(c, size));
        return d;
    }

    static ImageButton icon(Context c, int drawable, String label, int color) {
        ImageButton b = new ImageButton(c);
        b.setImageResource(drawable);
        b.setColorFilter(color);
        b.setContentDescription(label);
        b.setBackground(press(c, null, 24));
        b.setScaleType(ImageView.ScaleType.CENTER);
        b.setLayoutParams(size(dp(c, 48), dp(c, 48)));
        return b;
    }

    static TextView button(Context c, String s, boolean main) {
        TextView b = text(c, s, 16, main ? TEXT : ACCENT);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(dp(c, 48));
        b.setPadding(dp(c, 20), dp(c, 10), dp(c, 20), dp(c, 10));
        b.setBackground(press(c, round(c, main ? FILLED : RAISED, 24), 24));
        b.setClickable(true);
        b.setFocusable(true);
        return b;
    }

    static EditText field(Context c, String hint, int type) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setInputType(type);
        if ((type & InputType.TYPE_TEXT_VARIATION_PASSWORD) == InputType.TYPE_TEXT_VARIATION_PASSWORD) e.setTypeface(Typeface.DEFAULT);
        e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        e.setTextColor(TEXT);
        e.setHintTextColor(MUTED);
        e.setBackground(round(c, RAISED, 24));
        e.setPadding(dp(c, 16), dp(c, 12), dp(c, 16), dp(c, 12));
        e.setMinHeight(dp(c, 48));
        return e;
    }

    static ImageView picture(final Context c, int width, int height, final float radius) {
        ImageView v = new ImageView(c);
        v.setScaleType(ImageView.ScaleType.CENTER_CROP);
        v.setBackgroundColor(RAISED);
        v.setLayoutParams(size(dp(c, width), dp(c, height)));
        v.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline o) { o.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(c, radius)); }
        });
        v.setClipToOutline(true);
        v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return v;
    }

    static void hideKeyboard(Activity a) {
        View v = a.getCurrentFocus();
        if (v != null) ((InputMethodManager) a.getSystemService(Context.INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(v.getWindowToken(), 0);
    }

    static String message(Throwable e) { return e.getMessage() == null ? "Something went wrong (" + e.getClass().getSimpleName() + ")." : e.getMessage(); }
}
