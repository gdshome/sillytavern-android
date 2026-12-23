package app.taproom.core;

import org.json.JSONObject;

import java.io.IOException;
import java.util.List;

/** Tests a connection step by step and says which step fails. */
public class Checkup {
    public static final int GOOD = 0, WARN = 1, BAD = 2;

    public interface Report { void step(String name, int result, String detail); }

    private final Report report;

    public Checkup(Report report) { this.report = report; }

    /** main and home each know one address only. home may be null. */
    public void run(StClient main, StClient home, JSONObject choices) {
        String version = connect(main, home == null ? "Address" : "Away address");
        String near = home == null ? null : connect(home, "Home address");
        StClient use = version != null ? main : near != null ? home : null;
        if (home != null && version != null && near == null) report.step("Home address", WARN, "This only matters while you're at home. Everywhere else Taproom uses the other address.");
        if (use == null) return;
        Setup s;
        try { s = Setup.load(use, choices); } catch (IOException e) { report.step("Settings", BAD, e.getMessage()); return; }
        ai(use, s);
        pictures(use, s);
    }

    private String connect(StClient c, String name) {
        try {
            String v = c.connect();
            report.step(name, GOOD, "SillyTavern " + v + " answered" + (c.behindCloudflare() ? " through Cloudflare" : "") + ".");
            report.step("Sign-in", GOOD, c.signsIn() ? "Your account was accepted." : "This server doesn't ask for an account.");
            return v;
        } catch (IOException e) {
            int k = e instanceof StException ? ((StException) e).kind : 0;
            if (k == StException.NEED_LOGIN || k == StException.NEED_BASIC || k == StException.BLOCKED || k == StException.NEED_ACCESS) report.step(name, GOOD, "Something answered" + (c.behindCloudflare() ? " through Cloudflare" : "") + ".");
            report.step(k == StException.NEED_LOGIN ? "Sign-in" : k == StException.NEED_BASIC ? "Basic auth" : k == StException.BLOCKED ? "Whitelist" : k == StException.NEED_ACCESS || k == StException.CLOUDFLARE ? "Cloudflare" : name, BAD, e.getMessage());
            return null;
        }
    }

    private void ai(StClient c, Setup s) {
        if (s.unsupported() != null) { report.step("AI service", BAD, s.unsupported()); return; }
        String what = s.source() + (s.model().isEmpty() ? "" : ", " + s.model());
        if (Models.fixed(s)) report.step("AI service", WARN, what + ". This service can only be tested by sending a message.");
        else {
            List<String> found = Models.ask(c, s);
            if (found.isEmpty()) report.step("AI service", WARN, what + " didn't list any models. If messages fail, check its key or address in SillyTavern.");
            else report.step("AI service", GOOD, what + ".");
        }
        if (!s.streams()) report.step("Streaming", c.behindCloudflare() ? BAD : WARN, c.behindCloudflare() ? "Streaming is off. Cloudflare cuts off slow replies without it. Turn it on in SillyTavern." : "Streaming is off, so replies appear all at once. You can turn it on in SillyTavern.");
        else report.step("Streaming", GOOD, "Replies appear as they are written.");
    }

    private void pictures(StClient c, Setup s) {
        try {
            Painter p = new Painter(c, s, new JSONObject(), new Macros(), null);
            Boolean up = p.ping();
            if (up == null) report.step("Pictures", WARN, "Set to " + p.source() + ". It can only be tested by making a picture.");
            else if (up) report.step("Pictures", GOOD, "The image server (" + p.source() + ") answered.");
            else report.step("Pictures", BAD, "SillyTavern can't reach the image server (" + p.source() + "). Check that it is running with its API turned on.");
        } catch (IOException e) {
            report.step("Pictures", WARN, e.getMessage());
        }
    }
}
