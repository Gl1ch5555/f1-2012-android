# F1 2012 Android: Vulkan pipeline failure and compile stalls

Patch base: 8f2b0443378377cced917c9886b49a10294c91b1 plus the separately delivered F1-Vulkan-Readback-8f2b044.patch. No Android UI, renderer defaults, shader colour, ordinary SPIR-V, or game files changed in this patch.

## What was wrong

The asynchronous path first created a **second** Vulkan pipeline on the game thread using a fragment shader that always discarded. Normally the draw was skipped while it was marked as a placeholder, so the second pipeline brought no visual benefit. If real creation failed, workers explicitly cleared the placeholder bit but retained that handle. The following draw could bind the discard shader as if it were the real one. A race existed when the command processor read the old pipeline handle before reading the cleared bit during a successful swap. Any such draw can leave a region black while unrelated HUD draws survive. Whether this happened in the provided F1 screenshots is unconfirmed.

The live cache now distinguishes **uninitialized**, **pending**, **ready** and **failed**. Only Ready exposes a handle and layout. Publishing Ready follows publication of both handles. No placeholder pipeline is ever created or bound, there is no placeholder destruction on a worker, and the same cache entry has only one live create attempt. An isolated failed draw no longer skips the entire frame; it remains a missing draw and is logged. A failure during startup preload can still get one live attempt. Retry of a terminal failed description requires rebuilding the runtime cache (e.g. restart app). Repeated driver creation errors now cannot hold up every subsequent draw. Device/cvar choices and the existing option to skip frames with *pending* draws are unchanged.

Vulkan still synchronously drains pipeline creation work before queue submission, as before. Logs identify waits of at least 16 ms including time spent helping the worker pool. We removed the synchronous extra dummy pipeline creation, but do not claim a measured FPS gain. Shader translation, cache I/O, CPU/GPU bottlenecks, shadow rendering, bloom, and resolution scaling are independent variables.

## Checks

From the repository root:

~~~sh
python3 tools/tests/vulkan_pipeline/pipeline_state.py
~~~

Test compiles SDK configuration, result publication, failure handling and draw/present decisions into a stand-alone C++17 harness. Driver outcomes are injected. It verifies pending and unready handles cannot be bound, no repeated enqueue, success observed across threads, terminal failure with continued present and no repeated retries, switch to showing pending frames, sync and depth-only creation, and retry after unsuccessful cache preload. It checks SDK control logic; does not execute F1 frames.

ARM64 validation: source is compiled using the actual SDK Xenos plugin target, NDK r28c with arm64-v8a/android-26 and release SDL/runtime dependencies. APK integration and ELF symbol compatibility are tracked separately. A packaged/signed APK is not a device boot test.

## Testing the game

Start with system Vulkan, 1×, FXAA off, default readback Some. Capture the precise APK version, physical device, driver version and GPU path. Reproduce the same race start twice on fresh **test** and warmed caches; keep race/camera/weather, thermal conditions and display refresh identical. If the stock driver reproduces, compare a supported Turnip driver with the same settings. Avoid screen recording while measuring performance, or control for it. Never clear the user's saves. Private logcat tagging:

~~~sh
adb logcat -v threadtime 'NFSMW-rex:V' '*:S' > race.log
# If your APK uses a different tag, use its local diagnostics ZIP / native log.
grep -Ei 'Vulkan live pipeline failed|vkCreateGraphicsPipelines failed|pipeline draw/skip|pipeline submit stall|invalid fetch|DEVICE_LOST' race.log
~~~

- **Black world, visible HUD:** a 'Vulkan live pipeline failed' line plus 'vkCreateGraphicsPipelines failed' identifies a failed pipeline description (cache key, VS/PS hashes, topology, render-pass key and VkResult) but not which draw is visible; use a private Vulkan frame capture to correlate. Reproduce once in a **developer test build** that appends `--async_shader_compilation=false` in GameActivity.getArguments, or uses the same setting through a launcher that exposes it. The existing switch for skipping incomplete frames is not the same. If failures are absent check pre/post-process targets, depth and fetch constants. A bind error before pipeline creation has a different signature.
- **Stutter:** 'Vulkan pipeline submit stall' is time on the host spent draining/awaiting the compilation queue, not surface frame time. Match guest-frame and wall-clock labels with cold/warm runs; report p50/p95/p99 and drop tails from the previous patch's frame-times tool / Perfetto. 'pipeline draw/skip' is a bounded diagnostic sample, not a count of all missing draws or presentations. Earlier skip only logged once.
- **Blue cast, vertical bars:** unchanged by this patch unless they happen to come from a shader pipeline failure. Compare off-screen color before postprocess vs after, and check if symptoms survive a warm run. Preserve HUD for reference.
- **No new physical run:** this package contains no proprietary game resources, no dump, no users’ captures. GPU replay requires a captured draw stream and a compatible device; screenshots alone cannot reproduce shader state.

Vulkan reference for result semantics: [vkCreateGraphicsPipelines](https://docs.vulkan.org/refpages/latest/refpages/source/vkCreateGraphicsPipelines.html).
