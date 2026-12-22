package io.github.krajil.scalesync;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONException;

import java.io.IOException;

/** Runs one sync at a time off the main thread. Lives as long as the app process, so it survives screen rotation. */
class SyncRunner {
    static final SyncRunner INSTANCE = new SyncRunner();

    private final Handler main = new Handler(Looper.getMainLooper());
    private Runnable listener;

    // only touched on the main thread
    boolean running;
    String message = "";

    void setListener(Runnable listener) {
        this.listener = listener;
    }

    /** Starts a sync. With a code, finishes the pending verification first. */
    void start(SyncEngine.Store store, Http.Transport transport, String code) {
        if (running) return;
        update(true, code == null ? "Syncing…" : "Checking the code…");

        new Thread(() -> {
            String result = run(store, transport, code);
            main.post(() -> update(false, result));
        }, "sync").start();
    }

    private String run(SyncEngine.Store store, Http.Transport transport, String code) {
        try {
            SyncEngine engine = new SyncEngine(store, transport);
            if (code != null) {
                engine.enterCode(code);
                main.post(() -> update(true, "Syncing…"));
            }
            SyncEngine.Result result = engine.sync(System.currentTimeMillis() / 1000);
            if (result.uploaded == 0) return "No new weighings. Mi Fitness is up to date.";
            return (result.uploaded == 1 ? "1 new weighing" : result.uploaded + " new weighings")
                    + " sent to Mi Fitness. The app can take a few minutes to show it.";
        } catch (XiaomiAccount.CodeRequired e) {
            return "Xiaomi sent you an email with a code. Enter it here.";
        } catch (XiaomiException e) {
            return e.getMessage();
        } catch (IOException e) {
            return "Couldn't reach Xiaomi. Check your internet connection and try again.\n(" + e + ")";
        } catch (JSONException | RuntimeException e) {
            Log.e("ScaleSync", "sync failed", e);
            return "Something unexpected went wrong: " + e;
        }
    }

    private void update(boolean running, String message) {
        this.running = running;
        this.message = message;
        if (listener != null) listener.run();
    }
}
