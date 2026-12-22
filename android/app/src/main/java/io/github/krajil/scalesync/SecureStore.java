package io.github.krajil.scalesync;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.Key;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.spec.GCMParameterSpec;

/** Private app storage, encrypted with a key that never leaves the phone's keystore. */
class SecureStore implements SyncEngine.Store {
    private static final String KEYSTORE = "AndroidKeyStore";
    private static final String KEY_ALIAS = "store";
    private static final String CIPHER = "AES/GCM/NoPadding";
    private static final int IV_SIZE = 12;

    private final SharedPreferences prefs;

    SecureStore(Context context) {
        prefs = context.getApplicationContext().getSharedPreferences("store", Context.MODE_PRIVATE);
    }

    @Override
    public String get(String name) {
        String saved = prefs.getString(name, "");
        if (saved.isEmpty()) return "";
        try {
            byte[] data = Base64.decode(saved, Base64.NO_WRAP);
            Cipher cipher = Cipher.getInstance(CIPHER);
            cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, data, 0, IV_SIZE));
            return new String(cipher.doFinal(data, IV_SIZE, data.length - IV_SIZE), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IOException | IllegalArgumentException e) {
            return ""; // the key is gone, the user has to log in again
        }
    }

    @Override
    public void put(String name, String value) {
        if (value.isEmpty()) {
            prefs.edit().remove(name).commit();
            return;
        }
        try {
            Cipher cipher = Cipher.getInstance(CIPHER);
            cipher.init(Cipher.ENCRYPT_MODE, key());
            byte[] iv = cipher.getIV();
            byte[] encrypted = cipher.doFinal(value.getBytes(StandardCharsets.UTF_8));
            byte[] data = new byte[iv.length + encrypted.length];
            System.arraycopy(iv, 0, data, 0, iv.length);
            System.arraycopy(encrypted, 0, data, iv.length, encrypted.length);
            prefs.edit().putString(name, Base64.encodeToString(data, Base64.NO_WRAP)).commit();
        } catch (GeneralSecurityException | IOException e) {
            throw new IllegalStateException("can't save to the phone's secure storage", e);
        }
    }

    private static synchronized Key key() throws GeneralSecurityException, IOException {
        KeyStore store = KeyStore.getInstance(KEYSTORE);
        store.load(null);
        Key key = store.getKey(KEY_ALIAS, null);
        if (key != null) return key;

        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE);
        generator.init(new KeyGenParameterSpec.Builder(
                KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build());
        return generator.generateKey();
    }
}
