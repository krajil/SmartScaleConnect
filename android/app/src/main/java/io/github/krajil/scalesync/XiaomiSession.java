package io.github.krajil.scalesync;

import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/** A logged in service (Xiaomi Home or Mi Fitness) that can send encrypted API requests. */
class XiaomiSession {
    private final Http http;
    private final byte[] ssecurity;
    private final String cookies;

    final String userId;
    final String token; // "userId:passToken" for the next login

    XiaomiSession(Http http, String userId, String ssecurity, String cookies, String token) {
        this.http = http;
        this.userId = userId;
        this.ssecurity = Base64.getDecoder().decode(ssecurity);
        this.cookies = cookies;
        this.token = token;
    }

    /** Returns the "result" value: JSONObject, JSONArray, a primitive, or null. */
    Object request(String baseUrl, String path, String params, Map<String, String> extraHeaders)
            throws IOException, JSONException, XiaomiException {
        byte[] nonce = XiaomiCrypto.nonce();
        Map<String, String> headers = new LinkedHashMap<>(extraHeaders);
        headers.put("Cookie", cookies);

        Http.Response res = http.post(baseUrl + path, headers, XiaomiCrypto.form(path, params, ssecurity, nonce), null);
        if (res.status != 200) throw new XiaomiException("Xiaomi's server answered with HTTP " + res.status + ".");

        byte[] plain;
        try {
            byte[] encrypted = Base64.getDecoder().decode(new String(res.body, StandardCharsets.UTF_8).trim());
            plain = XiaomiCrypto.crypt(XiaomiCrypto.signedNonce(ssecurity, nonce), encrypted);
        } catch (IllegalArgumentException e) {
            throw new XiaomiException("Unexpected answer from Xiaomi's server.");
        }

        Object parsed = new JSONTokener(new String(plain, StandardCharsets.UTF_8)).nextValue();
        if (!(parsed instanceof JSONObject)) throw new XiaomiException("Unexpected answer from Xiaomi's server.");
        JSONObject json = (JSONObject) parsed;
        if (Json.integer(json, "code") != 0) {
            throw new XiaomiException("Xiaomi's server refused the request: " + Json.str(json, "message")
                    + " (code " + Json.integer(json, "code") + ")");
        }
        return json.opt("result");
    }
}
