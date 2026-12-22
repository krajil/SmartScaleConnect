package io.github.krajil.scalesync;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TimeZone;

/** Copies new weighings from Xiaomi Home to Mi Fitness. */
class SyncEngine {
    static final String XIAOMI_HOME = "xiaomiio";
    static final String MI_FITNESS = "miothealth";

    private static final long DAY = 24 * 60 * 60;
    /** Weighings can reach the cloud later than they were measured, so look a bit further back. */
    static final long OVERLAP = 2 * DAY;
    /** First sync: start at the newest weighing that was already copied to Mi Fitness in this time. */
    static final long FIRST_LOOKBACK = 60 * DAY;
    /** First sync when nothing was copied yet. */
    static final long FIRST_DEFAULT = 7 * DAY;

    private static final int UPLOAD_BATCH = 60; // same as the official app
    private static final int PAGE = 20;

    /** Settings and login, kept between runs. */
    interface Store {
        String get(String key);

        void put(String key, String value);
    }

    // keys in the store
    static final String USER = "user";
    static final String PASSWORD_HASH = "passwordHash";
    static final String REGION = "region";
    static final String MODEL = "model";
    static final String DEVICE_ID = "deviceId";
    static final String TOKEN = "token";
    static final String LAST_SYNC = "lastSync"; // unix seconds
    static final String PENDING = "pending"; // state of an unfinished code verification

    static class Result {
        final int uploaded;
        final long since;

        Result(int uploaded, long since) {
            this.uploaded = uploaded;
            this.since = since;
        }
    }

    private final Store store;
    private final XiaomiAccount account;

    SyncEngine(Store store, Http.Transport transport) {
        this.store = store;
        this.account = new XiaomiAccount(new Http(transport));
    }

    /** Checks the emailed code. Call {@link #sync} afterwards. */
    void enterCode(String code) throws IOException, JSONException, XiaomiException {
        store.put(TOKEN, account.verify(store.get(PENDING), code));
        store.put(PENDING, "");
    }

    Result sync(long now) throws IOException, JSONException, XiaomiException, XiaomiAccount.CodeRequired {
        XiaomiSession home = login(XIAOMI_HOME);
        XiaomiSession fitness = login(MI_FITNESS);

        String last = store.get(LAST_SYNC);
        long since;
        JSONArray existing;
        if (last.isEmpty()) {
            existing = loadFitness(fitness, now - FIRST_LOOKBACK, now);
            since = firstSince(existing, now);
        } else {
            since = Long.parseLong(last) - OVERLAP;
            existing = loadFitness(fitness, since, now);
        }

        Set<Long> known = new HashSet<>();
        for (int i = 0; i < existing.length(); i++) known.add(Json.integer(existing.getJSONObject(i), "time"));

        List<Weighing> add = new ArrayList<>();
        for (Weighing w : loadHome(home, since, now)) {
            if (w.weight > 0 && known.add(w.time)) add.add(w); // skip weighings that are already there
        }
        add.sort((a, b) -> Long.compare(a.time, b.time));

        for (int i = 0; i < add.size(); i += UPLOAD_BATCH) {
            List<Weighing> batch = add.subList(i, Math.min(i + UPLOAD_BATCH, add.size()));
            fitness.request(fitnessUrl(), "/app/v1/data/up_fitness_data",
                    Weighing.uploadParams(batch, TimeZone.getDefault()), Collections.emptyMap());
        }

        store.put(LAST_SYNC, String.valueOf(now));
        return new Result(add.size(), since);
    }

    private static long firstSince(JSONArray existing, long now) throws JSONException {
        long newest = 0;
        for (int i = 0; i < existing.length(); i++) {
            JSONObject r = existing.getJSONObject(i);
            if (Weighing.isManual(r)) newest = Math.max(newest, Json.integer(r, "time"));
        }
        return newest == 0 ? now - FIRST_DEFAULT : newest - OVERLAP;
    }

    private XiaomiSession login(String sid)
            throws IOException, JSONException, XiaomiException, XiaomiAccount.CodeRequired {
        XiaomiSession session = null;
        String token = store.get(TOKEN);
        if (!token.isEmpty()) {
            try {
                session = account.loginWithToken(sid, token);
            } catch (XiaomiAccount.LoginExpired e) {
                store.put(TOKEN, "");
            }
        }
        if (session == null) {
            try {
                session = account.loginWithPassword(
                        sid, store.get(USER), store.get(PASSWORD_HASH), store.get(DEVICE_ID));
            } catch (XiaomiAccount.CodeRequired e) {
                store.put(PENDING, e.state);
                throw e;
            }
        }
        if (!session.token.isEmpty()) store.put(TOKEN, session.token);
        return session;
    }

    private JSONArray loadFitness(XiaomiSession session, long since, long now)
            throws IOException, JSONException, XiaomiException {
        JSONArray all = new JSONArray();
        String next = "";
        while (true) {
            JSONObject params = new JSONObject()
                    .put("start_time", since).put("end_time", now + DAY).put("key", "weight");
            if (!next.isEmpty()) params.put("next_key", next);

            Object res = session.request(fitnessUrl(), "/app/v1/data/get_fitness_data_by_time",
                    params.toString(), Collections.emptyMap());
            if (!(res instanceof JSONObject)) throw new XiaomiException("Mi Fitness sent an unexpected answer.");
            JSONObject page = (JSONObject) res;

            JSONArray list = page.optJSONArray("data_list");
            for (int i = 0; list != null && i < list.length(); i++) {
                if (Json.str(list.getJSONObject(i), "key").equals("weight")) all.put(list.getJSONObject(i));
            }

            if (!page.optBoolean("has_more")) return all;
            String key = Json.str(page, "next_key");
            // without all known weighings the sync could create duplicates, so stop instead
            if (key.isEmpty() || key.equals(next)) throw new XiaomiException("Mi Fitness sent an incomplete list.");
            next = key;
        }
    }

    /** Loads pages from newest to oldest until one reaches back before since. */
    private List<Weighing> loadHome(XiaomiSession session, long since, long now)
            throws IOException, JSONException, XiaomiException {
        String model = store.get(MODEL);
        List<Weighing> all = new ArrayList<>();
        long before = now * 1000 + 999;
        while (true) {
            String params = new JSONObject()
                    .put("endTime", 1).put("beginTime", before).put("model", model)
                    .put("uid", session.userId).put("did", 0).put("accountId", 0).toString();
            Object res = session.request("https://" + store.get(REGION) + ".api.io.mi.com/app",
                    "/eco/common/scale/getUserDataByPage", params,
                    Collections.singletonMap("MIOT-REQUEST-MODEL", model));
            if (!(res instanceof JSONArray)) {
                throw new XiaomiException("Xiaomi Home sent no scale data. Is the scale model right?");
            }

            JSONArray items = (JSONArray) res;
            for (int i = 0; i < items.length(); i++) {
                Weighing w = Weighing.fromXiaomiHome(items.getJSONObject(i));
                if (w != null && w.time >= since) all.add(w);
            }

            if (items.length() < PAGE) return all;
            long oldest = Json.integer(items.getJSONObject(PAGE - 1), "createTime");
            if (oldest < since * 1000 || oldest >= before) return all;
            before = oldest;
        }
    }

    private String fitnessUrl() {
        return "https://" + store.get(REGION) + ".hlth.io.mi.com";
    }
}
