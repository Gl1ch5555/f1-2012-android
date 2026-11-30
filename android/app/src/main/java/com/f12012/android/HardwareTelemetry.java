package com.f12012.android;

import android.app.ActivityManager;
import android.content.Context;
import android.os.Build;
import android.os.Environment;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Collects live CPU, thermal, memory, storage, and GPU/Vulkan telemetry on Android.
 */
final class HardwareTelemetry {
    private static long prevTotalCpu = -1;
    private static long prevIdleCpu = -1;
    private static long prevProcCpuMs = -1;
    private static long prevWallMs = -1;

    private HardwareTelemetry() {
    }

    static JSONObject snapshot(Context context) {
        JSONObject root = new JSONObject();
        try {
            root.put("cpu", collectCpu());
            root.put("memory", collectMemory(context));
            root.put("gpu", collectGpu(context));
            root.put("timestampMs", System.currentTimeMillis());
        } catch (Exception ignored) {
        }
        return root;
    }

    private static JSONObject collectCpu() throws Exception {
        JSONObject cpu = new JSONObject();
        String soc = "";
        if (Build.VERSION.SDK_INT >= 31) {
            soc = Build.SOC_MODEL;
        }
        if (soc == null || soc.isEmpty() || "unknown".equalsIgnoreCase(soc)) {
            soc = readCpuInfoHardware();
        }
        if (soc.isEmpty()) {
            soc = Build.HARDWARE + " (" + Build.BOARD + ")";
        }
        cpu.put("soc", soc);
        cpu.put("abi", Build.SUPPORTED_ABIS.length > 0 ? Build.SUPPORTED_ABIS[0] : "arm64-v8a");

        int count = Math.max(1, Runtime.getRuntime().availableProcessors());
        File cpuDir = new File("/sys/devices/system/cpu");
        int detected = 0;
        while (new File(cpuDir, "cpu" + detected).isDirectory() && detected < 32) {
            detected++;
        }
        if (detected > 0) count = detected;
        cpu.put("coreCount", count);

        long maxFreqAll = 0;
        long[] maxFreqs = new long[count];
        long[] curFreqs = new long[count];
        long[] minFreqs = new long[count];
        boolean[] online = new boolean[count];
        String[] governors = new String[count];

        for (int i = 0; i < count; i++) {
            String base = "/sys/devices/system/cpu/cpu" + i;
            online[i] = i == 0 || readLong(base + "/online", 1) != 0;
            maxFreqs[i] = readLong(base + "/cpufreq/cpuinfo_max_freq", 0);
            minFreqs[i] = readLong(base + "/cpufreq/cpuinfo_min_freq", 0);
            curFreqs[i] = online[i] ? readLong(base + "/cpufreq/scaling_cur_freq", 0) : 0;
            governors[i] = readFirstLine(base + "/cpufreq/scaling_governor");
            if (maxFreqs[i] > maxFreqAll) maxFreqAll = maxFreqs[i];
        }

        JSONArray cores = new JSONArray();
        StringBuilder bigMask = new StringBuilder();
        int bigSumMhz = 0, bigCnt = 0;
        int littleSumMhz = 0, littleCnt = 0;
        for (int i = 0; i < count; i++) {
            boolean isBig = maxFreqAll > 0 && (maxFreqs[i] * 10 >= maxFreqAll * 7);
            if (isBig) {
                if (bigMask.length() > 0) bigMask.append(",");
                bigMask.append(i);
                if (curFreqs[i] > 0) {
                    bigSumMhz += (int) (curFreqs[i] / 1000);
                    bigCnt++;
                }
            } else {
                if (curFreqs[i] > 0) {
                    littleSumMhz += (int) (curFreqs[i] / 1000);
                    littleCnt++;
                }
            }
            JSONObject c = new JSONObject();
            c.put("id", i);
            c.put("online", online[i]);
            c.put("curMhz", curFreqs[i] > 0 ? curFreqs[i] / 1000 : 0);
            c.put("minMhz", minFreqs[i] > 0 ? minFreqs[i] / 1000 : 0);
            c.put("maxMhz", maxFreqs[i] > 0 ? maxFreqs[i] / 1000 : 0);
            c.put("cluster", isBig ? "BIG" : "LITTLE");
            c.put("governor", governors[i]);
            cores.put(c);
        }

        cpu.put("cores", cores);
        cpu.put("bigCoreMask", bigMask.toString());
        cpu.put("maxClockMhz", maxFreqAll > 0 ? maxFreqAll / 1000 : 0);
        cpu.put("bigAvgMhz", bigCnt > 0 ? bigSumMhz / bigCnt : 0);
        cpu.put("littleAvgMhz", littleCnt > 0 ? littleSumMhz / littleCnt : 0);
        cpu.put("usagePercent", sampleCpuUsage());

        JSONArray temps = new JSONArray();
        double maxTemp = -1;
        File thermalDir = new File("/sys/class/thermal");
        File[] zones = thermalDir.listFiles((dir, name) -> name.startsWith("thermal_zone"));
        if (zones != null) {
            for (File z : zones) {
                String type = readFirstLine(new File(z, "type").getAbsolutePath());
                long raw = readLong(new File(z, "temp").getAbsolutePath(), Long.MIN_VALUE);
                if (raw == Long.MIN_VALUE) continue;
                double celsius = raw > 1000 ? raw / 1000.0 : (raw > 200 ? raw / 10.0 : raw);
                if (celsius < 5.0 || celsius > 120.0) continue;
                String lower = type.toLowerCase(Locale.ROOT);
                if (lower.contains("cpu") || lower.contains("gpu") || lower.contains("soc")
                        || lower.contains("tsens") || lower.contains("skin") || temps.length() < 6) {
                    JSONObject t = new JSONObject();
                    t.put("name", type.isEmpty() ? z.getName() : type);
                    t.put("celsius", Math.round(celsius * 10.0) / 10.0);
                    temps.put(t);
                    if ((lower.contains("cpu") || lower.contains("soc") || lower.contains("tsens"))
                            && celsius > maxTemp) {
                        maxTemp = celsius;
                    } else if (maxTemp < 0 && celsius > maxTemp) {
                        maxTemp = celsius;
                    }
                }
                if (temps.length() >= 8) break;
            }
        }
        cpu.put("temps", temps);
        cpu.put("maxTempC", maxTemp > 0 ? Math.round(maxTemp * 10.0) / 10.0 : -1);
        return cpu;
    }

    private static JSONObject collectMemory(Context context) throws Exception {
        JSONObject mem = new JSONObject();
        ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        if (am != null) {
            am.getMemoryInfo(mi);
        }
        long totalMb = mi.totalMem / (1024 * 1024);
        long availMb = mi.availMem / (1024 * 1024);
        mem.put("totalMb", totalMb);
        mem.put("availMb", availMb);
        mem.put("usedMb", Math.max(0, totalMb - availMb));
        mem.put("lowMemory", mi.lowMemory);

        File storage = Environment.getExternalStorageDirectory();
        mem.put("storageFreeGb", Math.round((storage.getUsableSpace() / (1024.0 * 1024.0 * 1024.0)) * 10.0) / 10.0);
        mem.put("storageTotalGb", Math.round((storage.getTotalSpace() / (1024.0 * 1024.0 * 1024.0)) * 10.0) / 10.0);
        return mem;
    }

    private static JSONObject collectGpu(Context context) throws Exception {
        JSONObject vk = Diagnostics.gpu(context);
        JSONObject gpu = new JSONObject(vk.toString());
        GpuDrivers.Driver drv = GpuDrivers.selected(context);
        gpu.put("selectedDriver", drv == null ? "Системный" : drv.name);
        gpu.put("selectedDriverId", drv == null ? "" : drv.id);

        long gpuClk = readLong("/sys/class/kgsl/kgsl-3d0/gpuclk", -1);
        long gpuMaxClk = readLong("/sys/class/kgsl/kgsl-3d0/max_gpuclk", -1);
        int gpuBusy = parsePercent(readFirstLine("/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage"));
        long gpuTempRaw = readLong("/sys/class/kgsl/kgsl-3d0/temp", Long.MIN_VALUE);
        double gpuTempC = gpuTempRaw == Long.MIN_VALUE ? -1
                : (gpuTempRaw > 1000 ? gpuTempRaw / 1000.0 : gpuTempRaw);

        gpu.put("clockMhz", gpuClk > 0 ? gpuClk / 1_000_000L : -1);
        gpu.put("maxClockMhz", gpuMaxClk > 0 ? gpuMaxClk / 1_000_000L : -1);
        gpu.put("busyPercent", gpuBusy);
        gpu.put("tempC", gpuTempC > 0 && gpuTempC < 120 ? Math.round(gpuTempC * 10.0) / 10.0 : -1);
        return gpu;
    }

    private static synchronized int sampleCpuUsage() {
        String line = readFirstLine("/proc/stat");
        if (line.startsWith("cpu ")) {
            String[] parts = line.trim().split("\\s+");
            if (parts.length >= 5) {
                try {
                    long user = Long.parseLong(parts[1]);
                    long nice = Long.parseLong(parts[2]);
                    long sys = Long.parseLong(parts[3]);
                    long idle = Long.parseLong(parts[4]);
                    long iowait = parts.length > 5 ? Long.parseLong(parts[5]) : 0;
                    long irq = parts.length > 6 ? Long.parseLong(parts[6]) : 0;
                    long softirq = parts.length > 7 ? Long.parseLong(parts[7]) : 0;
                    long total = user + nice + sys + idle + iowait + irq + softirq;
                    long idleAll = idle + iowait;
                    int pct = -1;
                    if (prevTotalCpu > 0 && total > prevTotalCpu) {
                        long dTotal = total - prevTotalCpu;
                        long dIdle = idleAll - prevIdleCpu;
                        pct = (int) Math.max(0, Math.min(100, Math.round(((dTotal - dIdle) * 100.0) / dTotal)));
                    }
                    prevTotalCpu = total;
                    prevIdleCpu = idleAll;
                    if (pct >= 0) return pct;
                } catch (NumberFormatException ignored) {
                }
            }
        }
        // Fallback for Android 8–16 where /proc/stat is blocked by SELinux: process CPU %
        long nowWall = System.currentTimeMillis();
        long nowProc = android.os.Process.getElapsedCpuTime();
        int pct = -1;
        if (prevWallMs > 0 && nowWall > prevWallMs && nowProc >= prevProcCpuMs) {
            int cores = Math.max(1, Runtime.getRuntime().availableProcessors());
            double dWall = (nowWall - prevWallMs) * (double) cores;
            double dCpu = (nowProc - prevProcCpuMs);
            pct = (int) Math.max(0, Math.min(100, Math.round((dCpu * 100.0) / dWall)));
        }
        prevWallMs = nowWall;
        prevProcCpuMs = nowProc;
        return pct;
    }

    private static String readCpuInfoHardware() {
        try (BufferedReader br = new BufferedReader(new FileReader("/proc/cpuinfo"))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (line.startsWith("Hardware") || line.startsWith("model name")) {
                    int idx = line.indexOf(':');
                    if (idx >= 0) return line.substring(idx + 1).trim();
                }
            }
        } catch (Exception ignored) {
        }
        return "";
    }

    private static int parsePercent(String raw) {
        if (raw == null || raw.isEmpty()) return -1;
        String digits = raw.replaceAll("[^0-9]", "");
        if (digits.isEmpty()) return -1;
        try {
            return Integer.parseInt(digits);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static long readLong(String path, long fallback) {
        String s = readFirstLine(path);
        if (s.isEmpty()) return fallback;
        try {
            return Long.parseLong(s.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static String readFirstLine(String path) {
        try (BufferedReader br = new BufferedReader(new FileReader(path))) {
            String s = br.readLine();
            return s == null ? "" : s.trim();
        } catch (Exception ignored) {
            return "";
        }
    }
}
