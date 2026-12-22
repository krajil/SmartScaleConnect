package io.github.krajil.scalesync;

import org.json.JSONObject;

/** Tolerant getters: Xiaomi sends the same field as a number, a string, or null. */
final class Json {
    private Json() {
    }

    static String str(JSONObject o, String key) {
        return o.isNull(key) ? "" : o.optString(key, "");
    }

    static float num(JSONObject o, String key) {
        String s = str(o, key);
        try {
            float f = Float.parseFloat(s);
            return Float.isNaN(f) || Float.isInfinite(f) ? 0 : f;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    static long integer(JSONObject o, String key) {
        String s = str(o, key);
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            return (long) num(o, key);
        }
    }
}
