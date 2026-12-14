// SPDX-License-Identifier: GPL-3.0-only
package com.f12012.android;

import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Process;
import android.system.Os;
import java.io.*;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Installs only byte-identical, local libraries from the specified official release APK. */
final class TrustedRuntime {
    private static final String SUBDIR = "verified-f12012-alpha14";
    private static final Set<String> LOADED = new HashSet<>();
    private static final String[] GAME_ORDER = {
        "libc++_shared.so", "libSDL3.so", "librex_android_gpu_driver.so", "librexruntime.so",
        "librexgpu-xenos.so", "libmain.so",
    };

    private TrustedRuntime() {}

    static boolean supported() {
        return Process.is64Bit() && Arrays.asList(Build.SUPPORTED_ABIS).contains("arm64-v8a");
    }

    private static File directory(Context c) {
        return new File(c.getNoBackupFilesDir(), SUBDIR);
    }

    private static File installedDonor(Context c) throws IOException {
        // Only the OS-provided base APK for this one package is considered.
        // Never load using another package's class loader or trust its package name alone.
        try {
            String source = c.getPackageManager().getApplicationInfo("com.f12012.android", 0).sourceDir;
            File apk = new File(source);
            if (apk.isFile() && apk.canRead() &&
                    apk.length() == TrustedRuntimeManifest.APK_SIZE) return apk;
        } catch (android.content.pm.PackageManager.NameNotFoundException | RuntimeException ignored) { }
        throw new IOException("Оригинальный v0.5.14-alpha не найден. Выберите локальный APK.");
    }

    static boolean hasDonor(Context c) {
        try { installedDonor(c); return true; }
        catch (IOException ignored) { return false; }
    }

    static synchronized void installFromInstalled(Context c) throws IOException {
        installFrom(c, null, installedDonor(c));
    }

    private static File bundledRenderer(Context c) {
        return new File(c.getApplicationInfo().nativeLibraryDir, TrustedRuntimeManifest.RENDERER.name);
    }

    private static boolean packagedCorrectly(File f) {
        // PackageManager can install native libraries with owner/system mode 0755.
        // They are not app-writable. Authentication is by exact digest before load.
        return f.isFile() && !Files.isSymbolicLink(f.toPath()) &&
                f.length() == TrustedRuntimeManifest.RENDERER.bytes;
    }

    private static File library(File folder, TrustedRuntimeManifest.Entry e) {
        return new File(folder, e.name);
    }

    private static boolean regularReadOnly(File lib, long bytes) {
        try {
            return !Files.isSymbolicLink(lib.toPath()) && lib.isFile() && lib.length() == bytes
                    && (Os.stat(lib.getAbsolutePath()).st_mode & 0222) == 0;
        } catch (Exception error) {
            return false;
        }
    }

    // Cheap UI check; bytes are checked again immediately before System.load.
    static boolean isInstalled(Context c) {
        File dir = directory(c);
        if (!dir.isDirectory() || Files.isSymbolicLink(dir.toPath()) ||
                !packagedCorrectly(bundledRenderer(c))) return false;
        for (TrustedRuntimeManifest.Entry e : TrustedRuntimeManifest.LIBRARIES) {
            if (!regularReadOnly(library(dir, e), e.bytes)) return false;
        }
        return true;
    }

    static synchronized void install(Context c, Uri uri) throws IOException {
        if (uri == null || !"content".equals(uri.getScheme()))
            throw new IOException("Выберите локальный APK через системное окно.");
        installFrom(c, uri, null);
    }

    private static void installFrom(Context c, Uri uri, File osInstalled) throws IOException {
        if (!supported()) throw new IOException("Требуется 64-битный Android на ARM64.");
        verified(c, TrustedRuntimeManifest.RENDERER.name);
        if (isInstalled(c)) {
            try {
                for (TrustedRuntimeManifest.Entry entry : TrustedRuntimeManifest.LIBRARIES) verified(c, entry.name);
                return;
            } catch (IOException damaged) {
                // A requested re-import can repair on-disk corruption before any library was loaded.
            }
        }
        if (!LOADED.isEmpty()) throw new IOException("Закройте Paddock и откройте его заново перед импортом.");
        File parent = c.getNoBackupFilesDir();
        File temp = Files.createTempDirectory(parent.toPath(), ".runtime-").toFile();
        File candidate = new File(temp, "candidate.apk");
        File output = new File(temp, "verified");
        try {
            try (InputStream in = osInstalled == null ? c.getContentResolver().openInputStream(uri)
                                                      : new FileInputStream(osInstalled)) {
                if (in == null) throw new IOException("Не удалось открыть выбранный APK.");
                copyVerified(in, candidate, TrustedRuntimeManifest.APK_SIZE,
                        TrustedRuntimeManifest.APK_SHA256, false, "Не тот APK. Нужен оригинальный v0.5.14-alpha.");
            }
            if (!output.mkdir()) throw new IOException("Не удалось подготовить каталог.");
            // Never use ZIP entry names as output paths. Match the fully pinned APK first.
            try (ZipFile zip = new ZipFile(candidate)) {
                for (TrustedRuntimeManifest.Entry entry : TrustedRuntimeManifest.LIBRARIES) {
                    ZipEntry archived = zip.getEntry(TrustedRuntimeManifest.PREFIX + entry.name);
                    if (archived == null || archived.isDirectory() || archived.getSize() != entry.bytes) {
                        throw new IOException("В APK нет ожидаемого модуля: " + entry.name);
                    }
                    try (InputStream in = zip.getInputStream(archived)) {
                        copyVerified(in, library(output, entry), entry.bytes, entry.hash, true,
                                "Проверка ARM64-модуля не прошла: " + entry.name);
                    }
                }
            }
            File dest = directory(c);
            // Same-process installer is single-threaded; other processes never replace this version.
            deleteTree(dest);
            Files.move(output.toPath(), dest.toPath());
        } finally {
            deleteTree(temp);
        }
    }

    static void copyVerified(InputStream input, File out, long length, String hash,
                             boolean readOnly, String failure) throws IOException {
        MessageDigest digest = digest();
        long total = 0;
        try (FileOutputStream fd = new FileOutputStream(out)) {
            // Write via this already-open descriptor after the permissions are set.
            if (readOnly && !out.setReadOnly()) throw new IOException("Не удалось защитить файл от записи.");
            byte[] buffer = new byte[256 * 1024];
            for (int n; (n = input.read(buffer)) != -1;) {
                total += n;
                if (total > length) throw new IOException(failure);
                digest.update(buffer, 0, n);
                fd.write(buffer, 0, n);
            }
            if (total != length || !hash.equals(hex(digest.digest()))) throw new IOException(failure);
            fd.getFD().sync();
        }
    }

    private static MessageDigest digest() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    private static String hex(byte[] bytes) {
        final String digits = "0123456789abcdef";
        StringBuilder b = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) b.append(digits.charAt((value >>> 4) & 15)).append(digits.charAt(value & 15));
        return b.toString();
    }

    static File verified(Context c, String name) throws IOException {
        if (!supported()) throw new IOException("Требуется ARM64 Android.");
        File dir = directory(c);
        if (name.equals(TrustedRuntimeManifest.RENDERER.name)) {
            File renderer = bundledRenderer(c);
            if (!packagedCorrectly(renderer))
                throw new IOException("Нет встроенного модуля RenderFix 2. Переустановите приложение.");
            return checkedDigest(renderer, TrustedRuntimeManifest.RENDERER);
        }
        if (Files.isSymbolicLink(dir.toPath())) throw new IOException("Некорректный каталог модуля.");
        for (TrustedRuntimeManifest.Entry e : TrustedRuntimeManifest.LIBRARIES) {
            if (!e.name.equals(name)) continue;
            File checked = library(dir, e);
            if (!regularReadOnly(checked, e.bytes)) throw new IOException("Модуль не установлен или повреждён: " + name);
            return checkedDigest(checked, e);
        }
        throw new IOException("Неизвестный модуль.");
    }

    private static File checkedDigest(File checked, TrustedRuntimeManifest.Entry e) throws IOException {
        MessageDigest digest = digest();
        try (InputStream in = new FileInputStream(checked)) {
            byte[] buffer = new byte[256 * 1024];
            for (int n; (n = in.read(buffer)) != -1;) digest.update(buffer, 0, n);
        }
        if (!e.hash.equals(hex(digest.digest()))) throw new IOException("Хеш модуля не совпал: " + e.name);
        return checked.getCanonicalFile();
    }

    static synchronized void loadGame(Context c) {
        for (String name : GAME_ORDER) load(c, name);
    }

    static synchronized void loadIso(Context c) {
        load(c, "libc++_shared.so");
        load(c, "libxiso_extract.so");
    }

    static synchronized void loadProbe(Context c) {
        load(c, "libc++_shared.so");
        load(c, "librex_android_gpu_driver.so");
        load(c, "libnfsmw_diagnostics.so");
    }

    static String mainPath(Context c) {
        return new File(directory(c), "libmain.so").getAbsolutePath();
    }

    private static synchronized void load(Context c, String name) {
        if (LOADED.contains(name)) return;
        try {
            System.load(verified(c, name).getAbsolutePath());
            LOADED.add(name);
        } catch (IOException unverified) {
            throw new IllegalStateException(unverified.getMessage(), unverified);
        }
    }

    private static void deleteTree(File f) {
        File[] children = Files.isSymbolicLink(f.toPath()) ? null : f.listFiles();
        if (children != null) for (File child : children) deleteTree(child);
        f.delete();
    }
}
