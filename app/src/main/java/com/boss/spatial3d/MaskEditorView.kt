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
import android.view.View
import kotlin.math.max
import kotlin.math.min

class MaskEditorView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    enum class ToolMode { BRUSH, LASSO }
    enum class EditAction { ADD, ERASE, ISOLATE }

    private var photoBitmap: Bitmap? = null
    private var editMask: Bitmap? = null
    private var maskCanvas: Canvas? = null
    private val drawRect = RectF()
    private val undoStack = mutableListOf<Bitmap>()
    private val maxUndo = 8

    var editMode: Boolean = false
        set(value) {
            field = value
            if (!value) clearActiveLasso()
            invalidate()
        }

    var toolMode: ToolMode = ToolMode.LASSO
    var editAction: EditAction = EditAction.ADD

    private val overlayColor = Color.argb(140, 0, 230, 118)

    private val brushAddPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = overlayColor
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC)
    }

    private val brushErasePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.TRANSPARENT
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
    }

    private val lassoAddPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = overlayColor
        style = Paint.Style.FILL
        xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC)
    }

    private val lassoErasePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.TRANSPARENT
        style = Paint.Style.FILL
        xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
    }

    private val lassoSolidPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }

    private val dstInPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
    }

    private val lassoOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF4D6D")
        style = Paint.Style.STROKE
        strokeWidth = 6f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        pathEffect = DashPathEffect(floatArrayOf(18f, 12f), 0f)
    }

    private val lassoPreviewFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(55, 255, 77, 109)
        style = Paint.Style.FILL
    }

    private val screenLassoPath = Path()
    private val maskLassoPath = Path()
    private var isDrawingLasso = false
    private var lastX = 0f
    private var lastY = 0f

    fun setImageAndMask(photo: Bitmap?, mask: Bitmap?) {
        clearUndoStack()
        clearActiveLasso()
        photoBitmap = photo
        editMask?.recycle()
        editMask = null
        maskCanvas = null

        if (mask != null) {
            val scale = min(1f, 720f / max(mask.width, mask.height))
            val mw = max(1, (mask.width * scale).toInt())
            val mh = max(1, (mask.height * scale).toInt())
            val scaled = if (scale < 0.999f) Bitmap.createScaledBitmap(mask, mw, mh, true) else mask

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

        updateDrawRect()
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
        if (undoStack.size >= maxUndo) {
            undoStack.removeAt(0).recycle()
        }
        undoStack.add(current.copy(Bitmap.Config.ARGB_8888, true))
    }

    private fun clearUndoStack() {
        undoStack.forEach { it.recycle() }
        undoStack.clear()
    }

    private fun clearActiveLasso() {
        screenLassoPath.reset()
        maskLassoPath.reset()
        isDrawingLasso = false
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
            val y0 = max(0, y - 1)
            val y1 = min(mh - 1, y + 1)
            for (x in 0 until mw) {
                val x0 = max(0, x - 1)
                val x1 = min(mw - 1, x + 1)
                var sum = 0
                var cnt = 0
                for (ny in y0..y1) {
                    val row = ny * mw
                    for (nx in x0..x1) {
                        if (fg[row + nx]) sum++
                        cnt++
                    }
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
        updateDrawRect()
    }

    private fun updateDrawRect() {
        val bmp = photoBitmap ?: return
        if (width == 0 || height == 0) return
        val vw = width.toFloat()
        val vh = height.toFloat()
        val bw = bmp.width.toFloat()
        val bh = bmp.height.toFloat()
        val scale = min(vw / bw, vh / bh)
        val dw = bw * scale
        val dh = bh * scale
        val left = (vw - dw) / 2f
        val top = (vh - dh) / 2f
        drawRect.set(left, top, left + dw, top + dh)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val photo = photoBitmap ?: return
        if (drawRect.isEmpty) updateDrawRect()
        canvas.drawBitmap(photo, null, drawRect, null)
        if (editMode) {
            editMask?.let { canvas.drawBitmap(it, null, drawRect, null) }
            if (isDrawingLasso) {
                canvas.drawPath(screenLassoPath, lassoPreviewFillPaint)
                canvas.drawPath(screenLassoPath, lassoOutlinePaint)
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!editMode) return false
        val mask = editMask ?: return false
        val c = maskCanvas ?: return false
        if (drawRect.isEmpty) return false

        val sx = event.x.coerceIn(drawRect.left, drawRect.right)
        val sy = event.y.coerceIn(drawRect.top, drawRect.bottom)
        val mx = ((sx - drawRect.left) / drawRect.width()) * mask.width
        val my = ((sy - drawRect.top) / drawRect.height()) * mask.height

        if (toolMode == ToolMode.LASSO) {
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    screenLassoPath.reset()
                    maskLassoPath.reset()
                    screenLassoPath.moveTo(sx, sy)
                    maskLassoPath.moveTo(mx, my)
                    isDrawingLasso = true
                    updateLassoColors()
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (isDrawingLasso) {
                        screenLassoPath.lineTo(sx, sy)
                        maskLassoPath.lineTo(mx, my)
                        invalidate()
                    }
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    parent?.requestDisallowInterceptTouchEvent(false)
                    if (isDrawingLasso) {
                        maskLassoPath.close()
                        val bounds = RectF()
                        maskLassoPath.computeBounds(bounds, true)
                        if (bounds.width() > 8f && bounds.height() > 8f) {
                            pushUndoSnapshot()
                            when (editAction) {
                                EditAction.ADD -> c.drawPath(maskLassoPath, lassoAddPaint)
                                EditAction.ERASE -> c.drawPath(maskLassoPath, lassoErasePaint)
                                EditAction.ISOLATE -> {
                                    val shapeBmp = Bitmap.createBitmap(
                                        mask.width,
                                        mask.height,
                                        Bitmap.Config.ARGB_8888
                                    )
                                    Canvas(shapeBmp).drawPath(maskLassoPath, lassoSolidPaint)
                                    c.drawBitmap(shapeBmp, 0f, 0f, dstInPaint)
                                    shapeBmp.recycle()
                                }
                            }
                        }
                    }
                    clearActiveLasso()
                    invalidate()
                    return true
                }
            }
            return true
        }

        // Brush mode
        val brushSize = max(12f, mask.width * 0.055f)
        val paint = (if (editAction == EditAction.ERASE) brushErasePaint else brushAddPaint).apply {
            strokeWidth = brushSize
        }

        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                pushUndoSnapshot()
                lastX = mx
                lastY = my
                c.drawPoint(mx, my, paint)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                c.drawLine(lastX, lastY, mx, my, paint)
                lastX = mx
                lastY = my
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

    private fun updateLassoColors() {
        when (editAction) {
            EditAction.ADD -> {
                lassoOutlinePaint.color = Color.parseColor("#00E676")
                lassoPreviewFillPaint.color = Color.argb(50, 0, 230, 118)
            }
            EditAction.ERASE -> {
                lassoOutlinePaint.color = Color.parseColor("#FF4D6D")
                lassoPreviewFillPaint.color = Color.argb(50, 255, 77, 109)
            }
            EditAction.ISOLATE -> {
                lassoOutlinePaint.color = Color.parseColor("#38BDF8")
                lassoPreviewFillPaint.color = Color.argb(50, 56, 189, 248)
            }
        }
    }
}
