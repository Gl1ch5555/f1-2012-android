// SPDX-License-Identifier: GPL-3.0-only
package com.f12012.android;

/** Pin to the released asset for v0.5.14-alpha. These hashes do not include any code bytes. */
final class TrustedRuntimeManifest {
    static final long APK_SIZE = 39463108L;
    static final String APK_SHA256 = "1f99d130d0e86bd3fa9b4a37002f3958eac72e6cb079c52fa54f96785c3412b7";
    static final String PREFIX = "lib/arm64-v8a/";
    static final class Entry {
        final String name, hash;
        final long bytes;
        Entry(String name, long bytes, String hash) {
            this.name=name; this.bytes=bytes; this.hash=hash;
        }
    }
    // The donor NEVER supplies the renderer. It must come from this signed APK.
    static final Entry RENDERER = new Entry("librexgpu-xenos.so", BuildConfig.RENDERER_BYTES,
            BuildConfig.RENDERER_SHA256);
    static final Entry[] LIBRARIES = {
        new Entry("libc++_shared.so", 1253544L, "cd61762848882a16c8244c964a6f396c0caa0b440588a210ce9cc4ab0e6d9f0c"),
        new Entry("libSDL3.so", 1831416L, "52feae6af34de043281e09cebf6306a71e35a457884eb8f8529db9bf99866c3c"),
        new Entry("librex_android_gpu_driver.so", 36696L, "d4cc736f90a56e5acf5242e457bbd65d48f3842e0d25dcebce0517add09fd3c4"),
        new Entry("librexruntime.so", 8791648L, "ed9e133d8d29f1fc3ef6ac6be3df28f8fdca7a7a59c57d10492ee18917c9a93f"),
        new Entry("libmain.so", 71403680L, "36c7672a5e7e5fb90fb7707176efe21ee387aff98e12904d76709cf87aed02a0"),
        new Entry("libnfsmw_diagnostics.so", 52848L, "8a44fe5db773f83ce446ac9d100b5a606b65bf4d5304470b43907c4b6a0915e2"),
        new Entry("libxiso_extract.so", 35880L, "3d91711e7988f583c5dc3b1546f333b099f4ca28520b9240b3bcedf7fa55a3c9"),
    };

    private TrustedRuntimeManifest() {}
}
