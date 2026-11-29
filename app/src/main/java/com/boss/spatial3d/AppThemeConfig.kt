package com.boss.spatial3d

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.TextView
import com.google.android.material.button.MaterialButton
import com.google.android.material.switchmaterial.SwitchMaterial

data class ThemePalette(
    val name: String,
    val accent: Int,
    val onAccent: Int,
    val container: Int,
    val onContainer: Int
)

object AppThemeConfig {

    val PALETTES = listOf(
        ThemePalette("Lavender", Color.parseColor("#D0BCFF"), Color.parseColor("#381E72"), Color.parseColor("#381E72"), Color.parseColor("#EADDFF")),
        ThemePalette("Ocean", Color.parseColor("#7DD3FC"), Color.parseColor("#082F49"), Color.parseColor("#16384E"), Color.parseColor("#E0F2FE")),
        ThemePalette("Mint", Color.parseColor("#6EE7B7"), Color.parseColor("#064E3B"), Color.parseColor("#153B30"), Color.parseColor("#D1FAE5")),
        ThemePalette("Coral", Color.parseColor("#FDA4AF"), Color.parseColor("#4C0519"), Color.parseColor("#421D27"), Color.parseColor("#FFE4E6")),
        ThemePalette("Amber", Color.parseColor("#FCD34D"), Color.parseColor("#451A03"), Color.parseColor("#3F2E14"), Color.parseColor("#FEF3C7")),
        ThemePalette("Crimson", Color.parseColor("#FF5C77"), Color.parseColor("#FFFFFF"), Color.parseColor("#451924"), Color.parseColor("#FFD9DF")),
        ThemePalette("Cobalt", Color.parseColor("#93C5FD"), Color.parseColor("#1E3A8A"), Color.parseColor("#1E2F4F"), Color.parseColor("#DBEAFE")),
        ThemePalette("Mono", Color.parseColor("#E5E7EB"), Color.parseColor("#111318"), Color.parseColor("#2B2D35"), Color.parseColor("#F9FAFB"))
    )

    private const val TAG_BASE_TEXT_PX = 0x7F0A1101
    private const val TAG_BASE_HEIGHT_PX = 0x7F0A1102
    private const val TAG_IS_ACCENT_BTN = 0x7F0A1103
    private const val TAG_IS_CONTAINER_BTN = 0x7F0A1104

    fun getPaletteIndex(context: Context): Int =
        context.getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
            .getInt("app_theme_idx", 0).coerceIn(0, PALETTES.lastIndex)

    fun getPalette(context: Context): ThemePalette = PALETTES[getPaletteIndex(context)]

    fun setPaletteIndex(context: Context, idx: Int) {
        context.getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
            .edit().putInt("app_theme_idx", idx.coerceIn(0, PALETTES.lastIndex)).apply()
    }

    fun getButtonScale(context: Context): Float =
        context.getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
            .getFloat("app_btn_scale", 1.0f).coerceIn(0.85f, 1.25f)

    fun setButtonScale(context: Context, scale: Float) {
        context.getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
            .edit().putFloat("app_btn_scale", scale.coerceIn(0.85f, 1.25f)).apply()
    }

    fun getTextScale(context: Context): Float =
        context.getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
            .getFloat("app_txt_scale", 1.0f).coerceIn(0.85f, 1.25f)

    fun setTextScale(context: Context, scale: Float) {
        context.getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
            .edit().putFloat("app_txt_scale", scale.coerceIn(0.85f, 1.25f)).apply()
    }

    fun applyToActivity(activity: Activity) {
        val root = activity.findViewById<View>(android.R.id.content) ?: return
        applyToViewTree(activity, root)
    }

    fun applyToViewTree(context: Context, root: View) {
        val pal = getPalette(context)
        val btnScale = getButtonScale(context)
        val txtScale = getTextScale(context)
        val defaultAccent = Color.parseColor("#D0BCFF")
        val defaultContainer = Color.parseColor("#381E72")

        fun walk(v: View) {
            when (v) {
                is MaterialButton -> {
                    val bg = v.backgroundTintList?.defaultColor
                    if (v.getTag(TAG_IS_ACCENT_BTN) == null && v.getTag(TAG_IS_CONTAINER_BTN) == null) {
                        if (bg == defaultAccent) v.setTag(TAG_IS_ACCENT_BTN, true)
                        else if (bg == defaultContainer) v.setTag(TAG_IS_CONTAINER_BTN, true)
                    }
                    if (v.getTag(TAG_IS_ACCENT_BTN) == true) {
                        v.backgroundTintList = ColorStateList.valueOf(pal.accent)
                        v.setTextColor(pal.onAccent)
                        v.iconTint = ColorStateList.valueOf(pal.onAccent)
                    } else if (v.getTag(TAG_IS_CONTAINER_BTN) == true) {
                        v.backgroundTintList = ColorStateList.valueOf(pal.container)
                        v.setTextColor(pal.onContainer)
                        v.iconTint = ColorStateList.valueOf(pal.onContainer)
                    } else if (v.iconTint?.defaultColor == defaultAccent) {
                        v.iconTint = ColorStateList.valueOf(pal.accent)
                    }
                    val lp = v.layoutParams
                    if (lp != null && lp.height > 0) {
                        val baseH = (v.getTag(TAG_BASE_HEIGHT_PX) as? Int) ?: lp.height.also { v.setTag(TAG_BASE_HEIGHT_PX, it) }
                        lp.height = (baseH * btnScale).toInt().coerceAtLeast(24)
                        v.layoutParams = lp
                    }
                    val baseTxt = (v.getTag(TAG_BASE_TEXT_PX) as? Float) ?: v.textSize.also { v.setTag(TAG_BASE_TEXT_PX, it) }
                    v.setTextSize(TypedValue.COMPLEX_UNIT_PX, baseTxt * txtScale)
                }
                is SwitchMaterial -> {
                    val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
                    v.thumbTintList = ColorStateList(states, intArrayOf(pal.accent, Color.parseColor("#938F99")))
                    v.trackTintList = ColorStateList(states, intArrayOf(pal.container, Color.parseColor("#35343C")))
                    val baseTxt = (v.getTag(TAG_BASE_TEXT_PX) as? Float) ?: v.textSize.also { v.setTag(TAG_BASE_TEXT_PX, it) }
                    v.setTextSize(TypedValue.COMPLEX_UNIT_PX, baseTxt * txtScale)
                }
                is SeekBar -> {
                    v.progressTintList = ColorStateList.valueOf(pal.accent)
                    v.thumbTintList = ColorStateList.valueOf(pal.onContainer)
                }
                is ImageView -> {
                    val tint = v.imageTintList?.defaultColor
                    if (tint == defaultAccent) {
                        v.imageTintList = ColorStateList.valueOf(pal.accent)
                    }
                }
                is TextView -> {
                    val baseTxt = (v.getTag(TAG_BASE_TEXT_PX) as? Float) ?: v.textSize.also { v.setTag(TAG_BASE_TEXT_PX, it) }
                    v.setTextSize(TypedValue.COMPLEX_UNIT_PX, baseTxt * txtScale)
                    if (v.currentTextColor == defaultAccent) {
                        v.setTextColor(pal.accent)
                    }
                }
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) walk(v.getChildAt(i))
            }
        }
        walk(root)
    }

    /**
     * Runs root (`su`) commands to force-hide or restore native Android/AOSP/custom-ROM lockscreen clock flags.
     * Returns Pair(success, statusMessage).
     */
    fun runForceOsClockRoot(hide: Boolean): Pair<Boolean, String> {
        val cmds = if (hide) {
            listOf(
                "settings put secure lockscreen_clock_enabled 0",
                "settings put secure lock_screen_show_clock 0",
                "settings put secure kg_custom_clock_top_margin 0",
                "settings put secure lock_screen_custom_clock_face \"\"",
                "settings put secure doze_always_on 0"
            )
        } else {
            listOf(
                "settings put secure lockscreen_clock_enabled 1",
                "settings put secure lock_screen_show_clock 1",
                "settings delete secure lock_screen_custom_clock_face"
            )
        }
        return try {
            val joined = cmds.joinToString(" ; ")
            val proc = ProcessBuilder("su", "-c", joined).redirectErrorStream(true).start()
            val exit = proc.waitFor()
            if (exit == 0) {
                Pair(true, if (hide) "Root force-hide applied! Lock & wake phone to test (restart SystemUI if needed)." else "Native OS clock settings restored!")
            } else {
                Pair(false, "Root (su) denied or not available on this phone. Use ADB/Shizuku or the OEM guide.")
            }
        } catch (_: Exception) {
            Pair(false, "Device is not rooted (no su binary). Use the ADB command or OEM guide below.")
        }
    }

    fun getAdbForceHideCommand(): String =
        "adb shell \"settings put secure lockscreen_clock_enabled 0; settings put secure lock_screen_show_clock 0; settings put secure lock_screen_custom_clock_face ''\""
}
