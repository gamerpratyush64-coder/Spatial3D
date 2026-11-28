package com.boss.spatial3d

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class MaskEditorView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    enum class ToolMode { SMART_AUTO, LASSO, BRUSH }
    enum class EditAction { ADD, ERASE, ISOLATE }

    private var photoBitmap: Bitmap? = null
    private var smallPhoto: Bitmap? = null
    private var editMask: Bitmap? = null
    private var maskCanvas: Canvas? = null
    private val baseRect = RectF()
    private val undoStack = mutableListOf<Bitmap>()
    private val maxUndo = 10

    // 2-finger zoom & pan state
    private var viewScale = 1f
    private var panX = 0f
    private var panY = 0f
    private var isMultiTouch = false
    private var lastFocusX = 0f
    private var lastFocusY = 0f

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            val prevScale = viewScale
            viewScale = (viewScale * detector.scaleFactor).coerceIn(1f, 5f)
            val ratio = viewScale / prevScale
            val cx = width * 0.5f
            val cy = height * 0.5f
            panX = (panX - (detector.focusX - cx)) * ratio + (detector.focusX - cx)
            panY = (panY - (detector.focusY - cy)) * ratio + (detector.focusY - cy)
            clampPan()
            invalidate()
            return true
        }
    })

    var editMode: Boolean = false
        set(value) {
            field = value
            if (!value) {
                clearActivePath()
                resetZoom()
            }
            invalidate()
        }

    var toolMode: ToolMode = ToolMode.SMART_AUTO
    var editAction: EditAction = EditAction.ADD

    private val overlayColor = Color.argb(140, 0, 230, 118)

    private val brushAddPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = overlayColor; style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC)
    }

    private val brushErasePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.TRANSPARENT; style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
    }

    private val lassoAddPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = overlayColor; style = Paint.Style.FILL
        xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC)
    }

    private val lassoErasePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.TRANSPARENT; style = Paint.Style.FILL
        xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
    }

    private val lassoSolidPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; style = Paint.Style.FILL
    }

    private val dstInPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
    }

    private val lassoOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8"); style = Paint.Style.STROKE
        strokeWidth = 5f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        pathEffect = DashPathEffect(floatArrayOf(16f, 10f), 0f)
    }

    private val lassoPreviewFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(45, 56, 189, 248); style = Paint.Style.FILL
    }

    private val screenPath = Path()
    private val maskPath = Path()
    private val scribblePts = ArrayList<Pair<Float, Float>>()
    private var isDrawingPath = false
    private var lastMX = 0f
    private var lastMY = 0f

    fun resetZoom() {
        viewScale = 1f
        panX = 0f
        panY = 0f
        invalidate()
    }

    fun setImageAndMask(photo: Bitmap?, mask: Bitmap?) {
        clearUndoStack()
        clearActivePath()
        resetZoom()
        photoBitmap = photo
        smallPhoto?.recycle()
        smallPhoto = null
        editMask?.recycle()
        editMask = null
        maskCanvas = null

        if (mask != null) {
            val scale = min(1f, 720f / max(mask.width, mask.height))
            val mw = max(1, (mask.width * scale).toInt())
            val mh = max(1, (mask.height * scale).toInt())
            val scaled = if (scale < 0.999f) Bitmap.createScaledBitmap(mask, mw, mh, true) else mask

            if (photo != null) {
                smallPhoto = Bitmap.createScaledBitmap(photo, mw, mh, true)
            }

            val n = mw * mh
            val src = IntArray(n)
            val dst = IntArray(n)
            scaled.getPixels(src, 0, mw, 0, 0, mw, mh)
            if (scaled !== mask) scaled.recycle()

            for (i in 0 until n) {
                dst[i] = if (Color.red(src[i]) > 105) overlayColor else Color.TRANSPARENT
            }

            val overlay = Bitmap.createBitmap(mw, mh, Bitmap.Config.ARGB_8888)
            overlay.setPixels(dst, 0, mw, 0, 0, mw, mh)
            editMask = overlay
            maskCanvas = Canvas(overlay)
        }

        updateBaseRect()
        invalidate()
    }

    fun undo(): Boolean {
        if (undoStack.isEmpty()) return false
        val previous = undoStack.removeAt(undoStack.size - 1)
        editMask?.recycle()
        editMask = previous
        maskCanvas = Canvas(previous)
        invalidate()
        return true
    }

    private fun pushUndoSnapshot() {
        val current = editMask ?: return
        if (undoStack.size >= maxUndo) undoStack.removeAt(0).recycle()
        undoStack.add(current.copy(Bitmap.Config.ARGB_8888, true))
    }

    private fun clearUndoStack() {
        undoStack.forEach { it.recycle() }
        undoStack.clear()
    }

    private fun clearActivePath() {
        screenPath.reset()
        maskPath.reset()
        scribblePts.clear()
        isDrawingPath = false
    }

    fun exportMaskBitmap(): Bitmap? {
        val overlay = editMask ?: return null
        val mw = overlay.width
        val mh = overlay.height
        val n = mw * mh
        val src = IntArray(n)
        overlay.getPixels(src, 0, mw, 0, 0, mw, mh)

        val fg = BooleanArray(n) { Color.alpha(src[it]) > 64 }
        val out = IntArray(n)
        for (y in 0 until mh) {
            val y0 = max(0, y - 1); val y1 = min(mh - 1, y + 1)
            for (x in 0 until mw) {
                val x0 = max(0, x - 1); val x1 = min(mw - 1, x + 1)
                var sum = 0; var cnt = 0
                for (ny in y0..y1) {
                    val row = ny * mw
                    for (nx in x0..x1) { if (fg[row + nx]) sum++; cnt++ }
                }
                val v = (sum * 255) / cnt
                out[y * mw + x] = Color.rgb(v, v, v)
            }
        }
        val result = Bitmap.createBitmap(mw, mh, Bitmap.Config.ARGB_8888)
        result.setPixels(out, 0, mw, 0, 0, mw, mh)
        return result
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateBaseRect()
    }

    private fun updateBaseRect() {
        val bmp = photoBitmap ?: return
        if (width == 0 || height == 0) return
        val vw = width.toFloat(); val vh = height.toFloat()
        val bw = bmp.width.toFloat(); val bh = bmp.height.toFloat()
        val scale = min(vw / bw, vh / bh)
        val dw = bw * scale; val dh = bh * scale
        val left = (vw - dw) / 2f; val top = (vh - dh) / 2f
        baseRect.set(left, top, left + dw, top + dh)
    }

    private fun clampPan() {
        val maxPanX = (baseRect.width() * (viewScale - 1f)) * 0.55f
        val maxPanY = (baseRect.height() * (viewScale - 1f)) * 0.55f
        panX = panX.coerceIn(-maxPanX, maxPanX)
        panY = panY.coerceIn(-maxPanY, maxPanY)
    }

    private fun screenToImageCoords(sx: Float, sy: Float): Pair<Float, Float> {
        val cx = width * 0.5f
        val cy = height * 0.5f
        val ix = (sx - cx - panX) / viewScale + cx
        val iy = (sy - cy - panY) / viewScale + cy
        return Pair(ix, iy)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val photo = photoBitmap ?: return
        if (baseRect.isEmpty) updateBaseRect()

        canvas.save()
        canvas.translate(panX, panY)
        canvas.scale(viewScale, viewScale, width * 0.5f, height * 0.5f)
        canvas.drawBitmap(photo, null, baseRect, null)
        if (editMode) {
            editMask?.let { canvas.drawBitmap(it, null, baseRect, null) }
            if (isDrawingPath) {
                lassoOutlinePaint.strokeWidth = 5f / viewScale
                canvas.drawPath(screenPath, lassoPreviewFillPaint)
                canvas.drawPath(screenPath, lassoOutlinePaint)
            }
        }
        canvas.restore()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!editMode) return false
        val mask = editMask ?: return false
        val c = maskCanvas ?: return false
        if (baseRect.isEmpty) return false

        parent?.requestDisallowInterceptTouchEvent(true)
        scaleDetector.onTouchEvent(event)

        if (event.pointerCount >= 2) {
            val fx = (event.getX(0) + event.getX(1)) * 0.5f
            val fy = (event.getY(0) + event.getY(1)) * 0.5f
            if (!isMultiTouch) {
                isMultiTouch = true
                clearActivePath()
                lastFocusX = fx; lastFocusY = fy
            } else if (event.actionMasked == MotionEvent.ACTION_MOVE) {
                panX += (fx - lastFocusX)
                panY += (fy - lastFocusY)
                clampPan()
                lastFocusX = fx; lastFocusY = fy
                invalidate()
            }
            return true
        }

        if (isMultiTouch) {
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                isMultiTouch = false
                parent?.requestDisallowInterceptTouchEvent(false)
            }
            return true
        }

        val (ix, iy) = screenToImageCoords(event.x, event.y)
        val cx = ix.coerceIn(baseRect.left, baseRect.right)
        val cy = iy.coerceIn(baseRect.top, baseRect.bottom)
        val mx = ((cx - baseRect.left) / baseRect.width()) * mask.width
        val my = ((cy - baseRect.top) / baseRect.height()) * mask.height

        if (toolMode == ToolMode.LASSO || toolMode == ToolMode.SMART_AUTO) {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    screenPath.reset(); maskPath.reset(); scribblePts.clear()
                    screenPath.moveTo(cx, cy); maskPath.moveTo(mx, my)
                    scribblePts.add(Pair(mx, my))
                    isDrawingPath = true
                    updatePathColors()
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (isDrawingPath) {
                        screenPath.lineTo(cx, cy); maskPath.lineTo(mx, my)
                        scribblePts.add(Pair(mx, my))
                        invalidate()
                    }
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    parent?.requestDisallowInterceptTouchEvent(false)
                    if (isDrawingPath) {
                        maskPath.close()
                        val bounds = RectF()
                        maskPath.computeBounds(bounds, true)
                        if (bounds.width() > 8f && bounds.height() > 8f) {
                            pushUndoSnapshot()
                            if (toolMode == ToolMode.SMART_AUTO) {
                                applySmartAutoSelect(mask, bounds)
                            } else {
                                when (editAction) {
                                    EditAction.ADD -> c.drawPath(maskPath, lassoAddPaint)
                                    EditAction.ERASE -> c.drawPath(maskPath, lassoErasePaint)
                                    EditAction.ISOLATE -> {
                                        val shapeBmp = Bitmap.createBitmap(mask.width, mask.height, Bitmap.Config.ARGB_8888)
                                        Canvas(shapeBmp).drawPath(maskPath, lassoSolidPaint)
                                        c.drawBitmap(shapeBmp, 0f, 0f, dstInPaint)
                                        shapeBmp.recycle()
                                    }
                                }
                            }
                        }
                    }
                    clearActivePath()
                    invalidate()
                    return true
                }
            }
            return true
        }

        // Brush mode (scales brush smaller when zoomed in for fine detail!)
        val brushSize = max(4f, (mask.width * 0.055f) / viewScale)
        val paint = (if (editAction == EditAction.ERASE) brushErasePaint else brushAddPaint).apply {
            strokeWidth = brushSize
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pushUndoSnapshot()
                lastMX = mx; lastMY = my
                c.drawPoint(mx, my, paint)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                c.drawLine(lastMX, lastMY, mx, my, paint)
                lastMX = mx; lastMY = my
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    // Auto-selects the object inside a scribbled/circled shape by comparing interior colors vs border colors
    private fun applySmartAutoSelect(mask: Bitmap, bounds: RectF) {
        val photo = smallPhoto ?: return
        val mw = mask.width; val mh = mask.height

        // Rasterize the scribbled loop into a region bitmap
        val regionBmp = Bitmap.createBitmap(mw, mh, Bitmap.Config.ARGB_8888)
        Canvas(regionBmp).drawPath(maskPath, lassoSolidPaint)

        val x0 = max(0, bounds.left.roundToInt() - 4)
        val y0 = max(0, bounds.top.roundToInt() - 4)
        val x1 = min(mw - 1, bounds.right.roundToInt() + 4)
        val y1 = min(mh - 1, bounds.bottom.roundToInt() + 4)
        val bw = x1 - x0 + 1; val bh = y1 - y0 + 1
        if (bw <= 2 || bh <= 2) { regionBmp.recycle(); return }

        val pPixels = IntArray(bw * bh)
        val rPixels = IntArray(bw * bh)
        val mPixels = IntArray(bw * bh)
        photo.getPixels(pPixels, 0, bw, x0, y0, bw, bh)
        regionBmp.getPixels(rPixels, 0, bw, x0, y0, bw, bh)
        mask.getPixels(mPixels, 0, bw, x0, y0, bw, bh)
        regionBmp.recycle()

        // Sample background colors from pixels just outside the loop border
        val bgSamples = ArrayList<Int>()
        for (y in 0 until bh step 2) {
            for (x in 0 until bw step 2) {
                val idx = y * bw + x
                if (Color.alpha(rPixels[idx]) < 128) bgSamples.add(pPixels[idx])
            }
        }
        if (bgSamples.isEmpty()) return

        // Sample foreground colors from the inner core of the scribbled shape
        val fgSamples = ArrayList<Int>()
        val cx = bw / 2; val cy = bh / 2
        val coreRx = max(2, bw / 4); val coreRy = max(2, bh / 4)
        for (y in max(0, cy - coreRy)..min(bh - 1, cy + coreRy) step 2) {
            for (x in max(0, cx - coreRx)..min(bw - 1, cx + coreRx) step 2) {
                val idx = y * bw + x
                if (Color.alpha(rPixels[idx]) > 128) fgSamples.add(pPixels[idx])
            }
        }
        if (fgSamples.isEmpty()) return

        // Subsample to max 24 colors each for instant mobile speed
        val bgSub = bgSamples.filterIndexed { i, _ -> i % max(1, bgSamples.size / 24) == 0 }
        val fgSub = fgSamples.filterIndexed { i, _ -> i % max(1, fgSamples.size / 24) == 0 }

        fun minColorDist(c: Int, palette: List<Int>): Int {
            val r = Color.red(c); val g = Color.green(c); val b = Color.blue(c)
            var best = Int.MAX_VALUE
            for (s in palette) {
                val dr = r - Color.red(s); val dg = g - Color.green(s); val db = b - Color.blue(s)
                val d = dr * dr + dg * dg + db * db
                if (d < best) best = d
            }
            return best
        }

        val targetColor = if (editAction == EditAction.ERASE) Color.TRANSPARENT else overlayColor
        for (i in 0 until bw * bh) {
            if (Color.alpha(rPixels[i]) > 128) {
                val dFg = minColorDist(pPixels[i], fgSub)
                val dBg = minColorDist(pPixels[i], bgSub)
                if (dFg <= dBg * 1.15f) {
                    mPixels[i] = targetColor
                }
            }
        }
        mask.setPixels(mPixels, 0, bw, x0, y0, bw, bh)
    }

    private fun updatePathColors() {
        val hex = when {
            toolMode == ToolMode.SMART_AUTO -> "#A855F7"
            editAction == EditAction.ADD -> "#00E676"
            editAction == EditAction.ERASE -> "#FF4D6D"
            else -> "#38BDF8"
        }
        val c = Color.parseColor(hex)
        lassoOutlinePaint.color = c
        lassoPreviewFillPaint.color = Color.argb(50, Color.red(c), Color.green(c), Color.blue(c))
    }
}
