package com.boss.spatial3d

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import java.util.Date
import kotlin.random.Random

/**
 * Always-On Display Activity with OLED burn-in pixel shift, LCD ultra-low dim mode,
 * and zero-cycle Auto-Off sleep (turns pure black and lets Android turn off the screen
 * cleanly without ever flashing the Lockscreen or re-triggering AOD!).
 */
class AodActivity : AppCompatActivity() {

    private lateinit var rootLayout: FrameLayout
    private lateinit var clockImageView: ImageView
    private lateinit var hintText: TextView
    private lateinit var aodConfig: AodConfig
    private lateinit var clockConfig: ClockConfig
    private lateinit var gestureDetector: GestureDetector

    private val handler = Handler(Looper.getMainLooper())
    private var isSleepingBlackout = false
    private var screenOffReceiver: BroadcastReceiver? = null

    private val tickRunnable = object : Runnable {
        override fun run() {
            if (!isFinishing && !isDestroyed && !isSleepingBlackout) {
                redrawClock()
                if (aodConfig.panelMode == 0) {
                    // Subtle OLED burn-in pixel shift
                    clockImageView.translationX = Random.nextInt(-14, 15).toFloat()
                    clockImageView.translationY = Random.nextInt(-18, 19).toFloat()
                }
                val interval = if (ClockStyleRenderer.needsSecondTicks(clockConfig.style)) 1000L else 15_000L
                handler.postDelayed(this, interval)
            }
        }
    }

    private val timeoutRunnable = Runnable {
        enterBlackoutSleep()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val isLiveAod = if (intent.hasExtra("is_live")) {
            intent.getBooleanExtra("is_live", false)
        } else {
            getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE).getBoolean("use_video_bg", false)
        }
        aodConfig = AodConfig.load(this, isLiveAod)
        clockConfig = ClockConfig.load(this, isLiveAod)

        configureAodWindow()

        rootLayout = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
        }

        clockImageView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        hintText = TextView(this).apply {
            text = "Double-tap to wake"
            textSize = 11.5f
            setTextColor(Color.argb(120, 220, 220, 220))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply {
                bottomMargin = (34 * resources.displayMetrics.density).toInt()
            }
        }

        rootLayout.addView(clockImageView)
        rootLayout.addView(hintText)
        setContentView(rootLayout)
        applyImmersiveFullscreen()

        gestureDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                // User explicitly woke the phone -> re-arm AOD for next screen-off and open Lockscreen
                AodService.suppressUntilWake = false
                finishNoAnim()
                return true
            }
        })

        registerScreenOffReceiver()
        redrawClock()
    }

    private fun configureAodWindow() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        applyBrightness(aodConfig.brightnessPct)
    }

    private fun applyBrightness(pct: Int) {
        val clamped = if (aodConfig.panelMode == 1) pct.coerceIn(1, 15) else pct.coerceIn(1, 100)
        val lp = window.attributes
        lp.screenBrightness = (clamped / 100f).coerceIn(0.01f, 1.0f)
        window.attributes = lp
    }

    private fun applyImmersiveFullscreen() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let { ctrl ->
                ctrl.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                ctrl.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                    View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_FULLSCREEN
                )
        }
    }

    /**
     * Enters pure-black sleep when Auto-Off Timer expires so Android turns the display off
     * cleanly without flashing the Lockscreen or triggering an endless AOD -> Lockscreen loop.
     */
    private fun enterBlackoutSleep() {
        if (isFinishing || isDestroyed || isSleepingBlackout) return
        isSleepingBlackout = true
        AodService.suppressUntilWake = true

        handler.removeCallbacks(tickRunnable)
        clockImageView.visibility = View.INVISIBLE
        hintText.visibility = View.INVISIBLE

        // Release KEEP_SCREEN_ON and drop brightness to minimum so system turns display off from pure black
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val lp = window.attributes
        lp.screenBrightness = 0.005f
        window.attributes = lp
    }

    private fun registerScreenOffReceiver() {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        screenOffReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_OFF -> {
                        // Once display has actually turned off after blackout sleep, finish quietly
                        if (isSleepingBlackout) {
                            finishNoAnim()
                        }
                    }
                    Intent.ACTION_USER_PRESENT -> {
                        AodService.suppressUntilWake = false
                        finishNoAnim()
                    }
                }
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(screenOffReceiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            registerReceiver(screenOffReceiver, filter)
        }
    }

    private fun redrawClock() {
        val dm = resources.displayMetrics
        val cw = 720
        val ratio = (dm.widthPixels.toFloat() / dm.heightPixels.coerceAtLeast(1).toFloat()).coerceIn(0.38f, 0.72f)
        val ch = (cw / ratio).toInt().coerceIn(720, 1680)

        val bmp = Bitmap.createBitmap(cw, ch, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.BLACK)

        val aodClock = clockConfig.copy(
            enabled = true,
            clockAlphaPct = if (aodConfig.panelMode == 1) 65 else 85
        )
        try {
            ClockStyleRenderer.drawClock(
                canvas = canvas,
                width = cw,
                height = ch,
                config = aodClock,
                now = Date(),
                context = this,
                drawClockPart = true,
                drawTextPart = aodConfig.fullScreen
            )
        } catch (_: Throwable) {}

        clockImageView.setImageBitmap(bmp)
    }

    override fun onResume() {
        super.onResume()
        applyImmersiveFullscreen()
        if (!isSleepingBlackout) {
            handler.removeCallbacks(tickRunnable)
            handler.post(tickRunnable)
            handler.removeCallbacks(timeoutRunnable)
            if (aodConfig.timeoutSec > 0) {
                handler.postDelayed(timeoutRunnable, aodConfig.timeoutSec * 1000L)
            }
        }
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(tickRunnable)
        handler.removeCallbacks(timeoutRunnable)
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacks(tickRunnable)
        handler.removeCallbacks(timeoutRunnable)
        screenOffReceiver?.let {
            try { unregisterReceiver(it) } catch (_: Exception) {}
        }
        screenOffReceiver = null
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        gestureDetector.onTouchEvent(event)
        return true
    }

    private fun finishNoAnim() {
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}
