package com.boss.spatial3d

import android.content.Context

data class AodConfig(
    val enabled: Boolean = false,
    val fullScreen: Boolean = false,
    val panelMode: Int = 0, // 0 = OLED (Pixel Shift), 1 = LCD (Low Dim)
    val brightnessPct: Int = 35,
    val timeoutSec: Int = 30
) {
    companion object {
        private fun pfx(isLive: Boolean): String = if (isLive) "live_" else ""

        fun load(context: Context, isLive: Boolean = false): AodConfig {
            val p = context.getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
            val pre = pfx(isLive)
            return AodConfig(
                enabled = p.getBoolean("${pre}aod_enabled", false),
                fullScreen = p.getBoolean("${pre}aod_fullscreen", false),
                panelMode = p.getInt("${pre}aod_panel_mode", 0),
                brightnessPct = p.getInt("${pre}aod_brightness_pct", 35).coerceIn(1, 100),
                timeoutSec = p.getInt("${pre}aod_timeout_sec", 30)
            )
        }

        fun loadActive(context: Context): AodConfig {
            val isLive = context.getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
                .getBoolean("use_video_bg", false)
            return load(context, isLive)
        }

        fun save(context: Context, cfg: AodConfig, isLive: Boolean = false) {
            val pre = pfx(isLive)
            context.getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE).edit()
                .putBoolean("${pre}aod_enabled", cfg.enabled)
                .putBoolean("${pre}aod_fullscreen", cfg.fullScreen)
                .putInt("${pre}aod_panel_mode", cfg.panelMode)
                .putInt("${pre}aod_brightness_pct", cfg.brightnessPct.coerceIn(1, 100))
                .putInt("${pre}aod_timeout_sec", cfg.timeoutSec)
                .apply()
        }

        fun summary(context: Context, isLive: Boolean = false): String {
            val c = load(context, isLive)
            if (!c.enabled) return "AOD: OFF"
            val style = if (c.fullScreen) "Full" else "Clock"
            val panel = if (c.panelMode == 1) "LCD" else "OLED"
            val t = if (c.timeoutSec <= 0) "Always" else "${c.timeoutSec}s"
            return "AOD: ON • $style • $panel • $t"
        }
    }
}
