package app.taproom;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.LruCache;
import android.widget.ImageView;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import app.taproom.core.StClient;

/** Loads avatar thumbnails and keeps recent ones in memory. */
final class Images {
    private static final LruCache<String, Bitmap> CACHE = new LruCache<String, Bitmap>(12 * 1024 * 1024) {
        @Override protected int sizeOf(String key, Bitmap b) { return b.getByteCount(); }
    };
    private static final Map<String, Boolean> MISSING = Collections.synchronizedMap(new HashMap<String, Boolean>());

    private static final java.util.Set<String> LOADING = Collections.synchronizedSet(new java.util.HashSet<String>());

    private Images() { }

    /** Lets pictures that failed before be asked for again. */
    static void retry() { MISSING.clear(); }

    static void clear() { CACHE.evictAll(); MISSING.clear(); }

    static void show(final ImageView view, final String type, final String file) {
        final String key = type + "/" + file;
        boolean same = key.equals(view.getTag());
        view.setTag(key);
        Bitmap b = CACHE.get(key);
        view.setImageBitmap(b);
        if (b != null || file.isEmpty() || MISSING.containsKey(key) || same && LOADING.contains(key)) return;
        LOADING.add(key);
        final StClient client = App.client();
        App.IO.execute(new Runnable() {
            @Override public void run() {
                // The row may have been reused for another character while this waited.
                if (!key.equals(view.getTag())) { LOADING.remove(key); return; }
                Bitmap got = CACHE.get(key);
                if (got == null) {
                    try {
                        byte[] bytes = client.thumbnail(type, file);
                        BitmapFactory.Options o = new BitmapFactory.Options();
                        o.inJustDecodeBounds = true;
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, o);
                        // Thumbnails can be turned off on the server, which then sends the full picture.
                        int sample = 1;
                        while (o.outWidth / sample > 512) sample *= 2;
                        o = new BitmapFactory.Options();
                        o.inSampleSize = sample;
                        got = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, o);
                    } catch (Exception e) {
                        got = null;
                    }
                    if (got == null) MISSING.put(key, true); else CACHE.put(key, got);
                }
                LOADING.remove(key);
                if (got == null) return;
                final Bitmap done = got;
                App.MAIN.post(new Runnable() { @Override public void run() { if (key.equals(view.getTag())) view.setImageBitmap(done); } });
            }
        });
    }
}
