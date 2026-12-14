// SPDX-License-Identifier: GPL-3.0-only
package com.f12012.android;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Modes the Android launcher can pass to the *game*. EGL availability, standalone tests,
 * Vulkan drivers and shader tools do not register a game renderer.
 */
enum GameRenderer {
    VULKAN("vulkan", "Vulkan", "xenos"),
    GLES("gles-native-experimental", "OpenGL ES • эксперимент", null);

    static final String PREF = "render_mode";

    final String id;
    final String label;
    private final String plugin;
    GameRenderer(String id, String label, String plugin) {
        this.id = id;
        this.label = label;
        this.plugin = plugin;
    }

    String unavailableReason() {
        // Keep GLES unavailable until the native game can start with a separately
        // registered and verified GraphicsSystem. A pref must never advertise it.
        return this == GLES ? "В этой сборке нет игрового рендера OpenGL ES." : "";
    }

    boolean available() {
        return plugin != null && unavailableReason().isEmpty();
    }

    static String requested(Context context) {
        SharedPreferences p = GameOptions.prefs(context);
        try {
            if (p.contains(PREF)) return p.getString(PREF, VULKAN.id);
            return "xenos".equals(p.getString("renderer", "xenos")) ? VULKAN.id : "";
        } catch (ClassCastException ignored) {
            return "";
        }
    }

    static GameRenderer resolve(String id) {
        for (GameRenderer mode : values()) {
            if (mode.id.equals(id) && mode.available()) return mode;
        }
        return VULKAN;
    }

    static GameRenderer current(Context context) {
        return resolve(requested(context));
    }

    /** Reject unavailable/unknown modes rather than storing a selection the game cannot use. */
    static boolean select(Context context, String id) {
        GameRenderer mode = resolve(id);
        if (!mode.id.equals(id)) return false;
        GameOptions.prefs(context).edit().putString(PREF, mode.id).apply();
        return true;
    }

    String launchArgument() {
        if (!available()) throw new IllegalStateException("Unavailable game renderer: " + id);
        return "--gpu_plugin=" + plugin;
    }
}
