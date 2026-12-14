package com.f12012.android;

import static org.junit.Assert.*;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.ProviderInfo;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowContentResolver;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34)
public final class SafeInstallTest {
    private static File fakeGame(File at, int marker) throws IOException {
        assertTrue(at.mkdirs());
        Files.write(new File(at, "default.xex").toPath(), new byte[]{(byte) marker});
        return at;
    }

    @Test public void recoverAndSwapNeverTouchesOriginalOnFailedRename() throws Exception {
        File dir = Files.createTempDirectory("game-swap-").toFile();
        File target = fakeGame(new File(dir, "installed"), 1);
        Files.move(target.toPath(), GameInstallFiles.previous(target).toPath());
        GameInstallFiles.recover(target);
        assertEquals(1, Files.readAllBytes(new File(target,"default.xex").toPath())[0]);
        // A ready path nested under the target deliberately disappears when
        // target is moved aside; rollback must put it (and the original) back.
        File impossible = fakeGame(new File(target,"nested"), 2);
        try {
            GameInstallFiles.commit(impossible,target);
            fail("should roll back");
        } catch (IOException expected) {}
        assertEquals(1, Files.readAllBytes(new File(target,"default.xex").toPath())[0]);
        assertFalse(GameInstallFiles.previous(target).exists());
        assertTrue(impossible.exists());
        GameInstallFiles.commit(fakeGame(new File(dir, "sibling"), 3), target);
        assertEquals(3, Files.readAllBytes(new File(target,"default.xex").toPath())[0]);
        assertFalse(GameInstallFiles.previous(target).exists());
    }

    @Test public void unsupportedLocalZipLeavesOriginalFilesAndInstallIntact() throws Exception {
        Context c = RuntimeEnvironment.getApplication();
        File dir = Files.createTempDirectory("local-zip-").toFile();
        File target = fakeGame(new File(dir,"installed"), 1);
        File src = new File(dir,"user-local.zip");
        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(src))) {
            zip.putNextEntry(new ZipEntry("game/default.xex"));
            zip.write(new byte[]{1,2,3});
            zip.closeEntry();
        }
        byte[] zipBytes = Files.readAllBytes(src.toPath());

        ContentProvider p = new ContentProvider() {
            @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
                assertEquals("r", mode);
                return ParcelFileDescriptor.open(src, ParcelFileDescriptor.MODE_READ_ONLY);
            }
            @Override public boolean onCreate() { return true; }
            @Override public String getType(Uri uri) { return "application/zip"; }
            @Override public Cursor query(Uri uri, String[] cols, String sel, String[] args, String order) { return null; }
            @Override public Uri insert(Uri uri, ContentValues cv) { throw new AssertionError("source write"); }
            @Override public int update(Uri uri, ContentValues cv, String sel, String[] args) { throw new AssertionError("source write"); }
            @Override public int delete(Uri uri, String sel, String[] args) { throw new AssertionError("source delete"); }
        };
        ProviderInfo info = new ProviderInfo();
        info.authority = "fixture.zip";
        info.exported = true;
        p.attachInfo(c, info);
        ShadowContentResolver.registerProviderInternal(info.authority,p);
        String[] result = {""};
        GameDownloader.installFromUri(c, Uri.parse("content://fixture.zip/1"), target, new GameDownloader.Listener() {
            @Override public void onProgress(String s, int progress) {}
            @Override public void onSuccess() { fail("unsupported file installed"); }
            @Override public void onError(String s) { result[0] = s; }
        });
        assertTrue(result[0],result[0].contains("не поддерживается"));
        assertArrayEquals(zipBytes, Files.readAllBytes(src.toPath()));
        assertEquals(1, Files.readAllBytes(new File(target,"default.xex").toPath())[0]);
        assertFalse(GameInstallFiles.previous(target).exists());
        assertFalse(new File(dir,".f1_2012_staging").exists());
    }
}
