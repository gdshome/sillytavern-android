package app.taproom;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Saves the connection. Passwords are encrypted with a key that stays in the phone's keystore. */
final class Vault {
    private static final String KEY = "taproom";
    private final SharedPreferences prefs;

    Vault(Context c) { prefs = c.getSharedPreferences("connection", Context.MODE_PRIVATE); }

    String get(String name) { return prefs.getString(name, ""); }

    void put(String name, String value) { prefs.edit().putString(name, value).apply(); }

    void clear() { prefs.edit().clear().apply(); }

    String secret(String name) {
        String saved = get(name);
        int dot = saved.indexOf('.');
        if (dot < 0) return "";
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, Base64.decode(saved.substring(0, dot), Base64.NO_WRAP)));
            return new String(c.doFinal(Base64.decode(saved.substring(dot + 1), Base64.NO_WRAP)), "UTF-8");
        } catch (Exception e) {
            return "";
        }
    }

    /** Returns false when this phone can't encrypt. The value is then not saved at all. */
    boolean putSecret(String name, String value) {
        if (value.isEmpty()) { put(name, ""); return true; }
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, key());
            put(name, Base64.encodeToString(c.getIV(), Base64.NO_WRAP) + "." + Base64.encodeToString(c.doFinal(value.getBytes("UTF-8")), Base64.NO_WRAP));
            return true;
        } catch (Exception e) {
            put(name, "");
            return false;
        }
    }

    private static SecretKey key() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (store.containsAlias(KEY)) return (SecretKey) store.getKey(KEY, null);
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(KEY, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return g.generateKey();
    }
}
