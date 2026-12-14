package com.f12012.android;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.hardware.input.InputManager;
import android.os.Build;
import android.os.Bundle;
import android.system.ErrnoException;
import android.system.Os;
import android.util.Log;
import android.util.TypedValue;
import android.view.Display;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

import org.libsdl.app.SDLActivity;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;

public final class GameActivity extends SDLActivity
        implements TouchControlsView.Host, InputManager.InputDeviceListener, SensorEventListener {
    static volatile boolean gameRunning;
    private static String loadedLibrary;
    private CompiledEditions.Entry edition;

    static synchronized boolean canLoad(GameEdition candidate) {
        return candidate != null && candidate.supported()
                && (loadedLibrary == null || loadedLibrary.equals(candidate.compiled.library));
    }

    @Override
    protected String[] getLibraries() {
        synchronized (GameActivity.class) {
            if (edition == null || (loadedLibrary != null && !loadedLibrary.equals(edition.library))) {
                throw new IllegalStateException("Издание не скомпилировано или требуется перезапуск приложения");
            }
            loadedLibrary = edition.library;
        }
        return new String[]{"SDL3", edition.library};
    }

    @Override
    public void loadLibraries() {
        getLibraries(); // SDL owns the error dialog if edition/bootstrap fails.
        TrustedRuntime.loadGame(this);
    }

    @Override
    protected String getMainSharedObject() {
        return TrustedRuntime.mainPath(this);
    }

    private static final String TAG = "F1_2012";
    private static final String SETTINGS = "f1_2012.toml";

    private String gameRoot;
    private String userRoot;
    private String cacheRoot;
    private TouchControlsView controls;
    private boolean inputResumed;
    private LinearLayout toolbar;
    private InputManager inputManager;
    private SensorManager sensorManager;
    private Sensor gravity;

    private static native void nativeSetStretch(boolean stretch);

    @Override
    protected void onCreate(Bundle state) {
        GameEdition detected = GameEdition.of(this, MainActivity.installedGame(this));
        // getLibraries throws inside SDL's guarded loader if the file changed after the launcher check.
        // SDL then shows an error and returns without starting a native thread.
        edition = canLoad(detected) ? detected.compiled : null;
        gameRunning = edition != null;
        File appRoot = new File(getFilesDir(), "f1_2012");
        gameRoot = MainActivity.installedGame(this).getAbsolutePath();
        userRoot = new File(appRoot, "user").getAbsolutePath();
        cacheRoot = new File(appRoot, "cache").getAbsolutePath();
        if (edition != null && !"pal_es".equals(edition.id)) {
            cacheRoot = new File(cacheRoot, edition.id).getAbsolutePath();
        }
        new File(userRoot).mkdirs();
        new File(cacheRoot).mkdirs();
        // The native side keeps nfsmw.toml, the pipeline cache and its logs in the "executable folder", which
        // for app_process would be /system/bin (see GetExecutableFolder in filesystem_posix.cpp).
        try {
            Os.setenv("REX_APP_FOLDER", userRoot, true);
        } catch (ErrnoException e) {
            Log.w(TAG, "REX_APP_FOLDER", e);
        }
        installSettings();
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        super.onCreate(state);
        if (mBrokenLibraries) {
            gameRunning = false;
            return;
        }
        useWholeScreen();

        ViewGroup root = findViewById(android.R.id.content);
        controls = new TouchControlsView(this);
        controls.setHost(this);
        controls.setInputPaused(true);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            controls.setOnApplyWindowInsetsListener((view, insets) -> {
                android.view.DisplayCutout cut = insets.getDisplayCutout();
                FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) view.getLayoutParams();
                int left = cut == null ? 0 : cut.getSafeInsetLeft();
                int right = cut == null ? 0 : cut.getSafeInsetRight();
                int top = cut == null ? 0 : cut.getSafeInsetTop();
                int bottom = cut == null ? 0 : cut.getSafeInsetBottom();
                if (params.leftMargin != left || params.rightMargin != right ||
                        params.topMargin != top || params.bottomMargin != bottom) {
                    params.setMargins(left, top, right, bottom);
                    view.setLayoutParams(params);
                }
                return insets;
            });
        }
        root.addView(controls, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.CENTER));
        toolbar = buildToolbar();
        toolbar.setVisibility(View.GONE);
        // The tool rail can switch edges to reach every control, including a moved EDIT key.
        FrameLayout.LayoutParams barParams = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        root.addView(toolbar, barParams);

        inputManager = (InputManager) getSystemService(Context.INPUT_SERVICE);
        sensorManager = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        if (sensorManager != null) {
            gravity = sensorManager.getDefaultSensor(Sensor.TYPE_GRAVITY);
            if (gravity == null) {
                gravity = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            }
        }
    }

    @Override protected void onDestroy() {
        try { super.onDestroy(); } finally { gameRunning = false; }
    }

    // SDL picks an orientation from the window size when it creates its window; the game is landscape only.
    @Override
    public void setOrientationBis(int w, int h, boolean resizable, String hint) {
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
    }

    // The image and the controls use all of the panel, camera cutout included, at its highest refresh rate
    // when the FPS limit asks for more than 60.
    private void useWholeScreen() {
        WindowManager.LayoutParams attrs = getWindow().getAttributes();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            attrs.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        int fps = "true".equals(GameOptions.get(this, GameOptions.FPS)) ? 60 : 120;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Display display = getWindowManager().getDefaultDisplay();
            Display.Mode best = null;
            for (Display.Mode mode : display.getSupportedModes()) {
                if (mode.getPhysicalWidth() != display.getMode().getPhysicalWidth()) {
                    continue;
                }
                // The lowest mode that still shows every frame the game makes.
                if (mode.getRefreshRate() + 0.5f >= fps &&
                        (best == null || mode.getRefreshRate() < best.getRefreshRate())) {
                    best = mode;
                }
            }
            if (best != null) {
                attrs.preferredDisplayModeId = best.getModeId();
            }
        }
        getWindow().setAttributes(attrs);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (mBrokenLibraries || controls == null) return;
        inputResumed = true;
        controls.setInputPaused(!hasWindowFocus());
        TelemetryLogger.startInGameLoop(this);
        if (inputManager != null) {
            inputManager.registerInputDeviceListener(this, null);
            refreshGamepads();
        }
        updateTiltListener();
        applyStretch(controls.stretch);
    }

    private static void applyStretch(boolean stretch) {
        try {
            nativeSetStretch(stretch);
        } catch (UnsatisfiedLinkError e) {
            Log.w(TAG, "libmain не загружена", e);
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (controls != null) controls.setInputPaused(!inputResumed || !hasFocus);
    }

    @Override
    protected void onPause() {
        inputResumed = false;
        if (controls != null) controls.setInputPaused(true);
        TelemetryLogger.stopInGameLoop();
        if (inputManager != null) {
            inputManager.unregisterInputDeviceListener(this);
        }
        if (sensorManager != null) {
            sensorManager.unregisterListener(this);
        }
        if (controls != null && controls.isEditing()) {
            controls.setEditing(false);
        }
        super.onPause();
    }

    @Override
    protected String[] getArguments() {
        List<String> args = new ArrayList<>();
        args.add("--game_data_root=" + gameRoot);
        args.add("--user_data_root=" + userRoot);
        args.add("--cache_root=" + cacheRoot);
        args.add("--user_language=" + edition.language);
        args.add("--user_country=" + edition.country);
        // The launcher's graphics options win over nfsmw.toml.
        args.addAll(GameOptions.arguments(this));

        if (getSharedPreferences("nfsmw_controls", MODE_PRIVATE).getBoolean("stretch", true)) {
            args.add("--present_letterbox=false");
            args.add("--present_safe_area_x=100");
            args.add("--present_safe_area_y=100");
        }
        TelemetryLogger.logSessionStart(this, args);
        return args.toArray(new String[0]);
    }

    // ---- Physical gamepads ---------------------------------------------------------------------------------

    private static boolean isGamepad(InputDevice device) {
        if (device == null || device.isVirtual()) {
            return false;
        }
        int sources = device.getSources();
        return (sources & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
                (sources & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK;
    }

    private void refreshGamepads() {
        boolean any = false;
        for (int id : inputManager.getInputDeviceIds()) {
            any |= isGamepad(inputManager.getInputDevice(id));
        }
        if (any) {
            controls.onGamepadActive();
        } else {
            controls.onGamepadGone();
        }
    }

    @Override
    public void onInputDeviceAdded(int deviceId) {
        refreshGamepads();
    }

    @Override
    public void onInputDeviceRemoved(int deviceId) {
        refreshGamepads();
    }

    @Override
    public void onInputDeviceChanged(int deviceId) {
        refreshGamepads();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (controls != null && event.getKeyCode() == KeyEvent.KEYCODE_BACK && !isGamepad(event.getDevice())) {
            if (event.getAction() == KeyEvent.ACTION_UP) {
                if (controls.isEditing()) controls.setEditing(false);
                else showSettings();
            }
            return true;
        }
        if (controls != null && isGamepad(event.getDevice()) && event.getAction() == KeyEvent.ACTION_DOWN) {
            controls.onGamepadActive();
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent event) {
        if (controls != null && isGamepad(event.getDevice()) && movingGamepad(event)) {
            controls.onGamepadActive();
        }
        return super.dispatchGenericMotionEvent(event);
    }

    private static boolean movingGamepad(MotionEvent e) {
        // Ignore noise/neutral actions from a connected pad after touch has been restored.
        return e.getActionMasked() == MotionEvent.ACTION_MOVE &&
                (Math.abs(e.getAxisValue(MotionEvent.AXIS_X)) > .2f ||
                 Math.abs(e.getAxisValue(MotionEvent.AXIS_Y)) > .2f ||
                 Math.abs(e.getAxisValue(MotionEvent.AXIS_RX)) > .2f ||
                 Math.abs(e.getAxisValue(MotionEvent.AXIS_RY)) > .2f ||
                 Math.abs(e.getAxisValue(MotionEvent.AXIS_HAT_X)) > .2f ||
                 Math.abs(e.getAxisValue(MotionEvent.AXIS_HAT_Y)) > .2f ||
                 e.getAxisValue(MotionEvent.AXIS_LTRIGGER) > .2f ||
                 e.getAxisValue(MotionEvent.AXIS_RTRIGGER) > .2f);
    }

    // ---- Tilt steering -------------------------------------------------------------------------------------

    private void updateTiltListener() {
        if (sensorManager == null || gravity == null) {
            return;
        }
        sensorManager.unregisterListener(this);
        if (controls.tiltSteering) {
            sensorManager.registerListener(this, gravity, SensorManager.SENSOR_DELAY_GAME);
        }
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        // The "up" of the world in screen coordinates; turning the phone like a wheel rotates it.
        float gx = event.values[0], gy = event.values[1];
        int rotation = getWindowManager().getDefaultDisplay().getRotation();
        float ux, uy;
        if (rotation == Surface.ROTATION_0) {
            ux = gy;
            uy = -gx;
        } else if (rotation == Surface.ROTATION_180) {
            ux = -gy;
            uy = gx;
        } else if (rotation == Surface.ROTATION_270) {
            ux = -gx;
            uy = -gy;
        } else {
            ux = gx;
            uy = gy;
        }
        // Flat on a table: avoid turning to full lock on sensor noise.
        double degrees = Math.hypot(ux, uy) < 1.2 ? 0 : Math.toDegrees(Math.atan2(uy, ux));
        controls.setTilt((float) (degrees / 30.0));
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
    }

    // ---- Layout editor -------------------------------------------------------------------------------------

    @Override
    public void onEditModeChanged(boolean editing) {
        toolbar.setVisibility(editing ? View.VISIBLE : View.GONE);
    }

    private LinearLayout buildToolbar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setGravity(Gravity.CENTER_HORIZONTAL);
        bar.setPadding(dp(10), dp(6), dp(10), dp(8));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xE6121A22);
        bg.setCornerRadius(dp(4));
        bg.setStroke(dp(1), 0x55FFFFFF);
        bar.setBackground(bg);

        TextView hint = new TextView(this);
        hint.setText("Перетащите кнопку • Щипок меняет размер");
        hint.setMaxLines(1);
        hint.setEllipsize(android.text.TextUtils.TruncateAt.END);
        hint.setTextColor(0xCCFFFFFF);
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        hint.setGravity(Gravity.CENTER);
        bar.addView(hint);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        Button dock = toolButton("Вниз ↓", v -> {
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) bar.getLayoutParams();
            boolean atTop = (lp.gravity & Gravity.VERTICAL_GRAVITY_MASK) == Gravity.TOP;
            lp.gravity = (atTop ? Gravity.BOTTOM : Gravity.TOP) | Gravity.CENTER_HORIZONTAL;
            bar.setLayoutParams(lp);
            ((Button) v).setText(atTop ? "Вверх ↑" : "Вниз ↓");
        });
        row.addView(dock);
        row.addView(toolButton("−", v -> controls.resizeSelected(1f / 1.12f)));
        row.addView(toolButton("+", v -> controls.resizeSelected(1.12f)));
        row.addView(toolButton("Видимость", v -> controls.toggleSelectedVisible()));
        row.addView(toolButton("Настройки", v -> showSettings()));
        row.addView(toolButton("Сброс", v -> confirmReset()));
        Button done = toolButton("Готово", v -> controls.setEditing(false));
        ((GradientDrawable) done.getBackground()).setColor(0xFFE10600);
        row.addView(done);
        android.widget.HorizontalScrollView tools = new android.widget.HorizontalScrollView(this);
        tools.setFillViewport(true);
        row.setGravity(Gravity.CENTER_HORIZONTAL);
        tools.addView(row);
        bar.addView(tools, new LinearLayout.LayoutParams(
                Math.round(getResources().getDisplayMetrics().widthPixels * .85f),
                LinearLayout.LayoutParams.WRAP_CONTENT));
        return bar;
    }

    private Button toolButton(String label, View.OnClickListener onClick) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        b.setMinWidth(0);
        b.setMinimumWidth(dp(40));
        b.setMinHeight(dp(40));
        b.setMinimumHeight(dp(40));
        b.setPadding(dp(8), dp(4), dp(8), dp(4));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF2A3440);
        bg.setCornerRadius(dp(3));
        b.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(4), dp(6), dp(4), 0);
        b.setLayoutParams(lp);
        b.setOnClickListener(onClick);
        return b;
    }

    private void confirmReset() {
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Сбросить управление")
                .setMessage("Вернуть исходное положение и размер всех кнопок?")
                .setPositiveButton("Сбросить", (d, w) -> controls.resetLayout())
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void showSettings() {
        controls.releaseAll();
        LinearLayout panel = new LinearLayout(this);
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.addView(panel);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(20), dp(8), dp(20), dp(8));

        panel.addView(toggle("Растянуть изображение на весь экран", controls.stretch, on -> {
            controls.stretch = on;
            applyStretch(on);
        }));
        panel.addView(toggle("Вибрация при нажатии", controls.haptics, on -> controls.haptics = on));
        panel.addView(toggle("Скрывать кнопки при подключении геймпада", controls.hideWithGamepad,
                on -> {
                    controls.hideWithGamepad = on;
                    if (!on) controls.onGamepadGone();
                }));
        panel.addView(toggle("Руль наклоном телефона", controls.tiltSteering, on -> {
            controls.tiltSteering = on;
            controls.releaseAll();
            updateTiltListener();
        }));
        panel.addView(slider("Чувствительность наклона", 50, 250,
                Math.round(controls.tiltSensitivity * 100), v -> controls.tiltSensitivity = v / 100f));
        panel.addView(slider("Видимость кнопок", 15, 100,
                Math.round(controls.opacity * 100), v -> {
                    controls.opacity = v / 100f;
                    controls.invalidate();
                }));

        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setNeutralButton("Раскладка", (d, w) -> controls.setEditing(true))
                .setTitle("Управление • F1 2012")
                .setView(scroll)
                .setPositiveButton("Закрыть", (d, w) -> controls.save())
                .setOnDismissListener(d -> controls.save())
                .show();
    }

    private interface OnToggle {
        void set(boolean on);
    }

    private interface OnValue {
        void set(int value);
    }

    private View toggle(String label, boolean value, OnToggle onToggle) {
        Switch s = new Switch(this);
        s.setText(label);
        s.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        s.setChecked(value);
        s.setPadding(0, dp(8), 0, dp(8));
        s.setOnCheckedChangeListener((v, on) -> onToggle.set(on));
        return s;
    }

    private View slider(String label, int min, int max, int value, OnValue onValue) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, dp(8), 0, dp(4));
        TextView title = new TextView(this);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        box.addView(title);
        SeekBar bar = new SeekBar(this);
        bar.setMax(max - min);
        bar.setProgress(Math.max(0, Math.min(max - min, value - min)));
        title.setText(label + ": " + value + " %");
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int progress, boolean fromUser) {
                title.setText(label + ": " + (progress + min) + " %");
                onValue.set(progress + min);
            }

            @Override
            public void onStartTrackingTouch(SeekBar s) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar s) {
            }
        });
        box.addView(bar);
        return box;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    // ---- Settings file -------------------------------------------------------------------------------------

    // Copies the Android settings from the APK. A copy the player edited is kept: it is only replaced while
    // it is still the one a previous APK installed.
    private void installSettings() {
        File target = new File(userRoot, SETTINGS);
        SharedPreferences prefs = getSharedPreferences("nfsmw", MODE_PRIVATE);
        try {
            byte[] bundled = readAll(getAssets().open(SETTINGS));
            String bundledHash = sha256(bundled);
            String installedHash = prefs.getString("settings_sha256", "");
            if (target.isFile()) {
                String currentHash = sha256(readAll(new FileInputStream(target)));
                if (currentHash.equals(bundledHash) || !currentHash.equals(installedHash)) {
                    return;
                }
            }
            try (OutputStream out = new FileOutputStream(target)) {
                out.write(bundled);
            }
            prefs.edit().putString("settings_sha256", bundledHash).apply();
        } catch (IOException | NoSuchAlgorithmException e) {
            Log.w(TAG, "No se pudo instalar " + SETTINGS, e);
        }
    }

    private static byte[] readAll(InputStream in) throws IOException {
        try (InputStream stream = in; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[16384];
            for (int n; (n = stream.read(buffer)) > 0; ) {
                out.write(buffer, 0, n);
            }
            return out.toByteArray();
        }
    }

    private static String sha256(byte[] data) throws NoSuchAlgorithmException {
        StringBuilder hex = new StringBuilder();
        for (byte b : MessageDigest.getInstance("SHA-256").digest(data)) {
            hex.append(String.format("%02x", b));
        }
        return hex.toString();
    }
}
