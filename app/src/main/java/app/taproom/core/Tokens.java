package app.taproom.core;

/** A quick token estimate, on the high side so that a prompt doesn't run past the model's limit. */
public final class Tokens {
    private Tokens() { }

    public static int count(String s) {
        if (s == null) return 0;
        int plain = 0, dense = 0;
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) < 0x250) plain++; else dense++;
        return (int) Math.ceil(plain / 3.35) + dense;
    }
}
