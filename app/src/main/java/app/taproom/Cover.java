package app.taproom;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

/** The chat's backdrop: the character's picture filling the window from the top, darkened where text sits on it. */
final class Cover extends Drawable {
    private final Bitmap picture;
    private final Paint image = new Paint(Paint.FILTER_BITMAP_FLAG), shade = new Paint();

    /** A null picture gives a plain dark violet backdrop. */
    Cover(Bitmap picture) { this.picture = picture; }

    @Override protected void onBoundsChange(Rect b) {
        if (b.isEmpty()) return;
        if (picture == null) {
            shade.setShader(new LinearGradient(0, 0, 0, b.height(), 0xFF2A2145, Ui.GROUND, Shader.TileMode.CLAMP));
            return;
        }
        float scale = Math.max((float) b.width() / picture.getWidth(), (float) b.height() / picture.getHeight());
        Matrix m = new Matrix();
        m.setScale(scale, scale);
        m.postTranslate((b.width() - picture.getWidth() * scale) / 2, 0);
        BitmapShader s = new BitmapShader(picture, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        s.setLocalMatrix(m);
        image.setShader(s);
        shade.setShader(new LinearGradient(0, 0, 0, b.height(), new int[]{0xB3121016, 0x33121016, 0x4D121016, 0xE6121016}, new float[]{0, 0.18f, 0.6f, 1}, Shader.TileMode.CLAMP));
    }

    @Override public void draw(Canvas c) {
        if (picture != null) c.drawRect(getBounds(), image);
        c.drawRect(getBounds(), shade);
    }

    @Override public void setAlpha(int a) { }

    @Override public void setColorFilter(ColorFilter f) { }

    @Override public int getOpacity() { return PixelFormat.OPAQUE; }
}
