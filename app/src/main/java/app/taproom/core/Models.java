package app.taproom.core;

import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** Finds out which models can be chosen: from the service itself, or from the list in SillyTavern's own page. */
public final class Models {
    private Models() { }

    /** Services that can't be asked for a list. The web interface has a fixed one for them. */
    private static final List<String> FIXED = Arrays.asList("claude", "ai21", "vertexai", "perplexity", "zai", "minimax");

    /** Returns an empty list when no list can be had. The person can type a name then. */
    public static List<String> list(StClient client, Setup setup) {
        List<String> out = new ArrayList<String>();
        String source = setup.source();
        out.addAll(ask(client, setup));
        if (!out.isEmpty()) { Collections.sort(out, String.CASE_INSENSITIVE_ORDER); return out; }
        if (setup.isChat() && !source.equals("custom")) {
            try { options(out, client.page(), source.equals("makersuite") ? "google" : source); } catch (IOException ignored) { }
        }
        return out;
    }

    /** Where the version starts, such as ":latest" or ":8b", or the name's end. */
    private static int version(String model) {
        int at = model.lastIndexOf(':');
        return at > 0 && model.substring(at + 1).matches("[\\w.-]+") ? at : model.length();
    }

    /** A model's name without its version, its author and the place it came from. It is only for showing: the service needs the whole name. */
    public static String shown(String model) {
        // OpenAI's fine-tuned models are named in another way.
        if (model.startsWith("ft:")) return model;
        int end = version(model), from = Math.max(model.lastIndexOf('/', end - 1), model.lastIndexOf('\\', end - 1)) + 1;
        return from < end ? model.substring(from, end) : model;
    }

    /** What tells this model from others in the list that are shown with the same name, or empty when there are none. */
    public static String difference(String model, List<String> all) {
        String name = shown(model), version = model.substring(Math.min(version(model) + 1, model.length()));
        boolean twin = false, clear = !version.isEmpty();
        for (String other : all) {
            if (other.equals(model) || !shown(other).equalsIgnoreCase(name)) continue;
            twin = true;
            if (other.substring(Math.min(version(other) + 1, other.length())).equalsIgnoreCase(version)) clear = false;
        }
        return !twin ? "" : clear ? version : model;
    }

    /** Sorts by the names that are shown. */
    public static List<String> sorted(List<String> all) {
        List<String> out = new ArrayList<String>(all);
        Collections.sort(out, new Comparator<String>() {
            @Override public int compare(String a, String b) { int c = shown(a).compareToIgnoreCase(shown(b)); return c != 0 ? c : a.compareToIgnoreCase(b); }
        });
        return out;
    }

    static boolean fixed(Setup setup) { return setup.isChat() && FIXED.contains(setup.source()); }

    /** Asks the service itself. */
    static List<String> ask(StClient client, Setup setup) {
        List<String> out = new ArrayList<String>();
        String source = setup.source();
        try {
            if (setup.isText()) {
                JSONObject body = J.of("api_server", Requests.server(setup.textgen, source), "api_type", source);
                read(out, client.postObject("/api/backends/text-completions/status", body));
            } else if (!FIXED.contains(source)) {
                JSONObject o = setup.oai, body = J.of("chat_completion_source", source, "reverse_proxy", J.str(o, "reverse_proxy"), "proxy_password", J.str(o, "proxy_password"));
                for (String k : new String[]{"custom_url", "custom_include_headers", "custom_include_body", "custom_exclude_body", "azure_base_url", "azure_deployment_name",
                        "azure_api_version", "siliconflow_endpoint", "workers_ai_account_id", "pollinations_endpoint"}) {
                    if (k.startsWith(source.split("_")[0]) && !o.isNull(k)) J.put(body, k, o.opt(k));
                }
                if (source.equals("workers_ai")) J.put(body, "workers_ai_account_id", J.str(o, "workers_ai_account_id"));
                if (source.equals("custom")) J.put(body, "custom_auth", Requests.customAuth(o));
                read(out, client.postObject("/api/backends/chat-completions/status", body));
            }
        } catch (IOException ignored) {
            // The service is unreachable or has no list. The page's own list may still help.
        }
        return out;
    }

    private static void read(List<String> out, JSONObject reply) {
        for (JSONObject m : J.objects(reply.optJSONArray("data"))) {
            String id = J.str(m, "id");
            if (!id.isEmpty() && !out.contains(id)) out.add(id);
        }
    }

    static void options(List<String> out, String page, String name) {
        int from = page.indexOf("id=\"model_" + name + "_select\""), to = from < 0 ? -1 : page.indexOf("</select>", from);
        if (to < 0) return;
        String mark = "<option value=\"";
        for (int at = page.indexOf(mark, from); at >= 0 && at < to; at = page.indexOf(mark, at + 1)) {
            String v = page.substring(at + mark.length(), page.indexOf('"', at + mark.length()));
            if (!v.isEmpty() && !out.contains(v)) out.add(v);
        }
    }
}
