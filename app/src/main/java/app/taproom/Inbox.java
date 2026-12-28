package app.taproom;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;

import org.json.JSONObject;

import java.io.IOException;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import app.taproom.core.Chat;
import app.taproom.core.J;
import app.taproom.core.Mail;
import app.taproom.core.StClient;

/** Asks about twice an hour whether a character wrote first, and shows a notification. Only with the Character Messages plugin. */
public final class Inbox extends JobService {
    private static final int JOB = 7;
    private static final long OFTEN = 30 * 60 * 1000;

    @Override public boolean onStartJob(final JobParameters p) {
        if (!Notices.on()) { jobs().cancel(JOB); return false; }
        App.IO.execute(new Runnable() {
            @Override public void run() {
                try { look(App.client(), true); } catch (IOException ignored) { } catch (RuntimeException ignored) { }
                jobFinished(p, false);
            }
        });
        return true;
    }

    @Override public boolean onStopJob(JobParameters p) { return false; }

    private static String key(StClient c) { return "mail:" + c.base() + "|" + App.vault().get("account"); }

    /** Whether the server had the plugin at the last look. */
    private static boolean on(StClient c) { return App.notes().getBoolean(key(c), false); }

    private static long checked;

    private static JobScheduler jobs() { return (JobScheduler) App.context().getSystemService(Context.JOB_SCHEDULER_SERVICE); }

    /** After the switch for all notifications was used. Without notifications there is nothing to look for in the background. */
    static void changed() {
        if (!Notices.on()) { jobs().cancel(JOB); return; }
        checked = 0;
        check();
    }

    /** Finds out whether the plugin is there, while the app is open anyway. */
    static void check() {
        if (App.vault().get("address").isEmpty() || checked != 0 && System.nanoTime() - checked < 600000000000L) return;
        checked = System.nanoTime();
        App.IO.execute(new Runnable() {
            @Override public void run() { try { look(App.client(), false); } catch (IOException ignored) { } catch (RuntimeException ignored) { } }
        });
    }

    private static void look(StClient client, boolean tell) throws IOException {
        List<JSONObject> all = Mail.waiting(client);
        App.notes().edit().putBoolean(key(client), all != null).apply();
        JobScheduler jobs = jobs();
        if (all == null || !Notices.on()) { jobs.cancel(JOB); return; }
        if (!tell) {
            boolean there = false;
            for (JobInfo j : jobs.getAllPendingJobs()) if (j.getId() == JOB) there = true;
            // Scheduling it again would start its half hour again.
            if (!there) jobs.schedule(new JobInfo.Builder(JOB, new ComponentName(App.context(), Inbox.class)).setPeriodic(OFTEN).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build());
            return;
        }
        Set<String> told = new LinkedHashSet<String>(Arrays.asList(App.notes().getString("mailTold", "").split(",")));
        for (final JSONObject m : all) {
            // One from a muted character isn't marked, so it is still told when the person switches that character on again. Until then it only shows in an open chat.
            if (!Notices.muted(J.str(m, "avatar")) && !told.add(J.str(m, "id"))) continue;
            App.MAIN.post(new Runnable() {
                @Override public void run() {
                    String avatar = J.str(m, "avatar");
                    for (Session s : App.SESSIONS.values()) if (s.avatar.equals(avatar) && s.screen != null) { s.refresh(); return; }
                    Keeper.tell(App.context(), new Session(avatar, J.str(m, "name"), Chat.plainName(J.str(m, "file"))), J.str(m, "name"), J.str(m, "text"));
                }
            });
        }
        String[] ids = told.toArray(new String[0]);
        App.notes().edit().putString("mailTold", android.text.TextUtils.join(",", Arrays.copyOfRange(ids, Math.max(0, ids.length - 50), ids.length))).apply();
    }

    /** Before a chat is read. A problem here must not keep the chat from opening. */
    static void deliver(StClient client, String avatar) {
        if (!on(client)) return;
        try { Mail.deliver(client, avatar); } catch (IOException ignored) { }
    }
}
