package app.taproom.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.URLEncoder;
import java.net.UnknownHostException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.net.ssl.SSLException;

/** Talks to SillyTavern's own HTTP endpoints: the session cookie, the CSRF token and JSON posts. */
public class StClient {
    public interface Sink {
        /** Gets each SSE data payload, or one whole JSON body when the server didn't stream. */
        void onData(String data, boolean streamed) throws IOException;
    }

    /** Lets another thread stop a running generation. */
    public static class Cancel {
        volatile boolean cancelled;
        private HttpURLConnection connection;

        public boolean isCancelled() { return cancelled; }

        public void cancel() {
            cancelled = true;
            final HttpURLConnection c;
            synchronized (this) { c = connection; }
            if (c == null) return;
            Thread t = new Thread(new Runnable() {
                @Override public void run() { try { c.disconnect(); } catch (RuntimeException ignored) { } }
            }, "cancel");
            t.setDaemon(true);
            t.start();
        }

        synchronized void attach(HttpURLConnection c) { connection = c; }
    }

    private volatile String base;
    /** The address that works everywhere, and a faster one for the home network, which may be empty. */
    private volatile String main;
    private final String home;
    private volatile boolean wifi = true, recheck = true, cloudflare;
    private final String basicAuth;
    private final String accessId, accessSecret;
    private final String handle;
    private final String password;
    private final Map<String, String> cookies = new LinkedHashMap<String, String>();
    private volatile String token = "";

    public StClient(String address, String basicUser, String basicPassword, String handle, String password) {
        this(address, basicUser, basicPassword, handle, password, "", "");
    }

    /** accessId and accessSecret are a Cloudflare Access service token, for servers behind Cloudflare. */
    public StClient(String address, String basicUser, String basicPassword, String handle, String password, String accessId, String accessSecret) {
        this(address, "", basicUser, basicPassword, handle, password, accessId, accessSecret);
    }

    public StClient(String address, String homeAddress, String basicUser, String basicPassword, String handle, String password, String accessId, String accessSecret) {
        this.accessId = bare(accessId);
        this.accessSecret = bare(accessSecret);
        String a = address == null ? "" : address.trim();
        this.base = normalize(!this.accessId.isEmpty() && !a.isEmpty() && !a.contains("://") ? "https://" + a : a);
        this.main = base;
        String h = normalize(homeAddress);
        this.home = h.equals(main) ? "" : h;
        this.basicAuth = basicUser == null || basicUser.isEmpty() ? null
                : "Basic " + base64((basicUser + ":" + (basicPassword == null ? "" : basicPassword)));
        this.handle = handle == null ? "" : handle.trim();
        this.password = password == null ? "" : password;
    }

    /** The main address, corrected if the server redirected it. */
    public String base() { return main; }

    public String home() { return home; }

    public boolean behindCloudflare() { return cloudflare; }

    boolean signsIn() { return !handle.isEmpty() && accounts; }

    private volatile boolean accounts;

    /** Tells the client that the phone joined or left a Wi-Fi network, so that it picks the right address again. */
    public void wifi(boolean on) {
        if (on || base.equals(home)) recheck = true;
        wifi = on;
    }

    /** Looks for SillyTavern at the home address. Sends no password, because another network can use the same numbers. */
    private boolean atHome() {
        if (home.isEmpty() || !wifi) return false;
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(home + "/csrf-token").openConnection();
            c.setConnectTimeout(1500);
            c.setReadTimeout(2500);
            c.setInstanceFollowRedirects(false);
            c.setRequestProperty("Connection", "close");
            int code = c.getResponseCode();
            if (code == 401) return basicAuth != null;
            return code == 200 && new String(readAll(c.getInputStream()), "UTF-8").contains("\"token\"");
        } catch (IOException e) {
            return false;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** The request never reached a server, so it is safe to send it again. */
    private static class NotSent extends IOException {
        NotSent(IOException why) { super(why); }
    }

    /** Whether to pick an address again before a request. While connecting, that is already happening. */
    private boolean unsure() { return recheck && !home.isEmpty() && !Thread.holdsLock(this); }

    /** Several requests can notice at the same time. Only the first one has to do the work. */
    private synchronized void settle() throws IOException { if (recheck) connect(); }

    /** Encodes a path the way JavaScript's encodeURI does. */
    static String uri(String path) {
        StringBuilder out = new StringBuilder();
        try {
            for (byte b : path.getBytes("UTF-8")) {
                char c = (char) (b & 255);
                if (c < 128 && (Character.isLetterOrDigit(c) || ";,/?:@&=+$-_.!~*'()#".indexOf(c) >= 0)) out.append(c);
                else out.append(String.format(java.util.Locale.ROOT, "%%%02X", b & 255));
            }
        } catch (IOException e) { throw new IllegalStateException(e); }
        return out.toString();
    }

    private boolean otherWay() { return !home.isEmpty() && !Thread.holdsLock(this); }

    /** Cloudflare's page copies a token together with its header name. */
    private static String bare(String s) { return s == null ? "" : s.replaceFirst("(?i)^\\s*cf-access-client-(id|secret)\\s*:", "").trim(); }

    /** A plain web address such as tavern.example.com. Home addresses have a number, a port or a local ending. */
    private static boolean onTheWeb(String a) {
        String host = a.split("/", 2)[0].toLowerCase(java.util.Locale.ROOT);
        if (host.contains(":") || !host.contains(".") || !host.matches(".*[a-z].*")) return false;
        for (String end : new String[]{".local", ".lan", ".home", ".internal", ".arpa", ".ts.net"}) if (host.endsWith(end)) return false;
        return true;
    }

    public static String normalize(String address) {
        String a = address == null ? "" : address.trim();
        if (a.isEmpty()) return "";
        if (!a.regionMatches(true, 0, "http://", 0, 7) && !a.regionMatches(true, 0, "https://", 0, 8)) a = (onTheWeb(a) ? "https://" : "http://") + a;
        int hash = a.indexOf('#');
        if (hash >= 0) a = a.substring(0, hash);
        int query = a.indexOf('?');
        if (query >= 0) a = a.substring(0, query);
        while (a.endsWith("/")) a = a.substring(0, a.length() - 1);
        if (a.endsWith("/login")) a = a.substring(0, a.length() - 6);
        return a;
    }

    /** Opens a session, signing in when the server uses accounts. Returns the server's version. */
    public synchronized String connect() throws IOException {
        synchronized (cookies) { cookies.clear(); }
        token = "";
        base = atHome() ? home : main;
        fetchToken();
        accounts = false;
        if (!signedIn()) {
            accounts = true;
            if (handle.isEmpty()) throw new StException(StException.NEED_LOGIN, "This server uses accounts. Enter your account name and password.");
            Reply r = send("POST", "/api/users/login", J.of("handle", handle, "password", password).toString(), 20000);
            if (r.code == 429) throw new StException("Too many sign-in attempts. Wait a minute and try again.");
            if (r.code != 200) throw new StException(StException.NEED_LOGIN, "That account name or password wasn't accepted.");
            fetchToken();
            if (!signedIn()) throw new StException(StException.NEED_LOGIN, "The server didn't keep the sign-in. Try again.");
        }
        recheck = false;
        Reply v = send("GET", "/version", null, 20000);
        try { return J.str(new JSONObject(v.text()), "pkgVersion"); } catch (JSONException e) { return ""; }
    }

    private boolean signedIn() throws IOException {
        int code = send("POST", "/api/ping", "{}", 20000).code;
        if (code == 204 || code == 200) return true;
        if (code == 403) return false;
        throw new StException("The server answered with error " + code + ".");
    }

    private void fetchToken() throws IOException {
        for (int hop = 0; ; hop++) {
            Reply r = send("GET", "/csrf-token", null, 15000);
            if (r.code >= 300 && r.code < 400 && r.location != null && hop < 3) {
                int at = r.location.indexOf("/csrf-token");
                if (at > 0 && base.equals(main) && r.location.startsWith("https://") && sameHost(r.location, base)) { base = r.location.substring(0, at); main = base; continue; }
            }
            if (r.code == 401) throw new StException(StException.NEED_BASIC, "The server asks for its basic-auth name and password.");
            if (r.code == 403 && r.cloudflare) {
                if (r.text().toLowerCase(java.util.Locale.ROOT).contains("whitelist")) throw new StException(StException.BLOCKED, "SillyTavern's whitelist is blocking visitors that come through Cloudflare. In config.yaml, set enableForwardedWhitelist to false and restart SillyTavern.");
                throw accessRefused();
            }
            if (r.code == 403) throw new StException(StException.BLOCKED, "SillyTavern is blocking this phone. On the computer, add the phone's IP address to the whitelist in config.yaml and restart SillyTavern.");
            if (r.code != 200) throw new StException("No SillyTavern server at this address (error " + r.code + ").");
            try {
                token = new JSONObject(r.text()).getString("token");
                return;
            } catch (JSONException e) {
                throw new StException("Something answered at this address, but it isn't SillyTavern.");
            }
        }
    }

    private StException accessRefused() {
        return new StException(StException.NEED_ACCESS, accessId.isEmpty() ? "This address is protected by Cloudflare Access. Enter a service token for the app."
                : "Cloudflare Access didn't accept the service token. Check both parts, and that the application has a policy with the action Service Auth for this token.");
    }

    /** Recognises answers that come from Cloudflare itself instead of SillyTavern. */
    private void fromCloudflare(HttpURLConnection c, int code) throws IOException {
        String to = c.getHeaderField("Location");
        if (code >= 300 && code < 400 && to != null && (to.contains("cloudflareaccess.com") || to.contains("/cdn-cgi/access/"))) throw accessRefused();
        cloudflare = c.getHeaderField("CF-Ray") != null;
        if (!cloudflare) return;
        if ("challenge".equalsIgnoreCase(c.getHeaderField("cf-mitigated"))) throw new StException(StException.CLOUDFLARE, "Cloudflare's bot check is stopping the app. In Cloudflare, turn off Bot Fight Mode or add a rule that skips it for this address.");
        if (code == 524 && c.getURL().getPath().matches(".*(/sd/|image|video).*")) throw new StException("Cloudflare stopped waiting for the picture after about two minutes. Use fewer steps or a smaller size, or connect at home.");
        if (code == 524) throw new StException("Cloudflare stopped waiting because the reply took too long to start. Turn on streaming in SillyTavern, or use a faster model.");
        if (code == 502 || code == 503 || code == 521 || code == 522 || code == 523 || code == 530) throw new StException(StException.CLOUDFLARE, "Cloudflare can't reach SillyTavern. Check that SillyTavern and cloudflared are both running on the computer.");
    }

    private static boolean sameHost(String a, String b) {
        try { return new URL(a).getHost().equalsIgnoreCase(new URL(b).getHost()); } catch (IOException e) { return false; }
    }

    public JSONObject postObject(String path, JSONObject body) throws IOException {
        Object v = post(path, body);
        return v instanceof JSONObject ? (JSONObject) v : new JSONObject();
    }

    public JSONArray postArray(String path, JSONObject body) throws IOException {
        Object v = post(path, body);
        return v instanceof JSONArray ? (JSONArray) v : new JSONArray();
    }

    private Object post(String path, JSONObject body) throws IOException {
        String json = body.toString();
        Reply r = send("POST", path, json, 60000);
        if (r.code == 403) { connect(); r = send("POST", path, json, 60000); }
        if (r.code == 400 && r.text().contains("\"integrity\"")) {
            throw new StException(StException.CONFLICT, "This chat was changed somewhere else, so it wasn't overwritten.");
        }
        if (r.code < 200 || r.code >= 300) throw new StException("SillyTavern answered with error " + r.code + " for " + path + ".");
        String t = r.text().trim();
        if (!t.startsWith("{") && !t.startsWith("[")) return null;
        try { return new JSONTokener(t).nextValue(); } catch (JSONException e) { throw new StException("SillyTavern sent something unreadable for " + path + "."); }
    }

    /** version makes the address new when the picture changed, so that nothing on the way answers with an old copy. */
    public byte[] thumbnail(String type, String file, String version) throws IOException {
        String path = "/thumbnail?type=" + type + "&file=" + URLEncoder.encode(file, "UTF-8").replace("+", "%20") + "&t=" + version;
        Reply r = send("GET", path, null, 30000);
        if (r.code != 200) throw new StException("No image");
        return r.body;
    }

    /** SillyTavern's own page, which lists the models of services that have no list to ask for. */
    String page() throws IOException {
        Reply r = send("GET", "/", null, 30000);
        if (r.code != 200) throw new StException("No page");
        return r.text();
    }

    /** The full character picture. Thumbnails are too small to fill a card or a screen. */
    public byte[] picture(String file, String version) throws IOException {
        Reply r = send("GET", "/characters/" + URLEncoder.encode(file, "UTF-8").replace("+", "%20") + "?t=" + version, null, 30000);
        if (r.code != 200) throw new StException("No image");
        return r.body;
    }

    /** A file that may not exist. Returns null only when the server says so, never because of a problem. */
    byte[] optional(String path) throws IOException {
        Reply r = send("GET", path + (path.indexOf('?') < 0 ? "?t=" : "&t=") + System.currentTimeMillis(), null, 20000);
        if (r.code == 404) return null;
        if (r.code != 200) throw new StException("SillyTavern couldn't send a file (error " + r.code + ").");
        return r.body;
    }

    org.json.JSONArray getArray(String path) throws IOException {
        Reply r = send("GET", path, null, 20000);
        if (r.code != 200) throw new StException("SillyTavern couldn't answer (error " + r.code + ").");
        try { return new org.json.JSONArray(new String(r.body, "UTF-8")); } catch (JSONException e) { throw new StException("SillyTavern sent something unreadable."); }
    }

    /** Any file that SillyTavern serves, such as user/images/Iris/1.png. */
    public byte[] file(String path) throws IOException {
        if (path.contains("://") || path.startsWith("data:") || path.contains("..")) throw new StException("No image");
        StringBuilder p = new StringBuilder();
        for (String part : path.split("[?#]")[0].split("/")) if (!part.isEmpty()) p.append('/').append(part.matches("([^%]|%[0-9A-Fa-f]{2})*%[0-9A-Fa-f]{2}([^%]|%[0-9A-Fa-f]{2})*") ? uri(part).replace("%25", "%") : URLEncoder.encode(part, "UTF-8").replace("+", "%20"));
        Reply r = send("GET", p.toString(), null, 60000);
        if (r.code != 200) throw new StException("No image");
        return r.body;
    }

    /** A request that can take minutes and can be stopped. Returns the answer's text. */
    public String call(String path, JSONObject body, Cancel cancel) throws IOException {
        final StringBuilder out = new StringBuilder();
        stream(path, body, cancel, null, out);
        return out.toString();
    }

    /** Runs a generation and hands each chunk to the sink as it arrives. */
    public void generate(String path, JSONObject body, Cancel cancel, Sink sink) throws IOException { stream(path, body, cancel, sink, null); }

    /** Sends text that is JSON already, so that it arrives exactly as it is. */
    String callText(String path, String json) throws IOException {
        StringBuilder out = new StringBuilder();
        stream(path, json, new Cancel(), null, out);
        return out.toString();
    }

    private void stream(String path, JSONObject body, Cancel cancel, Sink sink, StringBuilder whole) throws IOException { stream(path, body.toString(), cancel, sink, whole); }

    private void stream(String path, String json, Cancel cancel, Sink sink, StringBuilder whole) throws IOException {
        for (int attempt = 0; ; attempt++) {
            if (attempt == 0 && unsure()) settle();
            HttpURLConnection c = open("POST", path, 0);
            cancel.attach(c);
            try {
                if (cancel.cancelled) return;
                // Compression would hold small chunks back.
                c.setRequestProperty("Accept-Encoding", "identity");
                write(c, json);
                int code = c.getResponseCode();
                keepCookies(c);
                fromCloudflare(c, code);
                if (code == 403 && attempt == 0) { c.disconnect(); connect(); continue; }
                String type = String.valueOf(c.getContentType());
                InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
                if (in == null) throw new StException("The model's server answered with error " + code + ".");
                if (whole != null) {
                    String t = new String(readAll(in), "UTF-8");
                    if (code < 400) { whole.append(t); return; }
                    boolean bare = t.trim().isEmpty() || t.trim().startsWith("<") || t.trim().equals("Internal Server Error") || t.trim().equals("Bad Request");
                    throw new StException((path.contains("/sd/") || path.contains("image") ? "The picture couldn't be made (error " : "SillyTavern couldn't do this (error ") + code + "). " + (bare ? "Its console on the computer shows the reason." : t.trim().length() > 300 ? t.trim().substring(0, 300) + "…" : t.trim()));
                }
                if (code >= 400) throw new StException(Replies.errorText(new String(readAll(in), "UTF-8"), code));
                if (!type.contains("event-stream") && type.contains("json")) {
                    sink.onData(new String(readAll(in), "UTF-8"), false);
                    return;
                }
                readEvents(in, cancel, sink);
                return;
            } catch (IOException e) {
                if (cancel.cancelled) return;
                if (e instanceof NotSent && attempt == 0 && otherWay()) { connect(); continue; }
                throw explain(e);
            } catch (RuntimeException e) {
                // Android can throw unchecked errors from a connection that another thread closed.
                if (cancel.cancelled) return;
                throw e;
            } finally {
                cancel.attach(null);
                c.disconnect();
            }
        }
    }

    /** Sends a file the way a web form does. Returns the answer's text. */
    public String upload(String path, String[] fields, String fileField, String fileName, File file) throws IOException {
        String line = "----taproom" + Long.toHexString(Double.doubleToLongBits(Math.random()));
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < fields.length; i += 2) b.append("--").append(line).append("\r\nContent-Disposition: form-data; name=\"").append(fields[i]).append("\"\r\n\r\n").append(fields[i + 1]).append("\r\n");
        b.append("--").append(line).append("\r\nContent-Disposition: form-data; name=\"").append(fileField).append("\"; filename=\"").append(fileName).append("\"\r\nContent-Type: application/octet-stream\r\n\r\n");
        byte[] head = b.toString().getBytes("UTF-8"), tail = ("\r\n--" + line + "--\r\n").getBytes("UTF-8");
        for (int attempt = 0; ; attempt++) {
            if (attempt == 0 && unsure()) settle();
            HttpURLConnection c = open("POST", path, 300000);
            try {
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + line);
                c.setFixedLengthStreamingMode(head.length + file.length() + tail.length);
                OutputStream out;
                try { out = c.getOutputStream(); } catch (IOException e) { throw new NotSent(e); }
                InputStream in = new FileInputStream(file);
                try {
                    out.write(head);
                    byte[] part = new byte[65536];
                    for (int n; (n = in.read(part)) > 0; ) out.write(part, 0, n);
                    out.write(tail);
                } finally { in.close(); out.close(); }
                int code = c.getResponseCode();
                keepCookies(c);
                fromCloudflare(c, code);
                if (code == 403 && attempt == 0) { c.disconnect(); connect(); continue; }
                if (code == 413) throw new StException("The file is too large for the server, or for a service in front of it.");
                if (code >= 400) throw new StException("SillyTavern didn't accept the file (error " + code + ").");
                return new String(readAll(c.getInputStream()), "UTF-8");
            } catch (IOException e) {
                if (e instanceof NotSent && attempt == 0 && otherWay()) { connect(); continue; }
                throw explain(e);
            } finally {
                c.disconnect();
            }
        }
    }

    static void readEvents(InputStream in, Cancel cancel, Sink sink) throws IOException {
        BufferedReader reader = new BufferedReader(new InputStreamReader(in, "UTF-8"), 1024);
        StringBuilder data = new StringBuilder();
        StringBuilder stray = new StringBuilder();
        boolean any = false;
        String line;
        while (!cancel.cancelled && (line = reader.readLine()) != null) {
            if (line.isEmpty()) {
                if (data.length() > 0) {
                    String payload = data.toString();
                    data.setLength(0);
                    any = true;
                    if (payload.trim().equals("[DONE]")) return;
                    sink.onData(payload, true);
                }
            } else if (line.startsWith("data:")) {
                if (data.length() > 0) data.append('\n');
                data.append(line, line.startsWith("data: ") ? 6 : 5, line.length());
            } else if (!any && !line.startsWith(":") && !line.startsWith("event:") && !line.startsWith("id:") && !line.startsWith("retry:")) {
                stray.append(line).append('\n');
            }
        }
        if (cancel.cancelled) return;
        if (data.length() > 0 && !data.toString().trim().equals("[DONE]")) { sink.onData(data.toString(), true); any = true; }
        // Some servers ignore "stream" and send one JSON body without a JSON content type.
        if (!any && stray.length() > 0) sink.onData(stray.toString().trim(), false);
    }

    private static class Reply {
        int code;
        byte[] body;
        String location;
        boolean cloudflare;

        String text() {
            try { return new String(body, "UTF-8"); } catch (IOException e) { throw new IllegalStateException(e); }
        }
    }

    private Reply send(String method, String path, String json, int timeout) throws IOException {
        if (unsure()) settle();
        try {
            return once(method, path, json, timeout);
        } catch (NotSent e) {
            // Home and away swapped without Android noticing yet.
            if (!otherWay()) throw explain(e);
            connect();
            try { return once(method, path, json, timeout); } catch (NotSent again) { throw explain(again); }
        }
    }

    private Reply once(String method, String path, String json, int timeout) throws IOException {
        HttpURLConnection c = null;
        try {
            c = open(method, path, timeout);
            if (json != null) write(c, json);
            else try { c.connect(); } catch (IOException e) { throw new NotSent(e); }
            Reply r = new Reply();
            r.code = c.getResponseCode();
            keepCookies(c);
            fromCloudflare(c, r.code);
            r.cloudflare = c.getHeaderField("CF-Ray") != null;
            r.location = c.getHeaderField("Location");
            InputStream in = r.code >= 400 ? c.getErrorStream() : c.getInputStream();
            r.body = in == null ? new byte[0] : readAll(in);
            return r;
        } catch (NotSent e) {
            throw e;
        } catch (IOException e) {
            throw explain(e);
        } finally {
            if (c != null && timeout == 0) c.disconnect();
        }
    }

    private HttpURLConnection open(String method, String path, int readTimeout) throws IOException {
        if (base.isEmpty()) throw new StException("Enter your SillyTavern address first.");
        HttpURLConnection c = (HttpURLConnection) new URL(base + path).openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(10000);
        c.setReadTimeout(readTimeout);
        c.setInstanceFollowRedirects(false);
        c.setUseCaches(false);
        // Node closes idle connections after seconds. A POST sent into a closed one would fail and can't be repeated safely.
        c.setRequestProperty("Connection", "close");
        if (basicAuth != null) c.setRequestProperty("Authorization", basicAuth);
        if (!accessId.isEmpty() && base.equals(main)) {
            // The secret must never travel unencrypted.
            if (!base.startsWith("https://")) throw new StException("With Cloudflare Access, the address has to start with https://.");
            c.setRequestProperty("CF-Access-Client-Id", accessId);
            c.setRequestProperty("CF-Access-Client-Secret", accessSecret);
        }
        if (!token.isEmpty()) c.setRequestProperty("X-CSRF-Token", token);
        String cookie = cookieHeader();
        if (!cookie.isEmpty()) c.setRequestProperty("Cookie", cookie);
        return c;
    }

    private static void write(HttpURLConnection c, String json) throws IOException {
        byte[] bytes = json.getBytes("UTF-8");
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json");
        c.setFixedLengthStreamingMode(bytes.length);
        OutputStream out;
        try { out = c.getOutputStream(); } catch (IOException e) { throw new NotSent(e); }
        try { out.write(bytes); } finally { out.close(); }
    }

    private String cookieHeader() {
        StringBuilder b = new StringBuilder();
        synchronized (cookies) {
            for (Map.Entry<String, String> e : cookies.entrySet()) {
                if (b.length() > 0) b.append("; ");
                b.append(e.getKey()).append('=').append(e.getValue());
            }
        }
        return b.toString();
    }

    private void keepCookies(HttpURLConnection c) {
        for (Map.Entry<String, List<String>> h : c.getHeaderFields().entrySet()) {
            if (h.getKey() == null || !h.getKey().equalsIgnoreCase("Set-Cookie")) continue;
            synchronized (cookies) {
                for (String line : h.getValue()) {
                    String pair = line.split(";", 2)[0];
                    int eq = pair.indexOf('=');
                    if (eq > 0) cookies.put(pair.substring(0, eq).trim(), pair.substring(eq + 1).trim());
                }
            }
        }
    }

    private static byte[] readAll(InputStream in) throws IOException {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            return out.toByteArray();
        } finally {
            in.close();
        }
    }

    static IOException explain(IOException e) {
        if (e instanceof NotSent && e.getCause() instanceof IOException) e = (IOException) e.getCause();
        if (e instanceof StException) return e;
        if (e instanceof UnknownHostException) return new StException(StException.UNREACHABLE, "No server found with that name. Check the address.");
        if (e instanceof SocketTimeoutException) return new StException(StException.UNREACHABLE, "The server didn't answer in time. Check that the phone and the computer are on the same network, and that SillyTavern has listen turned on.");
        if (e instanceof ConnectException) return new StException(StException.UNREACHABLE, "Can't reach the server. Check that SillyTavern is running with listen turned on, and that the address and port are right.");
        if (e instanceof SSLException) return new StException(StException.UNREACHABLE, "The secure connection failed. If the server has a self-signed certificate, use its http:// address on your home network.");
        String m = e.getMessage();
        return new StException("The connection was lost" + (m == null ? "." : " (" + m + ")."));
    }

    static String base64(String s) {
        try { return base64(s.getBytes("UTF-8")); } catch (IOException e) { throw new IllegalStateException(e); }
    }

    static String base64(byte[] b) {
        final String abc = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < b.length; i += 3) {
            int n = (b[i] & 255) << 16 | (i + 1 < b.length ? (b[i + 1] & 255) << 8 : 0) | (i + 2 < b.length ? b[i + 2] & 255 : 0);
            out.append(abc.charAt(n >> 18)).append(abc.charAt(n >> 12 & 63))
                    .append(i + 1 < b.length ? abc.charAt(n >> 6 & 63) : '=').append(i + 2 < b.length ? abc.charAt(n & 63) : '=');
        }
        return out.toString();
    }
}
