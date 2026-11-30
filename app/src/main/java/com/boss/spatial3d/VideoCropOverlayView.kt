package com.boss.spatial3d

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.max
import kotlin.math.min

class VideoCropOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    val cropRect = RectF()

    var onPinchZoomDelta: ((scaleFactor: Float) -> Unit)? = null
    var onDragPanDelta: ((dxFrac: Float, dyFrac: Float) -> Unit)? = null
    var onCropRectReady: ((RectF) -> Unit)? = null

    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var activePointerId = MotionEvent.INVALID_POINTER_ID

    private val veilPaint = Paint().apply {
        color = Color.argb(165, 9, 10, 14)
        style = Paint.Style.FILL
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(215, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = 2.5f
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(115, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = 1.5f
    }
    private val cornerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 8f
        strokeCap = Paint.Cap.ROUND
    }

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            onPinchZoomDelta?.invoke(detector.scaleFactor)
            return true
        }
    })

    private fun recomputeCropRect() {
        if (width <= 0 || height <= 0) return
        val dm = resources.displayMetrics
        val screenRatio = (dm.widthPixels.toFloat() / max(1, dm.heightPixels).toFloat()).coerceIn(0.38f, 0.72f)
        val padX = width * 0.06f
        val padY = height * 0.05f
        val availW = max(64f, width - padX * 2f)
        val availH = max(64f, height - padY * 2f)

        val cw: Float
        val ch: Float
        if (availW / availH > screenRatio) {
            ch = availH
            cw = ch * screenRatio
        } else {
            cw = availW
            ch = cw / screenRatio
        }
        val left = (width - cw) * 0.5f
        val top = (height - ch) * 0.5f
        cropRect.set(left, top, left + cw, top + ch)
        onCropRectReady?.invoke(cropRect)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        recomputeCropRect()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (cropRect.isEmpty) recomputeCropRect()

        // Dimmed veil outside screen-aspect crop box
        canvas.drawRect(0f, 0f, width.toFloat(), cropRect.top, veilPaint)
        canvas.drawRect(0f, cropRect.bottom, width.toFloat(), height.toFloat(), veilPaint)
        canvas.drawRect(0f, cropRect.top, cropRect.left, cropRect.bottom, veilPaint)
        canvas.drawRect(cropRect.right, cropRect.top, width.toFloat(), cropRect.bottom, veilPaint)

        // Rule-of-Thirds 3x3 Grid
        val thirdW = cropRect.width() / 3f
        val thirdH = cropRect.height() / 3f
        canvas.drawLine(cropRect.left + thirdW, cropRect.top, cropRect.left + thirdW, cropRect.bottom, gridPaint)
        canvas.drawLine(cropRect.left + thirdW * 2f, cropRect.top, cropRect.left + thirdW * 2f, cropRect.bottom, gridPaint)
        canvas.drawLine(cropRect.left, cropRect.top + thirdH, cropRect.right, cropRect.top + thirdH, gridPaint)
        canvas.drawLine(cropRect.left, cropRect.top + thirdH * 2f, cropRect.right, cropRect.top + thirdH * 2f, gridPaint)

        // Border & bold white corner brackets
        canvas.drawRect(cropRect, borderPaint)
        val cLen = min(cropRect.width(), cropRect.height()) * 0.085f
        val l = cropRect.left; val t = cropRect.top; val r = cropRect.right; val b = cropRect.bottom
        canvas.drawLine(l, t, l + cLen, t, cornerPaint); canvas.drawLine(l, t, l, t + cLen, cornerPaint)
        canvas.drawLine(r, t, r - cLen, t, cornerPaint); canvas.drawLine(r, t, r, t + cLen, cornerPaint)
        canvas.drawLine(l, b, l + cLen, b, cornerPaint); canvas.drawLine(l, b, l, b - cLen, cornerPaint)
        canvas.drawLine(r, b, r - cLen, b, cornerPaint); canvas.drawLine(r, b, r, b - cLen, cornerPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activePointerId = event.getPointerId(0)
                lastTouchX = event.x
                lastTouchY = event.y
            }
            MotionEvent.ACTION_MOVE -> {
                if (!scaleDetector.isInProgress && cropRect.width() > 4f && cropRect.height() > 4f) {
                    val idx = event.findPointerIndex(activePointerId)
                    if (idx >= 0) {
                        val dx = event.getX(idx) - lastTouchX
                        val dy = event.getY(idx) - lastTouchY
                        onDragPanDelta?.invoke(dx / cropRect.width(), dy / cropRect.height())
                        lastTouchX = event.getX(idx)
                        lastTouchY = event.getY(idx)
                    }
                }
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val ptrIdx = event.actionIndex
                if (event.getPointerId(ptrIdx) == activePointerId) {
                    val newIdx = if (ptrIdx == 0) 1 else 0
                    if (newIdx < event.pointerCount) {
                        activePointerId = event.getPointerId(newIdx)
                        lastTouchX = event.getX(newIdx)
                        lastTouchY = event.getY(newIdx)
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                activePointerId = MotionEvent.INVALID_POINTER_ID
            }
        }
        return true
    }
}
