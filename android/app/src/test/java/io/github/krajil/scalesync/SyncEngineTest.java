package io.github.krajil.scalesync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

@RunWith(RobolectricTestRunner.class) // for the real Android JSON classes
@Config(sdk = 34)
public class SyncEngineTest {
    private static final long NOW = 1_800_000_000L;
    private static final long HOUR = 3600, DAY = 24 * HOUR;

    static class MemoryStore implements SyncEngine.Store {
        final Map<String, String> map = new HashMap<>();

        @Override
        public String get(String key) {
            return map.getOrDefault(key, "");
        }

        @Override
        public void put(String key, String value) {
            map.put(key, value);
        }
    }

    private final FakeXiaomi xiaomi = new FakeXiaomi();
    private final MemoryStore store = new MemoryStore();

    @Before
    public void setUp() {
        store.put(SyncEngine.USER, "me@example.com");
        store.put(SyncEngine.PASSWORD_HASH, XiaomiCrypto.passwordHash("secret"));
        store.put(SyncEngine.REGION, "de");
        store.put(SyncEngine.MODEL, "yunmai.scales.ms104");
        store.put(SyncEngine.DEVICE_ID, "device");
    }

    /** A new engine each time, like after a restart of the app. */
    private SyncEngine engine() {
        return new SyncEngine(store, xiaomi);
    }

    @Test
    public void cryptoMatchesGoVersion() {
        Map<String, String> form = XiaomiCrypto.form("/app/v1/data/x", "{\"key\":\"weight\",\"ü\":1}",
                "0123456789abcdef".getBytes(StandardCharsets.UTF_8), "nonce-12byte".getBytes(StandardCharsets.UTF_8));
        assertEquals("IpSaR11LoB1UBAIZ1KyaUHB++7yRvN0=", form.get("data"));
        assertEquals("CoO5ShAe9GoSNhMf6YDTVx7+Ke3y4/NUrbWS2w==", form.get("rc4_hash__"));
        assertEquals("JBGQwSQ12i9krdiYeiV39ZNeP+4=", form.get("signature"));
    }

    @Test
    public void codeIsAskedOnceAndSurvivesRestart() throws Exception {
        xiaomi.addScale(NOW - HOUR, 72.3);

        assertThrows(XiaomiAccount.CodeRequired.class, () -> engine().sync(NOW));
        assertEquals(1, xiaomi.emails);

        assertThrows(XiaomiException.class, () -> engine().enterCode("000000"));
        assertFalse(store.get(SyncEngine.PENDING).isEmpty()); // can try again

        engine().enterCode(FakeXiaomi.CODE);
        assertEquals("", store.get(SyncEngine.PENDING));
        assertEquals(1, engine().sync(NOW).uploaded);

        // later syncs use the renewed token, no password and no code
        for (int i = 1; i < 5; i++) engine().sync(NOW + i * DAY);
        assertEquals(1, xiaomi.passwordLogins);
        assertEquals(1, xiaomi.emails);
    }

    @Test
    public void firstSyncStartsAtNewestCopiedWeighing() throws Exception {
        xiaomi.needsCode = false;
        xiaomi.addScale(NOW - HOUR, 72.3);
        xiaomi.addScale(NOW - 5 * DAY, 72.5); // already copied
        xiaomi.addScale(NOW - 6 * DAY, 72.6); // in the overlap, missing
        xiaomi.addScale(NOW - 30 * DAY, 75); // old history must not be uploaded
        for (int i = 5; i < 10; i++) xiaomi.addFitness(NOW - i * 4 * DAY, "xiaomiwear_app_manually");
        xiaomi.addFitness(NOW - 5 * DAY, "xiaomiwear_app_manually");
        xiaomi.addFitness(NOW - 2 * HOUR, "some.other.scale");

        SyncEngine.Result res = engine().sync(NOW);
        assertEquals(2, res.uploaded);
        assertEquals(NOW - 5 * DAY - SyncEngine.OVERLAP, res.since);
        assertEquals(0, engine().sync(NOW + 60).uploaded); // no duplicates
    }

    @Test
    public void firstSyncWithEmptyMiFitnessTakesOneWeek() throws Exception {
        xiaomi.needsCode = false;
        xiaomi.addScale(NOW - 6 * DAY, 72.3);
        xiaomi.addScale(NOW - 8 * DAY, 72.4);
        assertEquals(1, engine().sync(NOW).uploaded);
    }

    @Test
    public void laterSyncStartsAtLastSync() throws Exception {
        xiaomi.needsCode = false;
        store.put(SyncEngine.LAST_SYNC, String.valueOf(NOW - 100 * DAY));
        for (int i = 0; i < 130; i++) xiaomi.addScale(NOW - HOUR - i * DAY, 70);

        SyncEngine.Result res = engine().sync(NOW);
        assertEquals(102, res.uploaded); // 100 days and the overlap, several pages and upload batches
        assertEquals(102, xiaomi.fitness.size());
        assertEquals(String.valueOf(NOW), store.get(SyncEngine.LAST_SYNC));
    }

    @Test
    public void failedSyncKeepsLoginAndDate() throws Exception {
        xiaomi.needsCode = false;
        engine().sync(NOW);
        String token = store.get(SyncEngine.TOKEN);
        xiaomi.offline = true;
        assertThrows(IOException.class, () -> engine().sync(NOW + DAY));
        assertEquals(token, store.get(SyncEngine.TOKEN));
        assertEquals(String.valueOf(NOW), store.get(SyncEngine.LAST_SYNC));
    }

    @Test
    public void wrongPassword() {
        store.put(SyncEngine.PASSWORD_HASH, XiaomiCrypto.passwordHash("wrong"));
        XiaomiException e = assertThrows(XiaomiException.class, () -> engine().sync(NOW));
        assertTrue(e.getMessage(), e.getMessage().contains("password is wrong"));
    }

    @Test
    public void uploadFormat() throws Exception {
        xiaomi.needsCode = false;
        xiaomi.addScale(NOW - HOUR, "72.3"); // some scales send strings
        engine().sync(NOW);

        JSONObject record = xiaomi.fitness.get(0);
        assertEquals("xiaomiwear_app_manually", record.getString("sid"));
        assertEquals(NOW - HOUR, record.getLong("time"));
        JSONObject value = new JSONObject(record.getString("value"));
        assertEquals("72.3", value.get("weight").toString());
        assertEquals("23.4", value.get("bmi").toString());
        assertEquals(70, value.getInt("bpm"));
        assertEquals(record.getInt("zone_offset"), value.getInt("timezone") * 900);
    }

    @Test
    public void readsNestedBodyData() throws Exception {
        String nested = new JSONObject().put("bfp", "12.1").put("ma", "14").put("smm", "15.39").toString();
        String data = new JSONObject().put("time", "1755927448000").put("weight", "46.2").put("bmi", "19.1")
                .put("bodyResData", nested).toString();
        Weighing w = Weighing.fromXiaomiHome(new JSONObject().put("fromSource", 3).put("data", data));
        assertEquals(1755927448L, w.time);
        assertEquals(46.2f, w.weight, 0);
        assertEquals("12.1", w.body.get("body_fat_rate").toString());
        assertEquals(14, w.body.getInt("body_age"));
    }
}
