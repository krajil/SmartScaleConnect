package io.github.krajil.scalesync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Looper;
import android.view.View;
import android.widget.TextView;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.File;
import java.io.FileOutputStream;

@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 34, qualifiers = "w400dp-h800dp-xhdpi")
public class MainActivityTest {
    private final FakeXiaomi xiaomi = new FakeXiaomi();
    private final SyncEngineTest.MemoryStore store = new SyncEngineTest.MemoryStore();
    private MainActivity activity;

    @Before
    public void setUp() {
        MainActivity.testStore = store;
        MainActivity.transport = xiaomi;
        SyncRunner.INSTANCE.message = "";
        activity = Robolectric.setupActivity(MainActivity.class);
    }

    @Test
    public void loginCodeAndSync() throws Exception {
        xiaomi.addScale(System.currentTimeMillis() / 1000 - 3600, 72.3);
        assertVisible(R.id.login_panel, true);
        assertVisible(R.id.sync_panel, false);
        screenshot("1-login");

        text(R.id.user).setText("me@example.com");
        text(R.id.password).setText("secret");
        click(R.id.save);
        assertVisible(R.id.sync_panel, true);
        assertVisible(R.id.code_panel, false);
        assertEquals("Not synced yet", text(R.id.last_sync).getText().toString());

        click(R.id.sync);
        waitForSync();
        assertVisible(R.id.code_panel, true);
        assertVisible(R.id.sync, false);

        // Android may close the app while the user is in the mail app
        SyncRunner.INSTANCE.message = "";
        activity.finish();
        ActivityController<MainActivity> restarted = Robolectric.buildActivity(MainActivity.class).setup();
        activity = restarted.get();
        assertVisible(R.id.code_panel, true);

        activity.getSystemService(ClipboardManager.class)
                .setPrimaryClip(ClipData.newPlainText("", "Your code: 123456."));
        click(R.id.paste);
        assertEquals("123456", text(R.id.code).getText().toString());
        screenshot("2-code");

        click(R.id.send_code);
        waitForSync();
        assertVisible(R.id.code_panel, false);
        assertTrue(text(R.id.status).getText().toString().startsWith("1 new weighing sent"));
        assertTrue(text(R.id.last_sync).getText().toString().startsWith("Last sync: "));
        assertEquals(1, xiaomi.fitness.size());
        screenshot("3-done");
    }

    @Test
    public void passwordIsRequiredAndNeverStored() {
        text(R.id.user).setText("me@example.com");
        click(R.id.save);
        assertVisible(R.id.login_panel, true);
        text(R.id.password).setText("secret");
        click(R.id.save);
        assertVisible(R.id.login_panel, false);
        assertTrue(store.map.values().stream().noneMatch(v -> v.contains("secret")));
    }

    private TextView text(int id) {
        return activity.findViewById(id);
    }

    private void click(int id) {
        assertTrue(activity.findViewById(id).performClick());
        Shadows.shadowOf(Looper.getMainLooper()).idle();
    }

    private void waitForSync() throws InterruptedException {
        for (int i = 0; i < 200 && SyncRunner.INSTANCE.running; i++) {
            Thread.sleep(25);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
        }
        assertEquals(false, SyncRunner.INSTANCE.running);
    }

    private void assertVisible(int id, boolean visible) {
        assertEquals(visible, activity.findViewById(id).getVisibility() == View.VISIBLE);
    }

    /** Saves the screen to app/build/screenshots. */
    private void screenshot(String name) throws Exception {
        View view = activity.getWindow().getDecorView();
        Bitmap bitmap = Bitmap.createBitmap(view.getWidth(), view.getHeight(), Bitmap.Config.ARGB_8888);
        view.draw(new Canvas(bitmap));
        File dir = new File("build/screenshots");
        dir.mkdirs();
        try (FileOutputStream out = new FileOutputStream(new File(dir, name + ".png"))) {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
        }
    }
}
