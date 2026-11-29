package com.boss.spatial3d

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.SweepGradient
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

class ColorWheelView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var onColorSelected: ((Int) -> Unit)? = null

    private var hue = 0f
    private var sat = 0f
    private var brightness = 1f

    private var cx = 0f
    private var cy = 0f
    private var radius = 0f

    private val huePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val satPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dimPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val selectorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 6f
    }
    private val selectorFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    fun setInitialColor(color: Int) {
        val hsv = FloatArray(3)
        Color.colorToHSV(color, hsv)
        hue = hsv[0]; sat = hsv[1]; brightness = hsv[2].coerceAtLeast(0.05f)
        invalidate()
    }

    fun setBrightness(v: Float) {
        brightness = v.coerceIn(0.05f, 1f)
        invalidate()
        onColorSelected?.invoke(currentColor())
    }

    fun currentColor(): Int = Color.HSVToColor(floatArrayOf(hue, sat, brightness))

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        cx = w * 0.5f
        cy = h * 0.5f
        radius = min(w, h) * 0.45f
        huePaint.shader = SweepGradient(
            cx, cy,
            intArrayOf(Color.RED, Color.MAGENTA, Color.BLUE, Color.CYAN, Color.GREEN, Color.YELLOW, Color.RED),
            null
        )
        satPaint.shader = RadialGradient(
            cx, cy, radius.coerceAtLeast(1f),
            Color.WHITE, Color.TRANSPARENT, Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (radius <= 0f) return
        canvas.drawCircle(cx, cy, radius, huePaint)
        canvas.drawCircle(cx, cy, radius, satPaint)

        // Apply brightness dimming overlay
        val dimAlpha = ((1f - brightness) * 235f).toInt().coerceIn(0, 235)
        dimPaint.color = Color.argb(dimAlpha, 0, 0, 0)
        canvas.drawCircle(cx, cy, radius, dimPaint)

        // Draw selector thumb
        val rad = (-hue * PI / 180.0)
        val sx = cx + (cos(rad) * sat * radius).toFloat()
        val sy = cy + (sin(rad) * sat * radius).toFloat()
        selectorFillPaint.color = currentColor()
        canvas.drawCircle(sx, sy, 22f, selectorFillPaint)
        canvas.drawCircle(sx, sy, 22f, selectorPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (radius <= 0f) return false
        parent?.requestDisallowInterceptTouchEvent(true)
        val dx = event.x - cx
        val dy = event.y - cy
        val dist = hypot(dx, dy).coerceAtMost(radius)
        var angle = (-atan2(dy.toDouble(), dx.toDouble()) * 180.0 / PI).toFloat()
        if (angle < 0f) angle += 360f
        hue = angle
        sat = (dist / radius).coerceIn(0f, 1f)
        invalidate()
        onColorSelected?.invoke(currentColor())
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            parent?.requestDisallowInterceptTouchEvent(false)
        }
        return true
    }
}
