package app.taproom.core;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/** Stores a PIN as a slow salted hash, so the PIN itself is never written down. */
public final class Pin {
    private Pin() { }

    public static final int SHORTEST = 4, LONGEST = 8;
    private static final int ROUNDS = 60000;

    public static String seal(String pin) {
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        return hex(salt) + ":" + hex(hash(pin, salt));
    }

    public static boolean opens(String pin, String sealed) {
        int colon = sealed.indexOf(':');
        if (colon < 0) return false;
        return MessageDigest.isEqual(hash(pin, bytes(sealed.substring(0, colon))), bytes(sealed.substring(colon + 1)));
    }

    /** Seconds to wait after this many wrong tries in a row: none for four, then 30 seconds, doubling up to 15 minutes. */
    public static int wait(int wrong) {
        if (wrong < 5) return 0;
        return Math.min(900, 30 << Math.min(5, wrong - 5));
    }

    private static byte[] hash(String pin, byte[] salt) {
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(new PBEKeySpec(pin.toCharArray(), salt, ROUNDS, 160)).getEncoded();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String hex(byte[] b) {
        StringBuilder s = new StringBuilder();
        for (byte x : b) s.append(Character.forDigit(x >> 4 & 15, 16)).append(Character.forDigit(x & 15, 16));
        return s.toString();
    }

    private static byte[] bytes(String s) {
        byte[] b = new byte[s.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
        return b;
    }
}
