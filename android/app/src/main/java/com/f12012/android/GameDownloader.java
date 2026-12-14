package com.f12012.android;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry;
import org.apache.commons.compress.archivers.sevenz.SevenZFile;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Verified local archive importer. Name retained for the XISO JNI entry point. */
final class GameDownloader {
    private static native int nativeExtractXiso(String isoPath, String outDir);
    private static final int IO_BUFFER_SIZE = 262144;

    interface Listener {
        void onProgress(String statusText, int percent);
        void onSuccess();
        void onError(String message);
    }

    private GameDownloader() {}

    static void cleanupTempFiles(File targetDir) {
        if (targetDir == null) return;
        File parent = targetDir.getParentFile();
        if (parent == null) return;
        new File(parent, ".f1_2012_local.tmp").delete();
        deleteRecursively(new File(parent, ".f1_2012_staging"));
    }

    static void installFromUri(Context ctx, Uri uri, File targetDir, Listener listener) {
        File parent = targetDir.getParentFile();
        if (parent == null) {
            listener.onError("Некорректный путь к папке игры.");
            return;
        }
        File staging = new File(parent, ".f1_2012_staging");
        try {
            cleanupTempFiles(targetDir);
            String name = queryDisplayName(ctx, uri);
            listener.onProgress("Открытие " + name + "...", 0);

            try (ParcelFileDescriptor pfd = ctx.getContentResolver().openFileDescriptor(uri, "r")) {
                if (pfd == null) throw new IOException("Не удалось открыть выбранный файл.");
                try (FileInputStream input = new FileInputStream(pfd.getFileDescriptor())) {
                    if (!seekable(input)) {
                        // Some SAF providers return a pipe, not a local random-access descriptor.
                        // Stage its bytes once before asking ZIP/7Z/ISO readers to seek.
                        File local = new File(parent, ".f1_2012_local.tmp");
                        try {
                            listener.onProgress("Подготовка локальной копии архива…", 0);
                            try (OutputStream out = new FileOutputStream(local)) {
                                byte[] buffer = new byte[IO_BUFFER_SIZE];
                                for (int n; (n = input.read(buffer)) != -1;) out.write(buffer, 0, n);
                            }
                            extractFileAndInstall(ctx, local, staging, targetDir, listener);
                        } finally {
                            local.delete();
                        }
                    } else {
                        byte[] sig = readSignature(input);
                        if (isZipSig(sig)) {
                            stagingTarget(staging);
                            unzipStream(input, staging, pfd.getStatSize(), listener);
                            finalizeFromStaging(ctx, staging, targetDir, listener);
                        } else if (isSevenZipSig(sig)) {
                            stagingTarget(staging);
                            try (SevenZFile sevenZ = SevenZFile.builder()
                                    .setSeekableByteChannel(input.getChannel()).get()) {
                                un7zip(sevenZ, staging, listener);
                            }
                            finalizeFromStaging(ctx, staging, targetDir, listener);
                        } else {
                            String fdPath = "/proc/self/fd/" + pfd.getFd();
                            File iso = java.nio.file.Files.createTempDirectory(stagingTarget(staging), "xiso-").toFile();
                            runXisoWithProgress(ctx, fdPath, iso, listener);
                            commitGame(ctx, findGameRoot(iso), targetDir);
                        }
                    }
                }
            }
            listener.onSuccess();
        } catch (Exception e) {
            listener.onError(e.getMessage() != null ? e.getMessage() : e.toString());
        } finally {
            deleteRecursively(staging);
        }
    }

    private static void extractFileAndInstall(Context ctx, File sourceFile, File staging, File targetDir, Listener listener) throws IOException {
        deleteRecursively(staging);
        if (!staging.mkdirs() && !staging.isDirectory()) {
            throw new IOException("Не удалось создать временную папку распаковки.");
        }

        if (isZip(sourceFile)) {
            try (FileInputStream fis = new FileInputStream(sourceFile)) {
                unzipStream(fis, staging, sourceFile.length(), listener);
            }
            finalizeFromStaging(ctx, staging, targetDir, listener);
        } else if (isSevenZip(sourceFile)) {
            try (SevenZFile sevenZ = SevenZFile.builder().setFile(sourceFile).get()) {
                un7zip(sevenZ, staging, listener);
            }
            finalizeFromStaging(ctx, staging, targetDir, listener);
        } else {
            File iso = java.nio.file.Files.createTempDirectory(stagingTarget(staging), "xiso-").toFile();
            runXisoWithProgress(ctx, sourceFile.getAbsolutePath(), iso, listener);
            commitGame(ctx, findGameRoot(iso), targetDir);
        }
        sourceFile.delete();
    }

    private static java.nio.file.Path stagingTarget(File staging) throws IOException {
        if (!staging.mkdirs() && !staging.isDirectory()) {
            throw new IOException("Не удалось создать временную папку.");
        }
        return staging.toPath();
    }

    private static void finalizeFromStaging(Context ctx, File staging, File targetDir, Listener listener) throws IOException {
        File resolvedRoot = findGameRoot(staging);
        if (resolvedRoot != null) {
            commitGame(ctx, resolvedRoot, targetDir);
            return;
        }
        File isoFile = findLargestByExtension(staging, ".iso");
        if (isoFile == null) throw new IOException("В архиве нет default.xex или образа ISO.");
        File iso = java.nio.file.Files.createTempDirectory(stagingTarget(staging), "xiso-").toFile();
        runXisoWithProgress(ctx, isoFile.getAbsolutePath(), iso, listener);
        commitGame(ctx, findGameRoot(iso), targetDir);
    }

    static void requireSupportedGame(Context ctx, File root) throws IOException {
        GameEdition edition = root == null ? null : GameEdition.of(ctx, root);
        if (edition == null || !edition.supported()) {
            throw new IOException("Этот default.xex не поддерживается. Подходящие издания: " + GameEdition.compiledNames());
        }
    }

    private static void commitGame(Context ctx, File root, File targetDir) throws IOException {
        requireSupportedGame(ctx, root);
        GameInstallFiles.commit(root, targetDir);
    }

    private static void runXisoWithProgress(Context ctx, String isoPath, File outDir, Listener listener) throws IOException {
        AtomicBoolean running = new AtomicBoolean(true);
        Thread monitor = new Thread(() -> {
            while (running.get()) {
                long bytes = dirSize(outDir);
                int pct = (int) Math.min(98, (bytes * 100L) / (6300L * 1024L * 1024L));
                listener.onProgress(String.format(Locale.US, "Распаковка ISO: %.1f МБ (%d%%)",
                        bytes / 1048576.0, pct), pct);
                try {
                    Thread.sleep(400);
                } catch (InterruptedException ignored) {
                    break;
                }
            }
        }, "xiso-progress");
        monitor.start();
        int rc;
        try {
            TrustedRuntime.loadIso(ctx);
            rc = nativeExtractXiso(isoPath, outDir.getAbsolutePath());
        } catch (LinkageError | IllegalStateException error) {
            throw new IOException("Для ISO сначала импортируйте оригинальный APK. Можно также выбрать папку игры или ZIP/7Z.", error);
        } finally {
            running.set(false);
            monitor.interrupt();
        }
        if (rc != 0) {
            throw new IOException("Ошибка распаковки Xbox 360 ISO (код " + rc + ").");
        }
    }

    private static boolean seekable(FileInputStream in) {
        try {
            in.getChannel().position(0);
            return true;
        } catch (IOException ignored) {
            return false;
        }
    }

    private static byte[] readSignature(FileInputStream in) throws IOException {
        byte[] sig = new byte[4];
        int offset = 0;
        while (offset < sig.length) {
            int read = in.read(sig, offset, sig.length - offset);
            if (read < 0) break;
            offset += read;
        }
        in.getChannel().position(0);
        return offset == sig.length ? sig : new byte[4];
    }

    private static boolean isZipSig(byte[] sig) {
        return sig.length >= 2 && sig[0] == 0x50 && sig[1] == 0x4B;
    }

    private static boolean isSevenZipSig(byte[] sig) {
        return sig.length >= 4 && sig[0] == 0x37 && sig[1] == 0x7A && sig[2] == (byte) 0xBC && sig[3] == (byte) 0xAF;
    }

    private static boolean isZip(File f) {
        byte[] sig = new byte[4];
        try (FileInputStream in = new FileInputStream(f)) {
            return in.read(sig) == 4 && isZipSig(sig);
        } catch (IOException e) {
            return false;
        }
    }

    private static boolean isSevenZip(File f) {
        byte[] sig = new byte[4];
        try (FileInputStream in = new FileInputStream(f)) {
            return in.read(sig) == 4 && isSevenZipSig(sig);
        } catch (IOException e) {
            return false;
        }
    }

    private static void unzipStream(InputStream rawIn, File destDir, long archiveBytes, Listener listener) throws IOException {
        String canonicalDest = destDir.getCanonicalPath() + File.separator;
        byte[] buf = new byte[65536];
        long written = 0;
        long lastReport = 0;
        try (ZipInputStream zis = new ZipInputStream(new BufferedInputStream(rawIn, 65536))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                File outFile = new File(destDir, entry.getName());
                String canonicalOut = outFile.getCanonicalPath();
                if (!canonicalOut.startsWith(canonicalDest)) {
                    throw new IOException("Небезопасный путь в архиве: " + entry.getName());
                }
                if (entry.isDirectory()) {
                    outFile.mkdirs();
                } else {
                    File p = outFile.getParentFile();
                    if (p != null) p.mkdirs();
                    try (BufferedOutputStream bos = new BufferedOutputStream(new FileOutputStream(outFile))) {
                        int n;
                        while ((n = zis.read(buf)) != -1) {
                            bos.write(buf, 0, n);
                            written += n;
                            long now = System.currentTimeMillis();
                            if (now - lastReport >= 250) {
                                lastReport = now;
                                int pct = archiveBytes > 0 ? (int) Math.min(99, (written * 100L) / archiveBytes) : 50;
                                listener.onProgress(String.format(Locale.US, "Распаковка ZIP: %.1f МБ (%d%%)",
                                        written / 1048576.0, pct), pct);
                            }
                        }
                    }
                }
                zis.closeEntry();
            }
        }
    }

    private static void un7zip(SevenZFile sevenZFile, File destDir, Listener listener) throws IOException {
        String canonicalDest = destDir.getCanonicalPath() + File.separator;
        byte[] buf = new byte[65536];
        long totalUnpacked = 0;
        for (SevenZArchiveEntry e : sevenZFile.getEntries()) {
            if (!e.isDirectory() && e.getSize() > 0) totalUnpacked += e.getSize();
        }
        long done = 0;
        long lastReport = 0;
        SevenZArchiveEntry entry;
        while ((entry = sevenZFile.getNextEntry()) != null) {
            File outFile = new File(destDir, entry.getName());
            String canonicalOut = outFile.getCanonicalPath();
            if (!canonicalOut.startsWith(canonicalDest)) {
                throw new IOException("Небезопасный путь в архиве: " + entry.getName());
            }
            if (entry.isDirectory()) {
                outFile.mkdirs();
            } else {
                File p = outFile.getParentFile();
                if (p != null) p.mkdirs();
                try (BufferedOutputStream bos = new BufferedOutputStream(new FileOutputStream(outFile))) {
                    int n;
                    while ((n = sevenZFile.read(buf)) > 0) {
                        bos.write(buf, 0, n);
                        done += n;
                        long now = System.currentTimeMillis();
                        if (now - lastReport >= 250) {
                            lastReport = now;
                            if (totalUnpacked > 0) {
                                int pct = (int) Math.min(99, (done * 100L) / totalUnpacked);
                                listener.onProgress(String.format(Locale.US, "Распаковка .7z: %.1f / %.1f МБ (%d%%)",
                                        done / 1048576.0, totalUnpacked / 1048576.0, pct), pct);
                            } else {
                                listener.onProgress(String.format(Locale.US, "Распаковка .7z: %.1f МБ",
                                        done / 1048576.0), 50);
                            }
                        }
                    }
                }
            }
        }
    }

    private static long dirSize(File dir) {
        long sum = 0;
        File[] list = dir.listFiles();
        if (list == null) return 0;
        for (File f : list) {
            sum += f.isDirectory() ? dirSize(f) : f.length();
        }
        return sum;
    }

    private static File findGameRoot(File dir) {
        File[] list = dir.listFiles();
        if (list == null) return null;
        for (File f : list) {
            if (f.isFile() && f.getName().equalsIgnoreCase("default.xex")) {
                return dir;
            }
        }
        for (File c : list) {
            if (c.isDirectory()) {
                File nested = findGameRoot(c);
                if (nested != null) return nested;
            }
        }
        return null;
    }

    private static File findLargestByExtension(File dir, String ext) {
        File best = null;
        File[] list = dir.listFiles();
        if (list == null) return null;
        for (File f : list) {
            if (f.isFile() && f.getName().toLowerCase(Locale.US).endsWith(ext)) {
                if (best == null || f.length() > best.length()) {
                    best = f;
                }
            } else if (f.isDirectory()) {
                File nested = findLargestByExtension(f, ext);
                if (nested != null && (best == null || nested.length() > best.length())) {
                    best = nested;
                }
            }
        }
        return best;
    }

    private static String queryDisplayName(Context ctx, Uri uri) {
        try (Cursor c = ctx.getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) {
                    String name = c.getString(idx);
                    if (name != null && !name.isEmpty()) return name;
                }
            }
        } catch (Exception ignored) {}
        return "архива";
    }

    private static void deleteRecursively(File f) {
        if (f == null || !f.exists()) return;
        File[] list = f.listFiles();
        if (list != null) {
            for (File c : list) deleteRecursively(c);
        }
        f.delete();
    }
}
