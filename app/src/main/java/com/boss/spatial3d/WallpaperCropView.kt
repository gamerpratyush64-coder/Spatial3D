package com.boss.spatial3d

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class WallpaperCropView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    enum class AspectMode {
        SCREEN,
        RATIO_9_16,
        ORIGINAL,
        FREE,
        RATIO_16_9,
        RATIO_1_1
    }

    private var sourceBitmap: Bitmap? = null
    private var aspectMode: AspectMode = AspectMode.SCREEN
    private val cropRect = RectF()
    private val drawMatrix = Matrix()

    private var baseFillScale = 1f
    private var userScale = 1.0f // 0.50f .. 3.50f
    private var offsetX = 0f
    private var offsetY = 0f
    private var rotationDeg = 0f
    private var flipH = false

    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var activePointerId = MotionEvent.INVALID_POINTER_ID

    var onZoomChanged: ((zoomPct: Int) -> Unit)? = null

    private val veilPaint = Paint().apply {
        color = Color.argb(158, 9, 10, 14)
        style = Paint.Style.FILL
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(215, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = 2.5f
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(110, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = 1.5f
    }
    private val cornerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 8f
        strokeCap = Paint.Cap.ROUND
    }
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            userScale = (userScale * detector.scaleFactor).coerceIn(0.50f, 3.50f)
            onZoomChanged?.invoke((userScale * 100f).roundToInt())
            invalidate()
            return true
        }
    })

    fun setImageBitmap(bitmap: Bitmap) {
        sourceBitmap = bitmap
        userScale = 1.0f
        offsetX = 0f
        offsetY = 0f
        rotationDeg = 0f
        flipH = false
        recomputeCropRectAndBaseScale()
        onZoomChanged?.invoke(100)
        invalidate()
    }

    fun setAspectMode(mode: AspectMode) {
        aspectMode = mode
        offsetX = 0f
        offsetY = 0f
        userScale = 1.0f
        recomputeCropRectAndBaseScale()
        onZoomChanged?.invoke(100)
        invalidate()
    }

    fun setZoomPercent(pct: Int) {
        userScale = (pct / 100f).coerceIn(0.50f, 3.50f)
        invalidate()
    }

    fun rotate90() {
        rotationDeg = (rotationDeg + 90f) % 360f
        offsetX = 0f
        offsetY = 0f
        recomputeCropRectAndBaseScale()
        invalidate()
    }

    fun flipHorizontal() {
        flipH = !flipH
        invalidate()
    }

    fun resetTransform() {
        userScale = 1.0f
        offsetX = 0f
        offsetY = 0f
        rotationDeg = 0f
        flipH = false
        recomputeCropRectAndBaseScale()
        onZoomChanged?.invoke(100)
        invalidate()
    }

    private fun effectivePhotoSize(): Pair<Float, Float> {
        val bmp = sourceBitmap ?: return Pair(1080f, 1920f)
        val rot90 = ((rotationDeg.toInt() % 180) != 0)
        return if (rot90) Pair(bmp.height.toFloat(), bmp.width.toFloat()) else Pair(bmp.width.toFloat(), bmp.height.toFloat())
    }

    private fun targetAspectRatio(): Float {
        val dm = resources.displayMetrics
        val screenRatio = (dm.widthPixels.toFloat() / max(1, dm.heightPixels).toFloat()).coerceIn(0.38f, 0.75f)
        val (ew, eh) = effectivePhotoSize()
        return when (aspectMode) {
            AspectMode.SCREEN -> screenRatio
            AspectMode.RATIO_9_16 -> 9f / 16f
            AspectMode.ORIGINAL -> (ew / max(1f, eh)).coerceIn(0.35f, 2.2f)
            AspectMode.FREE -> 0.72f
            AspectMode.RATIO_16_9 -> 16f / 9f
            AspectMode.RATIO_1_1 -> 1f
        }
    }

    private fun recomputeCropRectAndBaseScale() {
        if (width <= 0 || height <= 0) return
        val padX = width * 0.06f
        val padY = height * 0.05f
        val availW = max(64f, width - padX * 2f)
        val availH = max(64f, height - padY * 2f)
        val ratio = targetAspectRatio()

        val cropW: Float
        val cropH: Float
        if (availW / availH > ratio) {
            cropH = availH
            cropW = cropH * ratio
        } else {
            cropW = availW
            cropH = cropW / ratio
        }
        val left = (width - cropW) * 0.5f
        val top = (height - cropH) * 0.5f
        cropRect.set(left, top, left + cropW, top + cropH)

        val (ew, eh) = effectivePhotoSize()
        // Cover cropRect by default at 100% zoom
        baseFillScale = max(cropW / max(1f, ew), cropH / max(1f, eh))
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        recomputeCropRectAndBaseScale()
    }

    private fun buildImageMatrix(targetMatrix: Matrix, centerX: Float, centerY: Float, extraScale: Float = 1f) {
        val bmp = sourceBitmap ?: return
        targetMatrix.reset()
        targetMatrix.postTranslate(-bmp.width * 0.5f, -bmp.height * 0.5f)
        if (flipH) targetMatrix.postScale(-1f, 1f)
        if (rotationDeg != 0f) targetMatrix.postRotate(rotationDeg)
        val totalScale = baseFillScale * userScale * extraScale
        targetMatrix.postScale(totalScale, totalScale)
        targetMatrix.postTranslate(centerX + offsetX * extraScale, centerY + offsetY * extraScale)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(Color.parseColor("#0B0C10"))
        val bmp = sourceBitmap ?: return
        if (cropRect.isEmpty) recomputeCropRectAndBaseScale()

        buildImageMatrix(drawMatrix, cropRect.centerX(), cropRect.centerY())
        canvas.drawBitmap(bmp, drawMatrix, bitmapPaint)

        // Dimmed veil outside cropRect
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

        // Crisp border & bold white corner brackets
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
                if (!scaleDetector.isInProgress) {
                    val idx = event.findPointerIndex(activePointerId)
                    if (idx >= 0) {
                        val dx = event.getX(idx) - lastTouchX
                        val dy = event.getY(idx) - lastTouchY
                        offsetX = (offsetX + dx).coerceIn(-cropRect.width() * 1.4f, cropRect.width() * 1.4f)
                        offsetY = (offsetY + dy).coerceIn(-cropRect.height() * 1.4f, cropRect.height() * 1.4f)
                        lastTouchX = event.getX(idx)
                        lastTouchY = event.getY(idx)
                        invalidate()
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

    /**
     * Renders the cropped wallpaper at high resolution AND returns a companion emptyMask
     * (white=255 where user zoomed out past image borders, black=0 where original photo exists)
     * plus a boolean indicating whether any out-of-bounds empty pixels exist.
     */
    fun renderCroppedWithEmptyMask(maxOutDim: Int = 2200): Triple<Bitmap, Bitmap, Boolean>? {
        val bmp = sourceBitmap ?: return null
        if (cropRect.width() <= 4f || cropRect.height() <= 4f) return null

        val ratio = cropRect.width() / cropRect.height()
        val outW: Int
        val outH: Int
        if (ratio >= 1f) {
            outW = maxOutDim
            outH = max(64, (maxOutDim / ratio).roundToInt())
        } else {
            outH = maxOutDim
            outW = max(64, (maxOutDim * ratio).roundToInt())
        }

        val scaleToOut = outW.toFloat() / cropRect.width()
        val outMat = Matrix()
        buildImageMatrix(outMat, outW * 0.5f, outH * 0.5f, scaleToOut)

        val outBmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val outCanvas = Canvas(outBmp)
        outCanvas.drawColor(Color.BLACK)
        outCanvas.drawBitmap(bmp, outMat, bitmapPaint)

        // Build exact empty-boundary mask (white = empty out-of-bounds margin, black = real photo)
        val maskBmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val maskCanvas = Canvas(maskBmp)
        maskCanvas.drawColor(Color.WHITE)
        val validPoly = RectF(0f, 0f, bmp.width.toFloat(), bmp.height.toFloat())
        val mapped = RectF()
        outMat.mapRect(mapped, validPoly)
        val blackPaint = Paint().apply { color = Color.BLACK; style = Paint.Style.FILL }
        maskCanvas.drawRect(mapped, blackPaint)

        val hasEmptyBorders = mapped.left > 2f || mapped.top > 2f || mapped.right < outW - 2f || mapped.bottom < outH - 2f
        return Triple(outBmp, maskBmp, hasEmptyBorders)
    }
}
