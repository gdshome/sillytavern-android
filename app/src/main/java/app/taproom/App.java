package app.taproom;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import app.taproom.core.StClient;

public class App extends Application {
    static final Handler MAIN = new Handler(Looper.getMainLooper());
    static final ExecutorService IO = Executors.newFixedThreadPool(4);
    /** Open chats, so that a reply keeps arriving when its screen is closed and reopened. */
    static final Map<String, Session> SESSIONS = new HashMap<String, Session>();
    private static App app;
    private static StClient client;

    @Override public void onCreate() {
        super.onCreate();
        app = this;
        registerActivityLifecycleCallbacks(new Lock());
        watchWifi();
        final Thread.UncaughtExceptionHandler next = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override public void uncaughtException(Thread t, Throwable e) {
                StringWriter w = new StringWriter();
                e.printStackTrace(new PrintWriter(w));
                String text = "Taproom " + VERSION + ", Android " + Build.VERSION.RELEASE + ", " + Build.MANUFACTURER + " " + Build.MODEL + "\n" + w;
                notes().edit().putString("crash", text.length() > 6000 ? text.substring(0, 6000) : text).commit();
                if (next != null) next.uncaughtException(t, e);
            }
        });
    }

    static Context context() { return app; }

    static SharedPreferences notes() { return app.getSharedPreferences("notes", Context.MODE_PRIVATE); }

    static final String VERSION = "2.12";

    static java.io.File cache() { return app.getCacheDir(); }

    static Vault vault() { return new Vault(app); }

    static synchronized StClient client() {
        if (client == null) {
            Vault v = vault();
            client = new StClient(v.get("address"), v.get("home"), v.get("basicUser"), v.secret("basicPassword"), v.get("account"), v.secret("password"), v.get("accessId"), v.secret("accessSecret"));
        }
        return client;
    }

    /** The networks that are Wi-Fi. While the phone changes from one to another there can be two. */
    private static final java.util.Set<Network> WIFI = new java.util.HashSet<Network>();

    private static synchronized void wifi(Network n, boolean on) {
        if (on) WIFI.add(n); else WIFI.remove(n);
        if (client != null) client.wifi(!WIFI.isEmpty());
    }

    private void watchWifi() {
        try {
            ((ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE)).registerNetworkCallback(new NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), new ConnectivityManager.NetworkCallback() {
                @Override public void onAvailable(Network n) { wifi(n, true); }

                @Override public void onLost(Network n) { wifi(n, false); }
            });
        } catch (RuntimeException ignored) {
            // The app still finds out when a request fails.
        }
    }

    static synchronized void use(StClient c) {
        client = c;
        for (Session s : SESSIONS.values()) s.stop();
        SESSIONS.clear();
        Images.forget();
    }
}
