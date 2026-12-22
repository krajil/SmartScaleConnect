package io.github.krajil.scalesync;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Plays the Xiaomi servers: login with email code, scale history, and Mi Fitness records. */
class FakeXiaomi implements Http.Transport {
    static final byte[] SSECURITY = "0123456789abcdef".getBytes(StandardCharsets.UTF_8);
    static final String CODE = "123456";

    boolean needsCode = true;
    boolean offline;
    int tokenNumber = 1; // the valid token is "pass" + tokenNumber
    int passwordLogins, emails;
    final JSONArray scale = new JSONArray(); // newest first
    final List<JSONObject> fitness = new ArrayList<>();
    final List<JSONObject> homeRequests = new ArrayList<>();

    void addScale(long time, Object weight) throws JSONException {
        String data = new JSONObject().put("weight", weight).put("bmi", 23.4).put("heartRate", 70).toString();
        scale.put(new JSONObject().put("fromSource", 1).put("createTime", time * 1000 + 123).put("data", data));
    }

    void addFitness(long time, String sid) throws JSONException {
        fitness.add(new JSONObject().put("sid", sid).put("key", "weight").put("time", time).put("value", "{}"));
    }

    @Override
    public Http.Response exchange(String method, String url, Map<String, String> headers, byte[] body)
            throws IOException {
        try {
            return answer(url, headers, body);
        } catch (JSONException e) {
            throw new AssertionError(e);
        }
    }

    private Http.Response answer(String url, Map<String, String> headers, byte[] body)
            throws IOException, JSONException {
        if (offline) throw new IOException("offline");
        URI uri = URI.create(url);
        String cookie = headers.getOrDefault("Cookie", "");
        Map<String, String> form = parse(body == null ? "" : new String(body, StandardCharsets.UTF_8));
        Map<String, String> query = parse(uri.getRawQuery() == null ? "" : uri.getRawQuery());

        switch (uri.getHost() + uri.getPath()) {
            case "account.xiaomi.com/pass/serviceLogin":
                if (cookie.contains("passToken=pass" + tokenNumber) && cookie.contains("userId=42")) return login();
                return json(new JSONObject().put("sid", query.get("sid")).put("_sign", "sign").put("qs", "qs")
                        .put("callback", "cb").put("location", JSONObject.NULL).put("code", 70016));
            case "account.xiaomi.com/pass/serviceLoginAuth2":
                passwordLogins++;
                if (!form.get("hash").equals(XiaomiCrypto.passwordHash("secret"))) {
                    return json(new JSONObject().put("code", 70016).put("captchaUrl", JSONObject.NULL));
                }
                if (!needsCode) return login();
                return json(new JSONObject().put("code", 0).put("location", "")
                        .put("notificationUrl", "https://account.xiaomi.com/fe/service/identity?context=a%2Bb"));
            case "account.xiaomi.com/fe/service/identity":
                return reply(200, "", null, "ick=ick1; Path=/", "first=1; Domain=.xiaomi.com; Path=/");
            case "account.xiaomi.com/identity/list":
                check(query.get("context").equals("a+b"), "context");
                return reply(200, "{}", null, "identity_session=s1; Path=/identity; HttpOnly");
            case "account.xiaomi.com/identity/auth/sendEmailTicket":
                check(cookie.contains("identity_session=s1") && form.get("ick").equals("ick1"), "email session");
                emails++;
                return json(new JSONObject().put("code", 0));
            case "account.xiaomi.com/identity/auth/verifyEmail":
                check(cookie.contains("identity_session=s1") && cookie.contains("first=1"), "verify session");
                if (!CODE.equals(form.get("ticket"))) {
                    return json(new JSONObject().put("code", 70014).put("tips", "wrong code"));
                }
                return json(new JSONObject().put("code", 0).put("location", "https://account.xiaomi.com/identity/ok"));
            case "account.xiaomi.com/identity/ok":
                return reply(302, "", "/pass/done", "passToken=pass" + tokenNumber + "; Domain=.xiaomi.com; Path=/",
                        "userId=42; Domain=.xiaomi.com; Path=/");
            case "account.xiaomi.com/pass/done":
                return reply(200, "ok", null);
            case "sts.api.io.mi.com/sts":
                return reply(200, "ok", null, "serviceToken=st; Path=/; Domain=.io.mi.com", "userId=42; Path=/");
            case "de.api.io.mi.com/app/eco/common/scale/getUserDataByPage":
                return api(form, cookie, "/eco/common/scale/getUserDataByPage");
            case "de.hlth.io.mi.com/app/v1/data/get_fitness_data_by_time":
            case "de.hlth.io.mi.com/app/v1/data/up_fitness_data":
                return api(form, cookie, uri.getPath());
            default:
                throw new AssertionError("unexpected request: " + url);
        }
    }

    /** Xiaomi hands out a new token on every login and forgets the old one. */
    private Http.Response login() throws JSONException {
        tokenNumber++;
        return json(new JSONObject().put("code", 0).put("userId", 42).put("passToken", "pass" + tokenNumber)
                .put("ssecurity", Base64.getEncoder().encodeToString(SSECURITY))
                .put("location", "https://sts.api.io.mi.com/sts?d=1"));
    }

    private Http.Response api(Map<String, String> form, String cookie, String path) throws JSONException {
        check(cookie.equals("serviceToken=st; userId=42"), "api cookies: " + cookie);
        byte[] key = XiaomiCrypto.signedNonce(SSECURITY, Base64.getDecoder().decode(form.get("_nonce")));
        check(form.get("signature").equals(
                XiaomiCrypto.signature(path, form.get("data"), form.get("rc4_hash__"), key)), "signature");
        JSONObject params = new JSONObject(new String(
                XiaomiCrypto.crypt(key, Base64.getDecoder().decode(form.get("data"))), StandardCharsets.UTF_8));

        Object result;
        if (path.contains("scale")) {
            homeRequests.add(params);
            JSONArray page = new JSONArray();
            for (int i = 0; i < scale.length() && page.length() < 20; i++) {
                if (scale.getJSONObject(i).getLong("createTime") < params.getLong("beginTime")) page.put(scale.get(i));
            }
            result = page;
        } else if (path.endsWith("up_fitness_data")) {
            JSONArray list = params.getJSONArray("data_list");
            check(list.length() <= 60, "batch size");
            for (int i = 0; i < list.length(); i++) fitness.add(list.getJSONObject(i));
            result = new JSONObject();
        } else {
            // two records per page
            List<JSONObject> match = new ArrayList<>();
            for (JSONObject r : fitness) {
                if (r.getLong("time") >= params.getLong("start_time") && r.getLong("time") <= params.getLong("end_time"))
                    match.add(r);
            }
            int from = Integer.parseInt(params.optString("next_key", "0"));
            int to = Math.min(from + 2, match.size());
            result = new JSONObject().put("data_list", new JSONArray(match.subList(from, to)))
                    .put("has_more", to < match.size()).put("next_key", String.valueOf(to));
        }
        byte[] plain = new JSONObject().put("code", 0).put("result", result).toString().getBytes(StandardCharsets.UTF_8);
        return reply(200, Base64.getEncoder().encodeToString(XiaomiCrypto.crypt(key, plain)), null);
    }

    private static Http.Response json(JSONObject o) {
        return reply(200, "&&&START&&&" + o, null);
    }

    private static Http.Response reply(int status, String body, String location, String... cookies) {
        return new Http.Response(status, body.getBytes(StandardCharsets.UTF_8), location, Arrays.asList(cookies));
    }

    private static Map<String, String> parse(String s) throws IOException {
        Map<String, String> res = new HashMap<>();
        for (String pair : s.split("&")) {
            String[] kv = pair.split("=", 2);
            if (kv.length == 2) res.put(URLDecoder.decode(kv[0], "UTF-8"), URLDecoder.decode(kv[1], "UTF-8"));
        }
        return res;
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError("bad request: " + what);
    }
}
