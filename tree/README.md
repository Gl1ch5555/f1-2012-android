# F1 2012 • Paddock source

Paddock is an unofficial Android launcher, touch-control layer and Vulkan compatibility patch for the [F1 2012 Android wrapper](https://github.com/Gl1ch5555/f1-2012-android/tree/8f2b0443378377cced917c9886b49a10294c91b1). It is not affiliated with or endorsed by any game or platform rights holder.

**Source only.** This release does not provide the game, its assets, any disc image, any game executable, or any native binary produced from one. It does not include a playable APK. The patch does not modify the game's own UI assets. Vulkan is the supported renderer; OpenGL ES is not selectable.

## Changes

- F1 2012-inspired launcher and separate compact/menu and race touch layouts.
- Wheel, gas, brake, gear changes, KERS and DRS use the default Xbox 360 button mapping. Pointer capture prevents a pedal slide from clicking a different control; backgrounding resets held input.
- Local import through Android's storage picker for a folder or ZIP/7Z/ISO you are authorised to use. A supported executable is verified before a new copy replaces the app's previous game directory. This can require room for both copies. No preset game source, online game download UI, or game download service.
- Vulkan work on render-target readback and incomplete graphics pipelines. These are source changes, not a claim that race rendering has been verified on a physical Android device.

An Android 8+ ARM64/Vulkan build requires the upstream Android toolchain and the compatible game files from your own lawful source; you need to follow the wrapper's local build procedure, including dependencies and the game-specific local recompilation step. Building the wrapper alone is not equivalent to obtaining a playable game. Redistribution of game code or assets is not authorised by the launcher/SDK licence.

Launcher smoke: `CHROME=/path/to/chromium python tools/tests/launcher_smoke.py`. Touch smoke: `python tools/tests/touch_smoke.py` with a local JDK. Android JUnit tests in tools/tests use Robolectric 4.14+ (Android 34). See LICENSE, sdk/LICENSE, and THIRD_PARTY_NOTICES.md for code notices.
