package io.github.krajil.scalesync;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** Request encryption and signing of the Xiaomi cloud. Same as pkg/xiaomi/auth.go. */
final class XiaomiCrypto {
    private XiaomiCrypto() {
    }

    static byte[] nonce() {
        byte[] random = new byte[8];
        new SecureRandom().nextBytes(random);
        return ByteBuffer.allocate(12).put(random).putInt((int) (System.currentTimeMillis() / 60_000)).array();
    }

    static byte[] signedNonce(byte[] ssecurity, byte[] nonce) {
        MessageDigest sha = digest("SHA-256");
        sha.update(ssecurity);
        return sha.digest(nonce);
    }

    /** RC4 with the first 1024 bytes of the key stream dropped. Encrypts and decrypts. */
    static byte[] crypt(byte[] key, byte[] data) {
        int[] s = new int[256];
        for (int i = 0; i < 256; i++) s[i] = i;
        for (int i = 0, j = 0; i < 256; i++) {
            j = (j + s[i] + (key[i % key.length] & 0xff)) & 0xff;
            int t = s[i];
            s[i] = s[j];
            s[j] = t;
        }

        byte[] out = new byte[data.length];
        for (int n = -1024, i = 0, j = 0; n < data.length; n++) {
            i = (i + 1) & 0xff;
            j = (j + s[i]) & 0xff;
            int t = s[i];
            s[i] = s[j];
            s[j] = t;
            if (n >= 0) out[n] = (byte) (data[n] ^ s[(s[i] + s[j]) & 0xff]);
        }
        return out;
    }

    static String signature(String path, String data, String rc4Hash, byte[] signedNonce) {
        String s = "POST&" + path + "&data=" + data;
        if (rc4Hash != null) s += "&rc4_hash__=" + rc4Hash;
        s += "&" + base64(signedNonce);
        return base64(digest("SHA-1").digest(utf8(s)));
    }

    /** Builds the encrypted form for an API request. */
    static Map<String, String> form(String path, String params, byte[] ssecurity, byte[] nonce) {
        byte[] key = signedNonce(ssecurity, nonce);
        String data = base64(crypt(key, utf8(params)));
        String hash = base64(crypt(key, utf8(signature(path, params, null, key))));

        Map<String, String> form = new LinkedHashMap<>();
        form.put("data", data);
        form.put("rc4_hash__", hash);
        form.put("signature", signature(path, data, hash, key));
        form.put("_nonce", base64(nonce));
        return form;
    }

    /** Xiaomi needs only this hash for a login, so the app never has to keep the password itself. */
    static String passwordHash(String password) {
        StringBuilder sb = new StringBuilder();
        for (byte b : digest("MD5").digest(utf8(password))) sb.append(String.format(Locale.ROOT, "%02X", b));
        return sb.toString();
    }

    private static MessageDigest digest(String name) {
        try {
            return MessageDigest.getInstance(name);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static String base64(byte[] b) {
        return Base64.getEncoder().encodeToString(b);
    }
}
