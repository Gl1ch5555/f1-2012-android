package com.f12012.android;

import android.content.Context;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Logs CPU & GPU telemetry to f1_2012/user/logs/cpu_gpu_telemetry.log so it is
 * visible in the launcher and automatically bundled into diagnostic ZIP reports.
 */
final class TelemetryLogger {
    private static final String PREF_KEY = "telemetry_logging";
    private static final String LOG_NAME = "cpu_gpu_telemetry.log";
    private static final long MAX_BYTES = 512 * 1024;
    private static ScheduledExecutorService scheduler;

    private TelemetryLogger() {
    }

    static boolean isEnabled(Context context) {
        return GameOptions.prefs(context).getBoolean(PREF_KEY, true);
    }

    static void setEnabled(Context context, boolean enabled) {
        GameOptions.prefs(context).edit().putBoolean(PREF_KEY, enabled).apply();
        if (!enabled) stopInGameLoop();
    }

    static File logFile(Context context) {
        File dir = new File(context.getFilesDir(), "f1_2012/user/logs");
        dir.mkdirs();
        return new File(dir, LOG_NAME);
    }

    static synchronized void logSessionStart(Context context, List<String> launchArgs) {
        if (!isEnabled(context)) return;
        try {
            File file = logFile(context);
            rotateIfNeeded(file);
            JSONObject snap = HardwareTelemetry.snapshot(context);
            JSONObject cpu = snap.optJSONObject("cpu");
            JSONObject gpu = snap.optJSONObject("gpu");
            JSONObject mem = snap.optJSONObject("memory");

            StringBuilder sb = new StringBuilder();
            String ts = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date());
            sb.append("\n=== F1 2012 TELEMETRY SESSION ").append(ts).append(" ===\n");
            sb.append("Device: ").append(Build.MANUFACTURER).append(" ").append(Build.MODEL)
              .append(" | Android ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")\n");
            if (cpu != null) {
                sb.append("CPU: ").append(cpu.optString("soc"))
                  .append(" | Cores: ").append(cpu.optInt("coreCount"))
                  .append(" | BigMask: [").append(cpu.optString("bigCoreMask")).append("]")
                  .append(" | Max: ").append(cpu.optLong("maxClockMhz")).append(" MHz\n");
            }
            if (gpu != null) {
                sb.append("GPU: ").append(gpu.optString("gpu", "unknown"))
                  .append(" | Vulkan: ").append(gpu.optString("vulkan", "?"))
                  .append(" | Driver: ").append(gpu.optString("selectedDriver", "Системный"))
                  .append(" (").append(gpu.optString("driverName", "")).append(")\n");
            }
            if (mem != null) {
                sb.append("RAM: ").append(mem.optLong("availMb")).append(" / ")
                  .append(mem.optLong("totalMb")).append(" MB free\n");
            }
            if (launchArgs != null && !launchArgs.isEmpty()) {
                sb.append("Args: ").append(String.join(" ", launchArgs)).append("\n");
            }
            append(file, sb.toString());
        } catch (Exception ignored) {
        }
    }

    static synchronized void startInGameLoop(Context context) {
        if (!isEnabled(context)) return;
        stopInGameLoop();
        final Context appCtx = context.getApplicationContext();
        scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "f1-telemetry-log");
            t.setDaemon(true);
            return t;
        });
        scheduler.scheduleAtFixedRate(() -> {
            try {
                File file = logFile(appCtx);
                rotateIfNeeded(file);
                JSONObject snap = HardwareTelemetry.snapshot(appCtx);
                JSONObject cpu = snap.optJSONObject("cpu");
                JSONObject gpu = snap.optJSONObject("gpu");
                JSONObject mem = snap.optJSONObject("memory");
                String time = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());

                StringBuilder line = new StringBuilder();
                line.append("[").append(time).append("] ");
                if (cpu != null) {
                    int usage = cpu.optInt("usagePercent", -1);
                    line.append("CPU: ").append(usage >= 0 ? usage + "%" : "n/a")
                        .append(" (BIG ").append(cpu.optInt("bigAvgMhz", 0))
                        .append(" MHz | LIT ").append(cpu.optInt("littleAvgMhz", 0)).append(" MHz)");
                    double t = cpu.optDouble("maxTempC", -1);
                    if (t > 0) line.append(" | TEMP: ").append(t).append("C");
                }
                if (gpu != null) {
                    int gBusy = gpu.optInt("busyPercent", -1);
                    long gClk = gpu.optLong("clockMhz", -1);
                    if (gBusy >= 0 || gClk > 0) {
                        line.append(" | GPU:");
                        if (gBusy >= 0) line.append(" ").append(gBusy).append("%");
                        if (gClk > 0) line.append(" @ ").append(gClk).append("MHz");
                    }
                }
                if (mem != null) {
                    line.append(" | RAM: ").append(mem.optLong("usedMb")).append("/")
                        .append(mem.optLong("totalMb")).append("MB");
                }
                line.append("\n");
                append(file, line.toString());
            } catch (Exception ignored) {
            }
        }, 1, 2, TimeUnit.SECONDS);
    }

    static synchronized void stopInGameLoop() {
        if (scheduler != null) {
            scheduler.shutdownNow();
            scheduler = null;
        }
    }

    static JSONArray listAvailableLogs(Context context) {
        JSONArray arr = new JSONArray();
        try {
            File tel = logFile(context);
            if (tel.isFile()) {
                arr.put(new JSONObject().put("id", "telemetry")
                        .put("label", "CPU / GPU Телеметрия")
                        .put("sizeKb", Math.max(1, tel.length() / 1024)));
            }
            File logsDir = new File(context.getFilesDir(), "f1_2012/user/logs");
            File[] nativeLogs = logsDir.listFiles(f -> f.isFile() && f.getName().endsWith(".log")
                    && !LOG_NAME.equals(f.getName()));
            if (nativeLogs != null && nativeLogs.length > 0) {
                Arrays.sort(nativeLogs, Comparator.comparingLong(File::lastModified).reversed());
                arr.put(new JSONObject().put("id", "native")
                        .put("label", "ReXGlue Engine (" + nativeLogs[0].getName() + ")")
                        .put("sizeKb", Math.max(1, nativeLogs[0].length() / 1024)));
            }
            File crash = new File(context.getFilesDir(), "last-java-crash.txt");
            if (crash.isFile()) {
                arr.put(new JSONObject().put("id", "crash")
                        .put("label", "Последний Java-краш")
                        .put("sizeKb", Math.max(1, crash.length() / 1024)));
            }
        } catch (Exception ignored) {
        }
        return arr;
    }

    static String readLogTail(Context context, String id, int maxBytes) {
        File target = null;
        if ("telemetry".equals(id)) {
            target = logFile(context);
        } else if ("native".equals(id)) {
            File logsDir = new File(context.getFilesDir(), "f1_2012/user/logs");
            File[] nativeLogs = logsDir.listFiles(f -> f.isFile() && f.getName().endsWith(".log")
                    && !LOG_NAME.equals(f.getName()));
            if (nativeLogs != null && nativeLogs.length > 0) {
                Arrays.sort(nativeLogs, Comparator.comparingLong(File::lastModified).reversed());
                target = nativeLogs[0];
            }
        } else if ("crash".equals(id)) {
            target = new File(context.getFilesDir(), "last-java-crash.txt");
        }
        if (target == null || !target.isFile()) {
            return "Лог пока пуст. Запустите игру или нажмите «Обновить».";
        }
        try (RandomAccessFile raf = new RandomAccessFile(target, "r")) {
            long len = raf.length();
            long start = Math.max(0, len - maxBytes);
            raf.seek(start);
            byte[] buf = new byte[(int) (len - start)];
            raf.readFully(buf);
            String text = new String(buf, StandardCharsets.UTF_8);
            if (start > 0) {
                int nl = text.indexOf('\n');
                if (nl >= 0) text = "… (показан конец файла) …\n" + text.substring(nl + 1);
            }
            return text;
        } catch (Exception e) {
            return "Ошибка чтения лога: " + e.getMessage();
        }
    }

    private static void rotateIfNeeded(File file) {
        if (file.isFile() && file.length() > MAX_BYTES) {
            File prev = new File(file.getParentFile(), "cpu_gpu_telemetry.prev.log");
            if (prev.exists()) prev.delete();
            file.renameTo(prev);
        }
    }

    private static void append(File file, String text) throws Exception {
        try (FileOutputStream out = new FileOutputStream(file, true)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        }
    }
}
