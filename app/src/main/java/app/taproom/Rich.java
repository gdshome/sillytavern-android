package app.taproom;

import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;

/** Styles the Markdown that role-play chats use: *actions*, **stress**, "speech", `code` and headings. */
final class Rich {
    private Rich() { }

    /** Marks every place where the searched words stand. Returns the first one, or -1. */
    static int mark(android.text.Spannable text, String query) {
        String t = text.toString().toLowerCase(java.util.Locale.getDefault()), q = query.toLowerCase(java.util.Locale.getDefault());
        int first = -1;
        if (q.isEmpty() || t.length() != text.length()) return first;
        for (int at = t.indexOf(q); at >= 0; at = t.indexOf(q, at + q.length())) {
            if (first < 0) first = at;
            text.setSpan(new BackgroundColorSpan(0xFFFFD54F), at, at + q.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            text.setSpan(new ForegroundColorSpan(0xFF121016), at, at + q.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return first;
    }

    static SpannableStringBuilder format(String source) {
        SpannableStringBuilder out = new SpannableStringBuilder();
        boolean code = false;
        String[] lines = source.replace("\r", "").split("\n", -1);
        for (int n = 0; n < lines.length; n++) {
            String line = lines[n];
            if (line.trim().startsWith("```")) { code = !code; continue; }
            if (out.length() > 0) out.append('\n');
            int start = out.length();
            if (code) {
                out.append(line);
                span(out, new TypefaceSpan("monospace"), start);
                span(out, new BackgroundColorSpan(0x33000000), start);
                continue;
            }
            int level = 0;
            while (level < line.length() && level < 6 && line.charAt(level) == '#') level++;
            boolean heading = level > 0 && level < line.length() && line.charAt(level) == ' ';
            boolean quote = line.startsWith("> ");
            if (heading) line = line.substring(level + 1);
            if (quote) line = line.substring(2);
            if (line.startsWith("* ") || line.startsWith("- ")) line = "•" + line.substring(1);
            inline(out, line);
            if (heading) { span(out, new StyleSpan(Typeface.BOLD), start); span(out, new RelativeSizeSpan(1.15f), start); }
            if (quote) { span(out, new StyleSpan(Typeface.ITALIC), start); span(out, new ForegroundColorSpan(Ui.ACTION), start); }
        }
        return out;
    }

    private static void span(SpannableStringBuilder b, Object what, int from) {
        if (b.length() > from) b.setSpan(what, from, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    private static void inline(SpannableStringBuilder out, String s) {
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            String mark = s.startsWith("***", i) ? "***" : s.startsWith("**", i) ? "**" : c == '*' ? "*" : s.startsWith("__", i) ? "__" : c == '_' && edge(s, i - 1) ? "_" : c == '`' ? "`" : null;
            if (mark != null) {
                int end = close(s, mark, i + mark.length());
                if (end > 0) {
                    int start = out.length();
                    String inside = s.substring(i + mark.length(), end);
                    if (mark.equals("`")) {
                        out.append(inside);
                        span(out, new TypefaceSpan("monospace"), start);
                        span(out, new BackgroundColorSpan(0x33000000), start);
                    } else {
                        inline(out, inside);
                        boolean light = mark.length() == 1;
                        span(out, new StyleSpan(mark.length() == 3 ? Typeface.BOLD_ITALIC : light ? Typeface.ITALIC : Typeface.BOLD), start);
                        if (light) muted(out, start);
                    }
                    i = end + mark.length();
                    continue;
                }
            }
            char shut = c == '"' ? '"' : c == '\u201C' ? '\u201D' : 0;
            if (shut != 0) {
                int end = s.indexOf(shut, i + 1);
                if (end > 0) {
                    int start = out.length();
                    out.append(c);
                    inline(out, s.substring(i + 1, end));
                    out.append(shut);
                    span(out, new ForegroundColorSpan(Ui.SPEECH), start);
                    i = end + 1;
                    continue;
                }
            }
            if (c == '\\' && i + 1 < s.length() && "*_`\"#\\".indexOf(s.charAt(i + 1)) >= 0) { out.append(s.charAt(i + 1)); i += 2; continue; }
            if (c == '<' && s.regionMatches(true, i, "<br", 0, 3) && s.indexOf('>', i) > 0) { out.append('\n'); i = s.indexOf('>', i) + 1; continue; }
            out.append(c);
            i++;
        }
    }

    /** Greys an action, except where it holds speech that already has its own colour. */
    private static void muted(SpannableStringBuilder out, int start) {
        int at = start;
        while (at < out.length()) {
            int next = out.nextSpanTransition(at, out.length(), ForegroundColorSpan.class);
            if (out.getSpans(at, next, ForegroundColorSpan.class).length == 0) out.setSpan(new ForegroundColorSpan(Ui.ACTION), at, next, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (next <= at) break;
            at = next;
        }
    }

    private static int close(String s, String mark, int from) {
        if (from >= s.length() || Character.isWhitespace(s.charAt(from))) return -1;
        for (int end = s.indexOf(mark, from + 1); end > 0; end = s.indexOf(mark, end + 1)) {
            if (mark.equals("`")) return end;
            if (Character.isWhitespace(s.charAt(end - 1))) continue;
            if (mark.equals("_") && !edge(s, end + 1)) continue;
            // A single * must not stop at one half of a **.
            if (mark.equals("*") && end + 1 < s.length() && s.charAt(end + 1) == '*') { end++; continue; }
            return end;
        }
        return -1;
    }

    private static boolean edge(String s, int i) { return i < 0 || i >= s.length() || !Character.isLetterOrDigit(s.charAt(i)); }
}
