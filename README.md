# F1 2012 • Paddock Installer

An unofficial **offline, Java-only Android installer/launcher** for ARM64 Android 8+ with Vulkan. The delivered APK includes no native libraries, game code, game executable, disc image, game artwork or game download address. It is not a standalone game. Java package names retain upstream JNI compatibility, but the installer uses the separate Android ID `com.f12012.android.paddock.installer`.

## Install and run on your own device

1. Install Paddock Installer. Keep other installations in place.
2. In Paddock choose **Выбрать оригинальный APK** and select your own local `app-release.apk` from the original **v0.5.14-alpha**. It must have exactly 39,463,108 bytes and SHA-256 `1f99d130d0e86bd3fa9b4a37002f3958eac72e6cb079c52fa54f96785c3412b7`. A differently signed or rebuilt APK is not accepted. The selected APK is not installed and nothing is downloaded.
3. Choose **Импорт папки** or **Открыть архив / ISO** for your own compatible Xbox 360 game files, separately from the donor APK. App-private storage must fit the import and temporary copies. The source is read-only and unchanged. ISO import needs step 2.
4. Play is available when both inputs are present. **START** navigates the guest's opening screen; **Гонка** switches to the racing touch controls and **Меню** returns to the compact layout.

This installer loads exactly eight permitted ARM64 libraries from the pinned donor, after digest and permission checks. The loaded renderer is the donor's original Vulkan backend; a custom Vulkan plug-in, custom drivers, LAN and GLES are not available. The APK's version does not imply the native engine was updated. This release does not grant any rights to redistribute the software read from a donor or the game media.

## Corresponding source and verification

- Builds without an NDK or any game file. Use JDK 21, Gradle 8.9, Android SDK Platform 35 and Build Tools 35.0.0. From this source root: `gradle --project-dir android :app:assembleRelease`. The unsigned APK is in `android/app/build/outputs/apk/release/`; sign with your own Android release key. The distributed signer and private key are not shipped in this archive.
- Java wrapper base: `Gl1ch5555/f1-2012-android` commit `8f2b0443378377cced917c9886b49a10294c91b1`. Vendored SDL3 Android Java sources are revision `8bf3b7215ad9fc3deb583c6a3a37c6c67f2e24e4` and are covered by the corresponding zlib licence.
- UI test: `CHROME=/path/to/chromium python tools/tests/launcher_smoke.py` with Playwright. This opens the same HTML entry point with a simulated Android bridge. Touch logic can be tested with `python tools/tests/touch_smoke.py` and a local JDK. Host tests do not prove Android's native linker, driver, JNI and game runtime function together on a physical ARM64 device.
- Included licences: GPL-3.0, SDL3 zlib, library notices and dependency licences. The original game name appears solely to identify compatibility; no affiliation or endorsement is claimed.
