package com.boss.spatial3d

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import kotlin.random.Random

class AodActivity : AppCompatActivity() {

    private lateinit var aodCanvasView: AodCanvasView
    private val handler = Handler(Looper.getMainLooper())
    private var aodConfig = AodConfig()
    private var clockConfig = ClockConfig()
    private var shiftCounter = 0

    private val tickRunnable = object : Runnable {
        override fun run() {
            shiftCounter++
            // OLED anti-burn-in pixel shift every 60 ticks
            if (aodConfig.panelMode == 0 && shiftCounter % 60 == 0) {
                aodCanvasView.shiftX = Random.nextInt(-16, 17).toFloat()
                aodCanvasView.shiftY = Random.nextInt(-16, 17).toFloat()
            }
            aodCanvasView.invalidate()
            val delay = if (ClockStyleRenderer.needsSecondTicks(clockConfig.style)) 1000L else 15000L
            handler.postDelayed(this, delay)
        }
    }

    private val timeoutRunnable = Runnable { finish() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        aodConfig = AodConfig.load(this)
        clockConfig = ClockConfig.load(this)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        window.addFlags(
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
        )

        applyPanelBrightness()

        aodCanvasView = AodCanvasView(this, aodConfig, clockConfig) {
            finish()
        }
        setContentView(aodCanvasView)
        enterImmersive()

        if (aodConfig.fullScreen) {
            lifecycleScope.launch {
                val active = DepthGenerator.loadActivePreview(this@AodActivity, "lock")
                if (active != null) {
                    val fg = buildForegroundCutout(active.first, active.second)
                    aodCanvasView.setWallpaperLayers(active.first, fg)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        enterImmersive()
        applyPanelBrightness()
        handler.removeCallbacks(tickRunnable)
        handler.post(tickRunnable)

        handler.removeCallbacks(timeoutRunnable)
        if (aodConfig.timeoutSec > 0) {
            handler.postDelayed(timeoutRunnable, aodConfig.timeoutSec * 1000L)
        }
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(tickRunnable)
        handler.removeCallbacks(timeoutRunnable)
    }

    private fun applyPanelBrightness() {
        val lp = window.attributes
        if (aodConfig.panelMode == 1) {
            // LCD Mode: ultra-low hardware backlight (0.01 .. 0.12)
            val norm = (aodConfig.brightnessPct / 100f).coerceIn(0.01f, 1.0f)
            lp.screenBrightness = (0.01f + norm * 0.11f).coerceIn(0.01f, 0.12f)
        } else {
            // OLED Mode: low-to-medium clean visibility
            val norm = (aodConfig.brightnessPct / 100f).coerceIn(0.02f, 1.0f)
            lp.screenBrightness = (0.04f + norm * 0.36f).coerceIn(0.04f, 0.40f)
        }
        window.attributes = lp
    }

    private fun enterImmersive() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let { ctrl ->
                ctrl.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                ctrl.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                )
        }
    }

    private fun buildForegroundCutout(photo: Bitmap, mask: Bitmap): Bitmap {
        val w = photo.width; val h = photo.height
        val scaledMask = if (mask.width != w || mask.height != h) Bitmap.createScaledBitmap(mask, w, h, true) else mask
        val n = w * h; val pArr = IntArray(n); val mArr = IntArray(n)
        photo.getPixels(pArr, 0, w, 0, 0, w, h); scaledMask.getPixels(mArr, 0, w, 0, 0, w, h)
        if (scaledMask !== mask) scaledMask.recycle()
        for (i in 0 until n) pArr[i] = (pArr[i] and 0x00FFFFFF) or (Color.red(mArr[i]) shl 24)
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { setPixels(pArr, 0, w, 0, 0, w, h) }
    }

    private class AodCanvasView(
        context: Context,
        private val aodCfg: AodConfig,
        private val clockCfg: ClockConfig,
        private val onWake: () -> Unit
    ) : View(context) {

        var shiftX = 0f
        var shiftY = 0f

        private var bgBitmap: Bitmap? = null
        private var fgBitmap: Bitmap? = null
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val fgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val veilPaint = Paint()
        private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(95, 200, 208, 220)
            textAlign = Paint.Align.CENTER
            textSize = 28f
        }

        private val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                onWake()
                return true
            }
        })

        fun setWallpaperLayers(bg: Bitmap, fg: Bitmap) {
            bgBitmap = bg
            fgBitmap = fg
            invalidate()
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            gestureDetector.onTouchEvent(event)
            return true
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            // True pure black base for OLED pixel-off & LCD minimal glow
            canvas.drawColor(Color.BLACK)

            val w = width
            val h = height
            if (w <= 0 || h <= 0) return

            val dst = RectF(0f, 0f, w.toFloat(), h.toFloat())
            val isLcd = aodCfg.panelMode == 1

            canvas.save()
            canvas.translate(shiftX, shiftY)

            if (aodCfg.fullScreen && bgBitmap != null) {
                bgPaint.alpha = if (isLcd) 52 else 72
                fgPaint.alpha = if (isLcd) 95 else 135
                drawCenterCrop(canvas, bgBitmap!!, dst, bgPaint)

                if (clockCfg.behindSubject) {
                    ClockStyleRenderer.drawClock(canvas, w, h, clockCfg, context = context)
                    fgBitmap?.let { drawCenterCrop(canvas, it, dst, fgPaint) }
                } else {
                    fgBitmap?.let { drawCenterCrop(canvas, it, dst, fgPaint) }
                    ClockStyleRenderer.drawClock(canvas, w, h, clockCfg, context = context)
                }
            } else {
                // Clock Face Only AOD (pure black background)
                ClockStyleRenderer.drawClock(canvas, w, h, clockCfg, context = context)
            }
            canvas.restore()

            // Extra software dim veil for LCD ultra-low-brightness or dim OLED
            val dimAlpha = if (isLcd) {
                ((100 - aodCfg.brightnessPct) * 1.45f).toInt().coerceIn(75, 195)
            } else {
                ((100 - aodCfg.brightnessPct) * 0.95f).toInt().coerceIn(15, 130)
            }
            veilPaint.color = Color.argb(dimAlpha, 0, 0, 0)
            canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), veilPaint)

            canvas.drawText("Double-tap to wake", w * 0.5f, h - 72f, hintPaint)
        }

        private fun drawCenterCrop(canvas: Canvas, bmp: Bitmap, dst: RectF, paint: Paint) {
            val scale = maxOf(dst.width() / bmp.width, dst.height() / bmp.height)
            val dw = bmp.width * scale; val dh = bmp.height * scale
            val left = dst.centerX() - dw * 0.5f; val top = dst.centerY() - dh * 0.5f
            canvas.drawBitmap(bmp, null, RectF(left, top, left + dw, top + dh), paint)
        }
    }
}
