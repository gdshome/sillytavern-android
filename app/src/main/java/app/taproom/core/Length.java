package app.taproom.core;

/** How long a character's replies should be. The AI is asked for it, and a reply that runs on anyway can be ended after a sentence. */
public final class Length {
    /** 0 leaves the length to the character. */
    public static final String[] NAMES = {"No limit", "Very short", "Short", "Medium", "Long"};
    public static final String[] ABOUT = {"The character decides, as before", "One or two sentences", "One short paragraph", "One or two paragraphs", "Three or four paragraphs"};
    private static final String[] ASKED = {"", "one or two sentences, 30 words at most", "one short paragraph, 70 words at most", "one or two paragraphs, 150 words at most", "three or four paragraphs, 300 words at most"};
    /** In characters, because some languages have no spaces. It is well above what was asked for, so it only stops replies that ignore that. */
    private static final int[] MOST = {0, 360, 800, 1600, 2800};

    private Length() { }

    /** Thrown to leave a reply that is long enough. */
    static final class Enough extends RuntimeException {
        Enough() { super("long enough"); }
    }

    static String instruction(int level) {
        return level <= 0 || level >= ASKED.length ? "" : "[Length of {{char}}'s next reply: " + ASKED[level] + ". Keep to this even if earlier replies were longer, and let the reply end naturally.]";
    }

    /** Where to end a text that is too long, or -1 when it isn't, or when there is no good place yet. from is where the reply itself starts. */
    static int cut(CharSequence text, int from, int level) {
        if (level <= 0 || level >= MOST.length || from < 0 || text.length() - from <= MOST[level]) return -1;
        int most = from + MOST[level], least = from + MOST[level] / 3, best = -1;
        int quotes = 0, stars = 0, ticks = 0, curly = 0, round = 0;
        for (int i = from; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '"') quotes++;
            else if (c == '*') stars++;
            else if (c == '`') ticks++;
            else if (c == '“' || c == '「' || c == '«') curly++;
            else if (c == '”' || c == '」' || c == '»') curly--;
            else if (c == '(') round++;
            else if (c == ')') round--;
            int end = i + 1;
            if (end < least || quotes % 2 != 0 || stars % 2 != 0 || ticks % 2 != 0 || curly > 0 || round > 0 || !ends(text, from, end)) continue;
            if (end <= most) best = end; else return best >= 0 ? best : end;
        }
        return best;
    }

    /** Whether a sentence or a paragraph ends before this place. */
    private static boolean ends(CharSequence t, int from, int end) {
        if (end >= t.length()) return false;
        char next = t.charAt(end);
        int i = end - 1;
        while (i > from && "\"'”’*_`)」»".indexOf(t.charAt(i)) >= 0) i--;
        char last = t.charAt(i);
        if (next == '\n') return !Character.isWhitespace(last);
        if ("。！？".indexOf(last) >= 0) return "\"'”’*_`)」»".indexOf(next) < 0;
        if (".!?…".indexOf(last) < 0 || !Character.isWhitespace(next)) return false;
        int n = end;
        while (n < t.length() && !Character.isLetterOrDigit(t.charAt(n)) && t.charAt(n) != '\n') n++;
        // "Well... maybe" and "Stop!" she said go on. Without the next word there is no telling yet.
        if (n >= t.length() || Character.isLowerCase(t.charAt(n))) return false;
        if (last != '.') return true;
        int w = i;
        while (w > from && Character.isLetter(t.charAt(w - 1))) w--;
        String word = t.subSequence(w, i).toString();
        return !(word.length() == 1 && Character.isUpperCase(word.charAt(0)) || word.equals("Mr") || word.equals("Mrs") || word.equals("Ms") || word.equals("Dr") || word.equals("St"));
    }

    /** Where the reply starts in a text that may begin with the model's reasoning, or -1 while it is still reasoning. */
    static int start(CharSequence text, String prefix, String suffix) {
        String t = text.toString();
        int at = 0;
        while (at < t.length() && Character.isWhitespace(t.charAt(at))) at++;
        for (String[] p : new String[][]{{prefix, suffix}, {"<think>", "</think>"}}) {
            if (p[0].isEmpty() || p[1].isEmpty() || !t.startsWith(p[0], at)) continue;
            int end = t.indexOf(p[1], at);
            return end < 0 ? -1 : end + p[1].length();
        }
        return at;
    }
}
