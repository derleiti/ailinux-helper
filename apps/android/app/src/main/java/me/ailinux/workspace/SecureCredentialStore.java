package me.ailinux.workspace;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Stores workspace credentials encrypted with a non-exportable AndroidKeyStore key. */
final class SecureCredentialStore {
    private static final String PREFS = "workspace_credentials_secure";
    private static final String KEY_ALIAS = "ailinux_workspace_credentials_v1";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private final SharedPreferences prefs;

    SecureCredentialStore(Context context) {
        prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static final Object LOCK = new Object();

    void put(String name, String value) { replace(name, value, null); }

    /** Encrypt and commit the replacement before removing an older credential. */
    void replace(String name, String value, String removeName) {
        synchronized (LOCK) {
            String normalized = value == null ? "" : value;
            try {
                SharedPreferences.Editor editor = prefs.edit();
                if (normalized.isEmpty()) {
                    editor.remove(name + ".iv").remove(name + ".ct");
                } else {
                    SecretKey key = getOrCreateKey();
                    Cipher cipher = Cipher.getInstance(TRANSFORMATION);
                    cipher.init(Cipher.ENCRYPT_MODE, key);
                    byte[] ciphertext = cipher.doFinal(normalized.getBytes(StandardCharsets.UTF_8));
                    editor.putString(name + ".iv", Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP))
                            .putString(name + ".ct", Base64.encodeToString(ciphertext, Base64.NO_WRAP));
                }
                if (removeName != null) editor.remove(removeName + ".iv").remove(removeName + ".ct");
                if (!editor.commit()) throw new IllegalStateException("secure credential commit failed");
            } catch (Exception e) {
                throw new IllegalStateException("secure credential write failed", e);
            }
        }
    }

    String get(String name) {
        synchronized (LOCK) {
            String iv = prefs.getString(name + ".iv", "");
            String body = prefs.getString(name + ".ct", "");
            if (iv == null || body == null || iv.isEmpty() || body.isEmpty()) return "";
            try {
                KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
                ks.load(null);
                java.security.Key key = ks.getKey(KEY_ALIAS, null);
                if (!(key instanceof SecretKey)) throw new IllegalStateException("credential key unavailable");
                Cipher cipher = Cipher.getInstance(TRANSFORMATION);
                cipher.init(Cipher.DECRYPT_MODE, (SecretKey) key,
                    new GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)));
                byte[] clear = cipher.doFinal(Base64.decode(body, Base64.NO_WRAP));
                return new String(clear, StandardCharsets.UTF_8);
            } catch (Exception e) {
                // Fail closed; do not silently reuse plaintext or recreate a key.
                BugReporter.log("credential_read_failed", e.getClass().getSimpleName());
                return "";
            }
        }
    }

    void remove(String name) { replace(name, "", null); }

    void clear() {
        synchronized (LOCK) {
            if (!prefs.edit().clear().commit())
                throw new IllegalStateException("secure credential clear failed");
        }
    }

    /** Presence is independent of the ability to decrypt; never returns secret material. */
    boolean hasPairingMaterial() {
        synchronized (LOCK) {
            return prefs.contains("pair_code.iv") || prefs.contains("pair_code.ct")
                    || prefs.contains("resume_token.iv") || prefs.contains("resume_token.ct");
        }
    }

    String[] pairingSnapshot() {
        synchronized (LOCK) {
            return new String[]{get("pair_code"), get("resume_token")};
        }
    }

    private SecretKey getOrCreateKey() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        java.security.Key existing = ks.getKey(KEY_ALIAS, null);
        if (existing instanceof SecretKey) return (SecretKey) existing;

        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .setKeySize(256)
            .build());
        return generator.generateKey();
    }
}
