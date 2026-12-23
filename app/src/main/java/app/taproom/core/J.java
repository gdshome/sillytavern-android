package app.taproom.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/** Null-safe JSON helpers. Android's optString turns JSON null into the text "null", so it is never used directly. */
public final class J {
    private J() { }

    public static String str(JSONObject o, String key, String def) {
        if (o == null || o.isNull(key)) return def;
        return String.valueOf(o.opt(key));
    }

    public static String str(JSONObject o, String key) { return str(o, key, ""); }

    public static JSONObject obj(JSONObject o, String key) {
        JSONObject v = o == null ? null : o.optJSONObject(key);
        return v == null ? new JSONObject() : v;
    }

    public static JSONArray arr(JSONObject o, String key) {
        JSONArray v = o == null ? null : o.optJSONArray(key);
        return v == null ? new JSONArray() : v;
    }

    /** Reads true, "true" and non-zero numbers as true, like the web client's truthiness checks. */
    public static boolean bool(JSONObject o, String key, boolean def) {
        if (o == null || o.isNull(key)) return def;
        Object v = o.opt(key);
        if (v instanceof Boolean) return (Boolean) v;
        if (v instanceof Number) return ((Number) v).doubleValue() != 0;
        String s = String.valueOf(v);
        return !s.isEmpty() && !s.equals("false") && !s.equals("0");
    }

    public static double num(JSONObject o, String key, double def) {
        if (o == null || o.isNull(key)) return def;
        double v = o.optDouble(key, def);
        return Double.isNaN(v) || Double.isInfinite(v) ? def : v;
    }

    public static int integer(JSONObject o, String key, int def) { return (int) num(o, key, def); }

    /** Stores a value. A null value removes the key, as undefined does in JavaScript. */
    public static void put(JSONObject o, String key, Object value) {
        try {
            if (value instanceof Double) {
                double d = (Double) value;
                if (Double.isNaN(d) || Double.isInfinite(d)) return;
                if (d == Math.rint(d) && Math.abs(d) < 1e15) value = (long) d;
            }
            o.put(key, value);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    public static JSONObject of(Object... pairs) {
        JSONObject o = new JSONObject();
        for (int i = 0; i + 1 < pairs.length; i += 2) put(o, (String) pairs[i], pairs[i + 1]);
        return o;
    }

    /** Adds keys whose value is null, which of() leaves out. */
    static JSONObject nulls(JSONObject o, String... keys) {
        try { for (String k : keys) o.put(k, JSONObject.NULL); } catch (JSONException e) { throw new IllegalStateException(e); }
        return o;
    }

    public static java.util.List<String> names(JSONObject o) { return strings(o.names()); }

    public static JSONObject copy(JSONObject o) {
        if (o == null) return new JSONObject();
        try { return new JSONObject(o.toString()); } catch (JSONException e) { throw new IllegalStateException(e); }
    }

    public static List<JSONObject> objects(JSONArray a) {
        List<JSONObject> out = new ArrayList<JSONObject>();
        if (a != null) for (int i = 0; i < a.length(); i++) if (a.optJSONObject(i) != null) out.add(a.optJSONObject(i));
        return out;
    }

    public static List<String> strings(JSONArray a) {
        List<String> out = new ArrayList<String>();
        if (a != null) for (int i = 0; i < a.length(); i++) if (!a.isNull(i)) out.add(String.valueOf(a.opt(i)));
        return out;
    }

    public static List<JSONObject> values(JSONObject o) {
        List<JSONObject> out = new ArrayList<JSONObject>();
        for (Iterator<String> it = o.keys(); it.hasNext(); ) {
            JSONObject v = o.optJSONObject(it.next());
            if (v != null) out.add(v);
        }
        return out;
    }

    public static String join(List<String> parts, String sep) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) b.append(sep);
            b.append(parts.get(i));
        }
        return b.toString();
    }
}
