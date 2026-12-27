package app.taproom;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.widget.Toast;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

import app.taproom.core.J;

/**
 * Tells the person when GitHub has a newer version. The request carries nothing about the person or their server.
 * The browser downloads the file, and Android only installs it when it has the same signature.
 */
final class Updates {
    private static final String LATEST = "https://raw.githubusercontent.com/gdshome/sillytavern-android/main/releases/latest.json";
    private static final String FILES = "https://github.com/gdshome/sillytavern-android/raw/main/releases/Taproom-";
    private static final long DAY = 24L * 60 * 60 * 1000;
    private static boolean busy;

    private Updates() { }

    static boolean daily() { return App.notes().getBoolean("updates", true); }

    static void flip() { App.notes().edit().putBoolean("updates", !daily()).apply(); }

    /** Once a day by itself. asked is for the button, which also answers when there is nothing new. */
    static void look(final Activity a, final boolean asked) {
        long now = System.currentTimeMillis(), last = App.notes().getLong("updatesLooked", 0);
        if (busy || !asked && (!daily() || last <= now && now - last < DAY)) return;
        busy = true;
        App.IO.execute(new Runnable() {
            @Override public void run() {
                JSONObject found = null;
                try { found = read(); } catch (IOException ignored) { } catch (JSONException ignored) { }
                final JSONObject got = found;
                App.MAIN.post(new Runnable() { @Override public void run() { busy = false; answer(a, got, asked); } });
            }
        });
    }

    private static void answer(final Activity a, JSONObject o, boolean asked) {
        if (o != null) App.notes().edit().putLong("updatesLooked", System.currentTimeMillis()).apply();
        if (a.isDestroyed() || a.isFinishing()) return;
        if (o == null) { if (asked) Toast.makeText(a, "GitHub couldn't be reached. Try again later.", Toast.LENGTH_LONG).show(); return; }
        final int code = J.integer(o, "code", 0);
        final String version = J.str(o, "version");
        // The version becomes a part of an address, so nothing else is accepted.
        if (code <= mine(a) || !version.matches("[0-9]+(\\.[0-9]+)*")) { if (asked) Toast.makeText(a, "Taproom " + App.VERSION + " is the newest version.", Toast.LENGTH_LONG).show(); return; }
        if (!asked && App.notes().getInt("updatesTold", 0) >= code) return;
        App.notes().edit().putInt("updatesTold", code).apply();
        new AlertDialog.Builder(a).setTitle("Taproom " + version + " is out").setMessage(J.str(o, "what") + "\n\nYour browser downloads it. Open the file to install it over this version. Your settings stay.")
                .setPositiveButton("Download", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        try { a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(FILES + version + ".apk"))); } catch (ActivityNotFoundException e) { Toast.makeText(a, "This phone has no browser.", Toast.LENGTH_LONG).show(); }
                    }
                }).setNegativeButton("Later", null).show();
    }

    private static int mine(Activity a) { try { return a.getPackageManager().getPackageInfo(a.getPackageName(), 0).versionCode; } catch (PackageManager.NameNotFoundException e) { return Integer.MAX_VALUE; } }

    private static JSONObject read() throws IOException, JSONException {
        HttpURLConnection c = (HttpURLConnection) new URL(LATEST).openConnection();
        try {
            c.setConnectTimeout(10000);
            c.setReadTimeout(10000);
            c.setUseCaches(false);
            if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
            InputStream in = c.getInputStream();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] b = new byte[4096];
            for (int n; (n = in.read(b)) > 0 && out.size() < 65536; ) out.write(b, 0, n);
            return new JSONObject(out.toString("UTF-8"));
        } finally { c.disconnect(); }
    }
}
