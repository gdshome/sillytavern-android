package app.taproom.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.IOException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Makes pictures with the settings of SillyTavern's Image Generation extension. Follows its index.js. */
public class Painter {
    public static final int CHARACTER = 0, USER = 1, SCENARIO = 2, RAW_LAST = 3, NOW = 4, FACE = 5, FREE = 6, BACKGROUND = 7, FREE_EXTENDED = 11;

    /** A typed /sd command: options such as width=512, then what to draw. */
    public static class Command {
        public final Map<String, String> options = new LinkedHashMap<String, String>();
        public String subject = "";

        /** Returns null when the text is no picture command. */
        public static Command read(String text) {
            Matcher m = Pattern.compile("^/(?:sd|imagine|img|image)(?=\\s|$)", Pattern.CASE_INSENSITIVE).matcher(text.trim());
            if (!m.find()) return null;
            Command c = new Command();
            String rest = text.trim().substring(m.end());
            Matcher o = Pattern.compile("^\\s*([A-Za-z0-9_]+)=(?:\"((?:\\\\\"|[^\"])*)\"|(\\S*))").matcher(rest);
            while (o.find()) {
                c.options.put(o.group(1).toLowerCase(java.util.Locale.ROOT), o.group(2) != null ? o.group(2).replace("\\\"", "\"") : o.group(3));
                rest = rest.substring(o.end());
                o.reset(rest);
            }
            c.subject = rest.trim();
            return c;
        }
    }

    public static class Picture { public String format, data; }

    private final StClient client;
    private final Setup setup;
    private final JSONObject character, sd;
    private final Macros macros;
    private final String key;
    /** The last prompt with the usual words around it. */
    public String full = "";

    public Painter(StClient client, Setup setup, JSONObject character, Macros macros, Command command) throws StException {
        this.client = client;
        this.setup = setup;
        this.character = character;
        this.macros = macros;
        this.key = J.str(character, "avatar").replaceAll("\\.[^/.]+$", "");
        JSONObject ext = J.obj(setup.root, "extension_settings");
        if (J.strings(J.arr(ext, "disabledExtensions")).contains("stable-diffusion")) throw new StException("Image Generation is turned off in SillyTavern's extensions. Turn it on there first.");
        sd = J.copy(ext.optJSONObject("sd"));
        if (J.str(sd, "source").isEmpty()) throw new StException("Image Generation isn't set up in SillyTavern yet. Open its Extensions menu, choose a source and a model, and try again.");
        if (command != null) apply(command.options);
    }

    public String source() { return J.str(sd, "source"); }

    private static final String[] OPTIONS = {"edit", "refine_mode", "extend", "free_extend", "seed", "seed", "width", "width", "height", "height", "steps", "steps", "cfg", "scale", "skip", "clip_skip",
            "model", "model", "sampler", "sampler", "scheduler", "scheduler", "vae", "vae", "upscaler", "hr_upscaler", "scale", "hr_scale", "hires", "enable_hr", "denoise", "denoising_strength",
            "2ndpass", "hr_second_pass_steps", "faces", "restore_faces"};

    private void apply(Map<String, String> options) throws StException {
        for (int i = 0; i < OPTIONS.length; i += 2) {
            String v = options.get(OPTIONS[i]), to = OPTIONS[i + 1];
            if (v == null) continue;
            if (Arrays.asList("refine_mode", "free_extend", "enable_hr", "restore_faces").contains(to)) J.put(sd, to, !off(v));
            else if (Arrays.asList("model", "sampler", "scheduler", "vae", "hr_upscaler").contains(to)) J.put(sd, to, v);
            else try { J.put(sd, to, Double.parseDouble(v)); } catch (NumberFormatException e) { throw new StException("“" + OPTIONS[i] + "=" + v + "” needs a number."); }
        }
        if (options.containsKey("processing")) J.put(sd, "minimal_prompt_processing", options.get("processing").toLowerCase(java.util.Locale.ROOT).contains("minimal"));
    }

    static boolean off(String v) { return Arrays.asList("off", "false", "0", "no").contains(v == null ? "" : v.trim().toLowerCase(java.util.Locale.ROOT)); }

    public static int mode(String subject) {
        String s = subject.trim().toLowerCase(java.util.Locale.ROOT);
        return s.equals("you") ? CHARACTER : s.equals("me") ? USER : s.equals("scene") ? SCENARIO : s.equals("raw_last") ? RAW_LAST : s.equals("last") ? NOW : s.equals("face") ? FACE : s.equals("background") ? BACKGROUND : FREE;
    }

    public int kind(String subject) { int m = mode(subject); return m == FREE && J.bool(sd, "free_extend", false) ? FREE_EXTENDED : m; }

    public boolean wantsReview(int kind) { return kind != FREE && J.bool(sd, "refine_mode", false); }

    /** What to ask the model, or null when the prompt needs no model. */
    public String question(int kind, String subject) throws StException {
        if (kind == FREE || kind == RAW_LAST) return null;
        String q = J.str(J.obj(sd, "prompts"), String.valueOf(kind));
        if (q.isEmpty()) throw new StException("SillyTavern has no prompt template for this picture. Open Image Generation in SillyTavern once, and try again.");
        return q.replace("{0}", subject);
    }

    public String fromReply(String reply) throws StException {
        String p = tidy(reply);
        if (p.isEmpty()) throw new StException("The AI model didn't describe a picture. Try again, or type what you want after /sd.");
        return p;
    }

    public String fromLast(List<JSONObject> chat) throws StException {
        for (int i = chat.size() - 1; i >= 0; i--) {
            if (J.bool(chat.get(i), "is_system", false)) continue;
            return "((" + tidy(J.str(chat.get(i), "mes")) + ")), (" + tidy(J.str(character, "scenario")) + ":0.7), (" + tidy(J.str(character, "description")) + ":0.5)";
        }
        throw new StException("There is no message to draw yet.");
    }

    private String tidy(String s) {
        if (J.bool(sd, "minimal_prompt_processing", false)) return Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\s+", " ").trim();
        s = s.replace("\"", "").replace("“", "").replace("\n", ", ");
        s = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("[^a-zA-Z0-9.,:_()\\{\\}<>\\[\\]/\\-'|#]+", " ").replaceAll("\\s+", " ").trim();
        List<String> parts = new ArrayList<String>();
        for (String p : s.split(",")) if (!p.trim().isEmpty()) parts.add(p.trim());
        return J.join(parts, ", ");
    }

    private String look() { return J.str(J.obj(sd, "character_prompts"), key); }

    private String avoid() { return J.str(J.obj(sd, "character_negative_prompts"), key); }

    /** Replaces "char," at the start and {{charPrefix}} with the character's own picture prompt. Adds to negative[0]. */
    public String free(String subject, String[] negative) {
        Matcher m = Pattern.compile("^char(\\s|,)|\\{\\{charPrefix\\}\\}", Pattern.CASE_INSENSITIVE).matcher(subject);
        StringBuilder out = new StringBuilder();
        int last = 0;
        while (m.find()) {
            String look = look().trim(), avoid = avoid().trim(), after = m.group(1) == null ? "" : m.group(1);
            if (!avoid.isEmpty()) negative[0] = combine(negative[0], avoid, "");
            out.append(subject, last, m.start()).append(look.isEmpty() ? "" : combine(look, after, ""));
            last = m.end();
        }
        return out.append(subject, last, subject.length()).toString();
    }

    public int width() { return n("width", 512); }

    public int height() { return n("height", 512); }

    private static String bare(String s) {
        s = s.trim();
        if (s.startsWith(",")) s = s.substring(1);
        if (s.endsWith(",")) s = s.substring(0, s.length() - 1);
        return s.trim();
    }

    static String combine(String a, String b, String macro) {
        if (b.isEmpty()) return a;
        a = bare(a);
        b = bare(b);
        if (!macro.isEmpty() && a.contains(macro)) { int at = a.indexOf(macro); return bare(a.substring(0, at) + b + a.substring(at + macro.length())); }
        return bare(a + ", " + b + ",");
    }

    private static boolean plain(int kind) { return kind == FREE || kind == BACKGROUND || kind == USER || kind == FREE_EXTENDED; }

    /** The command that repeats this picture with the prompt written out, for people who like to check it first. */
    public String review(int kind, String prompt) {
        size(kind);
        return "/sd edit=false extend=false width=" + n("width", 512) + " height=" + n("height", 512) + " " + (plain(kind) || look().isEmpty() ? "" : "{{charPrefix}} ") + prompt;
    }

    private void size(int kind) {
        int w = n("width", 512), h = n("height", 512);
        double ratio = (double) w / h;
        if (kind == FACE && ratio >= 1) J.put(sd, "height", (int) Math.round(w * 1.5 / 64) * 64);
        else if (kind == BACKGROUND && ratio <= 1) J.put(sd, "width", (int) Math.round(h * 1.8 / 64) * 64);
        else return;
        if (!J.bool(sd, "snap", false)) return;
        double shrink = Math.sqrt((double) w * h / ((double) n("width", 512) * n("height", 512)));
        J.put(sd, "height", (int) Math.round(n("height", 512) * shrink / 64) * 64);
        J.put(sd, "width", (int) Math.round(n("width", 512) * shrink / 64) * 64);
    }

    public Picture paint(int kind, String prompt, String negative, StClient.Cancel cancel) throws IOException {
        size(kind);
        String before = J.str(sd, "prompt_prefix"), without = J.str(sd, "negative_prompt");
        if (!plain(kind)) { before = combine(before, look(), ""); without = combine(without, avoid(), ""); }
        String p = macros.fill(combine(before, prompt, "{prompt}")), n = macros.fill(combine(negative, without, ""));
        full = p;
        Picture out = request(p, n, cancel);
        if (cancel.isCancelled()) return null;
        if (out == null || out.data == null || out.data.trim().length() < 20) throw new StException("The image service answered without a picture. Check SillyTavern's console for the reason.");
        if (out.format == null || out.format.isEmpty()) out.format = "png";
        // Some services put the type in front of the data.
        int comma = out.data.startsWith("data:") ? out.data.indexOf(',') : -1;
        if (comma > 0) out.data = out.data.substring(comma + 1);
        return out;
    }

    // ---- One request per service ----

    private int n(String k, int def) { return J.integer(sd, k, def); }

    private double d(String k, double def) { return J.num(sd, k, def); }

    private boolean b(String k) { return J.bool(sd, k, false); }

    private String s(String k) { return J.str(sd, k); }

    private Object seed() { return d("seed", -1) >= 0 ? (Object) (long) d("seed", -1) : null; }

    private static double clamp(double v, double low, double high) { return Math.min(Math.max(v, low), high); }

    private static Picture picture(String format, String data) { Picture p = new Picture(); p.format = format; p.data = data; return p; }

    private JSONObject json(String path, JSONObject body, StClient.Cancel cancel) throws IOException {
        String t = client.call(path, body, cancel);
        try { return cancel.isCancelled() ? new JSONObject() : new JSONObject(t); } catch (JSONException e) { throw new StException("The image service sent something unreadable."); }
    }

    /** For services that answer with {format, image} or {format, data}. */
    private Picture simple(String path, JSONObject body, String format, StClient.Cancel cancel) throws IOException {
        JSONObject r = json(path, body, cancel);
        String data = J.str(r, "image");
        if (data.isEmpty()) data = J.str(r, "data");
        if (data.isEmpty()) data = J.str(r, "video");
        return picture(J.str(r, "format", format), data);
    }

    private Picture request(String p, String n, StClient.Cancel cancel) throws IOException {
        String source = source(), model = s("model");
        int w = n("width", 512), h = n("height", 512);
        if (source.equals("auto") || source.equals("vlad")) {
            boolean vae = !s("vae").isEmpty() && !s("vae").equals("N/A") && !s("vae").equals("Automatic");
            JSONObject o = J.of("url", s(source + "_url"), "auth", s(source + "_auth"), "prompt", p, "negative_prompt", n, "sampler_name", s("sampler"), "scheduler", s("scheduler"),
                    "steps", d("steps", 20), "cfg_scale", d("scale", 7), "width", w, "height", h, "restore_faces", b("restore_faces"), "enable_hr", b("enable_hr"),
                    "hr_upscaler", s("hr_upscaler"), "hr_scale", d("hr_scale", 1), "hr_additional_modules", new JSONArray(), "denoising_strength", d("denoising_strength", 0.7),
                    "hr_second_pass_steps", d("hr_second_pass_steps", 0), "seed", seed(), "override_settings", J.of("CLIP_stop_at_last_layers", d("clip_skip", 1),
                            "sd_vae", vae ? s("vae") : null, "forge_additional_modules", vae ? new JSONArray(Arrays.asList(s("vae"))) : null),
                    "override_settings_restore_afterwards", true, "clip_skip", d("clip_skip", 1), "save_images", true, "send_images", true, "do_not_save_grid", false, "do_not_save_samples", false);
            if (b("adetailer_face")) J.put(o, "alwayson_scripts", J.of("ADetailer", J.of("args", new JSONArray(Arrays.asList((Object) true, true, J.of("ad_model", "face_yolov8n.pt"))))));
            return picture("png", J.arr(json("/api/sd/generate", o, cancel), "images").optString(0));
        }
        if (source.equals("sdcpp")) {
            JSONObject o = J.of("url", s("sdcpp_url"), "model", model.isEmpty() ? null : model, "prompt", p, "negative_prompt", n, "steps", d("steps", 20), "cfg_scale", d("scale", 7), "width", w, "height", h, "batch_size", 1, "seed", seed(), "clip_skip", d("clip_skip", 1));
            if (!s("sampler").isEmpty() && !s("sampler").equals("N/A")) J.put(o, "sampler_name", s("sampler"));
            if (!s("scheduler").isEmpty() && !s("scheduler").equals("N/A")) J.put(o, "scheduler", s("scheduler"));
            return picture("png", J.arr(json("/api/sd/sdcpp/generate", o, cancel), "images").optString(0));
        }
        if (source.equals("drawthings")) {
            return picture("png", J.arr(json("/api/sd/drawthings/generate", J.of("url", s("drawthings_url"), "auth", s("drawthings_auth"), "prompt", p, "negative_prompt", n, "sampler_name", s("sampler"), "steps", d("steps", 20),
                    "cfg_scale", d("scale", 7), "width", w, "height", h, "restore_faces", b("restore_faces"), "enable_hr", b("enable_hr"), "denoising_strength", d("denoising_strength", 0.7), "clip_skip", d("clip_skip", 1),
                    "upscaler_scale", d("hr_scale", 1), "seed", seed()), cancel), "images").optString(0));
        }
        if (source.equals("comfy")) return comfy(p, n, cancel);
        if (source.equals("novel")) return novel(p, n, w, h, cancel);
        if (source.equals("openai")) return openai(p, model, w, h, cancel);
        if (source.equals("google")) return google(p, n, model, w, h, cancel);
        if (source.equals("zai")) return zai(p, model, w, h, cancel);
        if (source.equals("horde")) {
            return picture("webp", client.call("/api/horde/generate-image", J.of("prompt", p, "sampler", s("sampler"), "steps", d("steps", 20), "scale", d("scale", 7), "width", w, "height", h, "negative_prompt", n, "model", model,
                    "nsfw", b("horde_nsfw"), "restore_faces", b("restore_faces"), "enable_hr", b("enable_hr"), "sanitize", J.bool(sd, "horde_sanitize", true), "clip_skip", d("clip_skip", 1), "seed", seed()), cancel));
        }
        if (source.equals("stability")) {
            return picture("png", client.call("/api/sd/stability/generate", J.of("model", model, "payload", J.of("prompt", cut(p, 10000), "negative_prompt", cut(n, 10000), "aspect_ratio", ratio(w, h, WIDE), "seed", seed(),
                    "style_preset", s("stability_style_preset"), "output_format", "png")), cancel));
        }
        if (source.equals("togetherai")) return simple("/api/sd/together/generate", J.of("prompt", p, "negative_prompt", n, "model", model, "steps", d("steps", 20), "width", w, "height", h, "seed", seed()), "jpg", cancel);
        if (source.equals("pollinations")) return simple("/api/sd/pollinations/generate", J.of("prompt", p, "negative_prompt", n, "model", model, "width", w, "height", h, "enhance", b("pollinations_enhance"), "seed", seed()), "jpg", cancel);
        if (source.equals("huggingface")) return simple("/api/sd/huggingface/generate", J.of("model", s("huggingface_model_id"), "prompt", p), "jpg", cancel);
        if (source.equals("chutes")) return simple("/api/sd/chutes/generate", J.of("model", model, "prompt", p, "negative_prompt", n, "width", w, "height", h, "steps", d("steps", 20), "guidance_scale", d("scale", 7)), "jpg", cancel);
        if (source.equals("electronhub")) {
            List<String> sizes = J.strings(J.arr(json("/api/sd/electronhub/sizes", J.of("model", model), cancel), "sizes"));
            return simple("/api/sd/electronhub/generate", J.of("model", model, "prompt", p, "size", nearest(w, h, sizes), "quality", s("electronhub_quality").trim().isEmpty() ? null : s("electronhub_quality").trim()), "jpg", cancel);
        }
        if (source.equals("nanogpt")) return simple("/api/sd/nanogpt/generate", J.of("model", model, "prompt", p, "negative_prompt", n, "num_steps", n("steps", 20), "scale", d("scale", 7), "width", w, "height", h, "resolution", w + "x" + h, "showExplicitContent", true, "nImages", 1), "jpg", cancel);
        if (source.equals("bfl") || source.equals("falai")) {
            boolean bfl = source.equals("bfl");
            return simple("/api/sd/" + source + "/generate", J.of("prompt", p, "negative_prompt", bfl ? null : n, "model", model, "steps", clamp(d("steps", 20), 1, 50), "guidance", clamp(d("scale", 7), 1.5, 5), "width", (int) clamp(w, 256, 1440), "height", (int) clamp(h, 256, 1440),
                    "prompt_upsampling", bfl ? (Object) b("bfl_upsampling") : null, "seed", seed()), "jpg", cancel);
        }
        if (source.equals("minimax")) return simple("/api/sd/minimax/generate", J.of("prompt", p, "model", model, "aspect_ratio", ratio(w, h, new String[]{"1:1", "16:9", "4:3", "3:2", "2:3", "3:4", "9:16", "21:9"}), "prompt_optimizer", b("minimax_optimizer"),
                "minimax_endpoint", s("minimax_endpoint"), "seed", seed(), "style_type", model.equals("image-01-live") ? s("minimax_style_type") : null), "jpeg", cancel);
        if (source.equals("xai")) {
            boolean imagine = model.contains("grok-imagine");
            return simple("/api/sd/xai/generate", J.of("prompt", p, "model", model, "aspect_ratio", imagine ? ratio(w, h, new String[]{"1:1", "3:4", "4:3", "9:16", "16:9", "2:3", "3:2", "9:19.5", "19.5:9", "9:20", "20:9", "1:2", "2:1"}) : null,
                    "resolution", imagine ? w * h > 1296 * 864 ? "2k" : "1k" : null), "jpg", cancel);
        }
        if (source.equals("openrouter")) return simple("/api/openrouter/image/generate", J.of("model", model, "prompt", p, "aspect_ratio", ratio(w, h, WIDE)), "jpg", cancel);
        if (source.equals("workersai")) return simple("/api/sd/workersai/generate", J.of("prompt", p, "negative_prompt", n, "model", model, "width", w, "height", h, "steps", d("steps", 20), "scale", d("scale", 7), "seed", seed(), "account_id", setup.oai.opt("workers_ai_account_id")), "png", cancel);
        if (source.equals("custom")) return simple("/api/sd/custom-openai/generate", J.of("url", s("custom_url"), "prompt", p, "model", model, "n", 1, "size", w + "x" + h, "response_format", "b64_json", "custom_params", s("custom_params")), "png", cancel);
        if (source.equals("aimlapi")) {
            String m = model.toLowerCase(java.util.Locale.ROOT);
            JSONObject o = J.of("prompt", p, "model", m);
            if (m.startsWith("flux/") || m.startsWith("stable") || m.equals("recraft-v3") || m.equals("triposr")) {
                J.put(o, "steps", clamp(d("steps", 20), 1, 50)); J.put(o, "guidance", clamp(d("scale", 7), 1.5, 5)); J.put(o, "width", (int) clamp(w, 256, 1440)); J.put(o, "height", (int) clamp(h, 256, 1440)); J.put(o, "seed", seed());
            } else { J.put(o, "n", 1); J.put(o, "size", w + "x" + h); J.put(o, "quality", s("openai_quality")); J.put(o, "style", s("openai_style")); }
            return simple("/api/sd/aimlapi/generate-image", o, "png", cancel);
        }
        throw new StException("Taproom can't use SillyTavern's image source “" + source + "”. Choose another one in Image Generation.");
    }

    private static String cut(String s, int max) { return s.length() > max ? s.substring(0, max) : s; }

    private static final String[] WIDE = {"16:9", "1:1", "21:9", "2:3", "3:2", "4:5", "5:4", "9:16", "9:21"};

    static String ratio(double w, double h, String[] options) {
        String best = options[0];
        double off = Double.MAX_VALUE;
        for (String o : options) {
            String[] p = o.split(":");
            double diff = Math.abs(w / h - Double.parseDouble(p[0]) / Double.parseDouble(p[1]));
            if (diff < off) { off = diff; best = o; }
        }
        return best;
    }

    static String nearest(double w, double h, List<String> sizes) {
        String best = null;
        double off = Double.MAX_VALUE;
        for (String s : sizes) {
            String[] p = s.split("x");
            if (p.length != 2) continue;
            try {
                double a = Double.parseDouble(p[0]), b = Double.parseDouble(p[1]);
                double diff = Math.abs(a / b - w / h) / (w / h) + Math.abs(a * b - w * h) / (w * h);
                if (diff < off) { off = diff; best = s; }
            } catch (NumberFormatException ignored) { }
        }
        return best;
    }

    private Picture novel(String p, String n, int w, int h, StClient.Cancel cancel) throws IOException {
        int steps = Math.min(n("steps", 20), 50);
        String model = s("model"), scheduler = Arrays.asList("karras", "native", "exponential", "polyexponential").contains(s("scheduler")) ? s("scheduler") : "karras";
        boolean still = s("sampler").equals("ddim") || model.equals("nai-diffusion-4-curated-preview") || model.equals("nai-diffusion-4-full");
        if (b("novel_anlas_guard")) {
            int most = 1024 * 1024;
            if (w * h > most) {
                double r = Math.sqrt((double) most / (w * h));
                w = (int) Math.round(w * r); h = (int) Math.round(h * r);
                w -= w % 64; h -= h % 64;
                while (w * h > most) if (w > h) w -= 64; else h -= 64;
            }
            steps = Math.min(steps, 28);
        }
        return picture("png", client.call("/api/novelai/generate-image", J.of("prompt", p, "model", model, "sampler", s("sampler"), "scheduler", scheduler, "steps", steps, "scale", d("scale", 7), "width", w, "height", h, "negative_prompt", n,
                "upscale_ratio", d("hr_scale", 1), "decrisper", b("novel_decrisper"), "variety_boost", b("novel_variety_boost"), "sm", !still && b("novel_sm"), "sm_dyn", !still && b("novel_sm_dyn"), "seed", seed()), cancel));
    }

    private Picture openai(String p, String model, int w, int h, StClient.Cancel cancel) throws IOException {
        boolean two = model.contains("dall-e-2"), three = model.contains("dall-e-3"), gpt = Pattern.compile("gpt-image-(1|2|latest)").matcher(model).find();
        if (model.contains("sora-2")) return simple("/api/openai/generate-video", J.of("prompt", p, "model", model, "size", w >= h ? "1280x720" : "720x1280", "seconds", s("openai_duration")), "mp4", cancel);
        p = cut(p, two ? 1000 : three ? 4000 : gpt ? 32000 : Integer.MAX_VALUE);
        int a = 1024, b = 1024, lengthened = three ? 1792 : gpt ? 1536 : 1024;
        if (w < h) b = lengthened;
        if (w > h) a = lengthened;
        if (two && w <= 512 && h <= 512) { a = 512; b = 512; }
        JSONObject r = json("/api/openai/generate-image", J.of("prompt", p, "model", model, "size", a + "x" + b, "n", 1, "quality", three ? s("openai_quality") : gpt ? s("openai_quality_gpt") : null, "style", three ? s("openai_style") : null,
                "response_format", two || three ? "b64_json" : null, "moderation", gpt ? "low" : null), cancel);
        return picture("png", J.str(J.arr(r, "data").optJSONObject(0), "b64_json"));
    }

    private Picture google(String p, String n, String model, int w, int h, StClient.Cancel cancel) throws IOException {
        boolean video = model.startsWith("veo-");
        JSONObject o = J.of("prompt", video ? cut(p, 3000) : p, "aspect_ratio", video ? w >= h ? "16:9" : "9:16" : ratio(w, h, new String[]{"1:1", "16:9", "9:16", "4:3", "3:4"}), "negative_prompt", n, "model", model, "api", J.str(sd, "google_api", "makersuite"), "seed", seed(),
                "vertexai_auth_mode", setup.oai.opt("vertexai_auth_mode"), "vertexai_region", setup.oai.opt("vertexai_region"), "vertexai_express_project_id", setup.oai.opt("vertexai_express_project_id"));
        if (video) J.put(o, "seconds", d("google_duration", 6)); else J.put(o, "enhance", J.bool(sd, "google_enhance", true));
        return simple(video ? "/api/google/generate-video" : "/api/google/generate-image", o, video ? "mp4" : "jpg", cancel);
    }

    private Picture zai(String p, String model, int w, int h, StClient.Cancel cancel) throws IOException {
        if (model.contains("cogvideox")) return simple("/api/sd/zai/generate-video", J.of("prompt", p, "model", model, "quality", s("openai_quality").equals("hd") ? "quality" : "speed", "size", nearest(w, h, Arrays.asList("1280x720", "720x1280", "1024x1024", "1080x1920", "2048x1080", "3840x2160"))), "mp4", cancel);
        if (model.contains("vidu")) return simple("/api/sd/zai/generate-video", J.of("prompt", p, "model", model, "aspect_ratio", ratio(w, h, new String[]{"1:1", "16:9", "9:16"})), "mp4", cancel);
        boolean glm = model.contains("glm-image");
        int step = glm ? 32 : 16;
        w = (int) clamp(Math.round((double) w / step) * step, 512, 2048);
        h = (int) clamp(Math.round((double) h / step) * step, 512, 2048);
        while (!glm && w * h > 1 << 21) if (w >= h) w -= step; else h -= step;
        return simple("/api/sd/zai/generate", J.of("prompt", p, "model", model, "quality", s("openai_quality"), "size", w + "x" + h), "png", cancel);
    }

    private Picture comfy(String p, String n, StClient.Cancel cancel) throws IOException {
        boolean pod = s("comfy_type").equals("runpod_serverless");
        String flow = client.call("/api/sd/comfy/workflow", J.of("file_name", s("comfy_workflow")), cancel);
        if (cancel.isCancelled()) return null;
        try { flow = String.valueOf(new JSONTokener(flow).nextValue()); } catch (JSONException e) { throw new StException("The ComfyUI workflow “" + s("comfy_workflow") + "” can't be read."); }
        flow = put(flow, "prompt", p);
        flow = put(flow, "negative_prompt", n);
        flow = put(flow, "seed", seed() != null ? seed() : (Object) (long) (Math.random() * 9007199254740991L));
        flow = put(flow, "denoise", d("denoising_strength", 1));
        flow = put(flow, "clip_skip", -d("clip_skip", 1));
        for (String k : pod ? new String[]{"steps", "scale", "width", "height"} : new String[]{"model", "vae", "sampler", "scheduler", "steps", "scale", "width", "height"}) flow = put(flow, k, sd.isNull(k) ? "" : sd.opt(k));
        for (JSONObject x : J.objects(J.arr(sd, "comfy_placeholders"))) flow = put(flow, J.str(x, "find"), macros.fill(J.str(x, "replace")));
        if (flow.contains("\"%char_avatar%\"")) flow = put(flow, "char_avatar", face("/characters/", J.str(character, "avatar")));
        if (flow.contains("\"%user_avatar%\"")) flow = put(flow, "user_avatar", face("/User Avatars/", J.str(setup.root, "user_avatar")));
        return simple(pod ? "/api/sd/comfyrunpod/generate" : "/api/sd/comfy/generate", J.of("url", s(pod ? "comfy_runpod_url" : "comfy_url"), "prompt", "{\"prompt\": " + flow + "}"), "png", cancel);
    }

    private static String put(String flow, String name, Object value) {
        String v;
        if (value instanceof Number) { double x = ((Number) value).doubleValue(); v = x == Math.rint(x) && Math.abs(x) < 9.1e15 ? String.valueOf((long) x) : String.valueOf(x); }
        else v = value instanceof Boolean ? String.valueOf(value) : JSONObject.quote(String.valueOf(value));
        return flow.replace("\"%" + name + "%\"", v);
    }

    private String face(String folder, String file) {
        try { return StClient.base64(client.file(folder + file)); } catch (IOException e) { return "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg=="; }
    }

    /** Asks SillyTavern whether the image server is up. Returns null when only a real picture would tell. */
    public Boolean ping() {
        String src = source(), path = src.equals("auto") || src.equals("vlad") ? "/api/sd/ping" : src.equals("comfy") && !s("comfy_type").equals("runpod_serverless") ? "/api/sd/comfy/ping" : src.equals("sdcpp") ? "/api/sd/sdcpp/ping" : src.equals("drawthings") ? "/api/sd/drawthings/ping" : null;
        if (path == null) return null;
        try { client.call(path, J.of("url", s(src + "_url"), "auth", s(src + "_auth")), new StClient.Cancel()); return true; } catch (IOException e) { return false; }
    }
}
