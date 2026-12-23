package app.taproom.core;

import java.util.Locale;
import java.util.regex.Pattern;

/** Turns the HTML that some cards and regex scripts put into messages into plain text. */
public final class Html {
    private Html() { }

    private static final String TAGS = "a|abbr|b|big|blockquote|body|br|button|center|code|dd|del|details|div|dl|dt|em|font|footer|h[1-6]|head|header|hr|html|i|img|input|ins|label|li|main|mark|meta|link|ol|p|pre|q|s|section|article|aside|small|span|strike|strong|sub|summary|sup|table|tbody|td|tfoot|th|thead|title|tr|u|ul|video|audio|svg|path";
    private static final Pattern ANY = Pattern.compile("</?(?:" + TAGS + ")(?:\\s[^<>]*)?/?>", Pattern.CASE_INSENSITIVE);
    private static final Pattern HIDDEN = Pattern.compile("<(style|script|head|svg)\\b[^>]*>[\\s\\S]*?</\\1\\s*>|<!--[\\s\\S]*?-->", Pattern.CASE_INSENSITIVE);
    private static final Pattern BREAK = Pattern.compile("[ \\t]*(?:<br\\s*/?>|</(?:p|div|li|tr|h[1-6]|summary|blockquote|section|article|table|dt|dd)\\s*>|<hr\\b[^>]*>)[ \\t]*\\n?", Pattern.CASE_INSENSITIVE);

    public static String text(String s) {
        if (s.indexOf('<') < 0 && s.indexOf('&') < 0) return s;
        // Code blocks show their tags.
        String[] parts = s.split("```", -1);
        if (parts.length < 3) return plain(s);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) out.append("```");
            boolean code = i % 2 == 1 && i < parts.length - 1;
            String t = code ? parts[i] : plain(parts[i]);
            if (!code && i > 0 && parts[i].startsWith("\n") && !t.startsWith("\n")) t = "\n" + t;
            if (!code && i < parts.length - 1 && parts[i].endsWith("\n") && !t.endsWith("\n")) t += "\n";
            out.append(t);
        }
        return out.toString();
    }

    private static String plain(String s) {
        String t = HIDDEN.matcher(s).replaceAll("");
        boolean found = !t.equals(s) || ANY.matcher(t).find();
        if (!found) return entities(s);
        t = t.replaceAll("(?i)</?(?:b|strong)(?:\\s[^<>]*)?>", "**").replaceAll("(?i)</?(?:i|em)(?:\\s[^<>]*)?>", "*");
        t = t.replaceAll("(?i)<li\\b[^>]*>", "• ").replaceAll("(?i)</t[dh]\\s*>\\s*<t[dh]\\b[^>]*>", "  ");
        t = BREAK.matcher(t).replaceAll("\n");
        t = ANY.matcher(t).replaceAll("");
        t = t.replaceAll("(?m)^[ \\t]+$", "").replaceAll("\\n{3,}", "\n\n");
        return entities(t).trim();
    }

    private static String entities(String s) {
        if (s.indexOf('&') < 0) return s;
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            int end = s.charAt(i) == '&' ? s.indexOf(';', i) : -1;
            if (end < 0 || end - i > 9) { out.append(s.charAt(i)); continue; }
            String n = s.substring(i + 1, end).toLowerCase(Locale.ROOT), v = null;
            if (n.equals("amp")) v = "&"; else if (n.equals("lt")) v = "<"; else if (n.equals("gt")) v = ">"; else if (n.equals("quot")) v = "\""; else if (n.equals("apos")) v = "'"; else if (n.equals("nbsp")) v = " ";
            else if (n.startsWith("#")) {
                try {
                    int code = n.startsWith("#x") ? Integer.parseInt(n.substring(2), 16) : Integer.parseInt(n.substring(1));
                    v = new String(Character.toChars(code));
                } catch (IllegalArgumentException ignored) { }
            }
            if (v == null) { out.append('&'); continue; }
            out.append(v);
            i = end;
        }
        return out.toString();
    }
}
