# Paddock RenderFix 2 / F1 2012 • ARM64 Android

Experimental, offline Vulkan launcher for an owner's existing copy. **Not a standalone game or verified hardware fix.** The app contains a rebuilt Xenos-to-Vulkan renderer. It does not contain game code, assets, a download address for the game, the donor APK, or the user's diagnostics. This is not a native EGO renderer.

- Separate app: `com.f12012.android.paddock.renderfix`, version `0.5.14-renderfix.2`, code 8. ARM64, Android 8 (API 26) or later, compatible Vulkan device required.
- APK SHA-256: `eec061ffa8fa5da4f18ebb0e2e51abb6874e38b08e88e37f7dad57cdf7b7df27`.
- Signing certificate SHA-256: `fd0ae746fdcf61ee343ddfd9514d3dfda5cd61cf9cf6237fdea86b9f46852ccf`.
- GPU plug-in SHA-256: `574e268d2ab770412ceb411d9d6705e54bb9eb6f77c45419053c8090b737e03a`.

## Installation

1. Keep the existing app and its saves. Install RenderFix side by side. Open **F1 2012 • RenderFix 2**, not the old icon.
2. Select **Взять из установленной F1** if the system makes the original installation visible. Alternatively, **Выбрать оригинальный APK** accepts an owner's local, byte-identical `app-release.apk` v0.5.14-alpha (39,463,108 bytes, SHA-256 `1f99d130d0e86bd3fa9b4a37002f3958eac72e6cb079c52fa54f96785c3412b7`). The APK is not installed. Seven owner-supplied runtime libraries are extracted and individually checked. The donor renderer is never extracted. No app data is automatically migrated.
3. Select **Импорт папки** for a local folder with the compatible `default.xex`, or **Открыть архив / ISO** for an owned backup. Import needs storage for the data and staging files; Android cannot expose the private directories of another app. A compatible runtime is required for ISO handling.
4. Launch with the default profile. **START** enters the guest menu; **Гонка** and **Меню** switch control layouts. The plug-in writes `Paddock RenderFix 2: Vulkan Xenos plugin active` when its factory runs. The launcher version alone is not proof of that event.

## What changed

- Before, first-use pipeline creation could discard a graphics draw while compiling a placeholder; presentation could then be skipped. The new command stream keeps a stable slot for the pending graphics handle and resolves it after the existing compiler barrier, at Vulkan recording time. A failed build never reuses a stale graphics binding. A failed pipeline can still omit draws. This is not a blanket claim that black tracks are fixed.
- Stop rewriting XB360 sample-count bits on render targets at least 1,024 pixels wide. This preserves EDRAM layout across clear/draw/resolve. Native 2x is selected only when supported, including integer and depth/stencil sampling. Keep the SDK 4x fallback on unsupported devices. Removed aliasing UB in the color exponent conversion.
- New fenced small-target readback mode (64 KiB limit): refresh short GPU results over time rather than read once per address, never copy a full color buffer by default. Fixed in-flight slot reuse, invalidation and scaled resolve indexing/dispatch. The only downscale entry point is the supplied SPIR-V built from the corresponding GLSL.
- Use three compiler workers and a bounded per-device VkPipelineCache when storage is initialized. Check driver version, UUID, vendor/device and integrity before reuse. Store with temp+rename. Compilation can still cause stalls. Default: FBO, VSync, 1x, native 2x when supported, skip incomplete frames off.
- Java checks the exact packaged render library before loading it from the Android native-library directory, after verified SDL and runtime dependencies but before the game. The APK requests neither Internet nor broad storage or package visibility.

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
python3 tools/tests/touch_smoke.py
# Playwright Python + Chromium. No game code runs in the UI fixture.
CHROME=/path/to/chromium python3 tools/tests/launcher_smoke.py
# Place the tests in the overlaid checkout to access unchanged SDK headers.
mkdir -p base/tools/tests
cp -R native/tools/tests/. base/tools/tests/
export CPATH="$ROOT/base/sdk/thirdparty/vulkan-headers/include"
python3 base/tools/tests/vulkan_readback/resolve.py
python3 base/tools/tests/vulkan_readback/edram_alias.py
python3 base/tools/tests/vulkan_pipeline/pipeline_state.py
# Optional event-order test; hashes are mapped in memory; no shaders or frame are reconstructed:
# python3 base/tools/tests/vulkan_pipeline/pipeline_state.py --events < private-runtime.log
# Linux Vulkan loader, validation layers and a Vulkan ICD (e.g. Mesa lavapipe):
export VK_INSTANCE_LAYERS=VK_LAYER_KHRONOS_validation
export GLSLC="$ANDROID_NDK_HOME/shader-tools/linux-x86_64/glslc"
python3 base/tools/tests/vulkan_pipeline/live_replay.py
c++ -std=c++17 -O2 base/tools/tests/vulkan_readback/downscale.cpp -l:libvulkan.so.1 -o downscale
./downscale
```

The Java fixture verifies the real donor and signed APK, tampering and load order using a recording substitute for System.load. It does not execute the donor or prove bionic/JNI behavior. The Vulkan test executes the unmodified deferred command stream and built-in fullscreen VS, cold/warm graphics pipeline cache and color readback on a host Vulkan driver. The second fixture executes the plug-in's embedded downscale SPIR-V. Neither is a captured game frame. To assess gameplay, the next gate is a real Android session with compatible locally owned game data, including the same camera and race, normal colors at the title/garage, and identical cold/warm frame-time samples. Do not redistribute game files or private diagnostic logs.

## Notices

Launcher GPL-3.0, SDK BSD-3-Clause and applicable third-party licences. See LICENSE, THIRD_PARTY_NOTICES.md, native/sdk/LICENSE, android/vendor/SDL3-LICENSE.txt and android/app/src/main/assets/licenses. SDL3 Java sources correspond to revision `8bf3b7215ad9fc3deb583c6a3a37c6c67f2e24e4`. No affiliation or endorsement by the game publisher, platform or racing organisations is claimed.

