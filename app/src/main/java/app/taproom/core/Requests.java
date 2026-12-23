package app.taproom.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.regex.Pattern;

/** Turns the saved API settings into a generation request, with the per-provider rules of the web client. */
public final class Requests {
    private Requests() { }

    private static boolean in(String s, String... options) { return Arrays.asList(options).contains(s); }

    private static boolean has(String text, String regex) { return Pattern.compile(regex).matcher(text).find(); }

    static String chatModelKey(JSONObject o) {
        String s = J.str(o, "chat_completion_source", "openai");
        return s.equals("makersuite") ? "google_model" : s + "_model";
    }

    static String textModelKey(JSONObject t) {
        String s = J.str(t, "type", "ooba");
        return s.equals("ooba") ? "custom_model" : s + "_model";
    }

    static String chatModel(JSONObject o) {
        String m = J.str(o, chatModelKey(o));
        return m.equals("OR_Website") ? "" : m;
    }

    static String textModel(JSONObject t) {
        String s = J.str(t, "type", "ooba");
        if (s.equals("huggingface")) return "tgi";
        return J.str(t, textModelKey(t));
    }

    public static JSONObject chat(Setup setup, Prompts p, JSONArray messages, String type, String charName, String chatId) throws StException {
        JSONObject o = setup.oai;
        Macros mac = p.macros();
        String source = setup.source(), model = setup.model();
        boolean gpt = in(source, "openai", "azure_openai", "openrouter");
        List<String> stops = p.stops();
        JSONObject g = J.of("type", type, "messages", messages, "model", model.isEmpty() ? null : model,
                "temperature", J.num(o, "temp_openai", 1), "frequency_penalty", J.num(o, "freq_pen_openai", 0),
                "presence_penalty", J.num(o, "pres_pen_openai", 0), "top_p", J.num(o, "top_p_openai", 1),
                "max_tokens", setup.maxReply(), "stream", setup.streams(), "stop", list(stops, 4),
                "chat_completion_source", source, "user_name", p.userName(), "char_name", charName, "group_names", new JSONArray(),
                "include_reasoning", J.bool(o, "show_thoughts", false), "reasoning_effort", effort(o, source, model),
                "enable_web_search", J.bool(o, "enable_web_search", false), "request_images", false,
                "request_image_resolution", J.str(o, "request_image_resolution"), "request_image_aspect_ratio", J.str(o, "request_image_aspect_ratio"),
                "custom_prompt_post_processing", J.str(o, "custom_prompt_post_processing"));
        if (!J.str(o, "verbosity", "auto").equals("auto")) J.put(g, "verbosity", J.str(o, "verbosity"));
        if (source.equals("azure_openai")) {
            copy(o, g, "azure_base_url", "azure_deployment_name", "azure_api_version");
            if (has(model, "^gpt-[34]")) g.remove("reasoning_effort");
        }
        if (!J.str(o, "reverse_proxy").isEmpty() && in(source, "claude", "openai", "mistralai", "makersuite", "vertexai", "deepseek", "xai", "zai", "moonshot")) {
            copy(o, g, "reverse_proxy", "proxy_password");
        }
        if (gpt && model.contains("gpt") && model.contains("vision")) g.remove("stop");
        double topK = J.num(o, "top_k_openai", 0), minP = J.num(o, "min_p_openai", 0), rep = J.num(o, "repetition_penalty_openai", 1), topA = J.num(o, "top_a_openai", 0);

        if (source.equals("claude")) {
            J.put(g, "top_k", topK);
            J.put(g, "use_sysprompt", J.bool(o, "use_sysprompt", false));
            J.put(g, "stop", list(stops, 0));
            if (!type.equals(Prompts.QUIET) && !(type.equals(Prompts.CONTINUE) && J.bool(o, "continue_prefill", false))) {
                J.put(g, "assistant_prefill", mac.fill(J.str(o, type.equals(Prompts.IMPERSONATE) ? "assistant_impersonation" : "assistant_prefill")));
            }
        } else if (source.equals("openrouter")) {
            J.put(g, "top_k", topK); J.put(g, "min_p", minP); J.put(g, "repetition_penalty", rep); J.put(g, "top_a", topA);
            J.put(g, "use_fallback", o.opt("openrouter_use_fallback"));
            J.put(g, "provider", o.opt("openrouter_providers"));
            J.put(g, "quantizations", o.opt("openrouter_quantizations"));
            J.put(g, "allow_fallbacks", o.opt("openrouter_allow_fallbacks"));
            J.put(g, "middleout", o.opt("openrouter_middleout"));
        } else if (source.equals("nanogpt")) {
            copy(o, g, "nanogpt_provider", "nanogpt_payg_override");
            J.put(g, "top_k", topK); J.put(g, "min_p", minP); J.put(g, "repetition_penalty", rep); J.put(g, "top_a", topA);
        } else if (source.equals("fireworks")) {
            J.put(g, "chat_id", chatId);
        } else if (in(source, "makersuite", "vertexai")) {
            J.put(g, "top_k", topK);
            List<String> few = new ArrayList<String>();
            for (String s : stops) if (s.length() <= 16 && few.size() < 5) few.add(s);
            J.put(g, "stop", new JSONArray(few));
            J.put(g, "use_sysprompt", J.bool(o, "use_sysprompt", false));
            if (source.equals("vertexai")) copy(o, g, "vertexai_auth_mode", "vertexai_region", "vertexai_express_project_id");
        } else if (source.equals("mistralai")) {
            J.put(g, "safe_prompt", false);
            J.put(g, "stop", list(stops, 0));
        } else if (source.equals("cohere")) {
            J.put(g, "top_p", Math.min(Math.max(J.num(o, "top_p_openai", 1), 0.01), 0.99));
            J.put(g, "top_k", topK);
            J.put(g, "frequency_penalty", Math.min(Math.max(J.num(o, "freq_pen_openai", 0), 0), 1));
            J.put(g, "presence_penalty", Math.min(Math.max(J.num(o, "pres_pen_openai", 0), 0), 1));
            J.put(g, "stop", list(stops, 5));
        } else if (source.equals("perplexity")) {
            J.put(g, "top_k", topK);
            g.remove("stop");
        } else if (source.equals("deepseek")) {
            if (J.num(g, "top_p", 1) == 0) J.put(g, "top_p", 2.220446049250313e-16);
        } else if (source.equals("xai")) {
            if (model.contains("grok-3-mini")) drop(g, "presence_penalty", "frequency_penalty", "stop"); else g.remove("reasoning_effort");
            if (model.contains("grok-4") || model.contains("grok-code")) {
                drop(g, "presence_penalty", "frequency_penalty");
                if (!model.contains("grok-4-fast-non-reasoning")) g.remove("stop");
            }
        } else if (source.equals("electronhub")) {
            J.put(g, "top_k", topK);
        } else if (source.equals("chutes")) {
            J.put(g, "min_p", minP);
            if (topK > 0) J.put(g, "top_k", topK);
            J.put(g, "repetition_penalty", rep);
            J.put(g, "stop", list(stops, 0));
        } else if (source.equals("zai")) {
            if (J.num(g, "top_p", 1) == 0) J.put(g, "top_p", 0.01);
            J.put(g, "stop", list(stops, 1));
            J.put(g, "zai_endpoint", J.str(o, "zai_endpoint", "common"));
            drop(g, "presence_penalty", "frequency_penalty");
        } else if (source.equals("pollinations")) {
            copy(o, g, "pollinations_endpoint");
        } else if (source.equals("siliconflow")) {
            copy(o, g, "siliconflow_endpoint");
        } else if (source.equals("minimax")) {
            copy(o, g, "minimax_endpoint");
            J.put(g, "temperature", Math.min(Math.max(J.num(o, "temp_openai", 1), 2.220446049250313e-16), 1));
        } else if (source.equals("workers_ai")) {
            copy(o, g, "workers_ai_account_id");
            if (topK > 0) J.put(g, "top_k", Math.min(topK, 50));
            J.put(g, "repetition_penalty", rep);
            J.put(g, "top_p", Math.max(J.num(o, "top_p_openai", 1), 0.001));
        } else if (source.equals("moonshot") && has(model, "kimi-k2.5")) {
            drop(g, "temperature", "top_p", "frequency_penalty", "presence_penalty");
        }

        if (source.equals("custom")) {
            J.put(g, "custom_url", J.str(o, "custom_url"));
            for (String k : new String[]{"custom_include_body", "custom_exclude_body", "custom_include_headers"}) J.put(g, k, mac.fill(J.str(o, k)));
            J.put(g, "custom_auth", customAuth(o));
        } else {
            JSONObject extra = J.obj(J.obj(o, "additional_parameters"), source), filled = new JSONObject();
            boolean any = false;
            for (String k : new String[]{"include_body", "exclude_body", "include_headers"}) {
                if (!J.str(extra, k).isEmpty()) any = true;
                J.put(filled, k, mac.fill(J.str(extra, k)));
            }
            if (any) J.put(g, "additional_parameters", filled);
        }

        int seed = J.integer(o, "seed", -1);
        if (seed >= 0 && in(source, "openai", "azure_openai", "openrouter", "mistralai", "custom", "cohere", "groq", "electronhub", "nanogpt", "xai", "pollinations", "aimlapi", "vertexai", "makersuite", "chutes")) J.put(g, "seed", seed);
        if (source.equals("workers_ai") && seed >= 1) J.put(g, "seed", seed);

        if (in(source, "openai", "azure_openai") && has(model, "^(o1|o3|o4)") || source.equals("openrouter") && has(model, "^openai/(o1|o3|o4)")) {
            limitByCompletion(g);
            drop(g, "stop", "temperature", "top_p", "frequency_penalty", "presence_penalty");
            if (has(model, "^(openai/)?o1")) for (JSONObject m : J.objects(messages)) if (J.str(m, "role").equals("system")) J.put(m, "role", "user");
        }
        if (gpt && has(model, "gpt-5")) {
            limitByCompletion(g);
            if (!has(model, "gpt-5-chat-latest")) {
                drop(g, "frequency_penalty", "presence_penalty", "stop");
                if (!(has(model, "gpt-5\\.(1|2|3|4)") && !model.contains("chat-latest") && !g.has("reasoning_effort"))) drop(g, "temperature", "top_p");
            }
        }
        if (gpt && has(model, "gpt-6(?:\\.\\d+)?-")) {
            limitByCompletion(g);
            if (model.contains("gpt-6-astra") || model.contains("gpt-6.1-sol") || !J.str(g, "reasoning_effort").equals("none")) drop(g, "temperature", "top_p");
        }
        String mode = J.str(o, "openai_token_limit_parameter", "auto");
        if (source.equals("openai")) {
            java.util.regex.Matcher major = Pattern.compile("^(?:openai/)?gpt-(\\d+)(?:\\.\\d+)?(?:-|$)", Pattern.CASE_INSENSITIVE).matcher(model);
            boolean modern = major.find() && Integer.parseInt(major.group(1)) >= 5;
            if (mode.equals("max_completion_tokens") || mode.equals("auto") && modern) limitByCompletion(g);
            else if (mode.equals("max_tokens")) { J.put(g, "max_tokens", setup.maxReply()); g.remove("max_completion_tokens"); }
        }
        if (has(model, "claude-(fable|opus-5|sonnet-5|haiku-5)")) {
            drop(g, "temperature", "top_p", "top_k", "frequency_penalty", "presence_penalty");
            if (!source.equals("claude")) g.remove("reasoning_effort");
        }
        if (J.arr(g, "stop").length() == 0 && !in(source, "claude", "makersuite", "vertexai", "mistralai", "cohere", "chutes", "zai")) g.remove("stop");
        return g;
    }

    static JSONObject customAuth(JSONObject o) throws StException {
        JSONObject state = o.optJSONObject("custom_provider_state");
        if (state == null || state.optJSONObject("active") == null) return null;
        JSONObject active = state.optJSONObject("active"), credential = active.optJSONObject("credential");
        if (credential == null || J.str(credential, "mode").equals("unbound")) throw new StException("SillyTavern's custom endpoint has no key chosen. Choose one there first.");
        return J.of("version", 1, "auth", active.optJSONObject("auth"), "credential", credential);
    }

    private static void limitByCompletion(JSONObject g) {
        if (g.has("max_tokens")) J.put(g, "max_completion_tokens", g.opt("max_tokens"));
        g.remove("max_tokens");
    }

    private static JSONArray list(List<String> s, int limit) { return new JSONArray(limit > 0 && s.size() > limit ? s.subList(0, limit) : s); }

    private static void drop(JSONObject o, String... keys) { for (String k : keys) o.remove(k); }

    private static void copy(JSONObject from, JSONObject to, String... keys) { for (String k : keys) if (!from.isNull(k)) J.put(to, k, from.opt(k)); }

    private static String effort(JSONObject o, String source, String model) {
        String e = J.str(o, "reasoning_effort", "auto");
        if (!in(source, "openai", "azure_openai", "custom", "xai", "aimlapi", "openrouter", "pollinations", "perplexity", "cometapi", "electronhub", "chutes", "deepseek", "fireworks")) return e;
        if (e.equals("auto")) return null;
        boolean thoughts = J.bool(o, "show_thoughts", false), openai = in(source, "openai", "azure_openai");
        if (source.equals("deepseek")) return in(e, "min", "low") ? "low" : e.equals("max") ? "max" : "high";
        if (source.equals("fireworks")) return !e.equals("min") ? e : thoughts ? "low" : "none";
        if (source.equals("custom") && model.startsWith("koboldcpp/")) return e.equals("min") ? "minimal" : e.equals("max") ? "xhigh" : e;
        if (e.equals("min")) {
            if (source.equals("openrouter") && !thoughts) return "none";
            if (openai && has(model, "^(?:gpt-5\\.(?:4|5|6)|gpt-6-(?:sol|luna)|gpt-6\\.1-terra)")) return "none";
            if (openai && has(model, "^gpt-5")) return "min";
            return "low";
        }
        if (e.equals("max")) {
            if (openai && has(model, "^gpt-6(?:\\.\\d+)?-")) return "max";
            if (openai && has(model, "^gpt-5\\.6")) return "xhigh";
            return "high";
        }
        return e;
    }

    public static JSONObject text(Setup setup, Prompts p, String prompt) throws StException {
        JSONObject t = setup.textgen;
        String api = J.str(t, "type", "ooba"), model = setup.model();
        if (api.equals("ollama") && model.isEmpty()) throw new StException("No Ollama model is chosen in SillyTavern.");
        int reply = setup.maxReply(), context = setup.maxContext();
        boolean ooba = api.equals("ooba"), tabby = api.equals("tabby"), aphrodite = api.equals("aphrodite"), mancer = api.equals("mancer");
        boolean dyna = J.bool(t, "dynatemp", false) && in(api, "ooba", "koboldcpp", "aphrodite", "mancer", "tabby", "llamacpp");
        double low = J.num(t, "min_temp", 0), high = J.num(t, "max_temp", 2);
        Integer seed = J.integer(t, "seed", -1) >= 0 ? (Integer) J.integer(t, "seed", -1) : null;
        JSONArray stops = new JSONArray(p.stops());
        List<String> bannedIds = new ArrayList<String>(), bannedText = new ArrayList<String>();
        if (J.bool(t, "send_banned_tokens", false)) for (String line : (J.str(t, "banned_tokens") + "\n" + J.str(t, "global_banned_tokens")).split("\n")) {
            String s = line.trim();
            if (s.length() > 1 && s.startsWith("\"") && s.endsWith("\"")) bannedText.add(p.macros().fill(s.substring(1, s.length() - 1)));
            else if (s.startsWith("[") && s.endsWith("]")) for (String n : s.substring(1, s.length() - 1).split(",")) if (n.trim().matches("\\d+")) bannedIds.add(n.trim());
        }
        Object bans = J.join(bannedIds, ",");
        if (aphrodite || mancer) {
            JSONArray ids = new JSONArray();
            for (String n : bannedIds) ids.put(Integer.parseInt(n));
            bans = ids;
        }
        JSONObject schema = t.optJSONObject("json_schema");
        if (schema != null && schema.length() == 0) schema = null;

        JSONObject g = J.of("prompt", prompt, "model", model.isEmpty() ? null : model, "max_new_tokens", reply, "max_tokens", reply,
                "temperature", dyna ? (low + high) / 2 : J.num(t, "temp", 1), "sampler_seed", seed, "seed", seed,
                "repetition_penalty", t.opt("rep_pen"), "rep_pen", aphrodite ? null : t.opt("rep_pen"), "repeat_penalty", t.opt("rep_pen"),
                "frequency_penalty", t.opt("freq_pen"), "presence_penalty", t.opt("presence_pen"), "min_tokens", t.opt("min_length"),
                "rep_pen_range", t.opt("rep_pen_range"), "repetition_penalty_range", t.opt("rep_pen_range"), "repeat_last_n", t.opt("rep_pen_range"),
                "stopping_strings", stops, "stop", stops, "truncation_length", context, "num_ctx", context, "n_predict", reply, "num_predict", reply, "n", in(api, "mancer", "tabby", "llamacpp", "vllm", "infermaticai", "aphrodite") ? 1 : null,
                "trim_stop", api.equals("koboldcpp") ? true : null,
                "mirostat", t.opt("mirostat_mode"), "ignore_eos", t.opt(in(api, "vllm", "aphrodite") ? "ignore_eos_token" : "ban_eos_token"),
                "custom_token_bans", bans, "banned_strings", new JSONArray(bannedText), "api_type", api, "api_server", server(t, api),
                "guidance_scale", J.num(t, "guidance_scale", 1), "negative_prompt", p.macros().fill(J.str(t, "negative_prompt")),
                "minimum_message_content_tokens", api.equals("dreamgen") ? t.opt("min_length") : null,
                "top_n_sigma", t.opt("nsigma"), "stream", setup.streams());
        copy(t, g, "top_p", "min_p", "top_k", "skew", "add_bos_token", "smoothing_factor", "smoothing_curve", "dry_allowed_length", "dry_multiplier",
                "dry_base", "dry_penalty_last_n", "max_tokens_second", "ban_eos_token", "skip_special_tokens", "include_reasoning", "top_a", "tfs",
                "mirostat_mode", "mirostat_tau", "mirostat_eta", "xtc_threshold", "xtc_probability", "nsigma", "min_keep", "adaptive_target", "adaptive_decay", "rep_pen_slope");
        if (!api.equals("ollama")) { J.put(g, "typical_p", t.opt("typical_p")); J.put(g, "typical", t.opt("typical_p")); }
        String breakers = J.str(t, "dry_sequence_breakers");
        if (!breakers.isEmpty()) {
            JSONArray parsed;
            try { parsed = new JSONArray(breakers); } catch (JSONException e) { parsed = new JSONArray(Arrays.asList(breakers.split(","))); }
            // These two want a list. The others take the text as SillyTavern stores it.
            boolean wantsList = mancer || in(api, "llamacpp", "ollama");
            if (!wantsList) J.put(g, "dry_sequence_breakers", breakers);
            else if (parsed.length() > 0) J.put(g, "dry_sequence_breakers", parsed);
        }
        if (dyna) {
            J.put(g, "dynamic_temperature", true);
            J.put(g, "dynatemp_low", low); J.put(g, "dynatemp_high", high); J.put(g, "dynatemp_min", low); J.put(g, "dynatemp_max", high);
            J.put(g, "dynatemp_range", (high - low) / 2);
            copy(t, g, "dynatemp_exponent");
        }
        if (ooba) {
            copy(t, g, "min_length", "num_beams", "length_penalty", "early_stopping", "sampler_priority", "no_repeat_ngram_size", "penalty_alpha", "do_sample");
            J.put(g, "encoder_repetition_penalty", t.opt("encoder_rep_pen"));
        }
        if (ooba) copy(t, g, "epsilon_cutoff", "eta_cutoff");
        if (mancer) {
            J.put(g, "epsilon_cutoff", J.num(t, "epsilon_cutoff", 0) / 1000);
            J.put(g, "eta_cutoff", J.num(t, "eta_cutoff", 0) / 1000);
            J.put(g, "dynatemp_mode", dyna ? 1 : 0);
        }
        if (in(api, "llamacpp", "ollama")) {
            JSONArray bias = new JSONArray();
            for (String id : bannedIds) bias.put(new JSONArray(Arrays.asList((Object) Integer.parseInt(id), false)));
            J.put(g, "logit_bias", bias);
            J.put(g, "cache_prompt", true);
        }
        if (ooba || tabby || aphrodite) copy(t, g, "temperature_last");
        if (tabby) { copy(t, g, "speculative_ngram"); J.put(g, "repetition_decay", t.opt("rep_pen_decay")); }
        if (api.equals("llamacpp")) copy(t, g, "samplers");
        if (api.equals("koboldcpp")) copy(t, g, "sampler_order");
        if (in(api, "vllm", "aphrodite")) copy(t, g, "spaces_between_special_tokens");
        String grammar = J.str(t, "grammar_string");
        if (!grammar.isEmpty()) {
            J.put(g, "grammar_string", grammar);
            if (api.equals("llamacpp") || api.equals("koboldcpp")) J.put(g, "grammar", grammar);
            if (in(api, "vllm", "aphrodite")) J.put(g, "guided_grammar", grammar);
        }
        if (schema != null) J.put(g, tabby || api.equals("llamacpp") ? "json_schema" : "guided_json", schema);
        if (api.equals("openrouter")) {
            J.put(g, "provider", t.opt("openrouter_providers"));
            J.put(g, "quantizations", t.opt("openrouter_quantizations"));
            J.put(g, "allow_fallbacks", t.opt("openrouter_allow_fallbacks"));
        }
        for (Iterator<String> it = g.keys(); it.hasNext(); ) if (g.isNull(it.next())) it.remove();
        return g;
    }

    static String server(JSONObject t, String api) throws StException {
        // SillyTavern's server fills in the address of these hosted services from the type.
        if (in(api, "featherless", "mancer", "togetherai", "infermaticai", "dreamgen", "openrouter")) return HOSTED[Arrays.asList(HOSTED).indexOf(api) + 1];
        String url = J.str(J.obj(t, "server_urls"), api);
        if (url.isEmpty()) throw new StException("SillyTavern has no server address saved for " + api + ".");
        return url;
    }

    private static final String[] HOSTED = {"featherless", "https://api.featherless.ai/v1", "mancer", "https://neuro.mancer.tech", "togetherai", "https://api.together.xyz",
            "infermaticai", "https://api.totalgpt.ai", "dreamgen", "https://dreamgen.com", "openrouter", "https://openrouter.ai/api"};
}
