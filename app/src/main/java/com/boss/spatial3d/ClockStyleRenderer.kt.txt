package com.boss.spatial3d

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ClockConfig(
    val enabled: Boolean = true,
    val style: Int = 0, // 0=Flux Tall, 1=Split Outline, 2=Pure Outline, 3=Dot Matrix, 4=Cyber HUD, 5=Classic Serif, 6=Minimal Side, 7=Triple Stack
    val stacked: Boolean = false,
    val dualTone: Boolean = true,
    val datePos: Int = 0, // 0=Top, 1=Bottom, 2=Off
    val fontId: Int = 0, // 0=Condensed, 1=Sans, 2=Serif, 3=Mono
    val colorInt: Int = Color.WHITE,
    val sizeFactor: Float = 1.0f,
    val yPos: Float = 0.36f,
    val behindSubject: Boolean = true
) {
    companion object {
        fun load(context: Context): ClockConfig {
            val p = context.getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
            return ClockConfig(
                enabled = p.getBoolean("clock_enabled", true),
                style = p.getInt("clock_style", 0),
                stacked = p.getBoolean("clock_stacked", false),
                dualTone = p.getBoolean("clock_dual_tone", true),
                datePos = p.getInt("clock_date_pos", 0),
                fontId = p.getInt("clock_font", 0),
                colorInt = p.getInt("clock_color_int", Color.WHITE),
                sizeFactor = p.getFloat("clock_size", 1.0f),
                yPos = p.getFloat("clock_y", 0.36f),
                behindSubject = p.getBoolean("clock_behind", true)
            )
        }

        fun save(context: Context, c: ClockConfig) {
            context.getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE).edit()
                .putBoolean("clock_enabled", c.enabled)
                .putInt("clock_style", c.style)
                .putBoolean("clock_stacked", c.stacked)
                .putBoolean("clock_dual_tone", c.dualTone)
                .putInt("clock_date_pos", c.datePos)
                .putInt("clock_font", c.fontId)
                .putInt("clock_color_int", c.colorInt)
                .putFloat("clock_size", c.sizeFactor)
                .putFloat("clock_y", c.yPos)
                .putBoolean("clock_behind", c.behindSubject)
                .apply()
        }
    }
}

object ClockStyleRenderer {

    val STYLE_NAMES = listOf(
        "Flux Tall",
        "Split Outline",
        "Hollow Outline",
        "Dot Matrix",
        "Cyber HUD",
        "Editorial Serif",
        "Minimal Side",
        "Triple Stack"
    )

    val PRESET_COLORS = intArrayOf(
        Color.WHITE,
        Color.parseColor("#111318"),
        Color.parseColor("#FF3B5C"),
        Color.parseColor("#FF8A00"),
        Color.parseColor("#FFD600"),
        Color.parseColor("#00E676"),
        Color.parseColor("#38BDF8"),
        Color.parseColor("#A855F7")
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

    fun drawClock(canvas: Canvas, width: Int, height: Int, config: ClockConfig, now: Date = Date()) {
        if (!config.enabled) return

        val hh = SimpleDateFormat("HH", Locale.getDefault()).format(now)
        val mm = SimpleDateFormat("mm", Locale.getDefault()).format(now)
        val ss = SimpleDateFormat("ss", Locale.getDefault()).format(now)
        val dateStr = SimpleDateFormat("EEE, dd MMM", Locale.getDefault()).format(now).uppercase(Locale.getDefault())

        val primaryColor = applyAlpha(config.colorInt, 238)
        val secondaryColor = if (config.dualTone) {
            if (config.colorInt == Color.WHITE) Color.argb(175, 195, 205, 220)
            else if (config.colorInt == Color.parseColor("#111318")) Color.argb(165, 60, 68, 82)
            else applyAlpha(config.colorInt, 165)
        } else {
            primaryColor
        }

        val typeface = when (config.fontId) {
            1 -> Typeface.create("sans-serif", Typeface.BOLD)
            2 -> Typeface.create(Typeface.SERIF, Typeface.BOLD)
            3 -> Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            else -> Typeface.create("sans-serif-condensed", Typeface.BOLD)
        }

        val cx = width * 0.5f
        val cy = height * config.yPos

        val datePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = applyAlpha(config.colorInt, 215)
            this.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            textAlign = Paint.Align.CENTER
            textSize = width * 0.044f * config.sizeFactor.coerceIn(0.75f, 1.25f)
            letterSpacing = 0.08f
        }

        when (config.style) {
            0 -> drawFluxTall(canvas, width, cx, cy, hh, mm, dateStr, config, typeface, primaryColor, secondaryColor, datePaint)
            1 -> drawSplitOutline(canvas, width, cx, cy, hh, mm, dateStr, config, typeface, primaryColor, secondaryColor, datePaint)
            2 -> drawPureOutline(canvas, width, cx, cy, hh, mm, dateStr, config, typeface, primaryColor, secondaryColor, datePaint)
            3 -> drawDotMatrix(canvas, width, cx, cy, hh, mm, dateStr, config, primaryColor, secondaryColor, datePaint)
            4 -> drawCyberHud(canvas, width, cx, cy, hh, mm, dateStr, config, typeface, primaryColor, datePaint)
            5 -> drawEditorialSerif(canvas, width, cx, cy, hh, mm, dateStr, config, primaryColor, secondaryColor, datePaint)
            6 -> drawMinimalSide(canvas, width, cx, cy, hh, mm, dateStr, config, typeface, primaryColor, secondaryColor, datePaint)
            7 -> drawTripleStack(canvas, width, cx, cy, hh, mm, ss, dateStr, config, typeface, primaryColor, secondaryColor, datePaint)
        }
    }

    private fun drawFluxTall(
        canvas: Canvas, w: Int, cx: Float, cy: Float,
        hh: String, mm: String, dateStr: String,
        cfg: ClockConfig, tf: Typeface, c1: Int, c2: Int, datePaint: Paint
    ) {
        val p1 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = c1; typeface = tf; textAlign = Paint.Align.CENTER
            letterSpacing = -0.055f
        }
        val p2 = Paint(p1).apply { color = c2 }

        if (cfg.stacked) {
            p1.textSize = w * 0.36f * cfg.sizeFactor
            p2.textSize = p1.textSize
            val halfGap = p1.textSize * 0.62f
            canvas.save()
            canvas.scale(0.86f, 1.38f, cx, cy)
            canvas.drawText(hh, cx, cy - halfGap * 0.25f, p1)
            canvas.drawText(mm, cx, cy + halfGap * 1.15f, p2)
            canvas.restore()
            drawDateAt(canvas, cx, cy, p1.textSize * 1.35f, dateStr, cfg.datePos, datePaint)
        } else {
            p1.textSize = w * 0.42f * cfg.sizeFactor
            p2.textSize = p1.textSize
            val w1 = p1.measureText(hh)
            val w2 = p2.measureText(mm)
            val total = w1 + w2
            val startX = cx - total * 0.5f
            canvas.save()
            canvas.scale(0.84f, 1.52f, cx, cy)
            val fm = p1.fontMetrics
            val base = cy - (fm.ascent + fm.descent) * 0.5f
            p1.textAlign = Paint.Align.LEFT
            p2.textAlign = Paint.Align.LEFT
            canvas.drawText(hh, startX, base, p1)
            canvas.drawText(mm, startX + w1, base, p2)
            canvas.restore()
            drawDateAt(canvas, cx, cy, p1.textSize * 0.78f, dateStr, cfg.datePos, datePaint)
        }
    }

    private fun drawSplitOutline(
        canvas: Canvas, w: Int, cx: Float, cy: Float,
        hh: String, mm: String, dateStr: String,
        cfg: ClockConfig, tf: Typeface, c1: Int, c2: Int, datePaint: Paint
    ) {
        val fillP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = c1; typeface = tf; textAlign = Paint.Align.CENTER
            style = Paint.Style.FILL; letterSpacing = -0.04f
        }
        val strokeP = Paint(fillP).apply {
            color = c2; style = Paint.Style.STROKE
            strokeWidth = w * 0.008f * cfg.sizeFactor
        }

        if (cfg.stacked) {
            fillP.textSize = w * 0.36f * cfg.sizeFactor
            strokeP.textSize = fillP.textSize
            val gap = fillP.textSize * 0.55f
            canvas.save()
            canvas.scale(0.9f, 1.25f, cx, cy)
            canvas.drawText(hh, cx, cy - gap * 0.2f, fillP)
            canvas.drawText(mm, cx, cy + gap * 1.2f, strokeP)
            canvas.restore()
            drawDateAt(canvas, cx, cy, fillP.textSize * 1.25f, dateStr, cfg.datePos, datePaint)
        } else {
            fillP.textSize = w * 0.38f * cfg.sizeFactor
            strokeP.textSize = fillP.textSize
            val sep = ":"
            val w1 = fillP.measureText(hh + sep)
            val w2 = strokeP.measureText(mm)
            val startX = cx - (w1 + w2) * 0.5f
            fillP.textAlign = Paint.Align.LEFT
            strokeP.textAlign = Paint.Align.LEFT
            canvas.save()
            canvas.scale(0.88f, 1.38f, cx, cy)
            val fm = fillP.fontMetrics
            val base = cy - (fm.ascent + fm.descent) * 0.5f
            canvas.drawText(hh + sep, startX, base, fillP)
            canvas.drawText(mm, startX + w1, base, strokeP)
            canvas.restore()
            drawDateAt(canvas, cx, cy, fillP.textSize * 0.72f, dateStr, cfg.datePos, datePaint)
        }
    }

    private fun drawPureOutline(
        canvas: Canvas, w: Int, cx: Float, cy: Float,
        hh: String, mm: String, dateStr: String,
        cfg: ClockConfig, tf: Typeface, c1: Int, c2: Int, datePaint: Paint
    ) {
        val p1 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = c1; typeface = tf; textAlign = Paint.Align.CENTER
            style = Paint.Style.STROKE; strokeWidth = w * 0.011f * cfg.sizeFactor
            letterSpacing = -0.03f
        }
        val p2 = Paint(p1).apply { color = c2 }

        if (cfg.stacked) {
            p1.textSize = w * 0.37f * cfg.sizeFactor
            p2.textSize = p1.textSize
            val gap = p1.textSize * 0.55f
            canvas.drawText(hh, cx, cy - gap * 0.15f, p1)
            canvas.drawText(mm, cx, cy + gap * 1.25f, p2)
            drawDateAt(canvas, cx, cy, p1.textSize * 1.15f, dateStr, cfg.datePos, datePaint)
        } else {
            p1.textSize = w * 0.38f * cfg.sizeFactor
            p2.textSize = p1.textSize
            val fm = p1.fontMetrics
            val base = cy - (fm.ascent + fm.descent) * 0.5f
            canvas.drawText("$hh:$mm", cx, base, p1)
            drawDateAt(canvas, cx, cy, p1.textSize * 0.65f, dateStr, cfg.datePos, datePaint)
        }
    }

    private fun drawDotMatrix(
        canvas: Canvas, w: Int, cx: Float, cy: Float,
        hh: String, mm: String, dateStr: String,
        cfg: ClockConfig, c1: Int, c2: Int, datePaint: Paint
    ) {
        val text = if (cfg.stacked) "$hh
$mm" else "$hh:$mm"
        val dotR = w * 0.013f * cfg.sizeFactor
        val step = dotR * 2.55f
        val p1 = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = c1; style = Paint.Style.FILL }
        val p2 = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = c2; style = Paint.Style.FILL }

        val lines = text.split("
")
        val lineH = step * 8.5f
        val startY = cy - (lines.size * lineH) * 0.5f + step * 0.5f

        lines.forEachIndexed { lineIdx, line ->
            var totalCols = 0
            line.forEach { ch -> totalCols += (DOT_FONT[ch]?.first()?.length ?: 3) + 1 }
            totalCols -= 1
            var curX = cx - (totalCols * step) * 0.5f
            val curY = startY + lineIdx * lineH
            line.forEachIndexed { charIdx, ch ->
                val grid = DOT_FONT[ch] ?: return@forEachIndexed
                val paint = if ((cfg.stacked && lineIdx == 1) || (!cfg.stacked && charIdx >= 3)) p2 else p1
                for (r in grid.indices) {
                    val rowStr = grid[r]
                    for (c in rowStr.indices) {
                        if (rowStr[c] == '1') {
                            canvas.drawCircle(curX + c * step, curY + r * step, dotR, paint)
                        }
                    }
                }
                curX += (grid[0].length + 1) * step
            }
        }
        drawDateAt(canvas, cx, cy, lines.size * lineH * 0.55f + step, dateStr, cfg.datePos, datePaint)
    }

    private fun drawCyberHud(
        canvas: Canvas, w: Int, cx: Float, cy: Float,
        hh: String, mm: String, dateStr: String,
        cfg: ClockConfig, tf: Typeface, c1: Int, datePaint: Paint
    ) {
        val accent = if (cfg.colorInt == Color.WHITE) Color.parseColor("#FFD600") else c1
        val textP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accent; typeface = tf; textAlign = Paint.Align.CENTER
            textSize = w * 0.26f * cfg.sizeFactor; letterSpacing = 0.06f
        }
        val boxP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = applyAlpha(accent, 180); style = Paint.Style.STROKE
            strokeWidth = w * 0.006f
        }
        val fm = textP.fontMetrics
        val base = cy - (fm.ascent + fm.descent) * 0.5f
        val boxW = w * 0.68f * cfg.sizeFactor.coerceIn(0.75f, 1.2f)
        val boxH = textP.textSize * 1.25f
        val rect = RectF(cx - boxW * 0.5f, cy - boxH * 0.5f, cx + boxW * 0.5f, cy + boxH * 0.5f)
        canvas.drawRoundRect(rect, 18f, 18f, boxP)
        canvas.drawText("$hh$mm", cx, base, textP)

        val hudDate = Paint(datePaint).apply { color = accent }
        drawDateAt(canvas, cx, cy, boxH * 0.65f, dateStr, cfg.datePos, hudDate)
    }

    private fun drawEditorialSerif(
        canvas: Canvas, w: Int, cx: Float, cy: Float,
        hh: String, mm: String, dateStr: String,
        cfg: ClockConfig, c1: Int, c2: Int, datePaint: Paint
    ) {
        val serif = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        val p1 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = c1; typeface = serif; textAlign = Paint.Align.CENTER
            textSize = w * 0.30f * cfg.sizeFactor
        }
        val p2 = Paint(p1).apply { color = c2 }
        if (cfg.stacked) {
            canvas.drawText(hh, cx, cy - p1.textSize * 0.1f, p1)
            canvas.drawText(mm, cx, cy + p1.textSize * 0.9f, p2)
            drawDateAt(canvas, cx, cy, p1.textSize * 1.05f, dateStr, cfg.datePos, datePaint)
        } else {
            val fm = p1.fontMetrics
            val base = cy - (fm.ascent + fm.descent) * 0.5f
            canvas.drawText("$hh:$mm", cx, base, p1)
            drawDateAt(canvas, cx, cy, p1.textSize * 0.6f, dateStr, cfg.datePos, datePaint)
        }
    }

    private fun drawMinimalSide(
        canvas: Canvas, w: Int, cx: Float, cy: Float,
        hh: String, mm: String, dateStr: String,
        cfg: ClockConfig, tf: Typeface, c1: Int, c2: Int, datePaint: Paint
    ) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = c1; typeface = tf; textAlign = Paint.Align.RIGHT
            textSize = w * 0.25f * cfg.sizeFactor; letterSpacing = -0.02f
        }
        val fm = p.fontMetrics
        val base = cy - (fm.ascent + fm.descent) * 0.5f
        canvas.drawText("$hh$mm", cx + w * 0.08f, base, p)
        if (cfg.datePos != 2) {
            val sideDate = Paint(datePaint).apply { textAlign = Paint.Align.LEFT; color = c2 }
            canvas.drawText(dateStr, cx + w * 0.12f, cy + sideDate.textSize * 0.35f, sideDate)
        }
    }

    private fun drawTripleStack(
        canvas: Canvas, w: Int, cx: Float, cy: Float,
        hh: String, mm: String, ss: String, dateStr: String,
        cfg: ClockConfig, tf: Typeface, c1: Int, c2: Int, datePaint: Paint
    ) {
        val p1 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = c1; typeface = tf; textAlign = Paint.Align.CENTER
            textSize = w * 0.27f * cfg.sizeFactor
        }
        val p2 = Paint(p1).apply { color = c2 }
        val step = p1.textSize * 0.92f
        canvas.drawText(hh, cx, cy - step * 0.65f, p1)
        canvas.drawText(mm, cx, cy + step * 0.35f, p1)
        canvas.drawText(ss, cx, cy + step * 1.35f, p2)

        if (cfg.datePos != 2) {
            canvas.save()
            val sideX = cx + p1.textSize * 0.85f
            canvas.rotate(90f, sideX, cy)
            canvas.drawText(dateStr, sideX, cy, datePaint)
            canvas.restore()
        }
    }

    private fun drawDateAt(canvas: Canvas, cx: Float, cy: Float, halfHeight: Float, dateStr: String, datePos: Int, paint: Paint) {
        when (datePos) {
            0 -> canvas.drawText(dateStr, cx, cy - halfHeight - paint.textSize * 0.6f, paint)
            1 -> canvas.drawText(dateStr, cx, cy + halfHeight + paint.textSize * 1.2f, paint)
        }
    }

    private fun applyAlpha(color: Int, alpha: Int): Int {
        return Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))
    }
}
