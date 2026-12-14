# F1 2012 • Paddock: public source overlay

This bundle carries only the wrapper's changed source files and an original icon. It has **no APK**, no game executable or native recompilation of one, no game data, no game download link, no signing key, and no upstream Git history or release workflow. Neither a new game engine nor a playable GLES renderer is provided. This is an unofficial project.

## Apply locally

1. Use a fresh local checkout of the [upstream wrapper at commit 8f2b044](https://github.com/Gl1ch5555/f1-2012-android/tree/8f2b0443378377cced917c9886b49a10294c91b1), full SHA `8f2b0443378377cced917c9886b49a10294c91b1`. Don't apply this overlay to an existing working copy with changes.
2. Run `python3 apply_overlay.py /path/to/the/wrapper` here. The script verifies the base and per-file hashes, copies the contents of `tree/`, and removes precisely the files listed in `overlay.json`. It does not use the network or build or install an APK.
3. Read the resulting wrapper's README. To make a playable build for your own use you need the Android toolchain, all source dependencies and compatible game data you are authorised to use. This source bundle does not convey rights to obtain or redistribute the game, its recompiled executable, or its assets.

The original launcher has been replaced by a local-import-only flow (folder or ZIP/7Z/ISO), with reversible staging and XEX edition checking. The touch overlay has compact and race modes, plus dedicated controls and multitouch isolation. Vulkan remains the only available renderer. Inherited game-data/recompilation workflows and the package's original cover art are deliberately excluded.

GPL-3.0 and BSD-covered components retain their notices; see LICENSE, SDK-LICENSE, and THIRD_PARTY_NOTICES.md. F1 2012 and Xbox 360 are identified solely for compatibility; no endorsement is claimed.
