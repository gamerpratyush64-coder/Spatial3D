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
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class MaskEditorView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    enum class ToolMode { SMART_AUTO, LASSO, BRUSH }
    enum class EditAction { ADD, ERASE, ISOLATE }

    var onClockTapped: (() -> Unit)? = null
    var previewTarget: String = "lock"
        set(value) { field = value; invalidate() }

    var previewTextItems: List<CustomTextItem> = emptyList()
        set(value) { field = value; invalidate() }

    var clockPreviewConfig: ClockConfig = ClockConfig()
        set(value) {
            field = value
            invalidate()
        }

    private var photoBitmap: Bitmap? = null
    private var smallPhoto: Bitmap? = null
    private var editMask: Bitmap? = null
    private var fgPreviewCutout: Bitmap? = null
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

    private var tapDownX = 0f
    private var tapDownY = 0f

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            val prevScale = viewScale
            viewScale = (viewScale * detector.scaleFactor).coerceIn(1f, 5f)
            val ratio = viewScale / prevScale
            val cx = width * 0.5f; val cy = height * 0.5f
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
        color = Color.parseColor("#A855F7"); style = Paint.Style.STROKE
        strokeWidth = 5f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        pathEffect = DashPathEffect(floatArrayOf(16f, 10f), 0f)
    }
    private val lassoPreviewFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(45, 168, 85, 247); style = Paint.Style.FILL
    }

    private val screenPath = Path()
    private val maskPath = Path()
    private var isDrawingPath = false
    private var lastMX = 0f
    private var lastMY = 0f

    fun resetZoom() { viewScale = 1f; panX = 0f; panY = 0f; invalidate() }

    fun setImageAndMask(photo: Bitmap?, mask: Bitmap?) {
        clearUndoStack(); clearActivePath(); resetZoom()
        photoBitmap = photo
        smallPhoto?.recycle(); smallPhoto = null
        editMask?.recycle(); editMask = null
        fgPreviewCutout?.recycle(); fgPreviewCutout = null
        maskCanvas = null

        if (mask != null) {
            val scale = min(1f, 720f / max(mask.width, mask.height))
            val mw = max(1, (mask.width * scale).toInt())
            val mh = max(1, (mask.height * scale).toInt())
            val scaled = if (scale < 0.999f) Bitmap.createScaledBitmap(mask, mw, mh, true) else mask
            if (photo != null) {
                smallPhoto = Bitmap.createScaledBitmap(photo, mw, mh, true)
                fgPreviewCutout = buildFgPreview(smallPhoto!!, scaled)
            }
            val n = mw * mh
            val src = IntArray(n); val dst = IntArray(n)
            scaled.getPixels(src, 0, mw, 0, 0, mw, mh)
            if (scaled !== mask) scaled.recycle()
            for (i in 0 until n) dst[i] = if (Color.red(src[i]) > 105) overlayColor else Color.TRANSPARENT
            val overlay = Bitmap.createBitmap(mw, mh, Bitmap.Config.ARGB_8888)
            overlay.setPixels(dst, 0, mw, 0, 0, mw, mh)
            editMask = overlay
            maskCanvas = Canvas(overlay)
        }
        updateBaseRect()
        invalidate()
    }

    private fun buildFgPreview(photo: Bitmap, mask: Bitmap): Bitmap {
        val w = photo.width; val h = photo.height; val n = w * h
        val p = IntArray(n); val m = IntArray(n)
        photo.getPixels(p, 0, w, 0, 0, w, h)
        mask.getPixels(m, 0, w, 0, 0, w, h)
        for (i in 0 until n) p[i] = (p[i] and 0x00FFFFFF) or (Color.red(m[i]) shl 24)
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { setPixels(p, 0, w, 0, 0, w, h) }
    }

    fun undo(): Boolean {
        if (undoStack.isEmpty()) return false
        val previous = undoStack.removeAt(undoStack.size - 1)
        editMask?.recycle(); editMask = previous; maskCanvas = Canvas(previous)
        invalidate()
        return true
    }

    private fun pushUndoSnapshot() {
        val current = editMask ?: return
        if (undoStack.size >= maxUndo) undoStack.removeAt(0).recycle()
        undoStack.add(current.copy(Bitmap.Config.ARGB_8888, true))
    }

    private fun clearUndoStack() { undoStack.forEach { it.recycle() }; undoStack.clear() }
    private fun clearActivePath() { screenPath.reset(); maskPath.reset(); isDrawingPath = false }

    fun exportMaskBitmap(): Bitmap? {
        val overlay = editMask ?: return null
        val mw = overlay.width; val mh = overlay.height; val n = mw * mh
        val src = IntArray(n); overlay.getPixels(src, 0, mw, 0, 0, mw, mh)
        val fg = BooleanArray(n) { Color.alpha(src[it]) > 64 }
        val out = IntArray(n)
        for (y in 0 until mh) {
            val y0 = max(0, y - 1); val y1 = min(mh - 1, y + 1)
            for (x in 0 until mw) {
                val x0 = max(0, x - 1); val x1 = min(mw - 1, x + 1)
                var sum = 0; var cnt = 0
                for (ny in y0..y1) { val row = ny * mw; for (nx in x0..x1) { if (fg[row + nx]) sum++; cnt++ } }
                val v = (sum * 255) / cnt
                out[y * mw + x] = Color.rgb(v, v, v)
            }
        }
        return Bitmap.createBitmap(mw, mh, Bitmap.Config.ARGB_8888).apply { setPixels(out, 0, mw, 0, 0, mw, mh) }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) { super.onSizeChanged(w, h, oldw, oldh); updateBaseRect() }

    private fun updateBaseRect() {
        val bmp = photoBitmap ?: return
        if (width == 0 || height == 0) return
        val vw = width.toFloat(); val vh = height.toFloat()
        val bw = bmp.width.toFloat(); val bh = bmp.height.toFloat()
        val scale = min(vw / bw, vh / bh)
        val dw = bw * scale; val dh = bh * scale
        baseRect.set((vw - dw) / 2f, (vh - dh) / 2f, (vw + dw) / 2f, (vh + dh) / 2f)
    }

    private fun clampPan() {
        val maxPanX = (baseRect.width() * (viewScale - 1f)) * 0.55f
        val maxPanY = (baseRect.height() * (viewScale - 1f)) * 0.55f
        panX = panX.coerceIn(-maxPanX, maxPanX); panY = panY.coerceIn(-maxPanY, maxPanY)
    }

    private fun screenToImageCoords(sx: Float, sy: Float): Pair<Float, Float> {
        val cx = width * 0.5f; val cy = height * 0.5f
        return Pair((sx - cx - panX) / viewScale + cx, (sy - cy - panY) / viewScale + cy)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val photo = photoBitmap ?: return
        if (baseRect.isEmpty) updateBaseRect()

        canvas.save()
        canvas.translate(panX, panY)
        canvas.scale(viewScale, viewScale, width * 0.5f, height * 0.5f)
        canvas.drawBitmap(photo, null, baseRect, null)

        if (!editMode) {
            // Render OxygenOS Flux-style live depth clock + custom text preview right on hero card
            canvas.save()
            canvas.clipRect(baseRect)
            canvas.translate(baseRect.left, baseRect.top)
            val bw = baseRect.width().toInt().coerceAtLeast(1)
            val bh = baseRect.height().toInt().coerceAtLeast(1)
            if (previewTarget == "home") {
                try { ClockStyleRenderer.drawTextOnlyLayer(canvas, bw, bh, previewTextItems, clockPreviewConfig.customFontPath, behindPass = true) } catch (_: Exception) {}
                canvas.restore()
                fgPreviewCutout?.let { canvas.drawBitmap(it, null, baseRect, null) }
                canvas.save()
                canvas.clipRect(baseRect)
                canvas.translate(baseRect.left, baseRect.top)
                try { ClockStyleRenderer.drawTextOnlyLayer(canvas, bw, bh, previewTextItems, clockPreviewConfig.customFontPath, behindPass = false) } catch (_: Exception) {}
                canvas.restore()
            } else {
                try { ClockStyleRenderer.drawLayer(canvas, bw, bh, clockPreviewConfig, behindPass = true, context = context, textItems = previewTextItems) } catch (_: Exception) {}
                canvas.restore()
                fgPreviewCutout?.let { canvas.drawBitmap(it, null, baseRect, null) }
                canvas.save()
                canvas.clipRect(baseRect)
                canvas.translate(baseRect.left, baseRect.top)
                try { ClockStyleRenderer.drawLayer(canvas, bw, bh, clockPreviewConfig, behindPass = false, context = context, textItems = previewTextItems) } catch (_: Exception) {}
                canvas.restore()
            }
        } else {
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
        // Outside edit mode: tapping the clock/preview area opens Clock Studio directly
        if (!editMode) {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> { tapDownX = event.x; tapDownY = event.y; return true }
                MotionEvent.ACTION_UP -> {
                    if (hypot(event.x - tapDownX, event.y - tapDownY) < 28f && baseRect.contains(event.x, event.y)) {
                        onClockTapped?.invoke()
                    }
                    return true
                }
            }
            return false
        }

        val mask = editMask ?: return false
        val c = maskCanvas ?: return false
        if (baseRect.isEmpty) return false

        parent?.requestDisallowInterceptTouchEvent(true)
        scaleDetector.onTouchEvent(event)

        if (event.pointerCount >= 2) {
            val fx = (event.getX(0) + event.getX(1)) * 0.5f
            val fy = (event.getY(0) + event.getY(1)) * 0.5f
            if (!isMultiTouch) {
                isMultiTouch = true; clearActivePath(); lastFocusX = fx; lastFocusY = fy
            } else if (event.actionMasked == MotionEvent.ACTION_MOVE) {
                panX += (fx - lastFocusX); panY += (fy - lastFocusY); clampPan()
                lastFocusX = fx; lastFocusY = fy; invalidate()
            }
            return true
        }

        if (isMultiTouch) {
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                isMultiTouch = false; parent?.requestDisallowInterceptTouchEvent(false)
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
                    screenPath.reset(); maskPath.reset()
                    screenPath.moveTo(cx, cy); maskPath.moveTo(mx, my)
                    isDrawingPath = true; updatePathColors(); invalidate(); return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (isDrawingPath) { screenPath.lineTo(cx, cy); maskPath.lineTo(mx, my); invalidate() }
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    parent?.requestDisallowInterceptTouchEvent(false)
                    if (isDrawingPath) {
                        maskPath.close()
                        val bounds = RectF(); maskPath.computeBounds(bounds, true)
                        if (bounds.width() > 8f && bounds.height() > 8f) {
                            pushUndoSnapshot()
                            if (toolMode == ToolMode.SMART_AUTO) {
                                applyMagicCircleSnap(mask, bounds)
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
                    clearActivePath(); invalidate(); return true
                }
            }
            return true
        }

        val brushSize = max(4f, (mask.width * 0.055f) / viewScale)
        val paint = (if (editAction == EditAction.ERASE) brushErasePaint else brushAddPaint).apply { strokeWidth = brushSize }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { pushUndoSnapshot(); lastMX = mx; lastMY = my; c.drawPoint(mx, my, paint); invalidate(); return true }
            MotionEvent.ACTION_MOVE -> { c.drawLine(lastMX, lastMY, mx, my, paint); lastMX = mx; lastMY = my; invalidate(); return true }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { parent?.requestDisallowInterceptTouchEvent(false); return true }
        }
        return super.onTouchEvent(event)
    }

    // Magic Circle Snap (v4.0): zero-mesh solid silhouette snap with morphological closing & interior hole-fill
    private fun applyMagicCircleSnap(mask: Bitmap, bounds: RectF) {
        val photo = smallPhoto ?: return
        val mw = mask.width; val mh = mask.height

        val regionBmp = Bitmap.createBitmap(mw, mh, Bitmap.Config.ARGB_8888)
        Canvas(regionBmp).drawPath(maskPath, lassoSolidPaint)

        val pad = 8
        val x0 = max(0, bounds.left.roundToInt() - pad)
        val y0 = max(0, bounds.top.roundToInt() - pad)
        val x1 = min(mw - 1, bounds.right.roundToInt() + pad)
        val y1 = min(mh - 1, bounds.bottom.roundToInt() + pad)
        val bw = x1 - x0 + 1; val bh = y1 - y0 + 1
        if (bw <= 6 || bh <= 6) { regionBmp.recycle(); return }

        val n = bw * bh
        val pPixels = IntArray(n); val rPixels = IntArray(n); val mPixels = IntArray(n)
        photo.getPixels(pPixels, 0, bw, x0, y0, bw, bh)
        regionBmp.getPixels(rPixels, 0, bw, x0, y0, bw, bh)
        mask.getPixels(mPixels, 0, bw, x0, y0, bw, bh)
        regionBmp.recycle()

        val inRegion = BooleanArray(n) { Color.alpha(rPixels[it]) > 128 }
        val bgSamples = ArrayList<Int>()
        val fgSamples = ArrayList<Int>()

        val cx = bw / 2; val cy = bh / 2
        val coreRx = max(3, bw / 4); val coreRy = max(3, bh / 4)

        for (y in 0 until bh step 2) {
            val row = y * bw
            for (x in 0 until bw step 2) {
                val idx = row + x
                if (!inRegion[idx]) {
                    bgSamples.add(pPixels[idx])
                } else if (x in (cx - coreRx)..(cx + coreRx) && y in (cy - coreRy)..(cy + coreRy)) {
                    fgSamples.add(pPixels[idx])
                }
            }
        }
        if (bgSamples.isEmpty() || fgSamples.isEmpty()) return

        val bgSub = bgSamples.filterIndexed { i, _ -> i % max(1, bgSamples.size / 32) == 0 }
        val fgSub = fgSamples.filterIndexed { i, _ -> i % max(1, fgSamples.size / 32) == 0 }

        fun minDist(c: Int, pal: List<Int>): Int {
            val r = Color.red(c); val g = Color.green(c); val b = Color.blue(c)
            var best = Int.MAX_VALUE
            for (s in pal) {
                val dr = r - Color.red(s); val dg = g - Color.green(s); val db = b - Color.blue(s)
                val d = dr * dr + dg * dg + db * db
                if (d < best) best = d
            }
            return best
        }

        // Initial foreground classification inside circled region
        val rawFg = BooleanArray(n)
        for (i in 0 until n) {
            if (inRegion[i]) {
                val dFg = minDist(pPixels[i], fgSub)
                val dBg = minDist(pPixels[i], bgSub)
                rawFg[i] = dFg <= dBg * 1.25f
            }
        }

        // Step 1: Morphological closing (dilate r=3 -> erode r=3) bridges tiny mesh gaps before BFS
        fun dilateBox(src: BooleanArray, rad: Int): BooleanArray {
            val out = src.copyOf()
            for (y in 0 until bh) {
                val row = y * bw
                for (x in 0 until bw) {
                    if (!src[row + x]) continue
                    val yA = max(0, y - rad); val yB = min(bh - 1, y + rad)
                    val xA = max(0, x - rad); val xB = min(bw - 1, x + rad)
                    for (ny in yA..yB) {
                        val nr = ny * bw
                        for (nx in xA..xB) out[nr + nx] = true
                    }
                }
            }
            return out
        }

        fun erodeBox(src: BooleanArray, rad: Int): BooleanArray {
            val inv = BooleanArray(n) { !src[it] }
            val dilInv = dilateBox(inv, rad)
            return BooleanArray(n) { !dilInv[it] }
        }

        val bridged = erodeBox(dilateBox(rawFg, 3), 3)
        for (i in 0 until n) if (!inRegion[i]) bridged[i] = false

        // Step 2: Connected-component snap from center core so stray background specks are dropped
        val snapped = BooleanArray(n)
        val queue = IntArray(n)
        var head = 0; var tail = 0
        for (y in max(0, cy - coreRy)..min(bh - 1, cy + coreRy)) {
            val row = y * bw
            for (x in max(0, cx - coreRx)..min(bw - 1, cx + coreRx)) {
                val idx = row + x
                if (bridged[idx] && !snapped[idx]) { snapped[idx] = true; queue[tail++] = idx }
            }
        }
        while (head < tail) {
            val cur = queue[head++]
            val x = cur % bw; val y = cur / bw
            if (x > 0 && bridged[cur - 1] && !snapped[cur - 1]) { snapped[cur - 1] = true; queue[tail++] = cur - 1 }
            if (x + 1 < bw && bridged[cur + 1] && !snapped[cur + 1]) { snapped[cur + 1] = true; queue[tail++] = cur + 1 }
            if (y > 0 && bridged[cur - bw] && !snapped[cur - bw]) { snapped[cur - bw] = true; queue[tail++] = cur - bw }
            if (y + 1 < bh && bridged[cur + bw] && !snapped[cur + bw]) { snapped[cur + bw] = true; queue[tail++] = cur + bw }
        }

        // Step 3: Exterior flood-fill to completely fill ALL interior mesh pinholes/gaps!
        val exterior = BooleanArray(n)
        head = 0; tail = 0
        fun enqExt(idx: Int) { if (!snapped[idx] && !exterior[idx]) { exterior[idx] = true; queue[tail++] = idx } }
        for (x in 0 until bw) { enqExt(x); enqExt((bh - 1) * bw + x) }
        for (y in 0 until bh) { enqExt(y * bw); enqExt(y * bw + (bw - 1)) }
        while (head < tail) {
            val cur = queue[head++]
            val x = cur % bw; val y = cur / bw
            if (x > 0) enqExt(cur - 1)
            if (x + 1 < bw) enqExt(cur + 1)
            if (y > 0) enqExt(cur - bw)
            if (y + 1 < bh) enqExt(cur + bw)
        }

        val targetColor = if (editAction == EditAction.ERASE) Color.TRANSPARENT else overlayColor
        for (i in 0 until n) {
            if (!exterior[i]) mPixels[i] = targetColor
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
