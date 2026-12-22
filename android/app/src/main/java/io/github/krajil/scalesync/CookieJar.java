package io.github.krajil.scalesync;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.net.MalformedURLException;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Cookies of one login. Can be saved as JSON, because Android may close the app
 * while the user looks up the verification code in the mail app.
 */
class CookieJar {
    private static class Cookie {
        String name, value, domain, path;
        boolean hostOnly;
    }

    private final List<Cookie> cookies = new ArrayList<>();

    void store(String url, List<String> setCookies) throws MalformedURLException {
        URL u = new URL(url);
        String host = u.getHost().toLowerCase(Locale.ROOT);

        for (String header : setCookies) {
            String[] parts = header.split(";");
            int eq = parts[0].indexOf('=');
            if (eq <= 0) continue;

            Cookie c = new Cookie();
            c.name = parts[0].substring(0, eq).trim();
            c.value = unquote(parts[0].substring(eq + 1).trim());
            c.domain = host;
            c.hostOnly = true;
            c.path = defaultPath(u.getPath());
            boolean expired = false;

            for (int i = 1; i < parts.length; i++) {
                String[] attr = parts[i].split("=", 2);
                String key = attr[0].trim().toLowerCase(Locale.ROOT);
                String val = attr.length > 1 ? attr[1].trim() : "";
                if (key.equals("domain") && !val.isEmpty()) {
                    c.domain = (val.startsWith(".") ? val.substring(1) : val).toLowerCase(Locale.ROOT);
                    c.hostOnly = false;
                } else if (key.equals("path") && val.startsWith("/")) {
                    c.path = val;
                } else if (key.equals("max-age")) {
                    expired = val.startsWith("-") || val.equals("0");
                } else if (key.equals("expires")) {
                    expired |= val.contains("1970");
                }
            }

            if (!c.hostOnly && !host.equals(c.domain) && !host.endsWith("." + c.domain)) continue;

            cookies.removeIf(o -> o.name.equals(c.name) && o.domain.equals(c.domain) && o.path.equals(c.path));
            if (!expired) cookies.add(c);
        }
    }

    String header(String url) throws MalformedURLException {
        StringBuilder sb = new StringBuilder();
        for (Cookie c : matching(url)) {
            if (sb.length() > 0) sb.append("; ");
            sb.append(c.name).append('=').append(c.value);
        }
        return sb.toString();
    }

    /** Returns the cookie value for one of the urls, or an empty string. */
    String value(String name, String... urls) throws MalformedURLException {
        for (String url : urls) {
            for (Cookie c : matching(url)) {
                if (c.name.equals(name)) return c.value;
            }
        }
        return "";
    }

    private List<Cookie> matching(String url) throws MalformedURLException {
        URL u = new URL(url);
        String host = u.getHost().toLowerCase(Locale.ROOT);
        String path = u.getPath().isEmpty() ? "/" : u.getPath();

        List<Cookie> res = new ArrayList<>();
        for (Cookie c : cookies) {
            boolean domainOk = host.equals(c.domain) || !c.hostOnly && host.endsWith("." + c.domain);
            boolean pathOk = path.equals(c.path)
                    || path.startsWith(c.path) && (c.path.endsWith("/") || path.charAt(c.path.length()) == '/');
            if (domainOk && pathOk) res.add(c);
        }
        res.sort((a, b) -> b.path.length() - a.path.length()); // longest path first
        return res;
    }

    JSONArray toJson() throws JSONException {
        JSONArray arr = new JSONArray();
        for (Cookie c : cookies) {
            arr.put(new JSONObject().put("name", c.name).put("value", c.value)
                    .put("domain", c.domain).put("path", c.path).put("hostOnly", c.hostOnly));
        }
        return arr;
    }

    static CookieJar fromJson(JSONArray arr) throws JSONException {
        CookieJar jar = new CookieJar();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.getJSONObject(i);
            Cookie c = new Cookie();
            c.name = o.getString("name");
            c.value = o.getString("value");
            c.domain = o.getString("domain");
            c.path = o.getString("path");
            c.hostOnly = o.getBoolean("hostOnly");
            jar.cookies.add(c);
        }
        return jar;
    }

    private static String defaultPath(String path) {
        int i = path.lastIndexOf('/');
        return i <= 0 ? "/" : path.substring(0, i);
    }

    private static String unquote(String s) {
        return s.length() > 1 && s.startsWith("\"") && s.endsWith("\"") ? s.substring(1, s.length() - 1) : s;
    }
}
