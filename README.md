# F1 2012 • Paddock RenderFix 3

Experimental offline Android launcher and ARM64 Vulkan plug-in for an existing compatible owner-supplied runtime and game copy. **Not a standalone game, OpenGL ES port, or verified hardware fix.** The APK contains no game files, game download address, private diagnostics or publishing credentials.

- Separate app: `com.f12012.android.paddock.renderfix3`, version `0.5.14-renderfix.3` (9), ARM64 Android 8+. This uses a separate signing identity. Do not remove the original or RenderFix 2 to install it.
- APK SHA-256 `fa918336e795cb34103d2fd6fb5ea057a6e5eef2c509668ba6fd793a70fcb47c`.
- GPU plug-in SHA-256 `b82fcef8ff3e8fb05b2ae40cff36c71cbc3fb69fb6a2536316de13e6a4c4c6b6`.
- Signing certificate SHA-256 `805bb3cf9c6253b0356ad13660a7f1aff465d8337563d6b5ada4b70eade83650`.

## Install and launch

1. Open **F1 2012 • RenderFix 3** after installation. Keep your existing app and saves.
2. Select **Взять из установленной F1** if the system shows the original app. Otherwise, **Выбрать оригинальный APK** takes your local, byte-identical v0.5.14-alpha `app-release.apk` (39,463,108 bytes, SHA-256 `1f99d130d0e86bd3fa9b4a37002f3958eac72e6cb079c52fa54f96785c3412b7`). Neither choice overwrites the original: it extracts and verifies only seven runtime libraries, without using the original rendering plug-in.
3. **Импорт папки** or **Открыть архив / ISO** imports your own local compatible game data. Android does not expose other applications' private data directories, so saves are not automatically migrated. Select your already available compatible copy instead of downloading it again.
4. **Играть**, then **START**. Default: **Графика → Подача кадра → Растр**, FIFO. You can compare **Compute** and **Без LUT** from the same settings. The choice takes effect on the next game launch; files and saves do not change. The plug-in logs `Paddock RenderFix 3: Vulkan Xenos plugin active` and the selected output path.

## Changes since RenderFix 2

- **Raster** applies the original guest LUT in a Vulkan graphics pass. Unlike the old compute output path, this writes to a color attachment, not through a Vulkan storage-image shader. Both routes use the same Xenos → Vulkan renderer for 3D geometry. The device's unsupported Fragment Shader Interlock path is not a requirement, and the GLES UI in the upstream SDK is not a GLES renderer for the guest.
- **Compute** uses the former shader path (and optional FXAA). **Raw** is a separate fragment pipeline that bypasses the display lookup table but preserves source channel order and active dimensions. It is for diagnosing colour, not automatically fixing the game's own bloom. If the optional raw pipeline is unavailable, the build logs that it falls back to raster gamma instead.
- FIFO by default. Mailbox is available only if supported by the driver. This WSI setting is separate from the guest-side VSync option. IMMEDIATE and FIFO_RELAXED are disabled to avoid tearing pathways. No claim is made about game FPS.
- Explicit layout and access transitions when the last output image is reused. Keep the last valid image when a swap refresh or submission fails; never promote the writable image to the presenter mailbox after `EndSubmission(true)` failed. A missing source texture closes its frame without presenting that image. Correct stage/access flags on a new texture/geometry scratch-buffer allocation.
- Inherited R2 fixes: deferred first-use draws, preserve EDRAM multisample layout, bounded fenced readback and guarded Vulkan driver cache.

## Corresponding source and build

The Android wrapper in `android/` is complete. Native sources are **an overlay of all changed files**, not a source dump of the original project. Use the exact base below for unchanged SDK, CMake files, headers and generated shader tables. The launcher does not need the base project's Gradle wrapper, original assets, PowerPC source generation, CI, user data or a game executable to build. This build links open-source SDK/SDL DSOs for ABI compatibility; the runtime owner must supply the original APK separately.

Linux x86_64 tools: Git, Python 3, CMake 3.30.5, Ninja, JDK 21, Gradle 8.9, Android SDK Platform 35, Build Tools 34.0.0 + 35.0.0, NDK r28c. Set ANDROID_HOME and ANDROID_NDK_HOME. From this source root:

```bash
set -eu
ROOT="$PWD"
BASE=8f2b0443378377cced917c9886b49a10294c91b1
export PATH="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin:$ANDROID_HOME/build-tools/35.0.0:$PATH"
git clone --no-checkout https://github.com/Gl1ch5555/f1-2012-android.git base
git -C base checkout --detach "$BASE"
(cd base && python3 tools/fetch_thirdparty.py --cache-dir "$ROOT/rexglue-sdk")
cp -R native/sdk/. base/sdk/
mkdir -p abi
# Set DONOR to your own local v0.5.14-alpha APK path. Do not redistribute it.
test "$(sha256sum "$DONOR" | cut -d' ' -f1)" = 1f99d130d0e86bd3fa9b4a37002f3958eac72e6cb079c52fa54f96785c3412b7
unzip -jo "$DONOR" lib/arm64-v8a/libSDL3.so lib/arm64-v8a/librexruntime.so lib/arm64-v8a/libc++_shared.so -d abi
cmake -S base/android/app/src/main/cpp -B obj -G Ninja \
  -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-26 -DANDROID_STL=c++_shared \
  -DCMAKE_BUILD_TYPE=Release -DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON
GPU=android/app/src/main/jniLibs/arm64-v8a/librexgpu-xenos.so
python3 tools/renderfix/build_gpu.py obj base/sdk abi "$GPU"
python3 tools/renderfix/check_elf.py "$GPU" abi
gradle --project-dir android :app:assembleRelease
zipalign -P 16 -f 4 android/app/build/outputs/apk/release/app-release-unsigned.apk aligned.apk
apksigner sign --ks "$MY_KEYSTORE" --out RenderFix.apk aligned.apk
apksigner verify --verbose --print-certs RenderFix.apk
zipalign -c -P 16 4 RenderFix.apk
```

The generated PowerPC stub warning from CMake is expected: this target builds **only** the plug-in, not libmain. The plug-in links the two SHA-pinned shared dependencies in the helper; it does not copy them into the APK. No signing key is supplied. Distinct toolchains, locations and signing keys may produce different hashes.

## Test entry points

```bash
python3 tools/tests/runtime_smoke.py "$DONOR" RenderFix.apk
python3 tools/tests/audit_installer_apk.py RenderFix.apk
python3 tools/tests/presentation_launcher_smoke.py RenderFix.apk
python3 tools/tests/touch_smoke.py
# Playwright Python + Chromium. No game code runs in the UI fixture.
CHROME=/path/to/chromium python3 tools/tests/launcher_smoke.py
# Place the tests in the overlaid checkout to access unchanged SDK headers.
mkdir -p base/tools/tests
cp -R native/tools/tests/. base/tools/tests/
export CPATH="$ROOT/base/sdk/thirdparty/vulkan-headers/include"
python3 base/tools/tests/vulkan_readback/resolve.py
python3 base/tools/tests/vulkan_readback/edram_alias.py
python3 base/tools/tests/vulkan_present/mailbox.py
python3 base/tools/tests/vulkan_pipeline/pipeline_state.py
# Optional event-order test; hashes are mapped in memory; no shaders or frame are reconstructed:
# python3 base/tools/tests/vulkan_pipeline/pipeline_state.py --events < private-runtime.log
# Linux Vulkan loader, validation layers and a Vulkan ICD (e.g. Mesa lavapipe):
export VK_INSTANCE_LAYERS=VK_LAYER_KHRONOS_validation
export GLSLC="$ANDROID_NDK_HOME/shader-tools/linux-x86_64/glslc"
python3 base/tools/tests/vulkan_pipeline/live_replay.py
c++ -std=c++17 -O2 base/tools/tests/vulkan_readback/downscale.cpp -l:libvulkan.so.1 -o downscale
./downscale
c++ -std=c++20 -O2 -Ibase/sdk/src/graphics/shaders/vulkan_spirv \
  base/tools/tests/vulkan_present/output_pass.cpp -l:libvulkan.so.1 -o output_pass
./output_pass
```

The raw fragment is stored as GLSL plus the exact SPIR-V used in the APK. Regenerate with NDK r28c `glslc --target-env=vulkan1.0 -O -fshader-stage=fragment`. Interpret the output as little-endian uint32 words in the generated header.

The presentation fixture switches raster/compute/raw on a Vulkan device using the shipped shader bytecode, checks per-channel output on 10-bit packed targets, and verifies that the active region of a padded source is used. It is not proof of behaviour on the Adreno Android compositor. A separate fixture exercises the actual swap callback and mailbox gate with injected status codes.

The Java fixture verifies the real donor and signed APK, tampering and load order using a recording substitute for System.load. It does not execute the donor or prove bionic/JNI behavior. The Vulkan test executes the unmodified deferred command stream and built-in fullscreen VS, cold/warm graphics pipeline cache and color readback on a host Vulkan driver. The second fixture executes the plug-in's embedded downscale SPIR-V. Neither is a captured game frame. To assess gameplay, the next gate is a real Android session with compatible locally owned game data, including the same camera and race, normal colors at the title/garage, and identical cold/warm frame-time samples. Do not redistribute game files or private diagnostic logs.

## Notices

Launcher GPL-3.0, SDK BSD-3-Clause and applicable third-party licences. See LICENSE, THIRD_PARTY_NOTICES.md, native/sdk/LICENSE, android/vendor/SDL3-LICENSE.txt and android/app/src/main/assets/licenses. SDL3 Java sources correspond to revision `8bf3b7215ad9fc3deb583c6a3a37c6c67f2e24e4`. No affiliation or endorsement by the game publisher, platform or racing organisations is claimed.

