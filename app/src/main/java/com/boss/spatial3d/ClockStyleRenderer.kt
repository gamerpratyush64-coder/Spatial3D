package com.boss.spatial3d

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Camera
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.os.BatteryManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

data class CustomTextItem(
    val id: String = "txt_${System.currentTimeMillis()}",
    val text: String = "NEVER SETTLE",
    val xPos: Float = 0.50f,
    val yPos: Float = 0.62f,
    val sizeFactor: Float = 1.0f,
    val fontId: Int = 0,
    val alphaPct: Int = 90,
    val behindSubject: Boolean = true,
    val colorInt: Int = Color.WHITE,
    val rotX: Float = 0f,
    val rotY: Float = 0f,
    val rotZ: Float = 0f
)

object CustomTextStore {
    private fun keyFor(target: String): String = when (target) {
        "home" -> "home_custom_texts_json"
        "live_lock" -> "live_lock_custom_texts_json"
        "live_home" -> "live_home_custom_texts_json"
        else -> "lock_custom_texts_json"
    }

    fun load(context: Context, target: String = "lock"): MutableList<CustomTextItem> {
        val p = context.getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
        val raw = p.getString(keyFor(target), null)
        if (raw != null) {
            return parseArray(raw)
        }
        // Migrate legacy single custom text on Lockscreen if present
        if (target == "lock") {
            val legacy = p.getString("clock_custom_text", "") ?: ""
            if (legacy.isNotBlank()) {
                val migrated = mutableListOf(
                    CustomTextItem(
                        id = "txt_legacy",
                        text = legacy,
                        xPos = p.getFloat("clock_custom_text_x", 0.50f),
                        yPos = p.getFloat("clock_custom_text_y", 0.62f),
                        sizeFactor = p.getFloat("clock_custom_text_size", 1.0f),
                        fontId = p.getInt("clock_custom_text_font", 0),
                        alphaPct = 90,
                        behindSubject = p.getBoolean("clock_text_behind", true),
                        colorInt = p.getInt("clock_color_int", Color.WHITE)
                    )
                )
                save(context, target, migrated)
                return migrated
            }
        }
        return mutableListOf()
    }

    fun save(context: Context, target: String, items: List<CustomTextItem>) {
        val arr = JSONArray()
        for (it in items) {
            arr.put(JSONObject().apply {
                put("id", it.id)
                put("text", it.text)
                put("xPos", it.xPos.toDouble())
                put("yPos", it.yPos.toDouble())
                put("sizeFactor", it.sizeFactor.toDouble())
                put("fontId", it.fontId)
                put("alphaPct", it.alphaPct.coerceIn(10, 100))
                put("behindSubject", it.behindSubject)
                put("colorInt", it.colorInt)
                put("rotX", it.rotX.toDouble())
                put("rotY", it.rotY.toDouble())
                put("rotZ", it.rotZ.toDouble())
            })
        }
        context.getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
            .edit().putString(keyFor(target), arr.toString()).apply()
    }

    private fun parseArray(raw: String): MutableList<CustomTextItem> {
        val out = mutableListOf<CustomTextItem>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val txt = o.optString("text", "")
                if (txt.isBlank()) continue
                out.add(
                    CustomTextItem(
                        id = o.optString("id", "txt_$i"),
                        text = txt,
                        xPos = o.optDouble("xPos", 0.50).toFloat().coerceIn(0.10f, 0.90f),
                        yPos = o.optDouble("yPos", 0.62).toFloat().coerceIn(0.10f, 0.90f),
                        sizeFactor = o.optDouble("sizeFactor", 1.0).toFloat().coerceIn(0.40f, 2.0f),
                        fontId = o.optInt("fontId", 0),
                        alphaPct = o.optInt("alphaPct", 90).coerceIn(10, 100),
                        behindSubject = o.optBoolean("behindSubject", true),
                        colorInt = o.optInt("colorInt", Color.WHITE),
                        rotX = o.optDouble("rotX", 0.0).toFloat().coerceIn(-55f, 55f),
                        rotY = o.optDouble("rotY", 0.0).toFloat().coerceIn(-55f, 55f),
                        rotZ = o.optDouble("rotZ", 0.0).toFloat().coerceIn(-180f, 180f)
                    )
                )
            }
        } catch (_: Exception) {}
        return out
    }
}

data class CustomClockSpec(
    val id: String,
    val name: String,
    val mode: String = "wide",
    val scaleX: Float = 0.85f,
    val scaleY: Float = 1.45f,
    val letterSpacing: Float = -0.04f,
    val strokeWidthRatio: Float = 0.009f,
    val showColon: Boolean = true,
    val fontFamily: String = "condensed",
    val accentHex: String? = null
)

data class ClockConfig(
    val enabled: Boolean = true,
    val style: Int = 0,
    val customClockId: String? = null,
    val customFontPath: String? = null,
    val stacked: Boolean = false,
    val dualTone: Boolean = true,
    val datePos: Int = 0,
    val fontId: Int = 0,
    val colorInt: Int = Color.WHITE,
    val autoColor: Boolean = false,
    val clockAlphaPct: Int = 100,
    val sizeFactor: Float = 1.0f,
    val xPos: Float = 0.50f,
    val yPos: Float = 0.36f,
    val behindSubject: Boolean = true,
    val alignment: Int = 0,
    val infoMode: Int = 0,
    val showBattery: Boolean = true,
    val showAlarm: Boolean = true,
    val showWeekday: Boolean = true,
    val customText: String = "",
    val customTextSize: Float = 1.0f,
    val customTextX: Float = 0.50f,
    val customTextY: Float = 0.62f,
    val customTextFontId: Int = 0,
    val customTextBehind: Boolean = true,
    val rotX: Float = 0f,
    val rotY: Float = 0f,
    val rotZ: Float = 0f,
    val showOnHome: Boolean = false,
    val adaptiveResize: Boolean = true
) {
    companion object {
        private fun pfx(isLive: Boolean): String = if (isLive) "live_" else ""

        fun loadActive(context: Context): ClockConfig {
            val isLive = context.getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
                .getBoolean("use_video_bg", false)
            return load(context, isLive)
        }

        fun load(context: Context, isLive: Boolean = false): ClockConfig {
            val p = context.getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
            if (isLive && !p.getBoolean("live_clock_initialized", false)) {
                // First-time seed from static clock so Live starts with a clean usable clock, then stays 100% separate!
                val initial = load(context, false)
                save(context, initial, true)
                p.edit().putBoolean("live_clock_initialized", true).apply()
                return initial
            }
            val pre = pfx(isLive)
            return ClockConfig(
                enabled = p.getBoolean("${pre}clock_enabled", true),
                style = p.getInt("${pre}clock_style", 0),
                customClockId = p.getString("${pre}clock_custom_id", null),
                customFontPath = p.getString("${pre}clock_custom_font", null),
                stacked = p.getBoolean("${pre}clock_stacked", false),
                dualTone = p.getBoolean("${pre}clock_dual_tone", true),
                datePos = p.getInt("${pre}clock_date_pos", 0),
                fontId = p.getInt("${pre}clock_font", 0),
                colorInt = p.getInt("${pre}clock_color_int", Color.WHITE),
                autoColor = p.getBoolean("${pre}clock_auto_color", false),
                clockAlphaPct = p.getInt("${pre}clock_alpha_pct", 100).coerceIn(10, 100),
                sizeFactor = p.getFloat("${pre}clock_size", 1.0f),
                xPos = p.getFloat("${pre}clock_x", 0.50f),
                yPos = p.getFloat("${pre}clock_y", 0.36f),
                behindSubject = p.getBoolean("${pre}clock_behind", true),
                alignment = p.getInt("${pre}clock_align", 0),
                infoMode = p.getInt("${pre}clock_info_mode", 0),
                showBattery = p.getBoolean("${pre}clock_show_bat", true),
                showAlarm = p.getBoolean("${pre}clock_show_alarm", true),
                showWeekday = p.getBoolean("${pre}clock_show_weekday", true),
                customText = p.getString("${pre}clock_custom_text", "") ?: "",
                customTextSize = p.getFloat("${pre}clock_custom_text_size", 1.0f),
                customTextX = p.getFloat("${pre}clock_custom_text_x", 0.50f),
                customTextY = p.getFloat("${pre}clock_custom_text_y", 0.62f),
                customTextFontId = p.getInt("${pre}clock_custom_text_font", 0),
                customTextBehind = p.getBoolean("${pre}clock_text_behind", true),
                rotX = p.getFloat("${pre}clock_rot_x", 0f).coerceIn(-55f, 55f),
                rotY = p.getFloat("${pre}clock_rot_y", 0f).coerceIn(-55f, 55f),
                rotZ = p.getFloat("${pre}clock_rot_z", 0f).coerceIn(-180f, 180f),
                showOnHome = p.getBoolean("${pre}clock_show_on_home", false),
                adaptiveResize = p.getBoolean("${pre}clock_adaptive_resize", true)
            )
        }

        fun save(context: Context, c: ClockConfig, isLive: Boolean = false) {
            val pre = pfx(isLive)
            val ed = context.getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE).edit()
                .putBoolean("${pre}clock_enabled", c.enabled)
                .putInt("${pre}clock_style", c.style)
                .putString("${pre}clock_custom_id", c.customClockId)
                .putString("${pre}clock_custom_font", c.customFontPath)
                .putBoolean("${pre}clock_stacked", c.stacked)
                .putBoolean("${pre}clock_dual_tone", c.dualTone)
                .putInt("${pre}clock_date_pos", c.datePos)
                .putInt("${pre}clock_font", c.fontId)
                .putInt("${pre}clock_color_int", c.colorInt)
                .putBoolean("${pre}clock_auto_color", c.autoColor)
                .putInt("${pre}clock_alpha_pct", c.clockAlphaPct.coerceIn(10, 100))
                .putFloat("${pre}clock_size", c.sizeFactor)
                .putFloat("${pre}clock_x", c.xPos)
                .putFloat("${pre}clock_y", c.yPos)
                .putBoolean("${pre}clock_behind", c.behindSubject)
                .putInt("${pre}clock_align", c.alignment)
                .putInt("${pre}clock_info_mode", c.infoMode)
                .putBoolean("${pre}clock_show_bat", c.showBattery)
                .putBoolean("${pre}clock_show_alarm", c.showAlarm)
                .putBoolean("${pre}clock_show_weekday", c.showWeekday)
                .putString("${pre}clock_custom_text", c.customText)
                .putFloat("${pre}clock_custom_text_size", c.customTextSize)
                .putFloat("${pre}clock_custom_text_x", c.customTextX)
                .putFloat("${pre}clock_custom_text_y", c.customTextY)
                .putInt("${pre}clock_custom_text_font", c.customTextFontId)
                .putBoolean("${pre}clock_text_behind", c.customTextBehind)
                .putFloat("${pre}clock_rot_x", c.rotX)
                .putFloat("${pre}clock_rot_y", c.rotY)
                .putFloat("${pre}clock_rot_z", c.rotZ)
                .putBoolean("${pre}clock_show_on_home", c.showOnHome)
                .putBoolean("${pre}clock_adaptive_resize", c.adaptiveResize)
            if (isLive) ed.putBoolean("live_clock_initialized", true)
            ed.apply()
        }
    }
}

object ClockStyleRenderer {

    val STYLE_NAMES = listOf(
        "Flux Tall",
        "Split Outline",
        "Block Outline",
        "Dot Matrix",
        "Cyber HUD",
        "Radial Analog",
        "Stencil Tech",
        "Gotham Inline",
        "Ultra Tall",
        "Tall Fade",
        "Mirror Reflect",
        "Hairline Tall",
        "Triple Side",
        "3D Extrude",
        "Neon Cyber",
        "Kinetic Split",
        "Swiss Bold",
        "Glass Pill",
        "Liquid Glass",
        "OOS Flux",
        "Nothing Dot",
        "Pixel Bold",
        "Chromatic 3D",
        "Retro Flip",
        "Adaptive Doom",
        "Frosted Round"
    )


    // Pair(fontId, Display Label): 0 = Default (each clock face keeps its own native font), 1..10 = override
    val CLOCK_FONT_OPTIONS = listOf(
        0 to "Default",
        10 to "Condensed",
        1 to "Clean Sans",
        2 to "Editorial Serif",
        3 to "Tech Mono",
        5 to "Poster Black",
        6 to "Sport Italic",
        7 to "Thin Hairline",
        8 to "Classic Italic",
        9 to "Medium Soft",
        4 to "Custom .ttf"
    )

    val CLOCK_FONT_NAMES = CLOCK_FONT_OPTIONS.map { it.second }

    val TEXT_FONT_NAMES = listOf(
        "Poster Black",
        "Condensed",
        "Hairline",
        "Classic Serif",
        "Tech Mono",
        "Sport Italic",
        "Wide Impact",
        "Hollow Outline",
        "Custom .ttf",
        "Neon Glow",
        "3D Shadow",
        "Retro Pixel",
        "Brush Script",
        "Double Outline",
        "Liquid Glass",
        "Chrome Metal",
        "Gradient Pop",
        "Chromatic RGB",
        "Editorial Serif",
        "Bubble Bold"
    )

    val TEXT_FONT_OPTIONS = TEXT_FONT_NAMES.mapIndexed { idx, name -> idx to name }
        .filter { it.first != 8 } + listOf(8 to "Custom .ttf")

    val PRESET_COLORS = intArrayOf(
        Color.WHITE,
        Color.parseColor("#111318"),
        Color.parseColor("#FF3B5C"),
        Color.parseColor("#FF8A00"),
        Color.parseColor("#FFD600"),
        Color.parseColor("#00E676"),
        Color.parseColor("#38BDF8"),
        Color.parseColor("#D0BCFF")
    )

    private val DOT_FONT = mapOf(
        '0' to arrayOf("01110", "10001", "10011", "10101", "11001", "10001", "01110"),
        '1' to arrayOf("00100", "01100", "00100", "00100", "00100", "00100", "01110"),
        '2' to arrayOf("01110", "10001", "00001", "00110", "01000", "10000", "11111"),
        '3' to arrayOf("11110", "00001", "00001", "01110", "00001", "00001", "11110"),
        '4' to arrayOf("00010", "00110", "01010", "10010", "11111", "00010", "00010"),
        '5' to arrayOf("11111", "10000", "11110", "00001", "00001", "10001", "01110"),
        '6' to arrayOf("01110", "10000", "11110", "10001", "10001", "10001", "01110"),
        '7' to arrayOf("11111", "00001", "00010", "00100", "01000", "01000", "01000"),
        '8' to arrayOf("01110", "10001", "10001", "01110", "10001", "10001", "01110"),
        '9' to arrayOf("01110", "10001", "10001", "01111", "00001", "00010", "01100"),
        ':' to arrayOf("000", "010", "010", "000", "010", "010", "000")
    )

    private var cachedFontPath: String? = null
    private var cachedTypeface: Typeface? = null

    fun needsSecondTicks(style: Int): Boolean = style == 5 || style == 7 || style == 12 || style == 16

    fun loadAutoExtractedColor(context: Context?): Int {
        if (context == null) return Color.parseColor("#F8FAFC")
        return context.getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
            .getInt("clock_auto_extracted_color", Color.parseColor("#F8FAFC"))
    }

    fun saveAutoExtractedColor(context: Context, colorInt: Int) {
        context.getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
            .edit().putInt("clock_auto_extracted_color", colorInt).apply()
    }

    /**
     * Real Auto Color Extraction:
     * Samples the wallpaper region right behind the clock (xPos, yPos) to measure brightness,
     * and scans the whole wallpaper for a vibrant accent color.
     * - On bright/white wallpapers (luma > 165): returns a crisp dark charcoal or rich darkened accent so the clock pops!
     * - On dark wallpapers (luma <= 165): returns a luminous pastel tint derived from the wallpaper's accent (or crisp white).
     */
    fun computeAutoColor(photo: Bitmap, xPos: Float = 0.50f, yPos: Float = 0.36f): Int {
        val w = photo.width; val h = photo.height
        if (w < 8 || h < 8) return Color.parseColor("#F8FAFC")

        val sw = minOf(120, w)
        val sh = maxOf(8, (h.toFloat() / w * sw).toInt())
        val small = Bitmap.createScaledBitmap(photo, sw, sh, true)
        val px = IntArray(sw * sh)
        small.getPixels(px, 0, sw, 0, 0, sw, sh)
        small.recycle()

        // 1) Measure average luminance right behind the clock box
        val cx = (sw * xPos.coerceIn(0.15f, 0.85f)).toInt()
        val cy = (sh * yPos.coerceIn(0.12f, 0.85f)).toInt()
        val rx = maxOf(4, (sw * 0.28f).toInt())
        val ry = maxOf(4, (sh * 0.14f).toInt())
        var lumaSum = 0.0; var lumaCnt = 0
        for (y in maxOf(0, cy - ry)..minOf(sh - 1, cy + ry)) {
            val row = y * sw
            for (x in maxOf(0, cx - rx)..minOf(sw - 1, cx + rx)) {
                val c = px[row + x]
                val luma = 0.299 * Color.red(c) + 0.587 * Color.green(c) + 0.114 * Color.blue(c)
                lumaSum += luma; lumaCnt++
            }
        }
        val avgLuma = if (lumaCnt > 0) (lumaSum / lumaCnt).toFloat() else 128f

        // 2) Find most vibrant accent hue in the wallpaper (e.g. red car rims, neon sky, sunset)
        val hsv = FloatArray(3)
        var bestSatScore = 0f
        var bestHue = 220f
        var bestSat = 0f
        for (i in px.indices step 2) {
            Color.colorToHSV(px[i], hsv)
            val s = hsv[1]; val v = hsv[2]
            if (s > 0.28f && v > 0.22f && v < 0.96f) {
                val score = s * (1f - kotlin.math.abs(v - 0.60f))
                if (score > bestSatScore) {
                    bestSatScore = score
                    bestHue = hsv[0]
                    bestSat = s
                }
            }
        }

        return if (avgLuma > 162f) {
            // Bright background behind clock -> use rich dark accent or deep ink
            if (bestSatScore > 0.30f) {
                Color.HSVToColor(floatArrayOf(bestHue, minOf(0.88f, bestSat), 0.36f))
            } else {
                Color.parseColor("#161820")
            }
        } else {
            // Dark background behind clock -> use bright luminous pastel tint or pure crisp white
            if (bestSatScore > 0.32f) {
                Color.HSVToColor(floatArrayOf(bestHue, minOf(0.32f, bestSat * 0.45f), 0.98f))
            } else {
                Color.parseColor("#F8FAFC")
            }
        }
    }

    fun computeAndSaveAutoColor(context: Context, photo: Bitmap, xPos: Float = 0.50f, yPos: Float = 0.36f): Int {
        val c = computeAutoColor(photo, xPos, yPos)
        saveAutoExtractedColor(context, c)
        return c
    }

    /**
     * Renders a crisp mini visual thumbnail of a specific clock face for the Clock Studio visual slider.
     */
    fun renderStylePreviewBitmap(
        context: Context,
        styleIdx: Int,
        customClockId: String?,
        width: Int = 180,
        height: Int = 136,
        colorInt: Int = Color.WHITE
    ): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.TRANSPARENT)
        val demoDate = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 10)
            set(Calendar.MINUTE, 24)
            set(Calendar.SECOND, 35)
        }.time
        val previewCfg = ClockConfig(
            enabled = true,
            style = styleIdx,
            customClockId = customClockId,
            stacked = false,
            dualTone = true,
            datePos = 2,
            infoMode = 2,
            colorInt = colorInt,
            autoColor = false,
            clockAlphaPct = 100,
            sizeFactor = if (styleIdx == 7 || styleIdx == 12) 0.62f else 0.92f,
            xPos = 0.50f,
            yPos = 0.52f
        )
        try {
            drawClock(canvas, width, height, previewCfg, now = demoDate, context = context, drawClockPart = true, drawTextPart = false)
        } catch (_: Exception) {}
        return bmp
    }


    private fun getCustomClocksDir(context: Context): File = File(context.filesDir, "custom_clocks").apply { mkdirs() }
    private fun getCustomFontsDir(context: Context): File = File(context.filesDir, "custom_fonts").apply { mkdirs() }

    fun importCustomClockJson(context: Context, uri: Uri): CustomClockSpec {
        val raw = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            ?: throw IllegalStateException("Could not read clock file")
        val json = JSONObject(raw)
        val id = "clk_${System.currentTimeMillis()}"
        json.put("id", id)
        File(getCustomClocksDir(context), "$id.json").writeText(json.toString(2))
        return parseSpec(id, json)
    }

    fun importCustomFont(context: Context, uri: Uri): String {
        val outFile = File(getCustomFontsDir(context), "font_${System.currentTimeMillis()}.ttf")
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(outFile).use { output -> input.copyTo(output) }
        } ?: throw IllegalStateException("Could not read font file")
        Typeface.createFromFile(outFile)
        return outFile.absolutePath
    }

    fun listCustomClocks(context: Context): List<CustomClockSpec> {
        val dir = getCustomClocksDir(context)
        return dir.listFiles { f -> f.extension.equals("json", ignoreCase = true) }
            ?.sortedBy { it.name }
            ?.mapNotNull { file ->
                try { parseSpec(file.nameWithoutExtension, JSONObject(file.readText())) } catch (_: Exception) { null }
            } ?: emptyList()
    }

    fun loadCustomClock(context: Context, id: String?): CustomClockSpec? {
        if (id.isNullOrEmpty()) return null
        val file = File(getCustomClocksDir(context), "$id.json")
        if (!file.exists()) return null
        return try { parseSpec(id, JSONObject(file.readText())) } catch (_: Exception) { null }
    }

    fun deleteCustomClock(context: Context, id: String) {
        File(getCustomClocksDir(context), "$id.json").delete()
    }

    private fun parseSpec(id: String, j: JSONObject): CustomClockSpec {
        return CustomClockSpec(
            id = id,
            name = j.optString("name", "Custom"),
            mode = j.optString("mode", "wide").lowercase(Locale.US),
            scaleX = j.optDouble("scaleX", 0.85).toFloat().coerceIn(0.4f, 2.0f),
            scaleY = j.optDouble("scaleY", 1.45).toFloat().coerceIn(0.5f, 2.6f),
            letterSpacing = j.optDouble("letterSpacing", -0.04).toFloat().coerceIn(-0.15f, 0.35f),
            strokeWidthRatio = j.optDouble("strokeWidthRatio", 0.009).toFloat().coerceIn(0.003f, 0.03f),
            showColon = j.optBoolean("showColon", true),
            fontFamily = j.optString("fontFamily", "condensed").lowercase(Locale.US),
            accentHex = if (j.has("accentHex") && !j.isNull("accentHex")) j.optString("accentHex") else null
        )
    }

    private fun loadImportedTypeface(path: String?): Typeface? {
        if (path.isNullOrEmpty()) return null
        if (cachedFontPath == path && cachedTypeface != null) return cachedTypeface
        val f = File(path)
        if (!f.exists()) return null
        return try {
            val tf = Typeface.createFromFile(f)
            cachedFontPath = path
            cachedTypeface = tf
            tf
        } catch (_: Exception) { null }
    }

    private fun resolveTypeface(config: ClockConfig): Typeface {
        if (config.fontId == 4) {
            loadImportedTypeface(config.customFontPath)?.let { return it }
        }
        return when (config.fontId) {
            1 -> Typeface.create("sans-serif", Typeface.BOLD)
            2 -> Typeface.create(Typeface.SERIF, Typeface.BOLD)
            3 -> Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            5 -> Typeface.create("sans-serif-black", Typeface.BOLD)
            6 -> Typeface.create("sans-serif-black", Typeface.BOLD_ITALIC)
            7 -> Typeface.create("sans-serif-thin", Typeface.NORMAL)
            8 -> Typeface.create(Typeface.SERIF, Typeface.BOLD_ITALIC)
            9 -> Typeface.create("sans-serif-medium", Typeface.NORMAL)
            10 -> Typeface.create("sans-serif-condensed", Typeface.BOLD)
            else -> Typeface.create("sans-serif-condensed", Typeface.BOLD)
        }
    }

    fun drawTextOnlyLayer(
        canvas: Canvas,
        width: Int,
        height: Int,
        textItems: List<CustomTextItem>,
        customFontPath: String?,
        behindPass: Boolean
    ) {
        if (width < 20 || height < 20) return
        for (item in textItems) {
            if (item.behindSubject == behindPass && item.text.isNotBlank()) {
                drawCustomTextItem(canvas, width, height, item, customFontPath)
            }
        }
    }

    fun drawLayer(
        canvas: Canvas,
        width: Int,
        height: Int,
        config: ClockConfig,
        behindPass: Boolean,
        now: Date = Date(),
        context: Context? = null,
        textItems: List<CustomTextItem>? = null
    ) {
        if (width < 20 || height < 20) return
        val items = textItems ?: (if (context != null) CustomTextStore.load(context, "lock") else emptyList())
        drawTextOnlyLayer(canvas, width, height, items, config.customFontPath, behindPass)

        val wantClock = config.enabled && (config.behindSubject == behindPass)
        if (wantClock) {
            drawClock(canvas, width, height, config, now, context, drawClockPart = true, drawTextPart = false)
        }
    }

    fun drawClock(
        canvas: Canvas,
        width: Int,
        height: Int,
        config: ClockConfig,
        now: Date = Date(),
        context: Context? = null,
        drawClockPart: Boolean = true,
        drawTextPart: Boolean = true
    ) {
        if (width < 20 || height < 20) return
        val baseColor = if (config.autoColor) loadAutoExtractedColor(context) else config.colorInt
        val alphaScale = (config.clockAlphaPct.coerceIn(10, 100) / 100f)
        val primaryAlpha = (248 * alphaScale).toInt().coerceIn(20, 255)
        val secondaryAlpha = (175 * alphaScale).toInt().coerceIn(16, 220)
        val infoAlpha = (225 * alphaScale).toInt().coerceIn(18, 255)

        val primaryColor = applyAlpha(baseColor, primaryAlpha)
        val secondaryColor = if (config.dualTone) {
            when (baseColor) {
                Color.WHITE, Color.parseColor("#F8FAFC") -> Color.argb(secondaryAlpha, 195, 205, 220)
                Color.parseColor("#111318") -> Color.argb(secondaryAlpha, 65, 75, 92)
                else -> applyAlpha(baseColor, secondaryAlpha)
            }
        } else primaryColor

        val typeface = resolveTypeface(config)

        if (drawTextPart && context != null) {
            val items = CustomTextStore.load(context, "lock")
            for (item in items) {
                drawCustomTextItem(canvas, width, height, item, config.customFontPath)
            }
        }

        if (!drawClockPart || !config.enabled) return

        val hh = SimpleDateFormat("HH", Locale.getDefault()).format(now)
        val mm = SimpleDateFormat("mm", Locale.getDefault()).format(now)
        val ss = SimpleDateFormat("ss", Locale.getDefault()).format(now)
        val infoStr = buildInfoLine(config, now, context)

        val cx = width * config.xPos.coerceIn(0.10f, 0.90f)
        val cy = height * config.yPos.coerceIn(0.10f, 0.90f)

        val infoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = applyAlpha(baseColor, infoAlpha)
            this.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            textAlign = Paint.Align.CENTER
            textSize = width * 0.039f * config.sizeFactor.coerceIn(0.75f, 1.25f)
            letterSpacing = 0.08f
        }

        val has3d = kotlin.math.abs(config.rotX) > 0.2f || kotlin.math.abs(config.rotY) > 0.2f || kotlin.math.abs(config.rotZ) > 0.2f
        if (has3d) {
            canvas.save()
            apply3dCameraTransform(canvas, cx, cy, config.rotX, config.rotY, config.rotZ)
        }

        if (config.customClockId != null && context != null) {
            val spec = loadCustomClock(context, config.customClockId)
            if (spec != null) {
                drawCustomSpecClock(canvas, width, cx, cy, hh, mm, ss, infoStr, config, spec, typeface, baseColor, primaryColor, secondaryColor, infoPaint, alphaScale)
                if (has3d) canvas.restore()
                return
            }
        }

        when (config.style) {
            0 -> drawFluxTall(canvas, width, cx, cy, hh, mm, infoStr, config, typeface, primaryColor, secondaryColor, infoPaint)
            1 -> drawSplitOutline(canvas, width, cx, cy, hh, mm, infoStr, config, typeface, primaryColor, secondaryColor, infoPaint)
            2 -> drawBlockOutline(canvas, width, cx, cy, hh, mm, infoStr, config, typeface, primaryColor, secondaryColor, infoPaint)
            3 -> drawDotMatrix(canvas, width, cx, cy, hh, mm, infoStr, config, primaryColor, secondaryColor, infoPaint)
            4 -> drawCyberHud(canvas, width, cx, cy, hh, mm, infoStr, config, typeface, primaryColor, infoPaint, alphaScale)
            5 -> drawRadialAnalog(canvas, width, cx, cy, now, infoStr, config, primaryColor, secondaryColor, infoPaint)
            6 -> drawStencilTech(canvas, width, cx, cy, hh, mm, infoStr, config, primaryColor, secondaryColor, infoPaint)
            7 -> drawGothamInline(canvas, width, cx, cy, hh, mm, ss, infoStr, config, primaryColor, infoPaint)
            8 -> drawUltraTall(canvas, width, cx, cy, hh, mm, infoStr, config, typeface, primaryColor, secondaryColor, infoPaint)
            9 -> drawTallFade(canvas, width, cx, cy, hh, mm, infoStr, config, typeface, baseColor, infoPaint, alphaScale)
            10 -> drawMirrorReflect(canvas, width, cx, cy, hh, mm, infoStr, config, typeface, primaryColor, infoPaint, alphaScale)
            11 -> drawHairlineTall(canvas, width, cx, cy, hh, mm, infoStr, config, primaryColor, secondaryColor, infoPaint)
            12 -> drawTripleSide(canvas, width, cx, cy, hh, mm, ss, infoStr, config, typeface, primaryColor, secondaryColor, infoPaint)
            13 -> draw3dExtrude(canvas, width, cx, cy, hh, mm, infoStr, config, typeface, baseColor, primaryColor, infoPaint, alphaScale)
            14 -> drawNeonCyber(canvas, width, cx, cy, hh, mm, infoStr, config, typeface, baseColor, primaryColor, infoPaint, alphaScale)
            15 -> drawKineticSplit(canvas, width, cx, cy, hh, mm, infoStr, config, typeface, primaryColor, secondaryColor, infoPaint)
            16 -> drawSwissBold(canvas, width, cx, cy, hh, mm, ss, infoStr, config, typeface, primaryColor, secondaryColor, infoPaint)
            17 -> drawGlassPill(canvas, width, cx, cy, hh, mm, infoStr, config, typeface, baseColor, primaryColor, infoPaint, alphaScale)
            18 -> drawLiquidGlassClock(canvas, width, cx, cy, hh, mm, infoStr, config, typeface, baseColor, infoPaint, alphaScale)
            19 -> drawOosFluxClock(canvas, width, cx, cy, hh, mm, infoStr, config, typeface, primaryColor, infoPaint, alphaScale)
            20 -> drawNothingDotClock(canvas, width, cx, cy, hh, mm, infoStr, config, primaryColor, secondaryColor, infoPaint)
            21 -> drawPixelBoldClock(canvas, width, cx, cy, hh, mm, infoStr, config, primaryColor, secondaryColor, infoPaint)
            22 -> drawChromatic3dClock(canvas, width, cx, cy, hh, mm, infoStr, config, typeface, primaryColor, infoPaint, alphaScale)
            23 -> drawRetroFlipClock(canvas, width, cx, cy, hh, mm, infoStr, config, typeface, primaryColor, infoPaint, alphaScale)
            24 -> drawAdaptiveDoomClock(canvas, width, height, cx, cy, hh, mm, infoStr, config, typeface, primaryColor, infoPaint, context)
            25 -> drawFrostedRoundClock(canvas, width, cx, cy, hh, mm, infoStr, config, baseColor, infoPaint, alphaScale)
        }
        if (has3d) canvas.restore()
    }


    fun measureCustomTextBounds(
        w: Int, h: Int,
        item: CustomTextItem, customFontPath: String?
    ): android.graphics.RectF {
        val text = item.text.trim().uppercase(Locale.getDefault())
        val cx = w * item.xPos.coerceIn(0.10f, 0.90f)
        val cy = h * item.yPos.coerceIn(0.10f, 0.90f)
        if (text.isEmpty() || w <= 0 || h <= 0) {
            return android.graphics.RectF(cx - 40f, cy - 24f, cx + 40f, cy + 24f)
        }

        var sx = 0.92f
        var sy = 1.22f
        val tf = when (item.fontId) {
            1 -> { sx = 0.78f; sy = 1.40f; Typeface.create("sans-serif-condensed", Typeface.BOLD) }
            2 -> { sx = 0.85f; sy = 1.35f; Typeface.create("sans-serif-thin", Typeface.NORMAL) }
            3 -> { sx = 0.96f; sy = 1.12f; Typeface.create(Typeface.SERIF, Typeface.BOLD) }
            4 -> { sx = 0.95f; sy = 1.10f; Typeface.create(Typeface.MONOSPACE, Typeface.BOLD) }
            5 -> { sx = 0.95f; sy = 1.18f; Typeface.create("sans-serif-black", Typeface.BOLD_ITALIC) }
            6 -> { sx = 1.18f; sy = 1.02f; Typeface.create("sans-serif-black", Typeface.BOLD) }
            7 -> { sx = 0.94f; sy = 1.22f; Typeface.create("sans-serif-black", Typeface.BOLD) }
            8 -> loadImportedTypeface(customFontPath) ?: Typeface.create("sans-serif-black", Typeface.BOLD)
            else -> Typeface.create("sans-serif-black", Typeface.BOLD)
        }

        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = tf
            textSize = w * 0.21f * item.sizeFactor.coerceIn(0.40f, 2.0f)
            letterSpacing = 0.04f
        }

        val lines = text.split("\n").take(3)
        var maxLineW = 0f
        for (line in lines) {
            val lw = p.measureText(line)
            if (lw > maxLineW) maxLineW = lw
        }
        val fm = p.fontMetrics
        val singleLineH = (fm.descent - fm.ascent) * 0.84f
        val lineStep = p.textSize * 0.96f
        val totalTextH = singleLineH + (lines.size - 1) * lineStep

        val boxW = maxOf(w * 0.22f, maxLineW * sx + w * 0.09f)
        val boxH = maxOf(h * 0.075f, totalTextH * sy + h * 0.04f)
        return android.graphics.RectF(
            cx - boxW * 0.5f,
            cy - boxH * 0.5f,
            cx + boxW * 0.5f,
            cy + boxH * 0.5f
        )
    }

    private fun apply3dCameraTransform(canvas: Canvas, cx: Float, cy: Float, rotX: Float, rotY: Float, rotZ: Float) {
        val cam = Camera()
        val mat = Matrix()
        cam.save()
        cam.setLocation(0f, 0f, -14f)
        if (kotlin.math.abs(rotX) > 0.1f) cam.rotateX(rotX)
        if (kotlin.math.abs(rotY) > 0.1f) cam.rotateY(rotY)
        if (kotlin.math.abs(rotZ) > 0.1f) cam.rotateZ(-rotZ)
        cam.getMatrix(mat)
        cam.restore()
        mat.preTranslate(-cx, -cy)
        mat.postTranslate(cx, cy)
        canvas.concat(mat)
    }

    private fun drawCustomTextItem(
        canvas: Canvas, w: Int, h: Int,
        item: CustomTextItem, customFontPath: String?
    ) {
        val text = item.text.trim().uppercase(Locale.getDefault())
        if (text.isEmpty()) return

        var sx = 0.92f
        var sy = 1.22f
        var mode = 0 // 0=fill, 1=outline, 2=neon, 3=3d_shadow, 4=double_outline
        val tf = when (item.fontId) {
            1 -> { sx = 0.78f; sy = 1.40f; Typeface.create("sans-serif-condensed", Typeface.BOLD) }
            2 -> { sx = 0.85f; sy = 1.35f; Typeface.create("sans-serif-thin", Typeface.NORMAL) }
            3 -> { sx = 0.96f; sy = 1.12f; Typeface.create(Typeface.SERIF, Typeface.BOLD) }
            4 -> { sx = 0.95f; sy = 1.10f; Typeface.create(Typeface.MONOSPACE, Typeface.BOLD) }
            5 -> { sx = 0.95f; sy = 1.18f; Typeface.create("sans-serif-black", Typeface.BOLD_ITALIC) }
            6 -> { sx = 1.18f; sy = 1.02f; Typeface.create("sans-serif-black", Typeface.BOLD) }
            7 -> { mode = 1; sx = 0.94f; sy = 1.22f; Typeface.create("sans-serif-black", Typeface.BOLD) }
            8 -> loadImportedTypeface(customFontPath) ?: Typeface.create("sans-serif-black", Typeface.BOLD)
            9 -> { mode = 2; sx = 0.94f; sy = 1.24f; Typeface.create("sans-serif-condensed", Typeface.BOLD) }
            10 -> { mode = 3; sx = 0.95f; sy = 1.20f; Typeface.create("sans-serif-black", Typeface.BOLD) }
            11 -> { sx = 1.04f; sy = 1.06f; Typeface.create(Typeface.MONOSPACE, Typeface.BOLD) }
            12 -> { sx = 0.98f; sy = 1.14f; Typeface.create(Typeface.SERIF, Typeface.BOLD_ITALIC) }
            13 -> { mode = 4; sx = 0.94f; sy = 1.22f; Typeface.create("sans-serif-black", Typeface.BOLD) }
            14 -> { mode = 5; sx = 0.94f; sy = 1.24f; Typeface.create("sans-serif-black", Typeface.BOLD) }
            15 -> { mode = 6; sx = 0.96f; sy = 1.18f; Typeface.create("sans-serif-black", Typeface.BOLD) }
            16 -> { mode = 7; sx = 0.94f; sy = 1.20f; Typeface.create("sans-serif-black", Typeface.BOLD) }
            17 -> { mode = 8; sx = 0.95f; sy = 1.22f; Typeface.create("sans-serif-condensed", Typeface.BOLD) }
            18 -> { sx = 0.90f; sy = 1.15f; Typeface.create(Typeface.SERIF, Typeface.NORMAL) }
            19 -> { mode = 9; sx = 1.02f; sy = 1.12f; Typeface.create("sans-serif-black", Typeface.BOLD) }
            else -> Typeface.create("sans-serif-black", Typeface.BOLD)
        }

        val alphaInt = ((item.alphaPct.coerceIn(10, 100) / 100f) * 255f).toInt().coerceIn(20, 255)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = applyAlpha(item.colorInt, alphaInt)
            typeface = tf
            textAlign = Paint.Align.CENTER
            textSize = w * 0.21f * item.sizeFactor.coerceIn(0.40f, 2.0f)
            letterSpacing = when (item.fontId) { 11 -> 0.12f; 18 -> 0.22f; else -> 0.04f }
            if (mode == 1) {
                style = Paint.Style.STROKE
                strokeWidth = w * 0.0085f * item.sizeFactor.coerceIn(0.6f, 1.5f)
            }
        }

        val cx = w * item.xPos.coerceIn(0.10f, 0.90f)
        val cy = h * item.yPos.coerceIn(0.10f, 0.90f)
        val lines = text.split("\n").take(3)
        val lineStep = p.textSize * 0.96f
        val startY = cy - ((lines.size - 1) * lineStep) * 0.5f

        canvas.save()
        if (kotlin.math.abs(item.rotX) > 0.2f || kotlin.math.abs(item.rotY) > 0.2f || kotlin.math.abs(item.rotZ) > 0.2f) {
            apply3dCameraTransform(canvas, cx, cy, item.rotX, item.rotY, item.rotZ)
        }
        canvas.scale(sx, sy, cx, cy)
        val fm = p.fontMetrics
        val baselineShift = -(fm.ascent + fm.descent) * 0.5f

        lines.forEachIndexed { idx, line ->
            val ty = startY + idx * lineStep + baselineShift
            when (mode) {
                2 -> { // Neon Glow
                    val glowP = Paint(p).apply {
                        color = applyAlpha(item.colorInt, (alphaInt * 0.35f).toInt())
                        style = Paint.Style.STROKE
                        strokeWidth = w * 0.022f * item.sizeFactor.coerceIn(0.5f, 1.4f)
                    }
                    val coreP = Paint(p).apply { color = applyAlpha(Color.WHITE, alphaInt) }
                    canvas.drawText(line, cx, ty, glowP)
                    canvas.drawText(line, cx, ty, p)
                    canvas.drawText(line, cx, ty, coreP)
                }
                3 -> { // 3D Extruded Shadow
                    val stepOff = w * 0.0045f * item.sizeFactor.coerceIn(0.5f, 1.4f)
                    val shP = Paint(p).apply { color = applyAlpha(Color.BLACK, (alphaInt * 0.52f).toInt()) }
                    for (layer in 6 downTo 1) {
                        canvas.drawText(line, cx + layer * stepOff, ty + layer * stepOff, shP)
                    }
                    canvas.drawText(line, cx, ty, p)
                }
                4 -> { // Double Outline
                    val outerP = Paint(p).apply {
                        style = Paint.Style.STROKE
                        strokeWidth = w * 0.015f * item.sizeFactor.coerceIn(0.6f, 1.4f)
                        color = applyAlpha(item.colorInt, (alphaInt * 0.48f).toInt())
                    }
                    val innerP = Paint(p).apply {
                        style = Paint.Style.STROKE
                        strokeWidth = w * 0.0055f * item.sizeFactor.coerceIn(0.6f, 1.4f)
                    }
                    canvas.drawText(line, cx, ty, outerP)
                    canvas.drawText(line, cx, ty, innerP)
                }
                5 -> { // Liquid Glass
                    val fillGlass = Paint(p).apply {
                        shader = LinearGradient(cx, ty - p.textSize, cx, ty + p.textSize * 0.2f,
                            applyAlpha(Color.WHITE, (alphaInt * 0.55f).toInt()),
                            applyAlpha(item.colorInt, (alphaInt * 0.22f).toInt()), Shader.TileMode.CLAMP)
                    }
                    val rim = Paint(p).apply {
                        style = Paint.Style.STROKE; strokeWidth = w * 0.007f * item.sizeFactor.coerceIn(0.6f, 1.4f)
                        color = applyAlpha(Color.WHITE, (alphaInt * 0.92f).toInt())
                    }
                    canvas.drawText(line, cx, ty, fillGlass)
                    canvas.drawText(line, cx, ty, rim)
                }
                6 -> { // Chrome Metal
                    val chrome = Paint(p).apply {
                        shader = LinearGradient(cx, ty - p.textSize * 0.9f, cx, ty + p.textSize * 0.15f,
                            intArrayOf(applyAlpha(Color.WHITE, alphaInt), applyAlpha(Color.parseColor("#6B7280"), alphaInt), applyAlpha(Color.parseColor("#111318"), alphaInt), applyAlpha(Color.WHITE, alphaInt)),
                            floatArrayOf(0f, 0.45f, 0.52f, 1f), Shader.TileMode.CLAMP)
                    }
                    canvas.drawText(line, cx, ty, chrome)
                }
                7 -> { // Gradient Pop
                    val grad = Paint(p).apply {
                        shader = LinearGradient(cx - w * 0.3f, ty - p.textSize, cx + w * 0.3f, ty,
                            applyAlpha(Color.parseColor("#FF5C77"), alphaInt),
                            applyAlpha(Color.parseColor("#8B5CF6"), alphaInt), Shader.TileMode.CLAMP)
                    }
                    canvas.drawText(line, cx, ty, grad)
                }
                8 -> { // Chromatic RGB Split
                    val off = w * 0.012f * item.sizeFactor.coerceIn(0.5f, 1.5f)
                    val cyanP = Paint(p).apply { color = applyAlpha(Color.parseColor("#00F0FF"), (alphaInt * 0.78f).toInt()) }
                    val magP = Paint(p).apply { color = applyAlpha(Color.parseColor("#FF2A85"), (alphaInt * 0.78f).toInt()) }
                    canvas.drawText(line, cx - off, ty, cyanP)
                    canvas.drawText(line, cx + off, ty, magP)
                    canvas.drawText(line, cx, ty, p)
                }
                9 -> { // Bubble Bold
                    val outP = Paint(p).apply {
                        style = Paint.Style.STROKE; strokeWidth = w * 0.022f * item.sizeFactor.coerceIn(0.5f, 1.5f)
                        strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND
                        color = applyAlpha(Color.parseColor("#111318"), (alphaInt * 0.85f).toInt())
                    }
                    canvas.drawText(line, cx, ty, outP)
                    canvas.drawText(line, cx, ty, p)
                }
                else -> canvas.drawText(line, cx, ty, p)
            }
        }
        canvas.restore()
    }

    private fun drawGothamInline(
        canvas: Canvas, w: Int, cx: Float, cy: Float,
        hh: String, mm: String, ss: String, info: String,
        cfg: ClockConfig, c1: Int, infoPaint: Paint
    ) {
        val digitW = w * 0.255f * cfg.sizeFactor
        val digitH = digitW * 1.06f
        val colGap = digitW * 0.22f
        val rowGap = digitH * 0.24f

        val totalW = digitW * 2f + colGap
        val totalH = digitH * 3f + rowGap * 2f
        val startX = cx - totalW * 0.5f
        val startY = cy - totalH * 0.5f

        val outerStroke = digitW * 0.245f
        val innerCut = digitW * 0.088f

        val outerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = c1; style = Paint.Style.STROKE; strokeWidth = outerStroke
            strokeCap = Paint.Cap.SQUARE; strokeJoin = Paint.Join.MITER
        }
        val clearPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.TRANSPARENT; style = Paint.Style.STROKE; strokeWidth = innerCut
            strokeCap = Paint.Cap.SQUARE; strokeJoin = Paint.Join.MITER
            xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
        }
        val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = c1; style = Paint.Style.FILL }

        val pad = outerStroke * 1.2f
        val saveId = canvas.saveLayer(startX - pad, startY - pad, startX + totalW + pad, startY + totalH + pad, null)

        listOf(hh, mm, ss).forEachIndexed { rIdx, pair ->
            val ry = startY + rIdx * (digitH + rowGap)
            for (cIdx in 0..1) {
                val ch = pair.getOrNull(cIdx) ?: '0'
                val rx = startX + cIdx * (digitW + colGap)
                val path = buildGothamDigitPath(ch, rx, ry, digitW, digitH)
                canvas.drawPath(path, outerPaint)
                canvas.drawPath(path, clearPaint)
                val barY = ry + digitH + outerStroke * 0.34f
                val barH = outerStroke * 0.24f
                canvas.drawRect(rx, barY, rx + digitW, barY + barH, barPaint)
            }
        }
        canvas.restoreToCount(saveId)

        if (info.isNotEmpty()) {
            val maxSz = maxOf(10f, w * 0.055f)
            val minSz = minOf(maxSz, maxOf(8f, w * 0.025f))
            val gothamDatePaint = Paint(infoPaint).apply {
                typeface = if (cfg.fontId != 0) resolveTypeface(cfg) else Typeface.create("sans-serif-black", Typeface.BOLD)
                textSize = (w * 0.036f * cfg.sizeFactor).coerceIn(minSz, maxSz)
                letterSpacing = 0.16f
            }
            val cleanInfo = info.replace(",", ".")
            when (cfg.datePos) {
                0 -> canvas.drawText(cleanInfo, cx, startY - outerStroke * 0.95f, gothamDatePaint)
                1 -> canvas.drawText(cleanInfo, cx, startY + totalH + outerStroke * 1.85f, gothamDatePaint)
            }
        }
    }

    private fun buildGothamDigitPath(ch: Char, x: Float, y: Float, w: Float, h: Float): Path {
        val p = Path()
        val l = x + w * 0.12f; val r = x + w * 0.88f
        val t = y + h * 0.10f; val m = y + h * 0.50f; val b = y + h * 0.88f
        val cx = x + w * 0.52f
        when (ch) {
            '0' -> { p.moveTo(l, t); p.lineTo(r, t); p.lineTo(r, b); p.lineTo(l, b); p.close() }
            '1' -> { p.moveTo(l + w * 0.08f, t + h * 0.10f); p.lineTo(cx, t); p.lineTo(cx, b); p.moveTo(l, b); p.lineTo(r, b) }
            '2' -> { p.moveTo(l, t + h * 0.08f); p.lineTo(l, t); p.lineTo(r, t); p.lineTo(r, m); p.lineTo(l, m); p.lineTo(l, b); p.lineTo(r, b) }
            '3' -> { p.moveTo(l, t); p.lineTo(r, t); p.lineTo(r, b); p.lineTo(l, b); p.moveTo(l + w * 0.16f, m); p.lineTo(r, m) }
            '4' -> { p.moveTo(r - w * 0.12f, b); p.lineTo(r - w * 0.12f, t); p.lineTo(l, m + h * 0.08f); p.lineTo(r, m + h * 0.08f) }
            '5' -> { p.moveTo(r, t); p.lineTo(l, t); p.lineTo(l, m); p.lineTo(r, m); p.lineTo(r, b); p.lineTo(l, b) }
            '6' -> { p.moveTo(r, t); p.lineTo(l, t); p.lineTo(l, b); p.lineTo(r, b); p.lineTo(r, m); p.lineTo(l, m) }
            '7' -> { p.moveTo(l, t); p.lineTo(r, t); p.lineTo(cx - w * 0.08f, b) }
            '8' -> { p.moveTo(l, t); p.lineTo(r, t); p.lineTo(r, b); p.lineTo(l, b); p.close(); p.moveTo(l, m); p.lineTo(r, m) }
            '9' -> { p.moveTo(l, b); p.lineTo(r, b); p.lineTo(r, t); p.lineTo(l, t); p.lineTo(l, m); p.lineTo(r, m) }
        }
        return p
    }

    private fun drawCustomSpecClock(
        canvas: Canvas, w: Int, cx: Float, cy: Float,
        hh: String, mm: String, ss: String, info: String,
        cfg: ClockConfig, spec: CustomClockSpec, userTf: Typeface,
        baseColor: Int, c1: Int, c2: Int, infoPaint: Paint, alphaScale: Float
    ) {
        val tf = if (cfg.fontId == 4) userTf else when (spec.fontFamily) {
            "sans" -> Typeface.create("sans-serif", Typeface.BOLD)
            "serif" -> Typeface.create(Typeface.SERIF, Typeface.BOLD)
            "mono" -> Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            "thin" -> Typeface.create("sans-serif-thin", Typeface.NORMAL)
            "black" -> Typeface.create("sans-serif-black", Typeface.BOLD)
            else -> userTf
        }
        val sep = if (spec.showColon) ":" else ""
        val p1 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = c1; typeface = tf; textAlign = Paint.Align.CENTER
            letterSpacing = spec.letterSpacing; textSize = w * 0.36f * cfg.sizeFactor
        }
        val p2 = Paint(p1).apply { color = c2 }

        when (spec.mode) {
            "stacked" -> {
                val gap = p1.textSize * 0.56f
                canvas.save(); canvas.scale(spec.scaleX, spec.scaleY, cx, cy)
                canvas.drawText(hh, cx, cy - gap * 0.22f, p1); canvas.drawText(mm, cx, cy + gap * 1.18f, p2); canvas.restore()
                drawInfoAt(canvas, cx, cy, p1.textSize * 1.25f, info, cfg.datePos, infoPaint)
            }
            "outline" -> {
                p1.style = Paint.Style.STROKE; p1.strokeWidth = w * spec.strokeWidthRatio * cfg.sizeFactor
                val fm = p1.fontMetrics; val base = cy - (fm.ascent + fm.descent) * 0.5f
                canvas.save(); canvas.scale(spec.scaleX, spec.scaleY, cx, cy); canvas.drawText("$hh$sep$mm", cx, base, p1); canvas.restore()
                drawInfoAt(canvas, cx, cy, p1.textSize * 0.72f, info, cfg.datePos, infoPaint)
            }
            "split_outline" -> {
                p2.style = Paint.Style.STROKE; p2.strokeWidth = w * spec.strokeWidthRatio * cfg.sizeFactor
                val w1 = p1.measureText("$hh$sep"); val w2 = p2.measureText(mm); val startX = cx - (w1 + w2) * 0.5f
                p1.textAlign = Paint.Align.LEFT; p2.textAlign = Paint.Align.LEFT
                val fm = p1.fontMetrics; val base = cy - (fm.ascent + fm.descent) * 0.5f
                canvas.save(); canvas.scale(spec.scaleX, spec.scaleY, cx, cy)
                canvas.drawText("$hh$sep", startX, base, p1); canvas.drawText(mm, startX + w1, base, p2); canvas.restore()
                drawInfoAt(canvas, cx, cy, p1.textSize * 0.75f, info, cfg.datePos, infoPaint)
            }
            "fade" -> {
                val halfH = p1.textSize * 0.9f
                p1.shader = LinearGradient(cx, cy - halfH * 0.6f, cx, cy + halfH * 0.6f, applyAlpha(baseColor, (245 * alphaScale).toInt()), applyAlpha(baseColor, (20 * alphaScale).toInt()), Shader.TileMode.CLAMP)
                val fm = p1.fontMetrics; val base = cy - (fm.ascent + fm.descent) * 0.5f
                canvas.save(); canvas.scale(spec.scaleX, spec.scaleY, cx, cy); canvas.drawText("$hh$sep$mm", cx, base, p1); canvas.restore()
                drawInfoAt(canvas, cx, cy, p1.textSize * 0.85f, info, cfg.datePos, infoPaint)
            }
            "triple" -> {
                p1.textSize = w * 0.27f * cfg.sizeFactor; p2.textSize = p1.textSize; val step = p1.textSize * 0.92f
                canvas.save(); canvas.scale(spec.scaleX, spec.scaleY * 0.75f, cx, cy)
                canvas.drawText(hh, cx, cy - step * 0.65f, p1); canvas.drawText(mm, cx, cy + step * 0.35f, p1); canvas.drawText(ss, cx, cy + step * 1.35f, p2); canvas.restore()
                drawInfoAt(canvas, cx, cy, step * 1.45f, info, cfg.datePos, infoPaint)
            }
            else -> {
                val w1 = p1.measureText("$hh$sep"); val w2 = p2.measureText(mm); val startX = cx - (w1 + w2) * 0.5f
                p1.textAlign = Paint.Align.LEFT; p2.textAlign = Paint.Align.LEFT
                val fm = p1.fontMetrics; val base = cy - (fm.ascent + fm.descent) * 0.5f
                canvas.save(); canvas.scale(spec.scaleX, spec.scaleY, cx, cy)
                canvas.drawText("$hh$sep", startX, base, p1); canvas.drawText(mm, startX + w1, base, p2); canvas.restore()
                drawInfoAt(canvas, cx, cy, p1.textSize * 0.75f, info, cfg.datePos, infoPaint)
            }
        }
    }

    private fun buildInfoLine(cfg: ClockConfig, now: Date, context: Context?): String {
        if (cfg.infoMode == 2 || cfg.datePos == 2) return ""
        val dateFmt = if (cfg.showWeekday) "EEE, dd MMM" else "dd MMM"
        val datePart = SimpleDateFormat(dateFmt, Locale.getDefault()).format(now).uppercase(Locale.getDefault())
        if (cfg.infoMode == 1) return datePart
        val parts = mutableListOf(datePart)
        if (context != null && cfg.showBattery) { val bat = readBatteryPct(context); if (bat >= 0) parts.add("$bat%") }
        if (context != null && cfg.showAlarm) { val alarm = readNextAlarm(context); if (alarm != null) parts.add("⏰ $alarm") }
        return parts.joinToString("  •  ")
    }

    private fun readBatteryPct(context: Context): Int = try {
        val i = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val lvl = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        if (lvl >= 0 && scale > 0) (lvl * 100) / scale else -1
    } catch (_: Exception) { -1 }

    private fun readNextAlarm(context: Context): String? = try {
        val info = (context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager)?.nextAlarmClock
        if (info != null) SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(info.triggerTime)) else null
    } catch (_: Exception) { null }

    private fun drawFluxTall(canvas: Canvas, w: Int, cx: Float, cy: Float, hh: String, mm: String, info: String, cfg: ClockConfig, tf: Typeface, c1: Int, c2: Int, infoPaint: Paint) {
        val p1 = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = c1; typeface = tf; textAlign = Paint.Align.CENTER; letterSpacing = -0.055f }
        val p2 = Paint(p1).apply { color = c2 }
        if (cfg.stacked) {
            p1.textSize = w * 0.36f * cfg.sizeFactor; p2.textSize = p1.textSize; val halfGap = p1.textSize * 0.62f
            canvas.save(); canvas.scale(0.86f, 1.38f, cx, cy); canvas.drawText(hh, cx, cy - halfGap * 0.25f, p1); canvas.drawText(mm, cx, cy + halfGap * 1.15f, p2); canvas.restore()
            drawInfoAt(canvas, cx, cy, p1.textSize * 1.35f, info, cfg.datePos, infoPaint)
        } else {
            p1.textSize = w * 0.42f * cfg.sizeFactor; p2.textSize = p1.textSize
            val w1 = p1.measureText(hh); val w2 = p2.measureText(mm); val startX = cx - (w1 + w2) * 0.5f
            canvas.save(); canvas.scale(0.84f, 1.52f, cx, cy)
            val fm = p1.fontMetrics; val base = cy - (fm.ascent + fm.descent) * 0.5f
            p1.textAlign = Paint.Align.LEFT; p2.textAlign = Paint.Align.LEFT
            canvas.drawText(hh, startX, base, p1); canvas.drawText(mm, startX + w1, base, p2); canvas.restore()
            drawInfoAt(canvas, cx, cy, p1.textSize * 0.78f, info, cfg.datePos, infoPaint)
        }
    }

    private fun drawSplitOutline(canvas: Canvas, w: Int, cx: Float, cy: Float, hh: String, mm: String, info: String, cfg: ClockConfig, tf: Typeface, c1: Int, c2: Int, infoPaint: Paint) {
        val fillP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = c1; typeface = tf; textAlign = Paint.Align.CENTER; style = Paint.Style.FILL; letterSpacing = -0.04f }
        val strokeP = Paint(fillP).apply { color = c1; style = Paint.Style.STROKE; strokeWidth = w * 0.0085f * cfg.sizeFactor }
        if (cfg.stacked) {
            fillP.textSize = w * 0.38f * cfg.sizeFactor; strokeP.textSize = fillP.textSize; val gap = fillP.textSize * 0.58f
            canvas.save(); canvas.scale(0.88f, 1.28f, cx, cy); canvas.drawText(hh, cx, cy - gap * 0.22f, fillP); canvas.drawText(mm, cx, cy + gap * 1.18f, strokeP); canvas.restore()
            drawInfoAt(canvas, cx, cy, fillP.textSize * 1.25f, info, cfg.datePos, infoPaint)
        } else {
            fillP.textSize = w * 0.37f * cfg.sizeFactor; strokeP.textSize = fillP.textSize
            val w1 = fillP.measureText("$hh:"); val w2 = strokeP.measureText(mm); val startX = cx - (w1 + w2) * 0.5f
            fillP.textAlign = Paint.Align.LEFT; strokeP.textAlign = Paint.Align.LEFT
            canvas.save(); canvas.scale(0.86f, 1.42f, cx, cy)
            val fm = fillP.fontMetrics; val base = cy - (fm.ascent + fm.descent) * 0.5f
            canvas.drawText("$hh:", startX, base, fillP); canvas.drawText(mm, startX + w1, base, strokeP); canvas.restore()
            drawInfoAt(canvas, cx, cy, fillP.textSize * 0.74f, info, cfg.datePos, infoPaint)
        }
    }

    private fun drawBlockOutline(canvas: Canvas, w: Int, cx: Float, cy: Float, hh: String, mm: String, info: String, cfg: ClockConfig, tf: Typeface, c1: Int, c2: Int, infoPaint: Paint) {
        val p1 = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = c1; typeface = if (cfg.fontId != 0) tf else Typeface.create("sans-serif-black", Typeface.BOLD); textAlign = Paint.Align.CENTER; style = Paint.Style.STROKE; strokeWidth = w * 0.011f * cfg.sizeFactor; strokeJoin = Paint.Join.MITER; letterSpacing = 0.02f }
        val p2 = Paint(p1).apply { color = c2 }
        if (cfg.stacked) {
            p1.textSize = w * 0.40f * cfg.sizeFactor; p2.textSize = p1.textSize; val gap = p1.textSize * 0.54f
            canvas.drawText(hh, cx, cy - gap * 0.12f, p1); canvas.drawText(mm, cx, cy + gap * 1.25f, p2)
            drawInfoAt(canvas, cx, cy, p1.textSize * 1.15f, info, cfg.datePos, infoPaint)
        } else {
            p1.textSize = w * 0.35f * cfg.sizeFactor; val fm = p1.fontMetrics; val base = cy - (fm.ascent + fm.descent) * 0.5f
            canvas.drawText("$hh:$mm", cx, base, p1); drawInfoAt(canvas, cx, cy, p1.textSize * 0.62f, info, cfg.datePos, infoPaint)
        }
    }

    private fun drawDotMatrix(canvas: Canvas, w: Int, cx: Float, cy: Float, hh: String, mm: String, info: String, cfg: ClockConfig, c1: Int, c2: Int, infoPaint: Paint) {
        val lines = if (cfg.stacked) listOf(hh, mm) else listOf("$hh:$mm")
        val dotR = w * 0.013f * cfg.sizeFactor; val step = dotR * 2.55f
        val p1 = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = c1; style = Paint.Style.FILL }
        val p2 = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = c2; style = Paint.Style.FILL }
        val lineH = step * 8.5f; val startY = cy - (lines.size * lineH) * 0.5f + step * 0.5f
        lines.forEachIndexed { lineIdx, line ->
            var totalCols = 0; line.forEach { ch -> totalCols += (DOT_FONT[ch]?.first()?.length ?: 3) + 1 }; totalCols -= 1
            var curX = cx - (totalCols * step) * 0.5f; val curY = startY + lineIdx * lineH
            line.forEachIndexed { charIdx, ch ->
                val grid = DOT_FONT[ch] ?: return@forEachIndexed
                val paint = if ((cfg.stacked && lineIdx == 1) || (!cfg.stacked && charIdx >= 3)) p2 else p1
                for (r in grid.indices) { val rowStr = grid[r]; for (c in rowStr.indices) { if (rowStr[c] == '1') canvas.drawCircle(curX + c * step, curY + r * step, dotR, paint) } }
                curX += (grid[0].length + 1) * step
            }
        }
        drawInfoAt(canvas, cx, cy, lines.size * lineH * 0.55f + step, info, cfg.datePos, infoPaint)
    }

    private fun drawCyberHud(canvas: Canvas, w: Int, cx: Float, cy: Float, hh: String, mm: String, info: String, cfg: ClockConfig, tf: Typeface, c1: Int, infoPaint: Paint, alphaScale: Float) {
        val rawAccent = if (cfg.colorInt == Color.WHITE && !cfg.autoColor) Color.parseColor("#FFD600") else c1
        val accent = applyAlpha(rawAccent, (245 * alphaScale).toInt().coerceIn(20, 255))
        val textP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent; typeface = tf; textAlign = Paint.Align.CENTER; textSize = w * 0.25f * cfg.sizeFactor; letterSpacing = 0.05f }
        val boxP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = applyAlpha(rawAccent, (195 * alphaScale).toInt().coerceIn(18, 220)); style = Paint.Style.STROKE; strokeWidth = w * 0.0055f }
        val dashP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent; style = Paint.Style.FILL }
        val boxW = w * 0.72f * cfg.sizeFactor.coerceIn(0.75f, 1.18f); val boxH = textP.textSize * 1.28f
        val left = cx - boxW * 0.5f; val right = cx + boxW * 0.5f; val top = cy - boxH * 0.5f; val bottom = cy + boxH * 0.5f; val cut = boxH * 0.18f
        val frame = Path().apply { moveTo(left + cut, top); lineTo(right, top); lineTo(right, bottom - cut); lineTo(right - cut, bottom); lineTo(left, bottom); lineTo(left, top + cut); close() }
        canvas.drawPath(frame, boxP)
        val barW = boxW * 0.06f; val barH = boxH * 0.06f
        for (i in 0..3) { val bx = cx - barW * 2.4f + i * barW * 1.3f; canvas.drawRect(bx, top - barH * 2.2f, bx + barW, top - barH * 1.2f, dashP) }
        val fm = textP.fontMetrics; val base = cy - (fm.ascent + fm.descent) * 0.5f
        canvas.drawText("$hh$mm", cx, base, textP)
        drawInfoAt(canvas, cx, cy, boxH * 0.68f, info, cfg.datePos, Paint(infoPaint).apply { color = accent })
    }

    private fun drawRadialAnalog(canvas: Canvas, w: Int, cx: Float, cy: Float, now: Date, info: String, cfg: ClockConfig, c1: Int, c2: Int, infoPaint: Paint) {
        val radius = w * 0.30f * cfg.sizeFactor
        val tickP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = c2; strokeCap = Paint.Cap.ROUND }
        val majorP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = c1; strokeCap = Paint.Cap.ROUND; strokeWidth = w * 0.009f }
        val accentDotP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = applyAlpha(Color.parseColor("#FF3B5C"), Color.alpha(c1)); style = Paint.Style.FILL }
        for (i in 0 until 60) {
            val angle = (i * 6.0 - 90.0) * PI / 180.0; val isMajor = i % 5 == 0
            val inner = radius * if (isMajor) 0.68f else 0.80f; val outer = radius
            val p = if (isMajor) majorP else tickP.apply { strokeWidth = w * 0.004f }
            canvas.drawLine(cx + (cos(angle) * inner).toFloat(), cy + (sin(angle) * inner).toFloat(), cx + (cos(angle) * outer).toFloat(), cy + (sin(angle) * outer).toFloat(), p)
        }
        val cal = Calendar.getInstance().apply { time = now }
        val hAng = ((cal.get(Calendar.HOUR) + cal.get(Calendar.MINUTE) / 60f) * 30.0 - 90.0) * PI / 180.0
        val mAng = ((cal.get(Calendar.MINUTE) + cal.get(Calendar.SECOND) / 60f) * 6.0 - 90.0) * PI / 180.0
        canvas.drawLine(cx, cy, cx + (cos(hAng) * radius * 0.48f).toFloat(), cy + (sin(hAng) * radius * 0.48f).toFloat(), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = c1; strokeWidth = w * 0.016f; strokeCap = Paint.Cap.ROUND })
        canvas.drawLine(cx, cy, cx + (cos(mAng) * radius * 0.72f).toFloat(), cy + (sin(mAng) * radius * 0.72f).toFloat(), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = c2; strokeWidth = w * 0.010f; strokeCap = Paint.Cap.ROUND })
        canvas.drawCircle(cx, cy, w * 0.016f, accentDotP)
        drawInfoAt(canvas, cx, cy, radius * 1.10f, info, cfg.datePos, infoPaint)
    }

    private fun drawStencilTech(canvas: Canvas, w: Int, cx: Float, cy: Float, hh: String, mm: String, info: String, cfg: ClockConfig, c1: Int, c2: Int, infoPaint: Paint) {
        val p1 = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = c1; typeface = if (cfg.fontId != 0) resolveTypeface(cfg) else Typeface.create(Typeface.MONOSPACE, Typeface.BOLD); textAlign = Paint.Align.CENTER; letterSpacing = -0.06f; textSize = w * 0.27f * cfg.sizeFactor }
        val p2 = Paint(p1).apply { color = c2 }
        if (cfg.stacked) {
            canvas.save(); canvas.scale(1.08f, 1.0f, cx, cy); canvas.drawText(hh, cx, cy - p1.textSize * 0.12f, p1); canvas.drawText(mm, cx, cy + p1.textSize * 0.92f, p2); canvas.restore()
            drawInfoAt(canvas, cx, cy, p1.textSize * 1.05f, info, cfg.datePos, infoPaint)
        } else {
            val fm = p1.fontMetrics; val base = cy - (fm.ascent + fm.descent) * 0.5f
            canvas.save(); canvas.scale(1.05f, 0.95f, cx, cy); canvas.drawText("$hh:$mm", cx, base, p1); canvas.restore()
            drawInfoAt(canvas, cx, cy, p1.textSize * 0.62f, info, cfg.datePos, infoPaint)
        }
    }

    private fun drawUltraTall(canvas: Canvas, w: Int, cx: Float, cy: Float, hh: String, mm: String, info: String, cfg: ClockConfig, tf: Typeface, c1: Int, c2: Int, infoPaint: Paint) {
        val p1 = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = c1; typeface = tf; textAlign = Paint.Align.LEFT; textSize = w * 0.38f * cfg.sizeFactor; letterSpacing = -0.05f }
        val p2 = Paint(p1).apply { color = c2 }
        val w1 = p1.measureText(hh); val w2 = p2.measureText(mm); val gap = w * 0.04f; val startX = cx - (w1 + gap + w2) * 0.5f
        val fm = p1.fontMetrics; val base = cy - (fm.ascent + fm.descent) * 0.5f
        canvas.save(); canvas.scale(0.58f, 1.95f, cx, cy); canvas.drawText(hh, startX, base, p1); canvas.drawText(mm, startX + w1 + gap, base, p2); canvas.restore()
        drawInfoAt(canvas, cx, cy, p1.textSize * 0.92f, info, cfg.datePos, infoPaint)
    }

    private fun drawTallFade(canvas: Canvas, w: Int, cx: Float, cy: Float, hh: String, mm: String, info: String, cfg: ClockConfig, tf: Typeface, baseColor: Int, infoPaint: Paint, alphaScale: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = tf; textAlign = Paint.Align.CENTER; textSize = w * 0.40f * cfg.sizeFactor; letterSpacing = -0.05f }
        val halfH = p.textSize * 0.95f
        p.shader = LinearGradient(cx, cy - halfH * 0.65f, cx, cy + halfH * 0.65f, applyAlpha(baseColor, (245 * alphaScale).toInt()), applyAlpha(baseColor, (18 * alphaScale).toInt()), Shader.TileMode.CLAMP)
        val fm = p.fontMetrics; val base = cy - (fm.ascent + fm.descent) * 0.5f
        canvas.save(); canvas.scale(0.66f, 1.85f, cx, cy); canvas.drawText("$hh$mm", cx, base, p); canvas.restore()
        drawInfoAt(canvas, cx, cy, p.textSize * 0.88f, info, cfg.datePos, infoPaint)
    }

    private fun drawMirrorReflect(canvas: Canvas, w: Int, cx: Float, cy: Float, hh: String, mm: String, info: String, cfg: ClockConfig, tf: Typeface, c1: Int, infoPaint: Paint, alphaScale: Float) {
        val pTop = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = c1; typeface = tf; textAlign = Paint.Align.CENTER; textSize = w * 0.34f * cfg.sizeFactor; letterSpacing = -0.04f }
        val horizonY = cy + pTop.textSize * 0.08f
        canvas.save(); canvas.scale(0.75f, 1.45f, cx, horizonY); canvas.drawText("$hh$mm", cx, horizonY - 6f, pTop); canvas.restore()
        val pRef = Paint(pTop).apply { shader = LinearGradient(cx, horizonY, cx, horizonY + pTop.textSize * 0.9f, applyAlpha(c1, (165 * alphaScale).toInt()), applyAlpha(c1, (10 * alphaScale).toInt()), Shader.TileMode.CLAMP) }
        canvas.save(); canvas.scale(0.75f, -0.95f, cx, horizonY); canvas.drawText("$hh$mm", cx, horizonY - 10f, pRef); canvas.restore()
        drawInfoAt(canvas, cx, cy, pTop.textSize * 1.15f, info, cfg.datePos, infoPaint)
    }

    private fun drawHairlineTall(canvas: Canvas, w: Int, cx: Float, cy: Float, hh: String, mm: String, info: String, cfg: ClockConfig, c1: Int, c2: Int, infoPaint: Paint) {
        val p1 = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = c1; typeface = if (cfg.fontId != 0) resolveTypeface(cfg) else Typeface.create("sans-serif-thin", Typeface.NORMAL); textAlign = Paint.Align.CENTER; textSize = w * 0.36f * cfg.sizeFactor; letterSpacing = -0.04f }
        val fm = p1.fontMetrics; val base = cy - (fm.ascent + fm.descent) * 0.5f
        canvas.save(); canvas.scale(0.68f, 1.80f, cx, cy); canvas.drawText("$hh:$mm", cx, base, p1); canvas.restore()
        drawInfoAt(canvas, cx, cy, p1.textSize * 0.85f, info, cfg.datePos, infoPaint)
    }

    private fun drawTripleSide(canvas: Canvas, w: Int, cx: Float, cy: Float, hh: String, mm: String, ss: String, info: String, cfg: ClockConfig, tf: Typeface, c1: Int, c2: Int, infoPaint: Paint) {
        val p1 = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = c1; typeface = tf; textAlign = Paint.Align.CENTER; textSize = w * 0.27f * cfg.sizeFactor }
        val p2 = Paint(p1).apply { color = c2 }; val step = p1.textSize * 0.92f
        canvas.drawText(hh, cx, cy - step * 0.65f, p1); canvas.drawText(mm, cx, cy + step * 0.35f, p1); canvas.drawText(ss, cx, cy + step * 1.35f, p2)
        if (info.isNotEmpty()) { canvas.save(); val sideX = cx + p1.textSize * 0.88f; canvas.rotate(90f, sideX, cy); canvas.drawText(info, sideX, cy, infoPaint); canvas.restore() }
    }

    private fun draw3dExtrude(
        canvas: Canvas, w: Int, cx: Float, cy: Float,
        hh: String, mm: String, info: String, cfg: ClockConfig,
        tf: Typeface, baseColor: Int, c1: Int, infoPaint: Paint, alphaScale: Float
    ) {
        val text = if (cfg.stacked) "$hh\n$mm" else "$hh:$mm"
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = c1; typeface = if (cfg.fontId != 0) tf else Typeface.create("sans-serif-black", Typeface.BOLD)
            textAlign = Paint.Align.CENTER; letterSpacing = -0.04f
            textSize = w * (if (cfg.stacked) 0.36f else 0.33f) * cfg.sizeFactor
        }
        val shP = Paint(p).apply { color = applyAlpha(Color.parseColor("#111318"), (145 * alphaScale).toInt()) }
        val step = w * 0.005f * cfg.sizeFactor
        val lines = text.split("\n")
        val stepY = p.textSize * 0.94f
        val startY = cy - ((lines.size - 1) * stepY) * 0.5f
        val fm = p.fontMetrics; val baseShift = -(fm.ascent + fm.descent) * 0.5f

        canvas.save(); canvas.scale(0.90f, 1.32f, cx, cy)
        lines.forEachIndexed { idx, line ->
            val y = startY + idx * stepY + baseShift
            for (d in 10 downTo 1) {
                canvas.drawText(line, cx + d * step, y + d * step, shP)
            }
            canvas.drawText(line, cx, y, p)
        }
        canvas.restore()
        drawInfoAt(canvas, cx, cy, p.textSize * (if (cfg.stacked) 1.35f else 0.78f), info, cfg.datePos, infoPaint)
    }

    private fun drawNeonCyber(
        canvas: Canvas, w: Int, cx: Float, cy: Float,
        hh: String, mm: String, info: String, cfg: ClockConfig,
        tf: Typeface, baseColor: Int, c1: Int, infoPaint: Paint, alphaScale: Float
    ) {
        val neonColor = if (cfg.colorInt == Color.WHITE && !cfg.autoColor) Color.parseColor("#38BDF8") else baseColor
        val sz = w * (if (cfg.stacked) 0.36f else 0.34f) * cfg.sizeFactor
        val outerGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = applyAlpha(neonColor, (75 * alphaScale).toInt()); typeface = tf; textAlign = Paint.Align.CENTER
            style = Paint.Style.STROKE; strokeWidth = w * 0.032f * cfg.sizeFactor; textSize = sz
        }
        val midGlow = Paint(outerGlow).apply {
            color = applyAlpha(neonColor, (170 * alphaScale).toInt()); strokeWidth = w * 0.015f * cfg.sizeFactor
        }
        val coreTube = Paint(outerGlow).apply {
            color = applyAlpha(Color.WHITE, (245 * alphaScale).toInt()); strokeWidth = w * 0.0055f * cfg.sizeFactor
        }
        val lines = if (cfg.stacked) listOf(hh, mm) else listOf("$hh:$mm")
        val stepY = sz * 0.96f; val startY = cy - ((lines.size - 1) * stepY) * 0.5f
        val fm = coreTube.fontMetrics; val baseShift = -(fm.ascent + fm.descent) * 0.5f

        canvas.save(); canvas.scale(0.88f, 1.28f, cx, cy)
        lines.forEachIndexed { idx, line ->
            val y = startY + idx * stepY + baseShift
            canvas.drawText(line, cx, y, outerGlow)
            canvas.drawText(line, cx, y, midGlow)
            canvas.drawText(line, cx, y, coreTube)
        }
        canvas.restore()
        drawInfoAt(canvas, cx, cy, sz * (if (cfg.stacked) 1.32f else 0.78f), info, cfg.datePos, Paint(infoPaint).apply { color = applyAlpha(neonColor, (230 * alphaScale).toInt()) })
    }

    private fun drawKineticSplit(
        canvas: Canvas, w: Int, cx: Float, cy: Float,
        hh: String, mm: String, info: String, cfg: ClockConfig,
        tf: Typeface, c1: Int, c2: Int, infoPaint: Paint
    ) {
        val sz = w * 0.34f * cfg.sizeFactor
        val p1 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = c1; typeface = if (cfg.fontId != 0) tf else Typeface.create("sans-serif-black", Typeface.BOLD_ITALIC)
            textAlign = Paint.Align.CENTER; textSize = sz; letterSpacing = -0.04f
        }
        val p2 = Paint(p1).apply { color = c2 }
        val slashP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = applyAlpha(Color.parseColor("#FF3B5C"), Color.alpha(c1))
            strokeWidth = w * 0.012f * cfg.sizeFactor; strokeCap = Paint.Cap.ROUND
        }
        val dx = sz * 0.42f; val dy = sz * 0.34f
        canvas.save()
        canvas.rotate(-10f, cx, cy)
        canvas.drawText(hh, cx - dx, cy - dy * 0.25f, p1)
        canvas.drawLine(cx - sz * 0.14f, cy + sz * 0.32f, cx + sz * 0.14f, cy - sz * 0.32f, slashP)
        canvas.drawText(mm, cx + dx, cy + dy * 1.15f, p2)
        canvas.restore()
        drawInfoAt(canvas, cx, cy, sz * 0.95f, info, cfg.datePos, infoPaint)
    }

    private fun drawSwissBold(
        canvas: Canvas, w: Int, cx: Float, cy: Float,
        hh: String, mm: String, ss: String, info: String, cfg: ClockConfig,
        tf: Typeface, c1: Int, c2: Int, infoPaint: Paint
    ) {
        val sz = w * 0.31f * cfg.sizeFactor
        val p1 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = c1; typeface = if (cfg.fontId != 0) tf else Typeface.create("sans-serif", Typeface.BOLD)
            textAlign = Paint.Align.CENTER; textSize = sz; letterSpacing = -0.06f
        }
        val dotP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = applyAlpha(Color.parseColor("#FF3B5C"), Color.alpha(c1)) }
        val barBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = applyAlpha(c2, (Color.alpha(c2) * 0.35f).toInt()); strokeWidth = w * 0.012f; strokeCap = Paint.Cap.ROUND }
        val barFg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = applyAlpha(Color.parseColor("#FF3B5C"), Color.alpha(c1)); strokeWidth = w * 0.012f; strokeCap = Paint.Cap.ROUND }

        val fm = p1.fontMetrics; val base = cy - (fm.ascent + fm.descent) * 0.5f
        canvas.drawText("$hh $mm", cx, base, p1)
        canvas.drawCircle(cx, cy - sz * 0.08f, w * 0.016f * cfg.sizeFactor, dotP)

        val secRatio = ((ss.toIntOrNull() ?: 0) / 59f).coerceIn(0.02f, 1f)
        val barW = w * 0.56f * cfg.sizeFactor
        val barY = cy + sz * 0.54f
        canvas.drawLine(cx - barW * 0.5f, barY, cx + barW * 0.5f, barY, barBg)
        canvas.drawLine(cx - barW * 0.5f, barY, cx - barW * 0.5f + barW * secRatio, barY, barFg)
        drawInfoAt(canvas, cx, cy, sz * 0.72f, info, cfg.datePos, infoPaint)
    }

    private fun drawGlassPill(
        canvas: Canvas, w: Int, cx: Float, cy: Float,
        hh: String, mm: String, info: String, cfg: ClockConfig,
        tf: Typeface, baseColor: Int, c1: Int, infoPaint: Paint, alphaScale: Float
    ) {
        val sz = w * 0.26f * cfg.sizeFactor
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = c1; typeface = tf; textAlign = Paint.Align.CENTER; textSize = sz
        }
        val fillP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb((72 * alphaScale).toInt().coerceIn(10, 120), 20, 22, 30)
            style = Paint.Style.FILL
        }
        val borderP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = applyAlpha(baseColor, (140 * alphaScale).toInt().coerceIn(15, 190))
            style = Paint.Style.STROKE; strokeWidth = w * 0.0055f
        }
        val pillW = sz * 1.38f; val pillH = sz * 1.28f; val rad = pillW * 0.24f; val gap = sz * 0.16f
        val fm = p.fontMetrics; val shift = -(fm.ascent + fm.descent) * 0.5f

        if (cfg.stacked) {
            val topR = RectF(cx - pillW * 0.5f, cy - pillH - gap * 0.5f, cx + pillW * 0.5f, cy - gap * 0.5f)
            val botR = RectF(cx - pillW * 0.5f, cy + gap * 0.5f, cx + pillW * 0.5f, cy + pillH + gap * 0.5f)
            canvas.drawRoundRect(topR, rad, rad, fillP); canvas.drawRoundRect(topR, rad, rad, borderP)
            canvas.drawRoundRect(botR, rad, rad, fillP); canvas.drawRoundRect(botR, rad, rad, borderP)
            canvas.drawText(hh, topR.centerX(), topR.centerY() + shift, p)
            canvas.drawText(mm, botR.centerX(), botR.centerY() + shift, p)
            drawInfoAt(canvas, cx, cy, pillH + gap, info, cfg.datePos, infoPaint)
        } else {
            val leftR = RectF(cx - pillW - gap * 0.5f, cy - pillH * 0.5f, cx - gap * 0.5f, cy + pillH * 0.5f)
            val rightR = RectF(cx + gap * 0.5f, cy - pillH * 0.5f, cx + pillW + gap * 0.5f, cy + pillH * 0.5f)
            canvas.drawRoundRect(leftR, rad, rad, fillP); canvas.drawRoundRect(leftR, rad, rad, borderP)
            canvas.drawRoundRect(rightR, rad, rad, fillP); canvas.drawRoundRect(rightR, rad, rad, borderP)
            canvas.drawText(hh, leftR.centerX(), leftR.centerY() + shift, p)
            canvas.drawText(mm, rightR.centerX(), rightR.centerY() + shift, p)
            drawInfoAt(canvas, cx, cy, pillH * 0.62f, info, cfg.datePos, infoPaint)
        }
    }

    private fun drawLiquidGlassClock(
        canvas: Canvas, w: Int, cx: Float, cy: Float,
        hh: String, mm: String, info: String, cfg: ClockConfig,
        tf: Typeface, baseColor: Int, infoPaint: Paint, alphaScale: Float
    ) {
        val sz = w * (if (cfg.stacked) 0.39f else 0.37f) * cfg.sizeFactor
        val fillP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = if (cfg.fontId != 0) tf else Typeface.create("sans-serif-black", Typeface.BOLD)
            textAlign = Paint.Align.CENTER; textSize = sz; letterSpacing = -0.05f
            shader = LinearGradient(
                cx, cy - sz * 0.85f, cx, cy + sz * 0.85f,
                intArrayOf(
                    applyAlpha(Color.WHITE, (175 * alphaScale).toInt().coerceIn(20, 220)),
                    applyAlpha(baseColor, (72 * alphaScale).toInt().coerceIn(12, 130)),
                    applyAlpha(Color.WHITE, (130 * alphaScale).toInt().coerceIn(18, 190))
                ),
                floatArrayOf(0f, 0.52f, 1f), Shader.TileMode.CLAMP
            )
        }
        val rimP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = fillP.typeface; textAlign = Paint.Align.CENTER; textSize = sz; letterSpacing = -0.05f
            style = Paint.Style.STROKE; strokeWidth = w * 0.0085f * cfg.sizeFactor
            color = applyAlpha(Color.WHITE, (235 * alphaScale).toInt().coerceIn(25, 255))
        }
        val lines = if (cfg.stacked) listOf(hh, mm) else listOf("$hh:$mm")
        val stepY = sz * 0.92f; val startY = cy - ((lines.size - 1) * stepY) * 0.5f
        val fm = rimP.fontMetrics; val shift = -(fm.ascent + fm.descent) * 0.5f

        canvas.save(); canvas.scale(0.88f, 1.38f, cx, cy)
        lines.forEachIndexed { i, l ->
            val y = startY + i * stepY + shift
            canvas.drawText(l, cx, y, fillP)
            canvas.drawText(l, cx, y, rimP)
        }
        canvas.restore()
        drawInfoAt(canvas, cx, cy, sz * (if (cfg.stacked) 1.38f else 0.82f), info, cfg.datePos, infoPaint)
    }

    private fun drawOosFluxClock(
        canvas: Canvas, w: Int, cx: Float, cy: Float,
        hh: String, mm: String, info: String, cfg: ClockConfig,
        tf: Typeface, c1: Int, infoPaint: Paint, alphaScale: Float
    ) {
        val sz = w * (if (cfg.stacked) 0.40f else 0.38f) * cfg.sizeFactor
        val pMain = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = c1; typeface = if (cfg.fontId != 0) tf else Typeface.create("sans-serif-condensed", Typeface.BOLD)
            textAlign = Paint.Align.LEFT; textSize = sz; letterSpacing = -0.04f
        }
        val pRed = Paint(pMain).apply {
            color = applyAlpha(Color.parseColor("#EB0028"), (248 * alphaScale).toInt().coerceIn(25, 255))
        }
        val fm = pMain.fontMetrics; val shift = -(fm.ascent + fm.descent) * 0.5f

        fun drawColoredStr(str: String, y: Float) {
            var totalW = 0f
            for (ch in str) totalW += pMain.measureText(ch.toString())
            var curX = cx - totalW * 0.5f
            for (ch in str) {
                val s = ch.toString()
                val paint = if (ch == '1') pRed else pMain
                canvas.drawText(s, curX, y, paint)
                curX += pMain.measureText(s)
            }
        }

        canvas.save(); canvas.scale(0.84f, 1.48f, cx, cy)
        if (cfg.stacked) {
            val gap = sz * 0.52f
            drawColoredStr(hh, cy - gap + shift)
            drawColoredStr(mm, cy + gap + shift)
        } else {
            drawColoredStr("$hh:$mm", cy + shift)
        }
        canvas.restore()
        drawInfoAt(canvas, cx, cy, sz * (if (cfg.stacked) 1.40f else 0.84f), info, cfg.datePos, infoPaint)
    }

    private fun drawNothingDotClock(
        canvas: Canvas, w: Int, cx: Float, cy: Float,
        hh: String, mm: String, info: String, cfg: ClockConfig,
        c1: Int, c2: Int, infoPaint: Paint
    ) {
        // Signature Nothing OS clean dot grid with circular dots + red accent colon
        val lines = if (cfg.stacked) listOf(hh, mm) else listOf("$hh:$mm")
        val dotR = w * 0.0145f * cfg.sizeFactor; val step = dotR * 2.45f
        val pMain = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = c1; style = Paint.Style.FILL }
        val pAccent = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = applyAlpha(Color.parseColor("#FF2D2D"), Color.alpha(c1)); style = Paint.Style.FILL }
        val lineH = step * 8.4f; val startY = cy - (lines.size * lineH) * 0.5f + step * 0.5f
        lines.forEachIndexed { lineIdx, line ->
            var totalCols = 0; line.forEach { ch -> totalCols += (DOT_FONT[ch]?.first()?.length ?: 3) + 1 }; totalCols -= 1
            var curX = cx - (totalCols * step) * 0.5f; val curY = startY + lineIdx * lineH
            line.forEach { ch ->
                val grid = DOT_FONT[ch] ?: return@forEach
                val paint = if (ch == ':') pAccent else pMain
                for (r in grid.indices) {
                    val rowStr = grid[r]
                    for (c in rowStr.indices) {
                        if (rowStr[c] == '1') canvas.drawCircle(curX + c * step, curY + r * step, dotR, paint)
                    }
                }
                curX += (grid[0].length + 1) * step
            }
        }
        drawInfoAt(canvas, cx, cy, lines.size * lineH * 0.55f + step, info, cfg.datePos, infoPaint)
    }

    private fun drawPixelBoldClock(
        canvas: Canvas, w: Int, cx: Float, cy: Float,
        hh: String, mm: String, info: String, cfg: ClockConfig,
        c1: Int, c2: Int, infoPaint: Paint
    ) {
        val sz = w * 0.36f * cfg.sizeFactor
        val p1 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = c1; typeface = if (cfg.fontId != 0) resolveTypeface(cfg) else Typeface.create("sans-serif-black", Typeface.BOLD)
            textAlign = Paint.Align.CENTER; textSize = sz; letterSpacing = -0.02f
        }
        val p2 = Paint(p1).apply { color = c2 }
        val fm = p1.fontMetrics; val shift = -(fm.ascent + fm.descent) * 0.5f
        canvas.save(); canvas.scale(1.06f, 1.06f, cx, cy)
        if (cfg.stacked) {
            val gap = sz * 0.48f
            canvas.drawText(hh, cx - sz * 0.10f, cy - gap + shift, p1)
            canvas.drawText(mm, cx + sz * 0.10f, cy + gap + shift, p2)
            canvas.restore()
            drawInfoAt(canvas, cx, cy, sz * 1.12f, info, cfg.datePos, infoPaint)
        } else {
            canvas.drawText("$hh:$mm", cx, cy + shift, p1)
            canvas.restore()
            drawInfoAt(canvas, cx, cy, sz * 0.64f, info, cfg.datePos, infoPaint)
        }
    }

    private fun drawChromatic3dClock(
        canvas: Canvas, w: Int, cx: Float, cy: Float,
        hh: String, mm: String, info: String, cfg: ClockConfig,
        tf: Typeface, c1: Int, infoPaint: Paint, alphaScale: Float
    ) {
        val sz = w * (if (cfg.stacked) 0.38f else 0.36f) * cfg.sizeFactor
        val pBase = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = c1; typeface = if (cfg.fontId != 0) tf else Typeface.create("sans-serif-black", Typeface.BOLD)
            textAlign = Paint.Align.CENTER; textSize = sz; letterSpacing = -0.04f
        }
        val off = w * 0.015f * cfg.sizeFactor
        val pCyan = Paint(pBase).apply { color = applyAlpha(Color.parseColor("#00F0FF"), (195 * alphaScale).toInt().coerceIn(20, 230)) }
        val pMag = Paint(pBase).apply { color = applyAlpha(Color.parseColor("#FF2A85"), (195 * alphaScale).toInt().coerceIn(20, 230)) }
        val lines = if (cfg.stacked) listOf(hh, mm) else listOf("$hh:$mm")
        val stepY = sz * 0.94f; val startY = cy - ((lines.size - 1) * stepY) * 0.5f
        val fm = pBase.fontMetrics; val shift = -(fm.ascent + fm.descent) * 0.5f

        canvas.save(); canvas.scale(0.88f, 1.32f, cx, cy)
        lines.forEachIndexed { i, l ->
            val y = startY + i * stepY + shift
            canvas.drawText(l, cx - off, y - off * 0.35f, pCyan)
            canvas.drawText(l, cx + off, y + off * 0.35f, pMag)
            canvas.drawText(l, cx, y, pBase)
        }
        canvas.restore()
        drawInfoAt(canvas, cx, cy, sz * (if (cfg.stacked) 1.35f else 0.80f), info, cfg.datePos, infoPaint)
    }

    private fun drawRetroFlipClock(
        canvas: Canvas, w: Int, cx: Float, cy: Float,
        hh: String, mm: String, info: String, cfg: ClockConfig,
        tf: Typeface, c1: Int, infoPaint: Paint, alphaScale: Float
    ) {
        val sz = w * 0.25f * cfg.sizeFactor
        val cardW = sz * 1.48f; val cardH = sz * 1.40f; val rad = cardW * 0.16f; val gap = sz * 0.16f
        val bgTop = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb((215 * alphaScale).toInt().coerceIn(20, 235), 26, 28, 34) }
        val hinge = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb((235 * alphaScale).toInt().coerceIn(25, 255), 8, 9, 12); strokeWidth = maxOf(3f, w * 0.006f) }
        val textP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = c1; typeface = if (cfg.fontId != 0) tf else Typeface.create("sans-serif-condensed", Typeface.BOLD)
            textAlign = Paint.Align.CENTER; textSize = sz * 1.05f
        }
        val fm = textP.fontMetrics; val shift = -(fm.ascent + fm.descent) * 0.5f

        fun drawCard(r: RectF, label: String) {
            canvas.drawRoundRect(r, rad, rad, bgTop)
            canvas.drawText(label, r.centerX(), r.centerY() + shift, textP)
            canvas.drawLine(r.left, r.centerY(), r.right, r.centerY(), hinge)
        }

        if (cfg.stacked) {
            val topR = RectF(cx - cardW * 0.5f, cy - cardH - gap * 0.5f, cx + cardW * 0.5f, cy - gap * 0.5f)
            val botR = RectF(cx - cardW * 0.5f, cy + gap * 0.5f, cx + cardW * 0.5f, cy + cardH + gap * 0.5f)
            drawCard(topR, hh); drawCard(botR, mm)
            drawInfoAt(canvas, cx, cy, cardH + gap, info, cfg.datePos, infoPaint)
        } else {
            val leftR = RectF(cx - cardW - gap * 0.5f, cy - cardH * 0.5f, cx - gap * 0.5f, cy + cardH * 0.5f)
            val rightR = RectF(cx + gap * 0.5f, cy - cardH * 0.5f, cx + cardW + gap * 0.5f, cy + cardH * 0.5f)
            drawCard(leftR, hh); drawCard(rightR, mm)
            drawInfoAt(canvas, cx, cy, cardH * 0.65f, info, cfg.datePos, infoPaint)
        }
    }

    private fun drawInfoAt(canvas: Canvas, cx: Float, cy: Float, halfHeight: Float, info: String, datePos: Int, paint: Paint) {
        if (info.isEmpty()) return
        when (datePos) {
            0 -> canvas.drawText(info, cx, cy - halfHeight - paint.textSize * 0.6f, paint)
            1 -> canvas.drawText(info, cx, cy + halfHeight + paint.textSize * 1.25f, paint)
        }
    }

    private fun applyAlpha(color: Int, alpha: Int): Int = Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    // --- Cached Subject Top-Contour Sampler for Adaptive Doom Clock ---
    @Volatile private var cachedContourKey: String = ""
    @Volatile private var cachedContour: FloatArray? = null

    private fun sampleSubjectTopContour(context: Context?): FloatArray? {
        if (context == null) return null
        val prefs = context.getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
        val useVideo = prefs.getBoolean("use_video_bg", false)
        val maskFile = if (useVideo) {
            File(context.filesDir, "lock_video_depth.png").takeIf { it.exists() }
                ?: File(context.filesDir, "depth.png")
        } else {
            File(context.filesDir, "depth.png").takeIf { it.exists() }
                ?: File(context.filesDir, "lock_video_depth.png")
        }
        if (!maskFile.exists()) return null

        val key = "${maskFile.absolutePath}_${maskFile.lastModified()}_${maskFile.length()}"
        if (key == cachedContourKey && cachedContour != null) {
            return cachedContour
        }

        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(maskFile.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= 96 || bounds.outHeight / (sample * 2) >= 160) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample; inScaled = false }
            val raw = BitmapFactory.decodeFile(maskFile.absolutePath, opts) ?: return null
            val sw = 96
            val sh = 160
            val small = if (raw.width != sw || raw.height != sh) {
                Bitmap.createScaledBitmap(raw, sw, sh, true).also { raw.recycle() }
            } else raw

            val pixels = IntArray(sw * sh)
            small.getPixels(pixels, 0, sw, 0, 0, sw, sh)
            small.recycle()

            val contour = FloatArray(sw) { 1.0f }
            for (x in 0 until sw) {
                var foundY = 1.0f
                for (y in 0 until sh) {
                    val lum = (pixels[y * sw + x] shr 16) and 0xFF
                    if (lum >= 115) {
                        foundY = y.toFloat() / sh.toFloat()
                        break
                    }
                }
                contour[x] = foundY
            }

            // Smooth contour slightly across neighboring columns so adjacent digits scale organically
            val smoothed = FloatArray(sw)
            for (x in 0 until sw) {
                var sum = 0f
                var cnt = 0
                for (dx in -3..3) {
                    val nx = (x + dx).coerceIn(0, sw - 1)
                    sum += contour[nx]
                    cnt++
                }
                smoothed[x] = sum / cnt
            }

            cachedContourKey = key
            cachedContour = smoothed
            smoothed
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Style 24: Adaptive Doom (One UI 8.5 / 9.5 Adaptive Clock)
     * Tall condensed white digits with date above. When `cfg.adaptiveResize` is ON,
     * each digit dynamically stretches/compresses vertically to hug the subject's depth contour
     * (shorter over Doctor Doom's hood / Batman's cowl, stretching tall down open sides!).
     */
    private fun drawAdaptiveDoomClock(
        canvas: Canvas,
        w: Int,
        h: Int,
        cx: Float,
        cy: Float,
        hh: String,
        mm: String,
        info: String,
        cfg: ClockConfig,
        tf: Typeface,
        primaryColor: Int,
        infoPaint: Paint,
        context: Context?
    ) {
        val adaptiveTf = if (cfg.fontId == 0) {
            try { Typeface.create("sans-serif-condensed", Typeface.BOLD) } catch (_: Exception) { tf }
        } else tf

        val baseSize = w * 0.255f * cfg.sizeFactor
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = primaryColor
            typeface = adaptiveTf
            textAlign = Paint.Align.CENTER
            textSize = baseSize
            isFakeBoldText = true
            setShadowLayer(w * 0.008f, 0f, w * 0.004f, Color.argb(90, 0, 0, 0))
        }

        val chars = charArrayOf(hh[0], hh[1], ':', mm[0], mm[1])
        val scaleX = 0.56f
        val digitSlotW = baseSize * 0.50f
        val colonSlotW = baseSize * 0.22f
        val totalW = digitSlotW * 4f + colonSlotW
        val startX = cx - totalW * 0.5f

        val slotCenters = floatArrayOf(
            startX + digitSlotW * 0.5f,
            startX + digitSlotW * 1.5f,
            startX + digitSlotW * 2.0f + colonSlotW * 0.5f,
            startX + digitSlotW * 2.5f + colonSlotW,
            startX + digitSlotW * 3.5f + colonSlotW
        )

        val fm = p.fontMetrics
        val glyphH = (fm.descent - fm.ascent).coerceAtLeast(baseSize * 0.72f)
        val topY = cy - glyphH * 0.78f

        val contour = if (cfg.adaptiveResize) sampleSubjectTopContour(context) else null

        // Compute per-character vertical stretch factor
        val scalesY = FloatArray(5) { 1.62f }
        if (cfg.adaptiveResize) {
            if (contour != null) {
                val nCols = contour.size
                for (i in 0 until 5) {
                    val nx = (slotCenters[i] / w.toFloat()).coerceIn(0.02f, 0.98f)
                    val colIdx = (nx * (nCols - 1)).toInt().coerceIn(0, nCols - 1)
                    // Average subject top across this digit's horizontal span
                    var sumTop = 0f
                    var cnt = 0
                    for (dx in -2..2) {
                        sumTop += contour[(colIdx + dx).coerceIn(0, nCols - 1)]
                        cnt++
                    }
                    val subjTopPx = (sumTop / cnt) * h.toFloat()
                    // Target bottom hugs the subject contour with slight natural overlap
                    val availH = (subjTopPx + glyphH * 0.24f) - topY
                    val ratio = (availH / glyphH).coerceIn(0.95f, 2.38f)
                    scalesY[i] = ratio
                }
                // Keep colon balanced between hour and minute
                scalesY[2] = ((scalesY[1] + scalesY[3]) * 0.5f).coerceIn(1.0f, 1.55f)
            } else {
                // Demo Doctor Doom stepped contour when no mask exists (e.g. style thumbnail)
                scalesY[0] = 1.15f
                scalesY[1] = 1.32f
                scalesY[2] = 1.38f
                scalesY[3] = 1.72f
                scalesY[4] = 2.18f
            }
        } else {
            // Uniform tall condensed look when Adaptive Resize toggle is OFF
            for (i in 0 until 5) scalesY[i] = if (i == 2) 1.35f else 1.62f
        }

        // Draw each character anchored cleanly to topY so top edge stays razor-straight while bottom hugs the subject!
        for (i in 0 until 5) {
            val ch = chars[i].toString()
            val scX = if (i == 2) 0.72f else scaleX
            val scY = scalesY[i]
            canvas.save()
            canvas.translate(slotCenters[i], topY)
            canvas.scale(scX, scY)
            // Position baseline so glyph cap-top sits cleanly at y = 0
            val drawBaseY = -fm.ascent * 0.92f
            canvas.drawText(ch, 0f, drawBaseY, p)
            canvas.restore()
        }

        // Date line above the clock (matching One UI 8.5 / 9.5 Adaptive Doom)
        if (info.isNotEmpty() && cfg.datePos != 2) {
            val maxBottom = topY + glyphH * (scalesY.maxOrNull() ?: 1.65f)
            val dateY = if (cfg.datePos == 1) {
                maxBottom + infoPaint.textSize * 1.45f
            } else {
                topY - infoPaint.textSize * 0.55f
            }
            val adaptiveDatePaint = Paint(infoPaint).apply {
                textAlign = Paint.Align.CENTER
                isFakeBoldText = true
            }
            canvas.drawText(info, cx, dateY, adaptiveDatePaint)
        }
    }

    /**
     * Style 25: Frosted Round (Grey Faded Rounded Stacked Clock)
     * Giant stacked 2-row clock (HH over MM) drawn with thick plush pill-rounded vector strokes
     * and a smoky frosted grey directional fade gradient matching the One UI / HyperOS frosted round aesthetic.
     */
    private fun drawFrostedRoundClock(
        canvas: Canvas,
        w: Int,
        cx: Float,
        cy: Float,
        hh: String,
        mm: String,
        info: String,
        cfg: ClockConfig,
        baseColor: Int,
        infoPaint: Paint,
        alphaScale: Float
    ) {
        // Blend white default slightly toward cool frosted silver-grey; keep user tints if custom color picked
        val isNearWhite = Color.red(baseColor) > 230 && Color.green(baseColor) > 230 && Color.blue(baseColor) > 230
        val brightRgb = if (isNearWhite) Color.parseColor("#E4E7EC") else baseColor
        val midRgb = if (isNearWhite) Color.parseColor("#B4B9C2") else baseColor
        val fadeRgb = if (isNearWhite) Color.parseColor("#6E737D") else baseColor

        val digitW = w * 0.275f * cfg.sizeFactor
        val digitH = digitW * 1.38f
        val strokeW = digitW * 0.34f
        val colGap = digitW * 0.16f
        val rowGap = digitH * 0.13f

        val totalH = digitH * 2f + rowGap
        val topRowTop = cy - totalH * 0.5f
        val botRowTop = topRowTop + digitH + rowGap

        val leftX = cx - digitW - colGap * 0.5f
        val rightX = cx + colGap * 0.5f

        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = strokeW
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        val edgeSheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = strokeW * 0.92f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        fun drawFadedRoundedDigit(ch: Char, x: Float, y: Float, fadeFromLeft: Boolean) {
            val inset = strokeW * 0.52f
            val rx = x + inset
            val ry = y + inset
            val rw = (digitW - inset * 2f).coerceAtLeast(4f)
            val rh = (digitH - inset * 2f).coerceAtLeast(4f)
            val path = buildRoundedDigitPath(ch, rx, ry, rw, rh)

            // Smoky frosted directional fade gradient across each digit (faded translucent side -> bright frosted side)
            val gx0 = if (fadeFromLeft) x else x + digitW
            val gx1 = if (fadeFromLeft) x + digitW else x
            val c0 = applyAlpha(fadeRgb, (58 * alphaScale).toInt())
            val c1 = applyAlpha(midRgb, (165 * alphaScale).toInt())
            val c2 = applyAlpha(brightRgb, (230 * alphaScale).toInt())

            strokePaint.shader = LinearGradient(
                gx0, y + digitH * 0.12f,
                gx1, y + digitH * 0.92f,
                intArrayOf(c0, c1, c2),
                floatArrayOf(0.0f, 0.52f, 1.0f),
                Shader.TileMode.CLAMP
            )
            canvas.drawPath(path, strokePaint)

            // Soft subtle frosted depth gloss pass
            edgeSheenPaint.shader = LinearGradient(
                x, y,
                x, y + digitH,
                intArrayOf(
                    applyAlpha(brightRgb, (36 * alphaScale).toInt()),
                    applyAlpha(fadeRgb, (12 * alphaScale).toInt()),
                    applyAlpha(brightRgb, (28 * alphaScale).toInt())
                ),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawPath(path, edgeSheenPaint)
        }

        // Top row (HH) and Bottom row (MM)
        drawFadedRoundedDigit(hh[0], leftX, topRowTop, fadeFromLeft = true)
        drawFadedRoundedDigit(hh[1], rightX, topRowTop, fadeFromLeft = true)
        drawFadedRoundedDigit(mm[0], leftX, botRowTop, fadeFromLeft = true)
        drawFadedRoundedDigit(mm[1], rightX, botRowTop, fadeFromLeft = false)

        // Date below by default (matching `Dom, 18 Gen` in the frosted round reference)
        if (info.isNotEmpty() && cfg.datePos != 2) {
            val dateY = if (cfg.datePos == 0) {
                // Even with default datePos=0, Frosted Round naturally places date cleanly below
                botRowTop + digitH + infoPaint.textSize * 1.45f
            } else {
                botRowTop + digitH + infoPaint.textSize * 1.45f
            }
            val pInfo = Paint(infoPaint).apply {
                color = applyAlpha(brightRgb, (210 * alphaScale).toInt())
                textAlign = Paint.Align.CENTER
                isFakeBoldText = true
            }
            canvas.drawText(info, cx, dateY, pInfo)
        }
    }

    /**
     * Builds thick, plush, pill-rounded vector digit paths (0–9) with smooth arcs and round caps.
     */
    private fun buildRoundedDigitPath(ch: Char, x: Float, y: Float, w: Float, h: Float): Path {
        val p = Path()
        val r = (w * 0.5f).coerceAtMost(h * 0.28f)
        val cx = x + w * 0.5f
        val midY = y + h * 0.5f
        when (ch) {
            '0' -> {
                p.addRoundRect(RectF(x, y, x + w, y + h), w * 0.5f, w * 0.5f, Path.Direction.CW)
            }
            '1' -> {
                // Thick rounded vertical bar with soft angled top-left hook (matches `1` in 19/08)
                p.moveTo(x + w * 0.20f, y + h * 0.17f)
                p.lineTo(cx + w * 0.10f, y)
                p.lineTo(cx + w * 0.10f, y + h)
            }
            '2' -> {
                p.arcTo(RectF(x, y, x + w, y + h * 0.52f), 195f, 185f, true)
                p.cubicTo(x + w, y + h * 0.56f, x + w * 0.10f, y + h * 0.72f, x, y + h)
                p.lineTo(x + w, y + h)
            }
            '3' -> {
                p.arcTo(RectF(x + w * 0.04f, y, x + w, y + h * 0.48f), 205f, 245f, true)
                p.arcTo(RectF(x, y + h * 0.48f, x + w, y + h), 270f, 245f, false)
            }
            '4' -> {
                p.moveTo(x + w * 0.74f, y + h)
                p.lineTo(x + w * 0.74f, y)
                p.lineTo(x, y + h * 0.65f)
                p.lineTo(x + w, y + h * 0.65f)
            }
            '5' -> {
                p.moveTo(x + w * 0.92f, y)
                p.lineTo(x + w * 0.10f, y)
                p.lineTo(x + w * 0.06f, y + h * 0.44f)
                p.arcTo(RectF(x, y + h * 0.42f, x + w, y + h), 235f, 260f, false)
            }
            '6' -> {
                p.moveTo(x + w * 0.80f, y)
                p.quadTo(x, y + h * 0.16f, x, y + h * 0.64f)
                p.addOval(RectF(x, y + h * 0.44f, x + w, y + h), Path.Direction.CW)
            }
            '7' -> {
                p.moveTo(x, y)
                p.lineTo(x + w, y)
                p.lineTo(x + w * 0.34f, y + h)
            }
            '8' -> {
                // Soft stacked double pill loops (matches `8` in 19/08)
                p.addOval(RectF(x + w * 0.07f, y, x + w * 0.93f, y + h * 0.48f), Path.Direction.CW)
                p.addOval(RectF(x, y + h * 0.47f, x + w, y + h), Path.Direction.CW)
            }
            '9' -> {
                // Smooth top loop + curved rounded bottom hook (matches `9` in 19/08)
                p.addOval(RectF(x, y, x + w, y + h * 0.56f), Path.Direction.CW)
                p.moveTo(x + w, y + h * 0.28f)
                p.lineTo(x + w, y + h * 0.68f)
                p.arcTo(RectF(x + w * 0.04f, y + h * 0.52f, x + w, y + h), 0f, 140f, false)
            }
            else -> {
                p.addRoundRect(RectF(x, y, x + w, y + h), r, r, Path.Direction.CW)
            }
        }
        return p
    }

}
