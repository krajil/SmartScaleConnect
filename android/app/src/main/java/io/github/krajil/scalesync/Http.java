package io.github.krajil.scalesync;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UnsupportedEncodingException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Small HTTP layer. Redirects are followed by {@link #send}, so the cookie jar sees every step. */
class Http {
    static class Response {
        final int status;
        final byte[] body;
        final String location;
        final List<String> setCookies;

        Response(int status, byte[] body, String location, List<String> setCookies) {
            this.status = status;
            this.body = body;
            this.location = location;
            this.setCookies = setCookies;
        }
    }

    /** One request without redirects. Replaced in tests. */
    interface Transport {
        Response exchange(String method, String url, Map<String, String> headers, byte[] body) throws IOException;
    }

    private static final int MAX_REDIRECTS = 10;

    private final Transport transport;

    Http(Transport transport) {
        this.transport = transport;
    }

    Response get(String url, Map<String, String> headers, CookieJar jar) throws IOException {
        return send("GET", url, headers, null, jar);
    }

    Response post(String url, Map<String, String> headers, Map<String, String> form, CookieJar jar) throws IOException {
        return send("POST", url, headers, encode(form).getBytes("UTF-8"), jar);
    }

    private Response send(String method, String url, Map<String, String> headers, byte[] body, CookieJar jar)
            throws IOException {
        Map<String, String> h = new LinkedHashMap<>(headers);
        for (int i = 0; i <= MAX_REDIRECTS; i++) {
            if (body != null) h.put("Content-Type", "application/x-www-form-urlencoded");
            if (jar != null) {
                String cookies = jar.header(url);
                if (cookies.isEmpty()) h.remove("Cookie");
                else h.put("Cookie", cookies);
            }

            Response res = transport.exchange(method, url, h, body);
            if (jar != null) jar.store(url, res.setCookies);

            boolean redirect = res.status >= 301 && res.status <= 303 || res.status == 307 || res.status == 308;
            if (!redirect || res.location == null) return res;

            URL from = new URL(url);
            URL to = new URL(from, res.location);
            if (!to.getProtocol().equals("https")) throw new IOException("insecure redirect to " + to.getHost());
            if (!to.getHost().equalsIgnoreCase(from.getHost())) h.remove("Cookie");
            url = to.toString();
            if (res.status < 307) {
                method = "GET";
                body = null;
                h.remove("Content-Type");
            }
        }
        throw new IOException("too many redirects");
    }

    static String encode(Map<String, String> form) {
        StringBuilder sb = new StringBuilder();
        try {
            for (Map.Entry<String, String> e : form.entrySet()) {
                if (sb.length() > 0) sb.append('&');
                sb.append(URLEncoder.encode(e.getKey(), "UTF-8")).append('=');
                sb.append(URLEncoder.encode(e.getValue(), "UTF-8"));
            }
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
        return sb.toString();
    }

    static final Transport NETWORK = (method, url, headers, body) -> {
        HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
        try {
            con.setInstanceFollowRedirects(false);
            con.setConnectTimeout(30_000);
            con.setReadTimeout(60_000);
            con.setRequestMethod(method);
            // same client name as the command line version, which is known to work with these servers
            con.setRequestProperty("User-Agent", "Go-http-client/2.0");
            for (Map.Entry<String, String> e : headers.entrySet()) con.setRequestProperty(e.getKey(), e.getValue());
            if (body != null) {
                con.setDoOutput(true);
                con.setFixedLengthStreamingMode(body.length);
                try (OutputStream out = con.getOutputStream()) {
                    out.write(body);
                }
            }

            int status = con.getResponseCode();
            List<String> cookies = new ArrayList<>();
            for (Map.Entry<String, List<String>> e : con.getHeaderFields().entrySet()) {
                if ("Set-Cookie".equalsIgnoreCase(e.getKey())) cookies.addAll(e.getValue());
            }
            InputStream in = status >= 400 ? con.getErrorStream() : con.getInputStream();
            return new Response(status, readAll(in), con.getHeaderField("Location"),
                    Collections.unmodifiableList(cookies));
        } finally {
            con.disconnect();
        }
    };

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (in == null) return out.toByteArray();
        try (InputStream stream = in) {
            byte[] buf = new byte[8192];
            for (int n; (n = stream.read(buf)) > 0; ) out.write(buf, 0, n);
        }
        return out.toByteArray();
    }
}
