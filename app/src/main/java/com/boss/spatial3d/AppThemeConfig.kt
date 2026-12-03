package com.boss.spatial3d

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import kotlin.math.roundToInt
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.google.android.material.card.MaterialCardView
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
        ThemePalette("Rose Coral", Color.parseColor("#F28B82"), Color.parseColor("#420E12"), Color.parseColor("#3F1A1D"), Color.parseColor("#FFDAD6")),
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
    private const val TAG_IS_ACCENT_TEXT = 0x7F0A1105
    private const val TAG_IS_ACCENT_ICON = 0x7F0A1106
    private const val TAG_IS_ACCENT_BTN_ICON = 0x7F0A1107




    // --- V6 Three-Model Mutually Exclusive AI Engine Selector (Only 1 active at a time!) ---
    const val AI_MODEL_NATIVE_V1 = 0  // Classic built-in ML Kit Subject Segmentation
    const val AI_MODEL_NATIVE_V2 = 1  // Upgraded Native AI v2 (Experimental — faster & sharper edge refinement)
    const val AI_MODEL_AI_PLUS = 2    // AI Plus (RMBG-1.4 ONNX downloaded from Settings — Static & Live)

    fun getActiveAiModel(context: Context): Int {
        val prefs = context.getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
        if (!prefs.contains("active_ai_model")) {
            // Migrate existing user preference smoothly
            return if (OnnxAiEngine.isRmbgActive(context)) AI_MODEL_AI_PLUS else AI_MODEL_NATIVE_V1
        }
        val m = prefs.getInt("active_ai_model", AI_MODEL_NATIVE_V1).coerceIn(0, 2)
        // If AI Plus was selected but model file was deleted, safely fall back to Native AI v1
        return if (m == AI_MODEL_AI_PLUS && !OnnxAiEngine.isRmbgReady(context)) AI_MODEL_NATIVE_V1 else m
    }

    fun setActiveAiModel(context: Context, model: Int) {
        val resolved = if (model == AI_MODEL_AI_PLUS && !OnnxAiEngine.isRmbgReady(context)) {
            AI_MODEL_NATIVE_V1
        } else {
            model.coerceIn(0, 2)
        }
        context.getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE).edit()
            .putInt("active_ai_model", resolved)
            .apply()
        OnnxAiEngine.setRmbgEnabled(context, resolved == AI_MODEL_AI_PLUS)
    }

    fun getAiModelLabel(model: Int): String = when (model) {
        AI_MODEL_NATIVE_V2 -> "Native AI v2 (Experimental)"
        AI_MODEL_AI_PLUS -> "AI Plus (RMBG-1.4)"
        else -> "Native AI v1 (Classic)"
    }

    /**
     * Builds the V6 mutually exclusive 3-AI-Model card used in Magic Mask options (Static & Live)
     * and in Settings -> Pro AI Modules. Turning one ON automatically turns the other two OFF.
     */
    fun buildThreeAiModelSelectorView(
        context: Context,
        onNeedDownloadAiPlus: () -> Unit,
        onChanged: ((Int) -> Unit)? = null
    ): LinearLayout {
        val pal = getPalette(context)
        val density = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }

        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        val thumbColors = ColorStateList(states, intArrayOf(pal.accent, Color.parseColor("#938F99")))
        val trackColors = ColorStateList(states, intArrayOf(pal.container, Color.parseColor("#35343C")))

        val switches = arrayOfNulls<SwitchMaterial>(3)
        var updating = false

        fun syncSwitches(activeModel: Int) {
            updating = true
            for (i in 0..2) {
                switches[i]?.isChecked = (i == activeModel)
            }
            updating = false
        }

        fun addModelRow(
            modelIdx: Int,
            title: String,
            badgeText: String,
            badgeColorHex: String,
            subtitle: String
        ) {
            val card = MaterialCardView(context).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
                radius = dp(16).toFloat()
                setCardBackgroundColor(Color.parseColor("#1D1E25"))
                strokeWidth = dp(1)
                strokeColor = Color.parseColor("#2E303B")
                cardElevation = 0f
            }
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(11), dp(12), dp(11))
            }
            val col = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            col.addView(TextView(context).apply {
                text = title
                textSize = 13.5f
                setTextColor(Color.WHITE)
                setTypeface(null, android.graphics.Typeface.BOLD)
            })
            col.addView(TextView(context).apply {
                text = badgeText
                textSize = 10.5f
                setTextColor(Color.parseColor(badgeColorHex))
                setTypeface(null, android.graphics.Typeface.BOLD)
                setPadding(0, dp(1), 0, dp(2))
            })
            col.addView(TextView(context).apply {
                text = subtitle
                textSize = 11f
                setTextColor(Color.parseColor("#A0ABC0"))
            })

            val sw = SwitchMaterial(context).apply {
                thumbTintList = thumbColors
                trackTintList = trackColors
            }
            switches[modelIdx] = sw

            sw.setOnCheckedChangeListener { _, checked ->
                if (updating) return@setOnCheckedChangeListener
                if (checked) {
                    if (modelIdx == AI_MODEL_AI_PLUS && !OnnxAiEngine.isRmbgReady(context)) {
                        syncSwitches(getActiveAiModel(context))
                        Toast.makeText(context, "Download AI Plus (RMBG-1.4) in Settings first!", Toast.LENGTH_SHORT).show()
                        onNeedDownloadAiPlus()
                        return@setOnCheckedChangeListener
                    }
                    setActiveAiModel(context, modelIdx)
                    syncSwitches(modelIdx)
                    onChanged?.invoke(modelIdx)
                } else {
                    // Always keep exactly ONE model active — fallback to Native AI v1 if user turns off current model
                    val fallback = if (modelIdx == AI_MODEL_NATIVE_V1) AI_MODEL_NATIVE_V2 else AI_MODEL_NATIVE_V1
                    setActiveAiModel(context, fallback)
                    syncSwitches(fallback)
                    onChanged?.invoke(fallback)
                }
            }

            row.addView(col)
            row.addView(sw)
            card.addView(row)
            container.addView(card)
        }

        addModelRow(
            AI_MODEL_NATIVE_V1,
            "Native AI v1 (Classic)",
            "Built-in • Stable",
            "#93C5FD",
            "Default inbuilt image & object segmenter for Static & Live wallpapers."
        )
        addModelRow(
            AI_MODEL_NATIVE_V2,
            "Native AI v2 (Upgraded)",
            "Experimental • Faster & Sharper",
            "#FCD34D",
            "Edge-guided bilateral color refinement — faster cutouts with crisper borders."
        )
        val aiPlusReady = OnnxAiEngine.isRmbgReady(context)
        addModelRow(
            AI_MODEL_AI_PLUS,
            "AI Plus (RMBG-1.4 ONNX)",
            if (aiPlusReady) "Installed ✓ • Studio Grade" else "Not Downloaded • Tap Settings",
            if (aiPlusReady) "#6EE7B7" else "#FDA4AF",
            "Pro neural cutout model usable on both Static & Live Video wallpapers."
        )

        syncSwitches(getActiveAiModel(context))
        return container
    }

    // --- Device-Specific Display Refresh Rate Detection (60Hz / 90Hz / 120Hz / 144Hz+) ---
    fun getDeviceMaxRefreshRate(context: Context): Int {
        return try {
            val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
            val display = dm?.getDisplay(Display.DEFAULT_DISPLAY)
            var maxHz = display?.refreshRate ?: 60f
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && display != null) {
                val modes = display.supportedModes
                if (modes != null && modes.isNotEmpty()) {
                    for (m in modes) {
                        if (m.refreshRate > maxHz) maxHz = m.refreshRate
                    }
                }
            }
            maxHz.roundToInt().coerceIn(60, 240)
        } catch (_: Throwable) {
            60
        }
    }

    fun getVideoFpsOptions(context: Context): IntArray {
        val maxHz = getDeviceMaxRefreshRate(context)
        val baseSteps = intArrayOf(15, 24, 30, 45, 60, 90, 120, 144, 165, 240)
        val list = ArrayList<Int>()
        for (s in baseSteps) {
            if (s < maxHz - 2) list.add(s)
        }
        if (list.isEmpty() || list.last() != maxHz) {
            list.add(maxHz)
        }
        return list.toIntArray()
    }

    fun getSavedVideoTargetFps(context: Context): Int {
        val maxHz = getDeviceMaxRefreshRate(context)
        val prefs = context.getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
        val saved = prefs.getInt("video_target_fps", maxHz)
        return saved.coerceIn(15, maxHz)
    }

    // --- 2GB / Low-RAM Optimization Engine (Auto-enabled on <= 3.2 GB RAM phones like Galaxy A10s) ---
    fun getDeviceTotalRamGb(context: Context): Float {
        return try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val mi = ActivityManager.MemoryInfo()
            am.getMemoryInfo(mi)
            (mi.totalMem.toDouble() / (1024.0 * 1024.0 * 1024.0)).toFloat()
        } catch (_: Throwable) {
            4.0f
        }
    }

    fun isAutoLowRamDevice(context: Context): Boolean {
        return try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            am.isLowRamDevice || getDeviceTotalRamGb(context) <= 3.2f
        } catch (_: Throwable) {
            false
        }
    }

    fun isLowRamMode(context: Context): Boolean {
        val prefs = context.getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
        return if (prefs.contains("low_ram_mode")) {
            prefs.getBoolean("low_ram_mode", false)
        } else {
            isAutoLowRamDevice(context)
        }
    }

    fun setLowRamMode(context: Context, enabled: Boolean) {
        context.getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
            .edit().putBoolean("low_ram_mode", enabled).apply()
    }

    fun getResolutionScalePercent(context: Context): Int {
        val prefs = context.getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
        if (!prefs.contains("low_ram_res_scale_pct")) {
            return if (isLowRamMode(context)) 55 else 100
        }
        return prefs.getInt("low_ram_res_scale_pct", if (isLowRamMode(context)) 55 else 100).coerceIn(35, 100)
    }

    fun setResolutionScalePercent(context: Context, pct: Int) {
        context.getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
            .edit().putInt("low_ram_res_scale_pct", pct.coerceIn(35, 100)).apply()
    }

    private fun align8(v: Int): Int = ((v + 4) / 8) * 8

    fun calcScaledDim(baseDim: Int, minDim: Int, pct: Int): Int =
        align8((baseDim * (pct.coerceIn(35, 100) / 100f)).toInt()).coerceIn(minDim, baseDim)

    fun getNativeScreenShortSide(context: Context): Int {
        val dm = context.resources.displayMetrics
        val shortPx = minOf(dm.widthPixels, dm.heightPixels)
        return if (shortPx > 0) shortPx else 1080
    }

    fun getNativeScreenLongSide(context: Context): Int {
        val dm = context.resources.displayMetrics
        val longPx = maxOf(dm.widthPixels, dm.heightPixels)
        return if (longPx > 0) longPx else 2400
    }

    fun getNativeWallpaperBaseDim(context: Context): Int =
        align8((getNativeScreenLongSide(context) * 1.10f).toInt()).coerceIn(2400, 3840)

    fun getNativeOverlayBaseWidth(context: Context): Int =
        align8(getNativeScreenShortSide(context)).coerceIn(720, 1440)

    fun getMaxPhotoDim(context: Context): Int {
        val base = if (isLowRamMode(context)) 2400 else getNativeWallpaperBaseDim(context)
        return calcScaledDim(base, 720, getResolutionScalePercent(context))
    }

    fun getMaxCropOutDim(context: Context): Int {
        val base = if (isLowRamMode(context)) 2200 else getNativeWallpaperBaseDim(context)
        return calcScaledDim(base, 720, getResolutionScalePercent(context))
    }

    fun getMaxTextureDim(context: Context): Int {
        val base = if (isLowRamMode(context)) 2400 else getNativeWallpaperBaseDim(context)
        return calcScaledDim(base, 720, getResolutionScalePercent(context))
    }

    fun getOverlayWidth(context: Context): Int {
        val base = if (isLowRamMode(context)) 720 else getNativeOverlayBaseWidth(context)
        return calcScaledDim(base, 360, getResolutionScalePercent(context))
    }

    fun getMiganMaxRoi(context: Context): Int =
        if (isLowRamMode(context)) calcScaledDim(640, 256, getResolutionScalePercent(context)) else 640

    fun useRgb565Textures(context: Context): Boolean =
        isLowRamMode(context) && getResolutionScalePercent(context) <= 85

    fun getOnnxThreads(context: Context): Int =
        if (isLowRamMode(context) && getResolutionScalePercent(context) <= 75) 1 else 2

    fun formatResolutionScaleSummary(context: Context, pct: Int, lowRam: Boolean): String {
        val sw = getNativeScreenShortSide(context)
        val sh = getNativeScreenLongSide(context)
        val texBase = if (lowRam) 2400 else getNativeWallpaperBaseDim(context)
        val ovBase = if (lowRam) 720 else getNativeOverlayBaseWidth(context)
        val tex = calcScaledDim(texBase, 720, pct)
        val ov = calcScaledDim(ovBase, 360, pct)
        val colorFmt = if (lowRam && pct <= 85) "16-bit RGB565" else "32-bit ARGB"
        val tag = if (pct >= 100 && !lowRam) "Native Full" else if (lowRam) "Low-RAM" else "Scaled"
        return "Display: ${sw}×${sh} ($tag)\nWallpaper: ${tex}px • Clock: ${ov}px • $colorFmt"
    }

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
                    } else {
                        if (v.getTag(TAG_IS_ACCENT_BTN_ICON) == null && v.iconTint?.defaultColor == defaultAccent) {
                            v.setTag(TAG_IS_ACCENT_BTN_ICON, true)
                        }
                        if (v.getTag(TAG_IS_ACCENT_BTN_ICON) == true) {
                            v.iconTint = ColorStateList.valueOf(pal.accent)
                        }
                        if (v.getTag(TAG_IS_ACCENT_TEXT) == null && v.currentTextColor == defaultAccent) {
                            v.setTag(TAG_IS_ACCENT_TEXT, true)
                        }
                        if (v.getTag(TAG_IS_ACCENT_TEXT) == true) {
                            v.setTextColor(pal.accent)
                        }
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
                    if (v.getTag(TAG_IS_ACCENT_ICON) == null && v.imageTintList?.defaultColor == defaultAccent) {
                        v.setTag(TAG_IS_ACCENT_ICON, true)
                    }
                    if (v.getTag(TAG_IS_ACCENT_ICON) == true) {
                        v.imageTintList = ColorStateList.valueOf(pal.accent)
                    }
                }
                is TextView -> {
                    val baseTxt = (v.getTag(TAG_BASE_TEXT_PX) as? Float) ?: v.textSize.also { v.setTag(TAG_BASE_TEXT_PX, it) }
                    v.setTextSize(TypedValue.COMPLEX_UNIT_PX, baseTxt * txtScale)
                    if (v.getTag(TAG_IS_ACCENT_TEXT) == null && v.currentTextColor == defaultAccent) {
                        v.setTag(TAG_IS_ACCENT_TEXT, true)
                    }
                    if (v.getTag(TAG_IS_ACCENT_TEXT) == true) {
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


    /**
     * Clean, structured, card-based list of all ways to remove the native OS lockscreen clock
     * (device-specific steps, System Settings, Non-Root ADB/Shizuku, Root su force-hide/restore, and Zero-Overlap mode).
     */

    /**
     * Styles any AlertDialog into Spatial3D v5's dark rounded Material You / Android 17 popup card
     * (#16171C surface, 24dp corners, #2E303B hairline stroke, and accented action buttons).
     */
    fun stylePopupDialog(context: Context, dialog: AlertDialog): AlertDialog {
        val pal = getPalette(context)
        val density = context.resources.displayMetrics.density
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 24f * density
            setColor(Color.parseColor("#16171C"))
            setStroke((1f * density).toInt().coerceAtLeast(1), Color.parseColor("#2E303B"))
        }
        dialog.setOnShowListener {
            dialog.window?.setBackgroundDrawable(bg)
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(pal.accent)
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(Color.parseColor("#A0ABC0"))
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.setTextColor(pal.accent)
        }
        return dialog
    }

    fun showRemoveOsClockDialog(
        activity: Activity,
        onUseOsClockInstead: (() -> Unit)? = null
    ) {
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        val pal = getPalette(activity)
        val brand = (android.os.Build.MANUFACTURER ?: "Android").trim()
        val model = (android.os.Build.MODEL ?: "").trim()
        val lower = brand.lowercase()

        val oemSteps = when {
            lower.contains("samsung") -> listOf(
                "1. One UI (Full — S / A3x+ / Flagships)" to
                    "Install Good Lock → ClockFace from Galaxy Store → Lock screen → Create (+) → delete clock → add single space (\" \") → Apply.",
                "2. One UI Core (Galaxy A10s / A0x / M-series)" to
                    "One UI Core blocks official Good Lock. Go to Settings → Lock screen → Clock style → pick the smallest/cleanest style, or try Fine Lock (Play Store) + ClockFace APK if supported, or use Zero-Overlap Mode below.",
                "3. One UI 7 / 8+ Quick Opacity" to
                    "Long-press Lock screen → tap Clock → Color Wheel → drag Opacity to 0% and shrink size."
            )
            lower.contains("xiaomi") || lower.contains("redmi") || lower.contains("poco") -> listOf(
                "1. MIUI / HyperOS Themes App" to
                    "Open Themes → search \"Invisible Clock\" or \"Blank Lockscreen\" → apply to Lock style only.",
                "2. Lockscreen Customize" to
                    "Long-press Lock screen → Customize → pick minimal clock and reduce opacity/size.",
                "3. Custom ROMs (AxionOS / AOSP)" to
                    "Settings → Lock screen → disable default clock or enable Minimal / Clean clock."
            )
            lower.contains("vivo") || lower.contains("iqoo") -> listOf(
                "1. FuntouchOS / OriginOS Style" to
                    "Settings → Lock screen & wallpaper → Lock screen settings → Lock screen style → pick smallest clock.",
                "2. Zero-Overlap Recommended" to
                    "FuntouchOS restricts hiding the system clock fully. Tap \"Use OS Clock Instead\" below for clean 3D depth with zero double-clock."
            )
            lower.contains("oneplus") || lower.contains("oppo") || lower.contains("realme") -> listOf(
                "1. OxygenOS / ColorOS / Realme UI" to
                    "Settings → Wallpapers & style → Flux themes / Lock screen clock → choose minimal style or lowest transparency.",
                "2. Zero-Overlap Mode" to
                    "Keep native Flux clock while running Spatial3D's 3D depth wallpaper & custom texts."
            )
            else -> listOf(
                "1. System Lockscreen Settings" to
                    "Open Display / Lock screen settings below to minimize or disable the default ROM clock.",
                "2. Zero-Overlap Mode" to
                    "Android blocks non-root apps from removing SystemUI clocks directly. Use ADB/Root below or tap \"Use OS Clock Instead\"."
            )
        }

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(12))
        }

        root.addView(TextView(activity).apply {
            text = "Device: $brand $model"
            textSize = 12f
            setTextColor(pal.accent)
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(dp(2), 0, 0, dp(10))
        })

        fun addInfoCard(title: String, body: String) {
            val card = MaterialCardView(activity).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
                radius = dp(13).toFloat()
                setCardBackgroundColor(Color.parseColor("#1D1E25"))
                strokeWidth = dp(1)
                strokeColor = Color.parseColor("#2E303B")
                cardElevation = 0f
            }
            val inner = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
            }
            inner.addView(TextView(activity).apply {
                text = title
                textSize = 12.5f
                setTextColor(Color.WHITE)
                setTypeface(null, android.graphics.Typeface.BOLD)
                setPadding(0, 0, 0, dp(4))
            })
            inner.addView(TextView(activity).apply {
                text = body
                textSize = 11.5f
                setTextColor(Color.parseColor("#CAC4D0"))
                setLineSpacing(3f, 1.15f)
            })
            card.addView(inner)
            root.addView(card)
        }

        // Prominent 1-Tap Full-Screen Lockscreen Overlay Toggle Card (works on unsupported phones like Galaxy A10s!)
        val overlayCard = MaterialCardView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
            radius = dp(14).toFloat()
            setCardBackgroundColor(Color.parseColor("#23242E"))
            strokeWidth = dp(1)
            strokeColor = pal.accent
            cardElevation = 0f
        }
        val overlayInner = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        val swOverlay = SwitchMaterial(activity).apply {
            text = "Overlay Wallpaper Above Native Clock"
            textSize = 13f
            setTextColor(Color.WHITE)
            setTypeface(null, android.graphics.Typeface.BOLD)
            val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
            thumbTintList = ColorStateList(states, intArrayOf(pal.accent, Color.parseColor("#938F99")))
            trackTintList = ColorStateList(states, intArrayOf(pal.container, Color.parseColor("#35343C")))
            isChecked = LockOverlayService.isEnabled(activity)
            setOnCheckedChangeListener { buttonView, checked ->
                if (checked && !android.provider.Settings.canDrawOverlays(activity)) {
                    LockOverlayService.setEnabled(activity, true)
                    Toast.makeText(activity, "Grant 'Display over other apps' for Spatial3D to enable Lock Overlay", Toast.LENGTH_LONG).show()
                    try {
                        val intent = android.content.Intent(
                            android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            android.net.Uri.parse("package:${activity.packageName}")
                        )
                        activity.startActivity(intent)
                    } catch (_: Exception) {}
                } else {
                    LockOverlayService.setEnabled(activity, checked)
                    Toast.makeText(
                        activity,
                        if (checked) "Lockscreen Overlay ON — swipe up or double-tap to unlock" else "Lockscreen Overlay OFF",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
        overlayInner.addView(swOverlay)
        overlayInner.addView(TextView(activity).apply {
            text = "Best for unsupported phones (Galaxy A10s / One UI Core / FuntouchOS). Renders your full 3D wallpaper, custom clock & tilt directly ABOVE the native OS clock. Swipe up or double-tap to unlock."
            textSize = 11.5f
            setTextColor(Color.parseColor("#CAC4D0"))
            setLineSpacing(2f, 1.15f)
            setPadding(0, dp(4), 0, 0)
        })
        overlayCard.addView(overlayInner)
        root.addView(overlayCard)

        oemSteps.forEach { (t, b) -> addInfoCard(t, b) }

        addInfoCard(
            "Non-Root ADB / Shizuku Method",
            "Works without root on AOSP & supported ROMs by toggling secure clock flags (lockscreen_clock_enabled=0, lock_screen_show_clock=0)."
        )

        val btnOpenSettings = MaterialButton(activity).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(44)).apply { bottomMargin = dp(8) }
            text = "Open System Lock Settings"
            textSize = 12f; cornerRadius = dp(12)
            backgroundTintList = ColorStateList.valueOf(Color.parseColor("#2B2930"))
            setTextColor(Color.parseColor("#E6E1E5"))
            setOnClickListener {
                try {
                    activity.startActivity(android.content.Intent(android.provider.Settings.ACTION_DISPLAY_SETTINGS))
                } catch (_: Exception) {
                    try { activity.startActivity(android.content.Intent(android.provider.Settings.ACTION_SETTINGS)) } catch (_: Exception) {}
                }
            }
        }
        val btnCopyAdb = MaterialButton(activity).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(44)).apply { bottomMargin = dp(8) }
            text = "Copy ADB / Shizuku Command"
            textSize = 12f; cornerRadius = dp(12)
            backgroundTintList = ColorStateList.valueOf(pal.container)
            setTextColor(pal.onContainer)
            setOnClickListener {
                val cb = activity.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cb.setPrimaryClip(android.content.ClipData.newPlainText("ADB Hide Clock", getAdbForceHideCommand()))
                Toast.makeText(activity, "ADB command copied! Run via PC ADB or Shizuku.", Toast.LENGTH_LONG).show()
            }
        }
        val btnForceRoot = MaterialButton(activity).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(44)).apply { bottomMargin = dp(8) }
            text = "Force Remove OS Clock (Root / su)"
            textSize = 12f; cornerRadius = dp(12)
            backgroundTintList = ColorStateList.valueOf(pal.accent)
            setTextColor(pal.onAccent)
            setOnClickListener {
                val (_, msg) = runForceOsClockRoot(hide = true)
                Toast.makeText(activity, msg, Toast.LENGTH_LONG).show()
            }
        }
        val btnRestoreRoot = MaterialButton(activity).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(42)).apply { bottomMargin = dp(4) }
            text = "Restore Default OS Clock (Root)"
            textSize = 11.5f; cornerRadius = dp(12)
            backgroundTintList = ColorStateList.valueOf(Color.parseColor("#2B2930"))
            setTextColor(Color.parseColor("#CAC4D0"))
            setOnClickListener {
                val (_, msg) = runForceOsClockRoot(hide = false)
                Toast.makeText(activity, msg, Toast.LENGTH_LONG).show()
            }
        }

        root.addView(btnOpenSettings)
        root.addView(btnCopyAdb)
        root.addView(btnForceRoot)
        root.addView(btnRestoreRoot)

        val scroll = ScrollView(activity).apply { addView(root) }
        val builder = AlertDialog.Builder(activity)
            .setTitle("Remove Native OS Clock")
            .setView(scroll)
            .setNegativeButton("Close", null)

        if (onUseOsClockInstead != null) {
            builder.setNeutralButton("Use OS Clock Instead") { _, _ -> onUseOsClockInstead() }
        }
        stylePopupDialog(activity, builder.create()).show()
    }

    fun getAdbForceHideCommand(): String =
        "adb shell \"settings put secure lockscreen_clock_enabled 0; settings put secure lock_screen_show_clock 0; settings put secure lock_screen_custom_clock_face ''\""
}
