package app.taproom.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;

/** Reads reply text and reasoning out of the different shapes that the model backends send. */
public class Replies implements StClient.Sink {
    public interface Listener { void onText(String text, String reasoning); }

    public final StringBuilder text = new StringBuilder();
    public final StringBuilder reasoning = new StringBuilder();
    private final boolean keepReasoning;
    private final Listener listener;

    public Replies(boolean keepReasoning, Listener listener) { this.keepReasoning = keepReasoning; this.listener = listener; }

    @Override public void onData(String data, boolean streamed) throws IOException {
        JSONObject o;
        try {
            o = new JSONObject(data);
        } catch (JSONException e) {
            if (streamed) return;
            throw new StException("The model sent something unreadable.");
        }
        if (o.has("error") && !o.isNull("error") && !Boolean.FALSE.equals(o.opt("error"))) throw new StException(errorText(data, 0));
        JSONObject choice = J.arr(o, "choices").optJSONObject(0);
        // A second or later alternative of the same request.
        if (choice != null && J.integer(choice, "index", 0) > 0) return;
        String t = "";
        String r = "";
        if (choice != null) {
            JSONObject part = choice.optJSONObject(choice.has("delta") && !choice.isNull("delta") ? "delta" : "message");
            if (part != null) {
                Object content = part.opt("content");
                t = content(content, false);
                r = first(J.str(part, "reasoning_content"), J.str(part, "reasoning"), content(content, true));
            } else {
                t = J.str(choice, "text");
                r = first(J.str(choice, "reasoning"), J.str(choice, "thinking"));
            }
        } else if (o.optJSONArray("candidates") != null) {
            JSONObject c = J.arr(o, "candidates").optJSONObject(0);
            for (JSONObject p : J.objects(J.arr(J.obj(c, "content"), "parts"))) {
                if (J.bool(p, "thought", false)) r += J.str(p, "text"); else t += J.str(p, "text");
            }
        } else if (o.optJSONObject("delta") != null) {
            JSONObject d = o.optJSONObject("delta");
            JSONObject cohere = d.optJSONObject("message");
            if (cohere != null) t = J.str(J.obj(cohere, "content"), "text");
            else { t = J.str(d, "text"); r = J.str(d, "thinking"); }
        } else if (o.optJSONArray("results") != null) {
            t = J.str(J.arr(o, "results").optJSONObject(0), "text");
        } else if (o.optJSONObject("message") != null) {
            t = content(o.optJSONObject("message").opt("content"), false);
        } else if (o.has("content")) {
            t = content(o.opt("content"), false);
            r = content(o.opt("content"), true);
        } else if (o.has("response")) {
            t = J.str(o, "response");
        }
        if (t.isEmpty() && r.isEmpty()) return;
        text.append(t);
        if (keepReasoning) reasoning.append(r);
        if (listener != null) listener.onText(text.toString(), reasoning.toString());
    }

    private static String first(String... options) {
        for (String s : options) if (!s.isEmpty()) return s;
        return "";
    }

    private static String content(Object c, boolean thinking) {
        if (c instanceof JSONArray) {
            StringBuilder b = new StringBuilder();
            for (JSONObject p : J.objects((JSONArray) c)) {
                Object think = p.opt("thinking");
                if (!thinking) b.append(J.str(p, "text"));
                else if (think instanceof JSONArray) b.append(content(think, false));
                else b.append(J.str(p, "thinking"));
            }
            return b.toString();
        }
        return c == null || c == JSONObject.NULL || thinking ? "" : String.valueOf(c);
    }

    public static String errorText(String body, int code) {
        String m = "";
        try {
            JSONObject o = new JSONObject(body);
            Object e = o.opt("error");
            if (e instanceof JSONObject) m = first(J.str((JSONObject) e, "message"), J.str((JSONObject) e, "code"), J.str((JSONObject) e, "type"));
            else if (e instanceof String) m = (String) e;
            if (m.isEmpty()) m = first(J.str(o, "message"), J.str(o, "response"), J.str(o, "statusText"));
        } catch (JSONException ignored) {
            if (!body.trim().startsWith("<")) m = body.trim();
        }
        if (m.length() > 400) m = m.substring(0, 400) + "…";
        if (m.isEmpty() || m.equals("UNKNOWN")) return "The model's server returned an error" + (code > 0 ? " (" + code + ")" : "") + ". Check the API connection in SillyTavern.";
        return "The model's server said: " + m;
    }
}
