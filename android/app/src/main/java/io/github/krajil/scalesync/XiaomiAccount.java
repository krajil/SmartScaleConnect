package io.github.krajil.scalesync;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Xiaomi login with the email verification step. Same flow as pkg/xiaomi/auth.go and verify.go. */
class XiaomiAccount {
    private static final String ACCOUNT = "https://account.xiaomi.com";
    private static final String PREFIX = "&&&START&&&";
    private static final Map<String, String> NO_HEADERS = Collections.emptyMap();

    /** Xiaomi sent a code by email. Finish with {@link #verify}, using the saved state. */
    static class CodeRequired extends Exception {
        final String state;

        CodeRequired(String state) {
            super("verification code required");
            this.state = state;
        }
    }

    /** The saved login is no longer valid. */
    static class LoginExpired extends Exception {
    }

    private final Http http;

    XiaomiAccount(Http http) {
        this.http = http;
    }

    /** Logs in to one service with a saved "userId:passToken". */
    XiaomiSession loginWithToken(String sid, String token)
            throws IOException, JSONException, XiaomiException, LoginExpired {
        int i = token.indexOf(':');
        Map<String, String> headers = Collections.singletonMap(
                "Cookie", "userId=" + token.substring(0, i) + "; passToken=" + token.substring(i + 1));
        JSONObject res = loginJson(http.get(ACCOUNT + "/pass/serviceLogin?_json=true&sid=" + sid, headers, null));
        if (Json.str(res, "location").isEmpty()) throw new LoginExpired();
        return openSession(res, token);
    }

    XiaomiSession loginWithPassword(String sid, String user, String passwordHash, String deviceId)
            throws IOException, JSONException, XiaomiException, CodeRequired {
        JSONObject start = loginJson(http.get(ACCOUNT + "/pass/serviceLogin?_json=true&sid=" + sid, NO_HEADERS, null));

        Map<String, String> form = new LinkedHashMap<>();
        form.put("_json", "true");
        form.put("hash", passwordHash);
        form.put("sid", Json.str(start, "sid"));
        form.put("callback", Json.str(start, "callback"));
        form.put("_sign", Json.str(start, "_sign"));
        form.put("qs", Json.str(start, "qs"));
        form.put("user", user);
        JSONObject res = loginJson(http.post(ACCOUNT + "/pass/serviceLoginAuth2",
                Collections.singletonMap("Cookie", "deviceId=" + deviceId), form, null));

        if (!Json.str(res, "location").isEmpty()) return openSession(res, "");

        String notification = Json.str(res, "notificationUrl");
        if (!notification.isEmpty()) throw new CodeRequired(sendCode(sid, notification));

        if (!Json.str(res, "captchaUrl").isEmpty()) {
            throw new XiaomiException("Xiaomi wants a captcha. Log in once at account.xiaomi.com "
                    + "in this phone's browser, then try again.");
        }
        long code = Json.integer(res, "code");
        if (code == 70016) throw new XiaomiException("Xiaomi says the email or password is wrong.");
        throw new XiaomiException("Xiaomi refused the login: " + reason(res));
    }

    /** Asks Xiaomi to email a code. Returns the state for {@link #verify}. */
    private String sendCode(String sid, String notificationUrl) throws IOException, JSONException, XiaomiException {
        if (notificationUrl.startsWith("/")) notificationUrl = ACCOUNT + notificationUrl;
        CookieJar jar = new CookieJar();

        Map<String, String> query = new LinkedHashMap<>();
        query.put("sid", sid);
        query.put("context", queryValue(notificationUrl, "context"));
        query.put("_locale", "en_US");

        http.get(notificationUrl, NO_HEADERS, jar); // sets session cookies
        http.get(ACCOUNT + "/identity/list?" + Http.encode(query), NO_HEADERS, jar); // sets identity_session
        String ick = jar.value("ick", ACCOUNT, ACCOUNT + "/pass", ACCOUNT + "/identity");

        JSONObject state = new JSONObject().put("sid", sid).put("context", query.get("context")).put("ick", ick);

        query.put("_dc", String.valueOf(System.currentTimeMillis()));
        query.put("mask", "0");
        Map<String, String> form = new LinkedHashMap<>();
        form.put("retry", "0");
        form.put("icode", "");
        form.put("_json", "true");
        form.put("ick", ick);
        JSONObject res = identityJson(
                http.post(ACCOUNT + "/identity/auth/sendEmailTicket?" + Http.encode(query), NO_HEADERS, form, jar));
        if (Json.integer(res, "code") != 0) {
            throw new XiaomiException("Xiaomi couldn't send the code email: " + reason(res));
        }

        return state.put("cookies", jar.toJson()).toString();
    }

    /** Checks the emailed code. Returns "userId:passToken" for {@link #loginWithToken}. */
    String verify(String savedState, String code) throws IOException, JSONException, XiaomiException {
        JSONObject state = new JSONObject(savedState);
        CookieJar jar = CookieJar.fromJson(state.getJSONArray("cookies"));
        String sid = state.getString("sid");

        Map<String, String> query = new LinkedHashMap<>();
        query.put("sid", sid);
        query.put("context", state.getString("context"));
        query.put("_locale", "en_US");
        query.put("_dc", String.valueOf(System.currentTimeMillis()));
        query.put("mask", "0");
        query.put("_flag", "8");
        Map<String, String> form = new LinkedHashMap<>();
        form.put("_flag", "8");
        form.put("ticket", code);
        form.put("trust", "true");
        form.put("_json", "true");
        form.put("ick", state.getString("ick"));
        JSONObject res = identityJson(
                http.post(ACCOUNT + "/identity/auth/verifyEmail?" + Http.encode(query), NO_HEADERS, form, jar));
        String location = Json.str(res, "location");
        if (Json.integer(res, "code") != 0 || location.isEmpty()) {
            throw new XiaomiException("Xiaomi didn't accept this code: " + reason(res));
        }
        if (location.startsWith("/")) location = ACCOUNT + location;

        http.get(location, NO_HEADERS, jar); // sets userId and passToken cookies

        String[] urls = {ACCOUNT, ACCOUNT + "/pass", ACCOUNT + "/identity"};
        String userId = jar.value("userId", urls);
        String passToken = jar.value("passToken", urls);

        // the login service returns the token for a verified session
        Http.Response direct = http.get(ACCOUNT + "/pass/serviceLogin?_json=true&sid=" + sid, NO_HEADERS, jar);
        if (text(direct).startsWith(PREFIX)) {
            JSONObject login = loginJson(direct);
            if (!Json.str(login, "passToken").isEmpty() && Json.integer(login, "userId") != 0) {
                userId = Json.str(login, "userId");
                passToken = Json.str(login, "passToken");
            }
        }
        if (userId.isEmpty() || passToken.isEmpty()) {
            throw new XiaomiException("The code was accepted, but Xiaomi sent no login. Please try again.");
        }
        return userId + ":" + passToken;
    }

    private XiaomiSession openSession(JSONObject login, String oldToken)
            throws IOException, JSONException, XiaomiException {
        Http.Response res = http.get(Json.str(login, "location"), NO_HEADERS, null);

        StringBuilder cookies = new StringBuilder();
        for (String c : res.setCookies) {
            if (cookies.length() > 0) cookies.append("; ");
            cookies.append(c.split(";", 2)[0]);
        }
        String ssecurity = Json.str(login, "ssecurity");
        if (cookies.length() == 0 || ssecurity.isEmpty()) {
            throw new XiaomiException("Xiaomi's login answer was incomplete. Please try again.");
        }

        String userId = Json.str(login, "userId");
        String passToken = Json.str(login, "passToken");
        // Xiaomi may renew the token on every login, keep the newest one
        String token = passToken.isEmpty() ? oldToken : userId + ":" + passToken;
        return new XiaomiSession(http, userId, ssecurity, cookies.toString(), token);
    }

    private static JSONObject loginJson(Http.Response res) throws JSONException, XiaomiException {
        String body = text(res);
        if (!body.startsWith(PREFIX)) throw unexpected(res);
        return new JSONObject(body.substring(PREFIX.length()));
    }

    private static JSONObject identityJson(Http.Response res) throws XiaomiException {
        String body = text(res);
        if (body.startsWith(PREFIX)) body = body.substring(PREFIX.length());
        try {
            return new JSONObject(body);
        } catch (JSONException e) {
            throw unexpected(res);
        }
    }

    private static XiaomiException unexpected(Http.Response res) {
        return new XiaomiException("Unexpected answer from Xiaomi's login (HTTP " + res.status + ").");
    }

    private static String reason(JSONObject res) {
        for (String key : new String[]{"description", "tips", "desc", "reason"}) {
            String s = Json.str(res, key);
            if (!s.isEmpty()) return s + " (code " + Json.integer(res, "code") + ")";
        }
        return "code " + Json.integer(res, "code");
    }

    private static String text(Http.Response res) {
        return new String(res.body, StandardCharsets.UTF_8);
    }

    private static String queryValue(String url, String name) throws IOException {
        int i = url.indexOf('?');
        if (i < 0) return "";
        for (String pair : url.substring(i + 1).split("[&#]")) {
            if (pair.startsWith(name + "=")) return URLDecoder.decode(pair.substring(name.length() + 1), "UTF-8");
        }
        return "";
    }
}
