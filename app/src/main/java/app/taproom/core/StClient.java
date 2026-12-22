package app.taproom.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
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
        this.accessId = bare(accessId);
        this.accessSecret = bare(accessSecret);
        String a = address == null ? "" : address.trim();
        this.base = normalize(!this.accessId.isEmpty() && !a.isEmpty() && !a.contains("://") ? "https://" + a : a);
        this.basicAuth = basicUser == null || basicUser.isEmpty() ? null
                : "Basic " + base64((basicUser + ":" + (basicPassword == null ? "" : basicPassword)));
        this.handle = handle == null ? "" : handle.trim();
        this.password = password == null ? "" : password;
    }

    public String base() { return base; }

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
        cookies.clear();
        token = "";
        fetchToken();
        if (!signedIn()) {
            if (handle.isEmpty()) throw new StException(StException.NEED_LOGIN, "This server uses accounts. Enter your account name and password.");
            Reply r = send("POST", "/api/users/login", J.of("handle", handle, "password", password).toString(), 20000);
            if (r.code == 429) throw new StException("Too many sign-in attempts. Wait a minute and try again.");
            if (r.code != 200) throw new StException(StException.NEED_LOGIN, "That account name or password wasn't accepted.");
            fetchToken();
            if (!signedIn()) throw new StException(StException.NEED_LOGIN, "The server didn't keep the sign-in. Try again.");
        }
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
                if (at > 0 && r.location.startsWith("https://") && sameHost(r.location, base)) { base = r.location.substring(0, at); continue; }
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
        if (c.getHeaderField("CF-Ray") == null) return;
        if ("challenge".equalsIgnoreCase(c.getHeaderField("cf-mitigated"))) throw new StException("Cloudflare's bot check is stopping the app. In Cloudflare, turn off Bot Fight Mode or add a rule that skips it for this address.");
        if (code == 524) throw new StException("Cloudflare stopped waiting because the reply took too long to start. Turn on streaming in SillyTavern, or use a faster model.");
        if (code == 502 || code == 503 || code == 521 || code == 522 || code == 523 || code == 530) throw new StException("Cloudflare can't reach SillyTavern. Check that SillyTavern and cloudflared are both running on the computer.");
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

    public byte[] thumbnail(String type, String file) throws IOException {
        String path = "/thumbnail?type=" + type + "&file=" + URLEncoder.encode(file, "UTF-8").replace("+", "%20");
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
    public byte[] picture(String file) throws IOException {
        Reply r = send("GET", "/characters/" + URLEncoder.encode(file, "UTF-8").replace("+", "%20"), null, 30000);
        if (r.code != 200) throw new StException("No image");
        return r.body;
    }

    /** Runs a generation and hands each chunk to the sink as it arrives. */
    public void generate(String path, JSONObject body, Cancel cancel, Sink sink) throws IOException {
        String json = body.toString();
        for (int attempt = 0; ; attempt++) {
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
                if (code >= 400) throw new StException(Replies.errorText(new String(readAll(in), "UTF-8"), code));
                if (!type.contains("event-stream") && type.contains("json")) {
                    sink.onData(new String(readAll(in), "UTF-8"), false);
                    return;
                }
                readEvents(in, cancel, sink);
                return;
            } catch (IOException e) {
                if (cancel.cancelled) return;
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
        HttpURLConnection c = null;
        try {
            c = open(method, path, timeout);
            if (json != null) write(c, json);
            Reply r = new Reply();
            r.code = c.getResponseCode();
            keepCookies(c);
            fromCloudflare(c, r.code);
            r.cloudflare = c.getHeaderField("CF-Ray") != null;
            r.location = c.getHeaderField("Location");
            InputStream in = r.code >= 400 ? c.getErrorStream() : c.getInputStream();
            r.body = in == null ? new byte[0] : readAll(in);
            return r;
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
        if (!accessId.isEmpty()) {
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
        OutputStream out = c.getOutputStream();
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
        if (e instanceof StException) return e;
        if (e instanceof UnknownHostException) return new StException("No server found with that name. Check the address.");
        if (e instanceof SocketTimeoutException) return new StException("The server didn't answer in time. Check that the phone and the computer are on the same network, and that SillyTavern has listen turned on.");
        if (e instanceof ConnectException) return new StException("Can't reach the server. Check that SillyTavern is running with listen turned on, and that the address and port are right.");
        if (e instanceof SSLException) return new StException("The secure connection failed. If the server has a self-signed certificate, use its http:// address on your home network.");
        String m = e.getMessage();
        return new StException("The connection was lost" + (m == null ? "." : " (" + m + ")."));
    }

    static String base64(String s) {
        final String abc = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
        byte[] b;
        try { b = s.getBytes("UTF-8"); } catch (IOException e) { throw new IllegalStateException(e); }
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < b.length; i += 3) {
            int n = (b[i] & 255) << 16 | (i + 1 < b.length ? (b[i + 1] & 255) << 8 : 0) | (i + 2 < b.length ? b[i + 2] & 255 : 0);
            out.append(abc.charAt(n >> 18)).append(abc.charAt(n >> 12 & 63))
                    .append(i + 1 < b.length ? abc.charAt(n >> 6 & 63) : '=').append(i + 2 < b.length ? abc.charAt(n & 63) : '=');
        }
        return out.toString();
    }
}
