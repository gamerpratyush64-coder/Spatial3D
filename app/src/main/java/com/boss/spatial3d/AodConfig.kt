package com.boss.spatial3d

import android.content.Context

data class AodConfig(
    val enabled: Boolean = false,
    val fullScreen: Boolean = false,     // false = Clock Face Only, true = Full-Screen Wallpaper + Depth
    val panelMode: Int = 0,              // 0 = OLED (True Black + Pixel Shift), 1 = LCD (Ultra-Low Brightness)
    val brightnessPct: Int = 8,          // 1..100 (LCD defaults very low; OLED dims clock/bg cleanly)
    val timeoutSec: Int = 60             // 0 = Always On, 30 / 60 / 120 seconds
) {
    companion object {
        fun load(context: Context): AodConfig {
            val p = context.getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
            return AodConfig(
                enabled = p.getBoolean("aod_enabled", false),
                fullScreen = p.getBoolean("aod_full_screen", false),
                panelMode = p.getInt("aod_panel_mode", 0),
                brightnessPct = p.getInt("aod_brightness", 8).coerceIn(1, 100),
                timeoutSec = p.getInt("aod_timeout_sec", 60)
            )
        }

        fun save(context: Context, c: AodConfig) {
            context.getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE).edit()
                .putBoolean("aod_enabled", c.enabled)
                .putBoolean("aod_full_screen", c.fullScreen)
                .putInt("aod_panel_mode", c.panelMode)
                .putInt("aod_brightness", c.brightnessPct.coerceIn(1, 100))
                .putInt("aod_timeout_sec", c.timeoutSec)
                .apply()
        }

        fun summary(context: Context): String {
            val c = load(context)
            if (!c.enabled) return "AOD: OFF"
            val panel = if (c.panelMode == 1) "LCD" else "OLED"
            val mode = if (c.fullScreen) "Full" else "Clock"
            return "$panel • $mode"
        }
    }
}
