package com.boss.spatial3d

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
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

    private var photoBitmap: Bitmap? = null
    private var editMask: Bitmap? = null
    private var maskCanvas: Canvas? = null
    private val drawRect = RectF()

    var editMode: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    var addMode: Boolean = true

    private val overlayColor = Color.argb(135, 0, 230, 118)

    private val addPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = overlayColor
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC)
    }

    private val erasePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.TRANSPARENT
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
    }

    private var lastX = 0f
    private var lastY = 0f

    fun setImageAndMask(photo: Bitmap?, mask: Bitmap?) {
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
                dst[i] = if (Color.red(src[i]) > 110) overlayColor else Color.TRANSPARENT
            }

            val overlay = Bitmap.createBitmap(mw, mh, Bitmap.Config.ARGB_8888)
            overlay.setPixels(dst, 0, mw, 0, 0, mw, mh)
            editMask = overlay
            maskCanvas = Canvas(overlay)
        }

        updateDrawRect()
        invalidate()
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
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!editMode) return false
        val mask = editMask ?: return false
        val c = maskCanvas ?: return false
        if (drawRect.isEmpty) return false

        val mx = ((event.x - drawRect.left) / drawRect.width()) * mask.width
        val my = ((event.y - drawRect.top) / drawRect.height()) * mask.height
        val brushSize = max(14f, mask.width * 0.065f)
        val paint = (if (addMode) addPaint else erasePaint).apply { strokeWidth = brushSize }

        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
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
}
