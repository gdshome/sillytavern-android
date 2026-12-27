package app.taproom;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.LruCache;
import android.widget.ImageView;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import app.taproom.core.StClient;

/** Loads character pictures. Recent ones stay in memory, and shrunken copies of full ones stay in the cache folder. */
final class Images {
    interface Done { void got(Bitmap b); }

    static final String SMALL = "small", FULL = "full";
    /** Pictures inside chats, given as a path on the server: for a bubble or backdrop, and for the whole screen. */
    static final String CHAT = "chat", VIEW = "view", TILE = "tile";

    private static final LruCache<String, Bitmap> CACHE = new LruCache<String, Bitmap>((int) Math.min(64L << 20, Runtime.getRuntime().maxMemory() / 5)) {
        @Override protected int sizeOf(String key, Bitmap b) { return b.getByteCount(); }
    };
    /** A pool of its own, so that a screen of pictures doesn't hold up chats. */
    private static final ExecutorService POOL = Executors.newFixedThreadPool(3);
    // Everything below is only used on the main thread.
    private static final Set<String> MISSING = new HashSet<String>();
    private static final Map<String, List<Done>> WAITING = new HashMap<String, List<Done>>();

    private Images() { }

    /** When each character's file last changed on the server. A new picture always changes it. */
    private static android.content.SharedPreferences versions() { return App.context().getSharedPreferences("versions", android.content.Context.MODE_PRIVATE); }

    static String version(String avatar) { return versions().getString(avatar, "0"); }

    /** Takes characters as the server describes them. */
    static void note(List<org.json.JSONObject> characters) {
        android.content.SharedPreferences.Editor e = versions().edit();
        for (org.json.JSONObject c : characters) {
            long t = (long) app.taproom.core.J.num(c, "date_added", 0);
            if (t > 0) e.putString(app.taproom.core.J.str(c, "avatar"), String.valueOf(t));
        }
        e.apply();
    }

    private static boolean face(String size) { return size.equals(SMALL) || size.equals(FULL); }

    private static String key(String size, String file) { return size + "/" + file + (face(size) ? "@" + version(file) : ""); }

    /** Lets pictures that failed before be asked for again. */
    static void retry() { MISSING.clear(); }

    /** Drops every copy, for when pictures were changed on the server or the server is another one. */
    static void forget() {
        app.taproom.core.Rewards.forget();
        app.taproom.core.Extras.forget();
        CACHE.evictAll();
        MISSING.clear();
        // Moving on to a new folder makes the old copies unusable at once. Deleting them can take its time.
        final File old = folder();
        App.notes().edit().putInt("pictures", App.notes().getInt("pictures", 0) + 1).apply();
        POOL.execute(new Runnable() {
            @Override public void run() {
                File[] all = old.listFiles();
                if (all != null) for (File f : all) f.delete();
                old.delete();
            }
        });
    }

    static File folder() { return new File(App.cache(), "pictures" + App.notes().getInt("pictures", 0)); }

    static void show(final ImageView view, String size, String file) {
        final String key = key(size, file);
        if (key.equals(view.getTag()) && view.getDrawable() != null) return;
        view.setTag(key);
        view.setImageDrawable(null);
        load(size, file, new Done() { @Override public void got(Bitmap b) { if (key.equals(view.getTag())) view.setImageBitmap(b); } });
    }

    /** Calls back at once when the picture is in memory, later when it has to be fetched, and never when there is none. */
    static void load(final String size, final String file, Done done) {
        final String key = key(size, file), version = face(size) ? version(file) : "";
        Bitmap ready = CACHE.get(key);
        if (ready != null) { done.got(ready); return; }
        if (file.isEmpty() || MISSING.contains(key)) return;
        List<Done> others = WAITING.get(key);
        if (others != null) { others.add(done); return; }
        others = new ArrayList<Done>();
        others.add(done);
        WAITING.put(key, others);
        final StClient client = App.client();
        POOL.execute(new Runnable() {
            @Override public void run() {
                Bitmap b = null;
                try { b = size.equals(VIEW) ? shrink(client.file(file), 1200) : !size.equals(SMALL) ? full(client, file, size, version) : shrink(client.thumbnail("avatar", file, version), 256); } catch (Exception ignored) { } catch (OutOfMemoryError ignored) { }
                final Bitmap got = b;
                App.MAIN.post(new Runnable() {
                    @Override public void run() {
                        List<Done> all = WAITING.remove(key);
                        // The person may have switched to another server in the meantime.
                        if (client != App.client()) return;
                        if (got == null) { MISSING.add(key); return; }
                        CACHE.put(key, got);
                        if (all != null) for (Done d : all) d.got(got);
                    }
                });
            }
        });
    }

    private static Bitmap full(StClient client, String file, String size, String version) throws Exception {
        File dir = folder();
        String name = Integer.toHexString((client.base() + "|" + file).hashCode()) + "-" + file.length() + (size.equals(TILE) ? "t" : "") + "@";
        File saved = new File(dir, name + version + ".jpg");
        if (saved.exists()) {
            Bitmap b = BitmapFactory.decodeFile(saved.getPath());
            if (b != null) return b;
        }
        Bitmap b = shrink(size.equals(FULL) ? client.picture(file, version) : client.file(file), size.equals(CHAT) ? 720 : size.equals(TILE) ? 240 : 480);
        if (b == null) return null;
        dir.mkdirs();
        // The copy of the picture before the change is of no use any more.
        File[] old = dir.listFiles();
        if (!version.isEmpty() && old != null) for (File f : old) if (f.getName().startsWith(name)) f.delete();
        File part = new File(dir, saved.getName() + "." + Thread.currentThread().getId());
        FileOutputStream out = new FileOutputStream(part);
        boolean whole;
        try { whole = b.compress(Bitmap.CompressFormat.JPEG, 88, out); } finally { out.close(); }
        if (!whole || !part.renameTo(saved)) part.delete();
        return b;
    }

    /** Decodes at the smallest halving that is still at least this wide. */
    static Bitmap shrink(byte[] bytes, int width) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, o);
        int sample = 1;
        while (o.outWidth / (sample * 2) >= width) sample *= 2;
        o = new BitmapFactory.Options();
        o.inSampleSize = sample;
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.length, o);
    }
}
