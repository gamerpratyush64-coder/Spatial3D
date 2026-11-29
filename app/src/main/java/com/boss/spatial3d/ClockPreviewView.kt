package com.boss.spatial3d

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

class ClockPreviewView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    enum class ActiveTarget { CLOCK, TEXT }

    var targetMode: String = "lock" // "lock" or "home"
        set(value) { field = value; invalidate() }

    var config: ClockConfig = ClockConfig()
        set(value) { field = value; invalidate() }

    var textItems: MutableList<CustomTextItem> = mutableListOf()
        set(value) { field = value; invalidate() }

    var selectedTextId: String? = null
        set(value) { field = value; invalidate() }

    var activeTarget: ActiveTarget = ActiveTarget.CLOCK
    var onClockTransformChanged: ((xPos: Float, yPos: Float, sizeFactor: Float) -> Unit)? = null
    var onTextTransformChanged: ((id: String, xPos: Float, yPos: Float, sizeFactor: Float) -> Unit)? = null
    var onElementTapped: ((target: ActiveTarget, textId: String?) -> Unit)? = null
    var onTextEditRequested: ((item: CustomTextItem) -> Unit)? = null
    var onBackgroundTapped: (() -> Unit)? = null

    private var photoBitmap: Bitmap? = null
    private var fgCutout: Bitmap? = null
    private val phoneRect = RectF()

    private var isAdjusting = false
    private var hasDragged = false
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var activePointerCount = 0

    private val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#D0BCFF")
        style = Paint.Style.STROKE
        strokeWidth = 6f
        strokeCap = Paint.Cap.ROUND
    }

    private val snapGuidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(165, 208, 188, 255)
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }

    private val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDoubleTap(e: MotionEvent): Boolean {
            val hit = findHitTextItem(e.x, e.y)
            if (hit != null) {
                activeTarget = ActiveTarget.TEXT
                selectedTextId = hit.id
                invalidate()
                onTextEditRequested?.invoke(hit)
                return true
            }
            return false
        }

        override fun onLongPress(e: MotionEvent) {
            if (hasDragged) return
            val hit = findHitTextItem(e.x, e.y)
            if (hit != null) {
                activeTarget = ActiveTarget.TEXT
                selectedTextId = hit.id
                invalidate()
                onTextEditRequested?.invoke(hit)
            }
        }

        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            val hit = findHitTextItem(e.x, e.y)
            if (hit != null) {
                activeTarget = ActiveTarget.TEXT
                selectedTextId = hit.id
                invalidate()
                onElementTapped?.invoke(ActiveTarget.TEXT, hit.id)
                return true
            }
            if (targetMode == "lock" && config.enabled && getClockRect().contains(e.x, e.y)) {
                activeTarget = ActiveTarget.CLOCK
                selectedTextId = null
                invalidate()
                onElementTapped?.invoke(ActiveTarget.CLOCK, null)
                return true
            }
            onBackgroundTapped?.invoke()
            return true
        }
    })

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            hasDragged = true
            if (activeTarget == ActiveTarget.TEXT) {
                val idx = textItems.indexOfFirst { it.id == selectedTextId }
                if (idx >= 0) {
                    val cur = textItems[idx]
                    val newSize = (cur.sizeFactor * detector.scaleFactor).coerceIn(0.40f, 2.0f)
                    textItems[idx] = cur.copy(sizeFactor = newSize)
                    invalidate()
                    onTextTransformChanged?.invoke(cur.id, cur.xPos, cur.yPos, newSize)
                }
            } else if (targetMode == "lock") {
                val newSize = (config.sizeFactor * detector.scaleFactor).coerceIn(0.45f, 1.75f)
                config = config.copy(sizeFactor = newSize)
                onClockTransformChanged?.invoke(config.xPos, config.yPos, newSize)
            }
            return true
        }
    })

    fun setWallpaperLayers(photo: Bitmap?, fg: Bitmap?) {
        photoBitmap = photo
        fgCutout = fg
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val targetAspect = 9f / 19.5f
        val viewAspect = w.toFloat() / h.coerceAtLeast(1).toFloat()
        val pw: Float
        val ph: Float
        if (viewAspect > targetAspect) {
            ph = h.toFloat()
            pw = ph * targetAspect
        } else {
            pw = w.toFloat()
            ph = pw / targetAspect
        }
        val left = (w - pw) * 0.5f
        val top = (h - ph) * 0.5f
        phoneRect.set(left, top, left + pw, top + ph)
    }

    private fun getClockRect(): RectF {
        val cx = phoneRect.left + phoneRect.width() * config.xPos
        val cy = phoneRect.top + phoneRect.height() * config.yPos
        val boxW = phoneRect.width() * (0.72f * config.sizeFactor).coerceIn(0.36f, 0.94f)
        val boxH = phoneRect.height() * (0.24f * config.sizeFactor).coerceIn(0.14f, 0.52f)
        return RectF(cx - boxW * 0.5f, cy - boxH * 0.5f, cx + boxW * 0.5f, cy + boxH * 0.5f)
    }

    private fun getTextRect(item: CustomTextItem): RectF {
        val pw = phoneRect.width().toInt().coerceAtLeast(1)
        val ph = phoneRect.height().toInt().coerceAtLeast(1)
        val local = ClockStyleRenderer.measureCustomTextBounds(pw, ph, item, config.customFontPath)
        local.offset(phoneRect.left, phoneRect.top)
        return local
    }

    private fun findHitTextItem(x: Float, y: Float): CustomTextItem? {
        for (i in textItems.indices.reversed()) {
            if (getTextRect(textItems[i]).contains(x, y)) return textItems[i]
        }
        return null
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(Color.parseColor("#0E0F13"))
        if (phoneRect.isEmpty || phoneRect.width() < 24f || phoneRect.height() < 24f) return

        canvas.save()
        canvas.clipRect(phoneRect)

        photoBitmap?.let { drawCenterCrop(canvas, it, phoneRect) }

        canvas.save()
        canvas.translate(phoneRect.left, phoneRect.top)
        val pw = phoneRect.width().toInt().coerceAtLeast(1)
        val ph = phoneRect.height().toInt().coerceAtLeast(1)

        if (targetMode == "home") {
            try { ClockStyleRenderer.drawTextOnlyLayer(canvas, pw, ph, textItems, config.customFontPath, behindPass = true) } catch (_: Exception) {}
            canvas.restore()
            fgCutout?.let { drawCenterCrop(canvas, it, phoneRect) }
            canvas.save()
            canvas.translate(phoneRect.left, phoneRect.top)
            try { ClockStyleRenderer.drawTextOnlyLayer(canvas, pw, ph, textItems, config.customFontPath, behindPass = false) } catch (_: Exception) {}
            canvas.restore()
        } else {
            try { ClockStyleRenderer.drawLayer(canvas, pw, ph, config, behindPass = true, context = context, textItems = textItems) } catch (_: Exception) {}
            canvas.restore()
            fgCutout?.let { drawCenterCrop(canvas, it, phoneRect) }
            canvas.save()
            canvas.translate(phoneRect.left, phoneRect.top)
            try { ClockStyleRenderer.drawLayer(canvas, pw, ph, config, behindPass = false, context = context, textItems = textItems) } catch (_: Exception) {}
            canvas.restore()
        }

        val pal = AppThemeConfig.getPalette(context)
        framePaint.color = pal.accent
        snapGuidePaint.color = Color.argb(165, Color.red(pal.accent), Color.green(pal.accent), Color.blue(pal.accent))

        // Draw Pixel-style corner brackets around selected/adjusting element
        if (activeTarget == ActiveTarget.TEXT) {
            val sel = textItems.firstOrNull { it.id == selectedTextId }
            if (sel != null) {
                drawLensBrackets(canvas, getTextRect(sel))
                if (isAdjusting && abs(sel.xPos - 0.50f) < 0.02f) {
                    canvas.drawLine(phoneRect.centerX(), phoneRect.top, phoneRect.centerX(), phoneRect.bottom, snapGuidePaint)
                }
            }
        } else if (isAdjusting && targetMode == "lock") {
            drawLensBrackets(canvas, getClockRect())
            if (abs(config.xPos - 0.50f) < 0.02f) {
                canvas.drawLine(phoneRect.centerX(), phoneRect.top, phoneRect.centerX(), phoneRect.bottom, snapGuidePaint)
            }
        }

        canvas.restore()
    }

    private fun drawLensBrackets(canvas: Canvas, r: RectF) {
        val len = min(r.width(), r.height()) * 0.22f
        canvas.drawLine(r.left, r.top + len, r.left, r.top, framePaint)
        canvas.drawLine(r.left, r.top, r.left + len, r.top, framePaint)
        canvas.drawLine(r.right - len, r.top, r.right, r.top, framePaint)
        canvas.drawLine(r.right, r.top, r.right, r.top + len, framePaint)
        canvas.drawLine(r.left, r.bottom - len, r.left, r.bottom, framePaint)
        canvas.drawLine(r.left, r.bottom, r.left + len, r.bottom, framePaint)
        canvas.drawLine(r.right - len, r.bottom, r.right, r.bottom, framePaint)
        canvas.drawLine(r.right, r.bottom, r.right, r.bottom - len, framePaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (phoneRect.isEmpty) return false
        parent?.requestDisallowInterceptTouchEvent(true)
        gestureDetector.onTouchEvent(event)
        scaleDetector.onTouchEvent(event)

        val focusX = if (event.pointerCount >= 2) (event.getX(0) + event.getX(1)) * 0.5f else event.x
        val focusY = if (event.pointerCount >= 2) (event.getY(0) + event.getY(1)) * 0.5f else event.y

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = focusX; downY = focusY
                lastX = focusX; lastY = focusY
                hasDragged = false
                activePointerCount = event.pointerCount

                val hit = findHitTextItem(focusX, focusY)
                if (hit != null) {
                    activeTarget = ActiveTarget.TEXT
                    selectedTextId = hit.id
                    isAdjusting = true
                } else if (targetMode == "lock" && config.enabled && getClockRect().contains(focusX, focusY)) {
                    activeTarget = ActiveTarget.CLOCK
                    selectedTextId = null
                    isAdjusting = true
                } else {
                    isAdjusting = false
                }
                invalidate()
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                isAdjusting = true
                hasDragged = true
                lastX = focusX; lastY = focusY
                activePointerCount = event.pointerCount
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                if (hypot(focusX - downX, focusY - downY) > 16f) {
                    hasDragged = true
                    isAdjusting = true
                }
                if (hasDragged && isAdjusting && event.pointerCount == activePointerCount) {
                    val dx = (focusX - lastX) / phoneRect.width()
                    val dy = (focusY - lastY) / phoneRect.height()
                    if (activeTarget == ActiveTarget.TEXT) {
                        val idx = textItems.indexOfFirst { it.id == selectedTextId }
                        if (idx >= 0) {
                            val cur = textItems[idx]
                            var nx = (cur.xPos + dx).coerceIn(0.12f, 0.88f)
                            val ny = (cur.yPos + dy).coerceIn(0.10f, 0.90f)
                            if (abs(nx - 0.50f) < 0.015f) nx = 0.50f
                            textItems[idx] = cur.copy(xPos = nx, yPos = ny)
                            invalidate()
                            onTextTransformChanged?.invoke(cur.id, nx, ny, cur.sizeFactor)
                        }
                    } else if (targetMode == "lock") {
                        var nx = (config.xPos + dx).coerceIn(0.12f, 0.88f)
                        val ny = (config.yPos + dy).coerceIn(0.10f, 0.88f)
                        if (abs(nx - 0.50f) < 0.015f) nx = 0.50f
                        config = config.copy(xPos = nx, yPos = ny)
                        onClockTransformChanged?.invoke(nx, ny, config.sizeFactor)
                    }
                }
                lastX = focusX; lastY = focusY
                activePointerCount = event.pointerCount
            }
            MotionEvent.ACTION_POINTER_UP -> {
                activePointerCount = 0
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                isAdjusting = false
                activePointerCount = 0
                parent?.requestDisallowInterceptTouchEvent(false)
                invalidate()
            }
        }
        return true
    }

    private fun drawCenterCrop(canvas: Canvas, bmp: Bitmap, dst: RectF) {
        val scale = maxOf(dst.width() / bmp.width, dst.height() / bmp.height)
        val dw = bmp.width * scale; val dh = bmp.height * scale
        val left = dst.centerX() - dw * 0.5f; val top = dst.centerY() - dh * 0.5f
        canvas.drawBitmap(bmp, null, RectF(left, top, left + dw, top + dh), null)
    }
}
