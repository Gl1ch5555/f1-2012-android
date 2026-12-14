package com.f12012.android;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.List;

/**
 * Launcher graphics & runtime options mapped to real ReXGlue SDK cvars.
 */
final class GameOptions {
    static final class Option {
        final String key;
        final String title;
        final String cvar;
        final String[] values;
        final String[] labels;
        final String defaultValue;

        Option(String key, String title, String cvar, String defaultValue, String[] values, String[] labels) {
            this.key = key;
            this.title = title;
            this.cvar = cvar;
            this.defaultValue = defaultValue;
            this.values = values;
            this.labels = labels;
        }

        String label(String value) {
            for (int i = 0; i < values.length; i++) {
                if (values[i].equals(value)) {
                    return labels[i];
                }
            }
            return value;
        }
    }

    static final String RESOLUTION = "rt_path";
    static final String FPS = "vsync";
    static final String OUTPUT_PASS = "output_pass";
    static final String QUEUE_MODE = "present_queue";

    static final Option[] ALL = {
            new Option(OUTPUT_PASS, "ОБРАБОТКА КАДРА", "renderfix_output_pass", "raster",
                    new String[] {"raster", "compute", "raw"},
                    new String[] {"Растр с гаммой", "Compute с гаммой (как в R2)", "Растр без LUT"}),
            new Option(QUEUE_MODE, "ОЧЕРЕДЬ ПОКАЗА", "renderfix_present_queue", "fifo",
                    new String[] {"fifo", "mailbox"},
                    new String[] {"FIFO (без разрывов, по умолчанию)", "Mailbox (если поддерживается)"}),

            new Option(RESOLUTION, "Render Target Path", "render_target_path_vulkan", "fbo",
                    new String[] {"", "fbo", "fsi"},
                    new String[] {"Авто", "FBO (Host Render Targets)", "FSI (Fragment Shader Interlock)"}),
            new Option(FPS, "VSync", "vsync", "true",
                    new String[] {"true", "false"},
                    new String[] {"Вкл (гостевой лимит 60)", "Выкл (без гостевого лимита)"}),
            new Option("async_compile", "Компиляция шейдеров Vulkan", "async_shader_compilation", "true",
                    new String[] {"true", "false"},
                    new String[] {"В фоне (по умолчанию)", "Синхронно (диагностика, медленнее)"}),
            new Option("async_skip", "Пропуск неполных кадров (Async)", "vulkan_async_skip_incomplete_frames", "false",
                    new String[] {"true", "false"},
                    new String[] {"Вкл", "Выкл (обычный режим)"}),
            new Option("invalid_fetch", "Игнорировать битые fetch-константы", "gpu_allow_invalid_fetch_constants", "true",
                    new String[] {"true", "false"},
                    new String[] {"Вкл (совместимость)", "Выкл"}),
            new Option("readback_resolve", "Чтение результатов GPU", "readback_resolve", "small",
                    new String[] {"small", "some", "fast", "none", "full"},
                    new String[] {"Малые буферы до 64 КБ", "Один раз на адрес", "Fast (каждый кадр)", "Выкл", "Full (синхронный, медленно)"}),
            new Option("native_msaa", "Нативный 2x MSAA", "native_2x_msaa", "true",
                    new String[] {"false", "true"},
                    new String[] {"Выкл (адаптация в 4x)", "Вкл (если поддерживается)"}),
            new Option("gamma_unorm16", "Gamma RT как UNORM16", "gamma_render_target_as_unorm16", "false",
                    new String[] {"false", "true"},
                    new String[] {"Выкл (sRGB)", "Вкл (UNORM16)"}),
            new Option("dyn_rendering", "Vulkan Dynamic Rendering", "vulkan_dynamic_rendering", "false",
                    new String[] {"false", "true"},
                    new String[] {"Выкл (VkRenderPass, стабильнее)", "Вкл (по умолчанию SDK)"}),
            new Option("tex_3d_to_2d", "3D-текстуры как 2D", "gpu_3d_to_2d_texture", "true",
                    new String[] {"true", "false"},
                    new String[] {"Вкл (по умолчанию)", "Выкл"}),
            new Option("non_seamless_cube", "Non-seamless Cubemap", "non_seamless_cube_map", "false",
                    new String[] {"false", "true"},
                    new String[] {"Выкл", "Вкл"}),
            new Option("native_shader_feat", "Нативные фичи шейдеров Vulkan", "vulkan_native_shader_features", "false",
                    new String[] {"false", "true"},
                    new String[] {"Выкл (совместимость)", "Вкл"}),
            new Option("res_scale", "Масштаб разрешения", "resolution_scale", "1",
                    new String[] {"1", "2", "3"},
                    new String[] {"1x (720p, быстрее)", "2x (1440p)", "3x (4K)"}),
            new Option("anisotropic", "Анизотропная фильтрация", "anisotropic_override", "-1",
                    new String[] {"-1", "0", "3", "4", "5"},
                    new String[] {"Авто (из игры)", "Выкл", "4x AF", "8x AF", "16x AF"}),
            new Option("post_fx", "FXAA (только Compute)", "swap_post_effect", "none",
                    new String[] {"none", "fxaa", "fxaa_extreme"},
                    new String[] {"Выкл", "FXAA", "FXAA Extreme"}),
            new Option("depth_ps", "Конверсия Float24 Depth в шейдере", "depth_float24_convert_in_pixel_shader", "false",
                    new String[] {"false", "true"},
                    new String[] {"Выкл (по умолчанию)", "Вкл (фикс теней/z-fighting)"}),
            new Option("depth_round", "Округление Float24 Depth", "depth_float24_round", "false",
                    new String[] {"false", "true"},
                    new String[] {"Выкл", "Вкл (фикс артефактов глубины)"}),
            new Option("fuzzy_alpha", "Мягкий Alpha-Test (заборы/листва)", "use_fuzzy_alpha_epsilon", "false",
                    new String[] {"false", "true"},
                    new String[] {"Выкл", "Вкл"}),
            new Option("point_sprites", "Разворот Point Sprites в VS", "vulkan_force_expand_point_sprites_in_vs", "false",
                    new String[] {"false", "true"},
                    new String[] {"Выкл", "Вкл (фикс частиц/искр)"}),
            new Option("quad_lists", "Конверсия Quad Lists в треугольники", "vulkan_force_convert_quad_lists_to_triangle_lists", "false",
                    new String[] {"false", "true"},
                    new String[] {"Выкл", "Вкл"}),
    };

    private static final String PREFS = "f1_2012_game";
    private static final String DEFAULTS_VERSION_KEY = "defaults_version";
    private static final int DEFAULTS_VERSION = 3;

    private GameOptions() {
    }

    static SharedPreferences prefs(Context context) {
        SharedPreferences p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (p.getInt(DEFAULTS_VERSION_KEY, 0) < DEFAULTS_VERSION) {
            p.edit()
                    .putString("gamma_unorm16", "false")
                    .putString("readback_resolve", "small")
                    .putString("dyn_rendering", "false")
                    .remove("gpu_cap_msaa")
                    .putString("native_msaa", "true")
                    .putString("async_skip", "false")
                    .putInt(DEFAULTS_VERSION_KEY, DEFAULTS_VERSION)
                    .apply();
        }
        return p;
    }

    static Option find(String key) {
        for (Option o : ALL) {
            if (o.key.equals(key)) {
                return o;
            }
        }
        throw new IllegalArgumentException(key);
    }

    static String get(Context context, String key) {
        Option o = find(key);
        String value = prefs(context).getString(key, o.defaultValue);
        for (String allowed : o.values) {
            if (allowed.equals(value)) {
                return value;
            }
        }
        return o.defaultValue;
    }

    static void set(Context context, String key, String value) {
        for (String allowed : find(key).values) {
            if (allowed.equals(value)) {
                prefs(context).edit().putString(key, value).apply();
                return;
            }
        }
    }

    static List<String> arguments(Context context) {
        GameRenderer mode = GameRenderer.current(context); // Resolve again at launch, not just when drawing UI.
        List<String> args = new ArrayList<>();
        args.add(mode.launchArgument());
        if (mode != GameRenderer.VULKAN) {
            // Experimental renderers must supply their own driver/settings, never Vulkan's.
            return args;
        }
        for (Option o : ALL) {
            String val = get(context, o.key);
            if (!val.isEmpty() && !QUEUE_MODE.equals(o.key)) {
                args.add("--" + o.cvar + "=" + val);
            }
        }
        // The *presenter* is inside the donor's runtime. Set its real Vulkan
        // WSI flags explicitly; disabling guest vsync alone does not force FIFO.
        args.add("--vulkan_allow_present_mode_immediate=false");
        args.add("--vulkan_allow_present_mode_fifo_relaxed=false");
        args.add("--vulkan_allow_present_mode_mailbox=" + "mailbox".equals(get(context, QUEUE_MODE)));
        args.add("--gpu_cap_msaa=false");
        args.add("--vulkan_pipeline_creation_threads=3");
        args.add("--vulkan_require_geometry_shader=false");
        args.add("--vulkan_require_fill_mode_non_solid=false");
        return args;
    }
}
