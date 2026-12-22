package io.github.krajil.scalesync;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.os.Bundle;
import android.text.format.DateUtils;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.Spinner;
import android.widget.TextView;

import java.security.SecureRandom;
import java.util.Arrays;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The only screen: login settings, or the sync button with the code box when Xiaomi wants a code. */
public class MainActivity extends Activity {
    private static final String[] REGIONS = {"de", "us", "sg", "ru", "i2"};
    private static final String[] REGION_NAMES = {"Europe", "United States", "Singapore", "Russia", "India"};
    private static final String DEFAULT_MODEL = "yunmai.scales.ms104"; // Xiaomi S400, EU version
    private static final Pattern CODE = Pattern.compile("(?<!\\d)\\d{4,8}(?!\\d)");

    /** Replaced in tests. */
    static SyncEngine.Store testStore;
    static Http.Transport transport = Http.NETWORK;

    private final SyncRunner runner = SyncRunner.INSTANCE;
    private SyncEngine.Store store;
    private boolean editLogin;

    private EditText user, password, model, code;
    private Spinner region;
    private TextView lastSync, status;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.main);
        store = testStore != null ? testStore : new SecureStore(this);

        user = findViewById(R.id.user);
        password = findViewById(R.id.password);
        region = findViewById(R.id.region);
        model = findViewById(R.id.model);
        code = findViewById(R.id.code);
        lastSync = findViewById(R.id.last_sync);
        status = findViewById(R.id.status);

        ArrayAdapter<String> regions = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, REGION_NAMES);
        regions.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        region.setAdapter(regions);

        findViewById(R.id.save).setOnClickListener(v -> saveLogin());
        findViewById(R.id.sync).setOnClickListener(v -> runner.start(store, transport, null));
        findViewById(R.id.paste).setOnClickListener(v -> pasteCode());
        findViewById(R.id.send_code).setOnClickListener(v -> sendCode());
        findViewById(R.id.new_code).setOnClickListener(v -> {
            code.setText("");
            store.put(SyncEngine.PENDING, "");
            runner.start(store, transport, null);
        });
        findViewById(R.id.edit_login).setOnClickListener(v -> {
            editLogin = true;
            fillLogin();
            render();
        });
        code.setOnEditorActionListener((v, action, event) -> {
            if (action != EditorInfo.IME_ACTION_DONE) return false;
            sendCode();
            return true;
        });

        editLogin = state != null && state.getBoolean("editLogin") || !hasLogin();
        if (state == null) fillLogin();
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putBoolean("editLogin", editLogin);
    }

    @Override
    protected void onStart() {
        super.onStart();
        runner.setListener(this::render);
        render();
    }

    @Override
    protected void onStop() {
        super.onStop();
        runner.setListener(null);
    }

    @Override
    @SuppressWarnings("deprecation") // the replacement needs Android 13
    public void onBackPressed() {
        if (editLogin && hasLogin()) {
            editLogin = false;
            render();
        } else {
            super.onBackPressed();
        }
    }

    private boolean hasLogin() {
        return !store.get(SyncEngine.USER).isEmpty() && !store.get(SyncEngine.PASSWORD_HASH).isEmpty();
    }

    private void fillLogin() {
        user.setText(store.get(SyncEngine.USER));
        password.setText("");
        password.setHint(hasLogin() ? "Password (empty: keep the saved one)" : "Password");
        region.setSelection(Math.max(0, Arrays.asList(REGIONS).indexOf(store.get(SyncEngine.REGION))));
        String savedModel = store.get(SyncEngine.MODEL);
        model.setText(savedModel.isEmpty() ? DEFAULT_MODEL : savedModel);
    }

    private void saveLogin() {
        String newUser = user.getText().toString().trim();
        String newPassword = password.getText().toString();
        String newModel = model.getText().toString().trim();
        boolean sameUser = newUser.equals(store.get(SyncEngine.USER));

        if (newUser.isEmpty()) {
            user.setError("Enter your Xiaomi email");
            return;
        }
        if (newPassword.isEmpty() && !(sameUser && hasLogin())) {
            password.setError("Enter your Xiaomi password");
            return;
        }
        if (newModel.isEmpty()) {
            model.setError("Enter the scale model");
            return;
        }

        if (!sameUser) {
            store.put(SyncEngine.TOKEN, "");
            store.put(SyncEngine.LAST_SYNC, "");
        }
        store.put(SyncEngine.PENDING, "");
        store.put(SyncEngine.USER, newUser);
        if (!newPassword.isEmpty()) {
            store.put(SyncEngine.PASSWORD_HASH, XiaomiCrypto.passwordHash(newPassword));
        }
        store.put(SyncEngine.REGION, REGIONS[region.getSelectedItemPosition()]);
        store.put(SyncEngine.MODEL, newModel);
        if (store.get(SyncEngine.DEVICE_ID).isEmpty()) store.put(SyncEngine.DEVICE_ID, randomId());

        password.setText("");
        hideKeyboard();
        runner.message = "";
        editLogin = false;
        render();
    }

    private void sendCode() {
        String value = code.getText().toString().trim();
        if (value.isEmpty()) {
            code.setError("Enter the code from the email");
            return;
        }
        hideKeyboard();
        runner.start(store, transport, value);
    }

    private void pasteCode() {
        ClipboardManager clipboard = getSystemService(ClipboardManager.class);
        ClipData clip = clipboard.getPrimaryClip();
        CharSequence text = clip == null || clip.getItemCount() == 0 ? "" : clip.getItemAt(0).coerceToText(this);
        String found = findCode(text == null ? "" : text.toString());
        if (found.isEmpty()) {
            code.setError("No code copied yet");
        } else {
            code.setError(null);
            code.setText(found);
            code.setSelection(code.length());
        }
    }

    /** Finds the code, also when more of the email was copied with it. */
    static String findCode(String text) {
        Matcher m = CODE.matcher(text);
        return m.find() ? m.group() : "";
    }

    private void render() {
        boolean pending = !store.get(SyncEngine.PENDING).isEmpty();
        boolean running = runner.running;

        show(R.id.login_panel, editLogin);
        show(R.id.sync_panel, !editLogin);
        show(R.id.code_panel, pending);
        show(R.id.sync, !pending);
        show(R.id.progress, running);

        for (int id : new int[]{R.id.sync, R.id.send_code, R.id.new_code, R.id.paste, R.id.code, R.id.edit_login}) {
            findViewById(id).setEnabled(!running);
        }
        if (!pending) code.setText("");

        String last = store.get(SyncEngine.LAST_SYNC);
        lastSync.setText(last.isEmpty() ? "Not synced yet" : "Last sync: " + DateUtils.formatDateTime(
                this, Long.parseLong(last) * 1000, DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_SHOW_TIME));

        String message = runner.message;
        if (message.isEmpty() && pending) message = "Xiaomi sent you an email with a code. Enter it here.";
        status.setText(message);
    }

    private void show(int id, boolean visible) {
        findViewById(id).setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    private void hideKeyboard() {
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(status.getWindowToken(), 0);
    }

    private static String randomId() {
        String symbols = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ";
        SecureRandom random = new SecureRandom();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 16; i++) sb.append(symbols.charAt(random.nextInt(symbols.length())));
        return sb.toString();
    }
}
