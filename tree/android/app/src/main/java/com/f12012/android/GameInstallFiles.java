// SPDX-License-Identifier: GPL-3.0-only
package com.f12012.android;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

/** Directory swap inside this application's own storage. Never touches the source URI. */
final class GameInstallFiles {
    private GameInstallFiles() {}

    static File previous(File target) {
        return new File(target.getParentFile(), "." + target.getName() + ".previous");
    }

    /** Power loss between the two renames: a missing target is restored before startup. */
    static void recover(File target) throws IOException {
        File previous = previous(target);
        if (!target.exists() && previous.isDirectory()) Files.move(previous.toPath(), target.toPath());
    }

    static void commit(File ready, File target) throws IOException {
        if (!ready.isDirectory() || !new File(ready, "default.xex").isFile()) {
            throw new IOException("Во временной папке нет default.xex.");
        }
        // Both children were written in getFilesDir(), so do not fall back to
        // a partial copy that could expose an incomplete install.
        recover(target);
        File previous = previous(target);
        delete(previous);
        boolean moved = target.exists();
        if (moved) Files.move(target.toPath(), previous.toPath());
        try {
            Files.move(ready.toPath(), target.toPath());
        } catch (IOException error) {
            if (moved) {
                try { Files.move(previous.toPath(), target.toPath()); }
                catch (IOException rollback) { error.addSuppressed(rollback); }
            }
            throw error;
        }
        try { delete(previous); } catch (IOException ignored) { /* Valid new install already committed. */ }
    }

    private static void delete(File file) throws IOException {
        if (!file.exists()) return;
        File[] children = file.listFiles();
        if (children != null)
            for (File child : children) delete(child);
        Files.delete(file.toPath());
    }
}
