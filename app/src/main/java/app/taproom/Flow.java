package app.taproom;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

/** Puts small views next to each other and starts a new line when one is full. */
final class Flow extends ViewGroup {
    private final int gap;

    Flow(Context c, int gap) { super(c); this.gap = gap; }

    @Override protected void onMeasure(int w, int h) {
        int width = MeasureSpec.getSize(w);
        for (int i = 0; i < getChildCount(); i++) getChildAt(i).measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
        setMeasuredDimension(width, place(width, false));
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) { place(r - l, true); }

    private int place(int width, boolean lay) {
        int x = 0, y = 0, line = 0;
        boolean back = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
        for (int i = 0; i < getChildCount(); i++) {
            View v = getChildAt(i);
            if (v.getVisibility() == GONE) continue;
            int w = v.getMeasuredWidth(), h = v.getMeasuredHeight();
            if (x > 0 && x + w > width) { x = 0; y += line + gap; line = 0; }
            if (lay) { int left = back ? width - x - w : x; v.layout(left, y, left + w, y + h); }
            x += w + gap;
            line = Math.max(line, h);
        }
        return y + line;
    }
}
