package com.f12012.android;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.core.content.FileProvider;
import androidx.documentfile.provider.DocumentFile;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private static final int REQUEST_GAME_FOLDER = 41;
    private static final int REQUEST_SAVE_REPORT = 44;
    private static final int REQUEST_DRIVER_ZIP = 45;
    private static final int REQUEST_DRIVER_PROBE = 46;
    private static final int REQUEST_ARCHIVE_FILE = 47;

    private static final String TREE_URI = "tree_uri";
    static final String GAME_FOLDER_NAME = "f1-2012-android";

    private boolean playAfterProbe;
    private boolean launcherResumed;
    private boolean checkingUpdates;
    private ReleaseUpdates.Result pendingUpdate;
    private boolean pendingUpdateManual;

    private File pendingReport;
    private boolean pendingGithub;
    private LauncherSaves launcherSaves;
    private final ExecutorService importer = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private WebView webView;
    private boolean pageLoaded;

    private boolean uiBusy;
    private boolean uiInstallingArchive;
    private String uiProgressText = "";
    private int uiProgressPercent;
    private String uiImportStatus = "Инициализация…";

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) {
            playAfterProbe = state.getBoolean("play_after_probe");
            String name = state.getString("pending_report");
            if (name != null && name.equals(new File(name).getName())) {
                pendingReport = new File(new File(getCacheDir(), "reports"), name);
                pendingGithub = state.getBoolean("pending_github");
            }
        }
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);

        setContentView(buildWebScreen());

        launcherSaves = new LauncherSaves(this, importer, busy -> {
            uiBusy = busy;
            pushStateToWeb();
        });
        launcherSaves.recover();
        GameDownloader.cleanupTempFiles(gameFolder());
        prepareGameFolder();
    }

    private View buildWebScreen() {
        webView = new WebView(this);
        webView.setBackgroundColor(Color.parseColor("#DFE8ED"));
        WebSettings ws = webView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setAllowContentAccess(false);
        ws.setAllowFileAccess(false); // android_asset remains available.
        ws.setBuiltInZoomControls(false);
        ws.setDisplayZoomControls(false);
        webView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        webView.addJavascriptInterface(new LauncherBridge(), "AndroidBridge");
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, android.webkit.WebResourceRequest request) {
                return true; // Never hand the privileged bridge to a navigated document.
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                pageLoaded = true;
                pushStateToWeb();
            }
        });
        webView.loadUrl("file:///android_asset/launcher/index.html");
        return webView;
    }

    @Override
    protected void onResume() {
        super.onResume();
        launcherResumed = true;
        pushStateToWeb();
        if (pendingUpdate != null) {
            ReleaseUpdates.Result result = pendingUpdate;
            pendingUpdate = null;
            showUpdate(result, pendingUpdateManual);
        }
    }

    @Override
    protected void onPause() {
        launcherResumed = false;
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (webView != null) {
            webView.destroy();
            webView = null;
        }
        importer.shutdown();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (!pageLoaded || webView == null) {
            super.onBackPressed();
            return;
        }
        webView.evaluateJavascript("window.handleBack && window.handleBack()", handled -> {
            if (!"true".equals(handled) && !isFinishing() && !isDestroyed()) super.onBackPressed();
        });
    }

    // ---- JS Bridge -----------------------------------------------------------------------------------------

    final class LauncherBridge {
        @JavascriptInterface
        public void selectRenderer(String id) {
            mainHandler.post(() -> {
                if (uiBusy || uiInstallingArchive || GameActivity.gameRunning) return;
                GameRenderer.select(MainActivity.this, id);
                pushStateToWeb();
            });
        }

        @JavascriptInterface
        public String getStateJson() {
            return buildStateJson();
        }

        @JavascriptInterface
        public String getTelemetryJson() {
            return HardwareTelemetry.snapshot(MainActivity.this).toString();
        }

        @JavascriptInterface
        public String readLogTail(String id) {
            return TelemetryLogger.readLogTail(MainActivity.this, id, 32 * 1024);
        }

        @JavascriptInterface
        public void play() {
            mainHandler.post(MainActivity.this::play);
        }

        @JavascriptInterface
        public void selectGameFolder() {
            mainHandler.post(MainActivity.this::selectGameFolderInternal);
        }

        @JavascriptInterface
        public void selectLocalArchive() {
            mainHandler.post(MainActivity.this::selectLocalArchiveInternal);
        }

        @JavascriptInterface
        public void probeDriver() {
            mainHandler.post(() -> MainActivity.this.probeDriver(false));
        }

        @JavascriptInterface
        public void setTouchOption(String key, int value) {
            mainHandler.post(() -> {
                SharedPreferences.Editor edit = getSharedPreferences(TouchControlsView.PREFS, MODE_PRIVATE).edit();
                switch (key) {
                    case "opacity":
                        edit.putFloat(key, Math.max(15, Math.min(100, value)) / 100f);
                        break;
                    case "tilt_sensitivity":
                        edit.putFloat(key, Math.max(50, Math.min(250, value)) / 100f);
                        break;
                    case "tilt": case "hide_with_gamepad": case "haptics":
                        edit.putBoolean(key, value != 0);
                        break;
                    default:
                        return;
                }
                edit.apply();
                pushStateToWeb();
            });
        }

        @JavascriptInterface
        public void toggleStretch() {
            mainHandler.post(() -> {
                SharedPreferences controls = getSharedPreferences(TouchControlsView.PREFS, MODE_PRIVATE);
                boolean stretch = controls.getBoolean("stretch", true);
                controls.edit().putBoolean("stretch", !stretch).apply();
                pushStateToWeb();
            });
        }

        @JavascriptInterface
        public void toggleTelemetryLogging() {
            mainHandler.post(() -> {
                TelemetryLogger.setEnabled(MainActivity.this, !TelemetryLogger.isEnabled(MainActivity.this));
                pushStateToWeb();
            });
        }

        @JavascriptInterface
        public void setOption(String key, String value) {
            mainHandler.post(() -> {
                try {
                    GameOptions.set(MainActivity.this, key, value);
                    pushStateToWeb();
                } catch (Exception ignored) {
                }
            });
        }

        @JavascriptInterface
        public void applyProfile(int index) {
            mainHandler.post(() -> MainActivity.this.applyProfile(index));
        }

        @JavascriptInterface
        public void resetOptions() {
            mainHandler.post(() -> {
                GameOptions.prefs(MainActivity.this).edit().clear().apply();
                setImportStatus("Настройки графики сброшены на рекомендованные.");
                pushStateToWeb();
            });
        }

        @JavascriptInterface
        public void selectDriver(String id) {
            mainHandler.post(() -> {
                GpuDrivers.select(MainActivity.this, id == null ? "" : id);
                pushStateToWeb();
            });
        }

        @JavascriptInterface
        public void importDriverZip() {
            mainHandler.post(() -> {
                Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
                        .addCategory(Intent.CATEGORY_OPENABLE);
                startActivityForResult(picker, REQUEST_DRIVER_ZIP);
            });
        }

        @JavascriptInterface
        public void removeDriver(String id) {
            mainHandler.post(() -> {
                for (GpuDrivers.Driver d : GpuDrivers.list(MainActivity.this)) {
                    if (d.id.equals(id)) {
                        try {
                            GpuDrivers.remove(MainActivity.this, d);
                            pushStateToWeb();
                        } catch (IOException error) {
                            reportError(error.getMessage());
                        }
                        break;
                    }
                }
            });
        }

        @JavascriptInterface
        public void openSavesMenu() {
            mainHandler.post(() -> {
                if (launcherSaves != null) launcherSaves.menu();
            });
        }

        @JavascriptInterface
        public void exportDiagnostics(int destination) {
            mainHandler.post(() -> prepareReport(destination));
        }

        @JavascriptInterface
        public void checkUpdates() {
            mainHandler.post(() -> MainActivity.this.checkUpdates(true));
        }
    }

    private String buildStateJson() {
        JSONObject root = new JSONObject();
        try {
            File gameRoot = gameFolder();
            boolean hasXex = isValidGameFolder(gameRoot);
            GpuDrivers.Driver selected = GpuDrivers.selected(this);
            SharedPreferences controls = getSharedPreferences(TouchControlsView.PREFS, MODE_PRIVATE);

            root.put("touch", new JSONObject()
                    .put("tilt", controls.getBoolean("tilt", false))
                    .put("hide_with_gamepad", controls.getBoolean("hide_with_gamepad", true))
                    .put("haptics", controls.getBoolean("haptics", true))
                    .put("opacity", Math.round(100 * controls.getFloat("opacity", .75f)))
                    .put("tilt_sensitivity", Math.round(100 * controls.getFloat("tilt_sensitivity", 1f))));
            root.put("version", ReleaseUpdates.installed(this));
            root.put("deviceModel", Build.MANUFACTURER.toUpperCase() + " " + Build.MODEL);
            root.put("hasXex", hasXex);
            String requested = GameRenderer.requested(this);
            GameRenderer selectedRenderer = GameRenderer.resolve(requested);
            JSONArray renderers = new JSONArray();
            for (GameRenderer mode : GameRenderer.values()) {
                renderers.put(new JSONObject()
                        .put("id", mode.id).put("name", mode.label)
                        .put("available", mode.available()).put("reason", mode.unavailableReason()));
            }
            root.put("renderers", renderers);
            root.put("renderer", selectedRenderer.id);
            root.put("rendererFallback", !selectedRenderer.id.equals(requested));
            root.put("gameFolder", GAME_FOLDER_NAME);
            root.put("importStatus", uiImportStatus);
            root.put("busy", uiBusy);
            root.put("installingArchive", uiInstallingArchive);
            root.put("progressText", uiProgressText);
            root.put("progressPercent", uiProgressPercent);
            root.put("driverName", selected == null ? "Системный" : selected.name);
            root.put("selectedDriverId", GpuDrivers.selectedId(this));
            root.put("profileName", profileLabel());
            root.put("hasPresetBackup", GameOptions.prefs(this).getBoolean("preset_has_backup", false));
            root.put("stretch", controls.getBoolean("stretch", true));
            root.put("telemetryLogging", TelemetryLogger.isEnabled(this));
            root.put("checkingUpdates", checkingUpdates);

            JSONArray driversArr = new JSONArray();
            for (GpuDrivers.Driver d : GpuDrivers.list(this)) {
                driversArr.put(new JSONObject().put("id", d.id).put("name", d.name));
            }
            root.put("drivers", driversArr);

            JSONArray optsArr = new JSONArray();
            for (GameOptions.Option opt : GameOptions.ALL) {
                String val = GameOptions.get(this, opt.key);
                JSONObject o = new JSONObject()
                        .put("key", opt.key)
                        .put("title", opt.title)
                        .put("cvar", opt.cvar)
                        .put("value", val)
                        .put("label", opt.label(val))
                        .put("values", new JSONArray(opt.values))
                        .put("labels", new JSONArray(opt.labels));
                optsArr.put(o);
            }
            root.put("options", optsArr);
        } catch (Exception ignored) {
        }
        return root.toString();
    }

    private void pushStateToWeb() {
        if (webView == null || !pageLoaded) return;
        final String json = buildStateJson();
        mainHandler.post(() -> {
            if (webView != null && !isFinishing() && !isDestroyed()) {
                webView.evaluateJavascript("if(window.onNativeState)window.onNativeState(" + JSONObject.quote(json) + ");", null);
            }
        });
    }

    // ---- Updates -------------------------------------------------------------------------------------------

    private void checkUpdates(boolean manual) {
        if (checkingUpdates) return;
        checkingUpdates = true;
        pushStateToWeb();
        ReleaseUpdates.check(this, manual, result -> {
            if (isFinishing() || isDestroyed()) return;
            checkingUpdates = false;
            pushStateToWeb();
            if (!launcherResumed) {
                pendingUpdate = result;
                pendingUpdateManual = manual;
            } else {
                showUpdate(result, manual);
            }
        });
    }

    private void showUpdate(ReleaseUpdates.Result result, boolean manual) {
        if (result.error != null) {
            if (manual) reportError(result.error);
            return;
        }
        if (!ReleaseVersion.newer(result.tag, ReleaseUpdates.installed(this))) {
            if (manual) new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle("Обновления").setMessage("Установлена версия " + ReleaseUpdates.installed(this)
                            + ". Более новой версии на GitHub нет.")
                    .setPositiveButton("ОК", null).show();
            return;
        }
        SharedPreferences updates = ReleaseUpdates.prefs(this);
        if (!manual && result.tag.equals(updates.getString("notified_tag", ""))) return;
        updates.edit().putString("notified_tag", result.tag).apply();
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Доступна новая версия: " + result.tag)
                .setMessage("Официальная версия на GitHub устанавливается отдельно. Настройки и сохранения этой сборки не переносятся.")
                .setPositiveButton("Обновить", (dialog, which) -> {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(result.url)));
                    } catch (ActivityNotFoundException error) {
                        reportError("Не найдено приложение для открытия GitHub.");
                    }
                })
                .setNegativeButton("Позже", null).show();
    }

    // ---- Local archive import --------------------------------------------------------------------------------
    private void selectLocalArchiveInternal() {
        if (uiBusy || uiInstallingArchive) return;
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .setType("*/*")
                .addCategory(Intent.CATEGORY_OPENABLE);
        startActivityForResult(picker, REQUEST_ARCHIVE_FILE);
    }

    private void startLocalArchiveInstall(Uri uri) {
        if (uiBusy || uiInstallingArchive) return;
        uiBusy = true;
        uiInstallingArchive = true;
        uiProgressPercent = 0;
        uiProgressText = "Подготовка к распаковке...";
        pushStateToWeb();
        importer.execute(() -> GameDownloader.installFromUri(this, uri, gameFolder(), new GameDownloader.Listener() {
            @Override
            public void onProgress(String statusText, int percent) {
                mainHandler.post(() -> {
                    uiProgressText = statusText;
                    uiProgressPercent = Math.max(0, Math.min(100, percent));
                    pushStateToWeb();
                });
            }

            @Override
            public void onSuccess() {
                mainHandler.post(() -> {
                    uiBusy = false;
                    uiInstallingArchive = false;
                    showGameFolder("Игра успешно распакована!");
                });
            }

            @Override
            public void onError(String message) {
                mainHandler.post(() -> {
                    uiBusy = false;
                    uiInstallingArchive = false;
                    pushStateToWeb();
                    reportError("Ошибка распаковки: " + message);
                });
            }
        }));
    }

    // ---- Play ----------------------------------------------------------------------------------------------

    private void play() {
        if (launcherSaves != null && launcherSaves.blocked()) return;
        if (GameRenderer.current(this) == GameRenderer.VULKAN && GpuDrivers.selected(this) != null) {
            probeDriver(true);
            return;
        }
        playChecked();
    }

    private void playChecked() {
        uiBusy = true;
        pushStateToWeb();
        Diagnostics.recordLaunch(this);
        importer.execute(() -> {
            GameEdition edition = GameEdition.of(this, gameFolder());
            mainHandler.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                uiBusy = false;
                pushStateToWeb();
                if (edition == null || !edition.supported() || !GameActivity.canLoad(edition)) {
                    String reason = edition == null ? "Не удалось прочитать default.xex. Проверьте файлы игры."
                            : !edition.supported() ? "Ваш файл относится к изданию " + edition.describe()
                                    + ". Этот APK включает: " + GameEdition.compiledNames()
                                    + ". Для каждого издания нужна своя сборка."
                            : "Чтобы сменить издание, полностью закройте приложение и откройте его снова.";
                    new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                            .setTitle("Невозможно запустить это издание")
                            .setMessage(reason)
                            .setPositiveButton("Назад", null).show();
                    return;
                }
                playCompatibleGame();
            });
        });
    }

    private void playCompatibleGame() {
        if (launcherSaves != null && launcherSaves.blocked()) return;
        startGame();
    }

    private void startGame() {
        if (LanSettings.MODE_OFF.equals(LanSettings.mode(this))) {
            startActivity(new Intent(this, GameActivity.class));
            return;
        }
        boolean host = LanSettings.MODE_HOST.equals(LanSettings.mode(this));
        if (host) {
            LanServerService.start(this);
        }
        uiBusy = true;
        pushStateToWeb();
        importer.execute(() -> {
            String server = LanSettings.effectiveServer(this);
            mainHandler.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                uiBusy = false;
                pushStateToWeb();
                if (server == null) {
                    new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                            .setTitle("Локальная сеть (LAN)")
                            .setMessage(host
                                    ? "Телефон не подключён к Wi-Fi и не раздаёт точку доступа."
                                    : "Сервер " + LanSettings.server(this) + " не найден.")
                            .setPositiveButton("Играть без LAN", (d, w) ->
                                    startActivity(new Intent(this, GameActivity.class)))
                            .setNegativeButton("Назад", null).show();
                    return;
                }
                startActivity(new Intent(this, GameActivity.class).putExtra(GameActivity.EXTRA_LAN_SERVER, server));
            });
        });
    }

    // ---- Diagnostics & Reports -----------------------------------------------------------------------------

    @Override
    protected void onSaveInstanceState(Bundle state) {
        if (pendingReport != null) {
            state.putString("pending_report", pendingReport.getName());
            state.putBoolean("pending_github", pendingGithub);
        }
        state.putBoolean("play_after_probe", playAfterProbe);
        super.onSaveInstanceState(state);
    }

    private void reportError(String message) {
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Диагностика").setMessage(message).setPositiveButton("ОК", null).show();
    }

    private void prepareReport(int destination) {
        uiBusy = true;
        setImportStatus("Сбор логов и телеметрии CPU/GPU…");
        importer.execute(() -> {
            try {
                File report = Diagnostics.createReport(this);
                mainHandler.post(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    uiBusy = false;
                    setImportStatus("Отчёт собран.");
                    saveReport(report, destination == 1);
                });
            } catch (Exception error) {
                mainHandler.post(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    uiBusy = false;
                    pushStateToWeb();
                    reportError("Не удалось собрать отчёт: " + error.getMessage());
                });
            }
        });
    }

    private void saveReport(File report, boolean github) {
        pendingReport = report;
        pendingGithub = github;
        if (github) {
            new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle("Сообщить на GitHub")
                    .setMessage("Сначала сохраните ZIP. Затем откроется issue: опишите проблему и прикрепите сохранённый ZIP.")
                    .setPositiveButton("Сохранить и открыть GitHub", (dialog, which) -> chooseReportFile())
                    .setNegativeButton("Отмена", (dialog, which) -> pendingReport = null).show();
        } else chooseReportFile();
    }

    private void chooseReportFile() {
        Intent save = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        save.addCategory(Intent.CATEGORY_OPENABLE);
        save.setType("application/zip");
        save.putExtra(Intent.EXTRA_TITLE, pendingReport.getName());
        try {
            startActivityForResult(save, REQUEST_SAVE_REPORT);
        } catch (ActivityNotFoundException error) {
            pendingReport = null;
            reportError("Нет приложения для сохранения файлов.");
        }
    }

    private void finishReportSave(Uri destination) {
        File report = pendingReport;
        boolean github = pendingGithub;
        pendingReport = null;
        if (report == null || !report.isFile()) {
            reportError("Отчёт больше недоступен. Соберите новый.");
            return;
        }
        importer.execute(() -> {
            try (InputStream input = new FileInputStream(report);
                 java.io.OutputStream output = getContentResolver().openOutputStream(destination, "w")) {
                if (output == null) throw new IOException("Не удалось открыть файл назначения.");
                byte[] buffer = new byte[16384];
                for (int count; (count = input.read(buffer)) != -1; ) output.write(buffer, 0, count);
            } catch (Exception error) {
                mainHandler.post(() -> {
                    if (!isFinishing() && !isDestroyed())
                        reportError("Не удалось сохранить ZIP: " + error.getMessage());
                });
                return;
            }
            mainHandler.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (github) {
                    String body = "### Что произошло\n\n### Шаги для воспроизведения\n\n### Устройство\n"
                            + Diagnostics.summary(this) + "\n### Диагностика\nПрикрепите файл **" + report.getName() + "**.\n";
                    Uri issue = Uri.parse(Diagnostics.ISSUES).buildUpon()
                            .appendQueryParameter("title", "[Android] " + Build.MODEL + ": ")
                            .appendQueryParameter("body", body).build();
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, issue));
                    } catch (ActivityNotFoundException error) {
                        reportError("ZIP сохранён. Откройте " + Diagnostics.ISSUES);
                    }
                } else {
                    reportError("ZIP сохранён: " + report.getName());
                }
            });
        });
    }

    // ---- Driver & Presets ----------------------------------------------------------------------------------

    private void probeDriver(boolean playAfter) {
        playAfterProbe = playAfter;
        uiBusy = true;
        pushStateToWeb();
        startActivityForResult(new Intent(this, GpuProbeActivity.class), REQUEST_DRIVER_PROBE);
    }

    private void showDriverReport(String report) {
        try {
            Diagnostics.acceptGpu(this, report);
            JSONObject gpu = new JSONObject(report);
            boolean failed = gpu.optBoolean("driverLoadFailed") || gpu.has("probeError");
            String text = "GPU: " + gpu.optString("gpu", "недоступно")
                    + "\nVulkan: " + gpu.optString("vulkan", "недоступно")
                    + "\nНаборов дескрипторов: " + gpu.optInt("maxBoundDescriptorSets")
                    + "\n" + (gpu.optBoolean("compatible") ? "Функции нативного рендерера поддерживаются."
                            : "Недостающие функции: " + gpu.optJSONArray("missing"));
            if (failed) text = "Не удалось проверить драйвер. " + gpu.optString("probeError", "Ошибка загрузки Vulkan.");
            if (playAfterProbe && !failed) {
                playAfterProbe = false;
                playChecked();
                return;
            }
            playAfterProbe = false;
            pushStateToWeb();
            new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle("Тест драйвера Vulkan").setMessage(text)
                    .setPositiveButton("ОК", null)
                    .setNeutralButton("Системный", (dialog, which) -> {
                        GpuDrivers.select(this, "");
                        pushStateToWeb();
                    }).show();
        } catch (Exception error) {
            playAfterProbe = false;
            reportError("Некорректные данные диагностики: " + error.getMessage());
        }
    }

    private java.util.Map<String, String> profileValues(String prefix) {
        java.util.Map<String, String> values = new java.util.LinkedHashMap<>();
        for (String key : GraphicsPresets.KEYS) {
            values.put(key, prefix.isEmpty() ? GameOptions.get(this, key)
                    : GameOptions.prefs(this).getString(prefix + key, ""));
        }
        return values;
    }

    private String profileLabel() {
        SharedPreferences prefs = GameOptions.prefs(this);
        return profileValues("").equals(profileValues("preset_applied_")) ? prefs.getString("preset_name", "Свой") : "Свой";
    }

    private void applyProfile(int profile) {
        SharedPreferences prefs = GameOptions.prefs(this);
        java.util.Map<String, String> next = profile == 4 ? profileValues("preset_backup_") : GraphicsPresets.values(profile);
        for (java.util.Map.Entry<String, String> entry : next.entrySet()) {
            if (!java.util.Arrays.asList(GameOptions.find(entry.getKey()).values).contains(entry.getValue())) {
                reportError("Сохранённые настройки не подходят к этой версии.");
                return;
            }
        }
        SharedPreferences.Editor edit = prefs.edit();
        if (profile != 4) {
            java.util.Map<String, String> previous = prefs.getBoolean("preset_has_backup", false) ? profileValues("preset_backup_") : null;
            java.util.Map<String, String> backup = GraphicsPresets.preserve(profileValues(""), profileValues("preset_applied_"), previous);
            for (java.util.Map.Entry<String, String> entry : backup.entrySet())
                edit.putString("preset_backup_" + entry.getKey(), entry.getValue());
            edit.putBoolean("preset_has_backup", true).putString("preset_name", GraphicsPresets.NAMES[profile]);
        } else {
            edit.putString("preset_name", "Свой");
        }
        for (java.util.Map.Entry<String, String> entry : next.entrySet()) {
            edit.putString(entry.getKey(), entry.getValue());
            edit.putString("preset_applied_" + entry.getKey(), entry.getValue());
        }
        if (!edit.commit()) reportError("Не удалось сохранить настройки.");
        pushStateToWeb();
    }

    // ---- Storage & Folder Import ---------------------------------------------------------------------------

    private void selectGameFolderInternal() {
        if (uiBusy || uiInstallingArchive) return;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        String saved = getPreferences(MODE_PRIVATE).getString(TREE_URI, null);
        if (saved != null && Build.VERSION.SDK_INT >= 26) {
            intent.putExtra("android.provider.extra.INITIAL_URI", Uri.parse(saved));
        }
        startActivityForResult(intent, REQUEST_GAME_FOLDER);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (launcherSaves != null && launcherSaves.result(requestCode, resultCode, data)) return;
        if (requestCode == REQUEST_DRIVER_PROBE) {
            uiBusy = false;
            showDriverReport(resultCode == RESULT_OK && data != null ? data.getStringExtra("gpu_report")
                    : "{\"probeError\":\"Проверка была закрыта или отменена. Вы можете вернуться к системному драйверу.\",\"driverLoadFailed\":true}");
            return;
        }
        if (requestCode == REQUEST_DRIVER_ZIP) {
            if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
            Uri zip = data.getData();
            setImportStatus("Импорт драйвера Vulkan…");
            importer.execute(() -> {
                try {
                    GpuDrivers.Driver driver = GpuDrivers.importZip(this, zip);
                    mainHandler.post(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        GpuDrivers.select(this, driver.id);
                        setImportStatus("Драйвер импортирован: " + driver.name);
                        pushStateToWeb();
                    });
                } catch (Exception error) {
                    mainHandler.post(() -> reportError("Не удалось импортировать драйвер: " + error.getMessage()));
                }
            });
            return;
        }
        if (requestCode == REQUEST_ARCHIVE_FILE) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                startLocalArchiveInstall(data.getData());
            }
            return;
        }
        if (requestCode == REQUEST_SAVE_REPORT) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) finishReportSave(data.getData());
            else pendingReport = null;
            return;
        }
        if (requestCode != REQUEST_GAME_FOLDER || resultCode != RESULT_OK || data == null || data.getData() == null) {
            return;
        }

        if (uiBusy || uiInstallingArchive) {
            setImportStatus("Дождитесь завершения текущей установки и снова выберите папку.");
            return;
        }
        Uri tree = data.getData();
        try {
            getContentResolver().takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            getPreferences(MODE_PRIVATE).edit().putString(TREE_URI, tree.toString()).apply();
        } catch (SecurityException ignored) {
            // Import now using the transient read grant. Never ask for write access.
        }
        importGameFolder(tree);
    }

    // This side-by-side application must never migrate or delete a shared installation.
    static File installedGame(android.content.Context context) {
        return new File(context.getFilesDir(), GAME_FOLDER_NAME);
    }

    private File gameFolder() {
        return installedGame(this);
    }

    private void prepareGameFolder() {
        File folder = gameFolder();
        try { GameInstallFiles.recover(folder); }
        catch (IOException error) {
            setImportStatus("Не удалось восстановить установленные файлы: " + error.getMessage());
            return;
        }
        if (!folder.isDirectory() && !folder.mkdirs()) {
            setImportStatus("Не удалось создать папку игры. Проверьте свободное место.");
            return;
        }
        showGameFolder(null);
    }

    private static boolean isValidGameFolder(File folder) {
        return new File(folder, "default.xex").isFile();
    }

    private void importGameFolder(Uri tree) {
        uiBusy = true;
        setImportStatus("Копирование локальных файлов. Исходная папка не изменяется.");
        importer.execute(() -> {
            File gameRoot = gameFolder();
            File parent = gameRoot.getParentFile();
            File staging = new File(parent, "." + GAME_FOLDER_NAME + ".importing");
            try {
                deleteRecursively(staging);
                DocumentFile source = DocumentFile.fromTreeUri(this, tree);
                if (source == null || !source.isDirectory()) throw new IOException("Не удалось открыть выбранную папку.");
                DocumentFile xex = source.findFile("default.xex");
                if (xex == null || !xex.isFile()) {
                    throw new IOException("Выберите папку с файлом default.xex (F1 2012 Xbox 360).");
                }
                if (!staging.mkdirs()) throw new IOException("Не удалось создать временную папку.");
                long[] copied = {0};
                copyFile(xex, new File(staging, "default.xex"), copied);
                GameDownloader.requireSupportedGame(this, staging);
                copyDirectory(source, staging, staging.getCanonicalFile(), copied, 0);
                GameInstallFiles.commit(staging, gameRoot);
                mainHandler.post(() -> {
                    uiBusy = false;
                    showGameFolder("Локальная копия готова. Повторная загрузка не нужна");
                });
            } catch (Exception error) {
                try { deleteRecursively(staging); } catch (IOException ignored) {}
                mainHandler.post(() -> {
                    uiBusy = false;
                    setImportStatus("Ошибка импорта: " + error.getMessage());
                });
            }
        });
    }

    private void copyDirectory(DocumentFile source, File destination, File safeRoot, long[] copiedBytes, int depth) throws IOException {
        if (depth > 32) throw new IOException("Слишком глубокая структура папок.");
        if (!destination.getCanonicalFile().toPath().startsWith(safeRoot.toPath())) {
            throw new IOException("Папка игры содержит недопустимый путь.");
        }
        if (!destination.mkdirs() && !destination.isDirectory()) throw new IOException("Не удалось создать " + destination);
        for (DocumentFile child : source.listFiles()) {
            String name = child.getName();
            if (name == null || name.isEmpty() || name.equals(".") || name.equals("..")
                    || name.contains("/") || name.contains("\\")) {
                throw new IOException("Папка игры содержит недопустимое имя файла.");
            }
            if (depth == 0 && "default.xex".equals(name)) continue; // Already copied and verified.
            File target = new File(destination, name);
            if (child.isDirectory()) {
                copyDirectory(child, target, safeRoot, copiedBytes, depth + 1);
            } else if (child.isFile()) {
                File parent = target.getParentFile();
                if (parent == null || !parent.getCanonicalFile().toPath().startsWith(safeRoot.toPath())) {
                    throw new IOException("Файл выходит за пределы папки импорта.");
                }
                if (!parent.mkdirs() && !parent.isDirectory()) throw new IOException("Не удалось создать папку игры.");
                copyFile(child, target, copiedBytes);
            }
        }
    }

    private void copyFile(DocumentFile source, File target, long[] copiedBytes) throws IOException {
        try (InputStream input = getContentResolver().openInputStream(source.getUri())) {
            if (input == null) throw new IOException("Не удалось прочитать " + target.getName());
            try (FileOutputStream output = new FileOutputStream(target)) {
                byte[] buffer = new byte[1024 * 1024];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    output.write(buffer, 0, count);
                    copiedBytes[0] += count;
                    if ((copiedBytes[0] & ((32L * 1024 * 1024) - 1)) < count) {
                        long total = copiedBytes[0];
                        mainHandler.post(() -> setImportStatus("Скопировано " + (total / (1024 * 1024)) + " МБ..."));
                    }
                }
                output.getFD().sync();
            }
        }
    }

    private void showGameFolder(String notice) {
        File gameRoot = gameFolder();
        if (isValidGameFolder(gameRoot)) {
            uiImportStatus = (notice == null ? "" : notice + " · ") + "Файлы готовы (" + GAME_FOLDER_NAME + ")";
        } else {
            uiImportStatus = "Выберите папку или архив с файлом default.xex.";
        }
        pushStateToWeb();
    }

    private void setImportStatus(String message) {
        uiImportStatus = message;
        pushStateToWeb();
    }

    private static void deleteRecursively(File file) throws IOException {
        if (!file.exists()) return;
        File[] children = file.listFiles();
        if (children != null) for (File child : children) deleteRecursively(child);
        if (!file.delete()) throw new IOException("Не удалось удалить " + file.getName());
    }
}
