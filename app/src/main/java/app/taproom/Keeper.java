package app.taproom;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.service.notification.StatusBarNotification;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;

/** Keeps the app running while a reply is being written, and tells the person when one is ready. */
public class Keeper extends Service {
    private static final String STOP = "stop", WRITING = "writing", REPLIES = "replies";
    private static final int ONGOING = 1;
    private static final Set<Session> ACTIVE = new HashSet<Session>();
    private static PowerManager.WakeLock awake;

    @Override public IBinder onBind(Intent i) { return null; }

    /** Called on the main thread, always from something the person just did, so Android lets the service start. */
    static void begin(Context c, Session s) {
        ACTIVE.add(s);
        try {
            if (awake == null) {
                awake = ((PowerManager) c.getSystemService(Context.POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "taproom:reply");
                awake.setReferenceCounted(false);
            }
            // The limit is only there in case something goes wrong. The lock is given back as soon as the reply ends.
            awake.acquire(30 * 60 * 1000L);
            c.startService(new Intent(c, Keeper.class));
        } catch (RuntimeException ignored) {
            // The reply still works while the app is open.
        }
    }

    static void end(Context c, Session s) {
        ACTIVE.remove(s);
        if (!ACTIVE.isEmpty()) return;
        if (awake != null && awake.isHeld()) awake.release();
        c.stopService(new Intent(c, Keeper.class));
    }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        if (i != null && STOP.equals(i.getAction())) for (Session s : new ArrayList<Session>(ACTIVE)) s.stop();
        if (ACTIVE.isEmpty()) { stopSelf(); return START_NOT_STICKY; }
        Session s = ACTIVE.iterator().next();
        PendingIntent stop = PendingIntent.getService(this, 0, new Intent(this, Keeper.class).setAction(STOP), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification n = builder(this, WRITING).setSmallIcon(R.drawable.ic_chat).setColor(Ui.FILLED).setContentTitle(s.writing.equals(Session.PICTURE) ? "Making a picture…" : s.writing.equals(Session.MEMORY) ? "Updating the memory…" : Lock.on() ? "Writing a reply…" : s.name + " is writing…")
                .setOngoing(true).setContentIntent(open(this, s)).addAction(new Notification.Action.Builder(null, "Stop", stop).build()).build();
        try { startForeground(ONGOING, n); } catch (RuntimeException ignored) { }
        return START_NOT_STICKY;
    }

    /** Tells the person about a reply that ended while its chat wasn't on the screen. */
    static void tell(Context c, Session s, String title, String text) {
        if (!Notices.allowed(s.avatar)) return;
        // With the app lock on, names and messages stay inside the app.
        if (Lock.on()) { title = "New message"; text = "Unlock Taproom to read it."; }
        String line = text.replaceAll("[*#`\\s]+", " ").trim();
        if (line.length() > 300) line = line.substring(0, 300) + "…";
        // A locked phone only shows that there is something, unless the person allows more in Android's settings.
        Notification hidden = builder(c, REPLIES).setSmallIcon(R.drawable.ic_chat).setColor(Ui.FILLED).setContentTitle("New message").build();
        Notification n = builder(c, REPLIES).setSmallIcon(R.drawable.ic_chat).setColor(Ui.FILLED).setContentTitle(title).setContentText(line)
                .setStyle(new Notification.BigTextStyle().bigText(line)).setAutoCancel(true).setVisibility(Notification.VISIBILITY_PRIVATE).setPublicVersion(hidden)
                .setContentIntent(open(c, s)).build();
        try { manager(c).notify(s.avatar, id(s), n); } catch (RuntimeException ignored) { }
    }

    static void seen(Context c, Session s) { manager(c).cancel(s.avatar, id(s)); }

    /** Takes away what is shown about a character, or about all with null. The one while a reply is being written stays, because Android ties it to the work. */
    static void clear(Context c, String avatar) {
        try {
            for (StatusBarNotification n : manager(c).getActiveNotifications()) if (n.getTag() != null && (avatar == null || avatar.equals(n.getTag()))) manager(c).cancel(n.getTag(), n.getId());
        } catch (RuntimeException ignored) { }
    }

    private static int id(Session s) { int h = (s.avatar + "/" + s.file).hashCode(); return h == ONGOING ? 2 : h; }

    private static NotificationManager manager(Context c) { return (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE); }

    /** Opens the chat with the character list behind it, so that Back works as usual. */
    private static PendingIntent open(Context c, Session s) {
        Intent list = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        Intent chat = new Intent(c, ChatActivity.class).putExtra("avatar", s.avatar).putExtra("name", s.name).putExtra("file", s.file);
        return PendingIntent.getActivities(c, id(s), new Intent[]{list, chat}, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /** Android 8 added channels. They are reached by name because the free build tools only know Android 6. */
    @SuppressWarnings("deprecation")
    private static Notification.Builder builder(Context c, String channel) {
        if (Build.VERSION.SDK_INT >= 26) {
            try {
                Class<?> type = Class.forName("android.app.NotificationChannel");
                Object made = type.getConstructor(String.class, CharSequence.class, int.class)
                        .newInstance(channel, channel.equals(WRITING) ? "While a reply is being written" : "Finished replies", channel.equals(WRITING) ? 2 : 3);
                NotificationManager.class.getMethod("createNotificationChannel", type).invoke(manager(c), made);
                return Notification.Builder.class.getConstructor(Context.class, String.class).newInstance(c, channel);
            } catch (Exception ignored) { }
        }
        return new Notification.Builder(c);
    }
}
