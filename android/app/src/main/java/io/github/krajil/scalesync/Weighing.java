package io.github.krajil.scalesync;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.List;
import java.util.TimeZone;

/** One weighing. Body values keep the field names that Mi Fitness uses. */
class Weighing {
    private static final String MANUAL = "xiaomiwear_app_manually";

    // Xiaomi Home name, Mi Fitness name
    private static final String[][] DECIMALS = {
            {"bmi", "bmi"}, {"bfp", "body_fat_rate"}, {"bwp", "moisture_rate"}, {"bmc", "bone_mass"},
            {"slm", "muscle_mass"}, {"pm", "protein_mass"}, {"smm", "skeletal_muscle_mass"},
    };
    private static final String[][] INTEGERS = {
            {"ma", "body_age"}, {"vfl", "visceral_fat"}, {"bmr", "basal_metabolism"},
            {"sbc", "body_score"}, {"heartRate", "bpm"},
    };

    final long time; // unix seconds
    final float weight; // kg
    final JSONObject body = new JSONObject();

    Weighing(long time, float weight) {
        this.time = time;
        this.weight = weight;
    }

    /** Reads an item from the Xiaomi Home scale history. Returns null for unknown formats. */
    static Weighing fromXiaomiHome(JSONObject item) throws JSONException {
        long source = Json.integer(item, "fromSource");
        if (source < 1 || source > 3) return null;

        JSONObject data = new JSONObject(item.getString("data"));
        // the time inside data is in seconds or milliseconds for sources 1 and 2, createTime is reliable
        long millis = Json.integer(source == 3 ? data : item, source == 3 ? "time" : "createTime");

        Weighing w = new Weighing(millis / 1000, Json.num(data, "weight"));
        w.readBody(data);
        String nested = Json.str(data, "bodyResData");
        if (source == 3 && !nested.isEmpty()) w.readBody(new JSONObject(nested));
        return w;
    }

    private void readBody(JSONObject data) throws JSONException {
        for (String[] n : DECIMALS) {
            Float v = Json.num(data, n[0]);
            if (v != 0) body.put(n[1], (Object) v);
        }
        for (String[] n : INTEGERS) {
            long v = Json.integer(data, n[0]);
            if (v != 0) body.put(n[1], v);
        }
    }

    /** Request body for the Mi Fitness upload, as "manually added" records. */
    static String uploadParams(List<Weighing> weighings, TimeZone zone) throws JSONException {
        JSONArray list = new JSONArray();
        for (Weighing w : weighings) {
            int offset = zone.getOffset(w.time * 1000) / 1000;
            JSONObject value = new JSONObject(w.body.toString());
            value.put("weight", (Object) w.weight);
            value.put("time", w.time);
            value.put("timezone", offset / 900); // in 15 minutes
            list.put(new JSONObject()
                    .put("sid", MANUAL)
                    .put("key", "weight")
                    .put("time", w.time)
                    .put("value", value.toString())
                    .put("zone_offset", offset)
                    .put("zone_name", ""));
        }
        return new JSONObject().put("phone_id", MANUAL).put("data_list", list).toString();
    }

    static boolean isManual(JSONObject record) {
        return MANUAL.equals(Json.str(record, "sid"));
    }
}
