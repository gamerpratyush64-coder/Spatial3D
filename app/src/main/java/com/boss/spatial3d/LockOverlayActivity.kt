package com.boss.spatial3d

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * Full-screen 3D Depth Lockscreen Overlay that sits directly ABOVE the native OS lockscreen clock
 * for unsupported devices (e.g. Samsung One UI Core / A10s, FuntouchOS, non-root phones).
 * Swipe up or double-tap to unlock smoothly into Keyguard/Home.
 */
class LockOverlayActivity : AppCompatActivity(), SensorEventListener {

    private lateinit var rootContainer: FrameLayout
    private lateinit var glView: GLSurfaceView
    private lateinit var renderer: SpatialRenderer
    private lateinit var keyguardManager: KeyguardManager
    private lateinit var powerManager: PowerManager
    private var launchedFromScreenOffMs = 0L
    private lateinit var sensorManager: SensorManager

    private var tiltSensor: Sensor? = null
    private var usingAccelFallback = false
    private val rotationMatrix = FloatArray(9)
    private val orientation = FloatArray(3)
    private val accelG = FloatArray(3)
    private var hasAccelInit = false
    private var hasBaseline = false
    private var basePitch = 0f
    private var baseRoll = 0f
    private var smoothX = 0f
    private var smoothY = 0f
    private var lastRenderedX = 0f
    private var lastRenderedY = 0f
    private var gyroEnabled = true
    private var snappyGyro = true

    private var dragStartY = 0f
    private var isDraggingUp = false
    private var isDismissing = false

    private var unlockReceiver: BroadcastReceiver? = null
    private val tickHandler = Handler(Looper.getMainLooper())
    private val clockTicker = object : Runnable {
        override fun run() {
            if (!isFinishing && !isDestroyed) {
                renderer.needsClockRedraw = true
                glView.requestRender()
                val interval = if (ClockStyleRenderer.needsSecondTicks(renderer.clockConfig.style)) 1000L else 15_000L
                tickHandler.postDelayed(this, interval)
            }
        }
    }

    private lateinit var gestureDetector: GestureDetector

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // If user disabled overlay or device is already unlocked, bail out immediately
        keyguardManager = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (intent?.getBooleanExtra("from_screen_off", false) == true) {
            launchedFromScreenOffMs = SystemClock.uptimeMillis()
        }
        if (!LockOverlayService.isEnabled(this)) {
            finishNoAnim()
            return
        }

        configureLockscreenWindow()

        rootContainer = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
        }

        renderer = SpatialRenderer(this)
        glView = GLSurfaceView(this).apply {
            setEGLContextClientVersion(2)
            setRenderer(renderer)
            renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
        }
        renderer.onRequestAnotherFrame = { glView.requestRender() }

        syncPrefsToRenderer()

        val hintPill = TextView(this).apply {
            text = "Swipe up to unlock"
            textSize = 12f
            setTextColor(Color.argb(185, 255, 255, 255))
            setShadowLayer(6f, 0f, 2f, Color.argb(180, 0, 0, 0))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply {
                bottomMargin = (34 * resources.displayMetrics.density).toInt()
            }
        }

        rootContainer.addView(
            glView,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        )
        rootContainer.addView(hintPill)
        setContentView(rootContainer)
        applyEdgeToEdgeFullscreen()

        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        tiltSensor = sensorManager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
            ?: sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            ?: sensorManager.getDefaultSensor(Sensor.TYPE_GRAVITY)
            ?: sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        usingAccelFallback = tiltSensor?.type == Sensor.TYPE_ACCELEROMETER ||
            tiltSensor?.type == Sensor.TYPE_GRAVITY

        gestureDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                dismissAndUnlock()
                return true
            }
        })

        registerUnlockReceiver()
    }

    private fun configureLockscreenWindow() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }

    private fun applyEdgeToEdgeFullscreen() {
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

    private fun syncPrefsToRenderer() {
        val prefs = getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
        val pct = prefs.getInt("intensity", 45)
        renderer.intensity = 0.008f + (pct / 100f) * 0.065f
        renderer.zoom = 1.02f + (pct / 100f) * 0.09f
        renderer.antiShimmerEnabled = prefs.getBoolean("anti_shimmer", true)
        renderer.liteMaskRam = prefs.getBoolean("lite_mask_ram", true)
        renderer.useVideoBg = prefs.getBoolean("use_video_bg", false)
        renderer.useSeparateHome = false
        renderer.clockConfig = ClockConfig.load(this)
        renderer.targetTransition = 0f
        renderer.transitionProgress = 0f
        renderer.targetClockAlpha = 1f
        renderer.clockAlpha = 1f
        renderer.needsClockRedraw = true
        renderer.needsReload = true

        gyroEnabled = prefs.getBoolean("gyro_enabled", true)
        snappyGyro = prefs.getBoolean("snappy_gyro", true)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra("from_screen_off", false)) {
            launchedFromScreenOffMs = SystemClock.uptimeMillis()
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyEdgeToEdgeFullscreen()
    }

    override fun onResume() {
        super.onResume()
        if (!LockOverlayService.isEnabled(this)) {
            finishNoAnim()
            return
        }
        // CRITICAL FIX: During SCREEN_OFF, Android often fires ACTION_SCREEN_OFF 150-500ms BEFORE
        // keyguardManager.isKeyguardLocked turns true. Only auto-close if the screen is actually AWAKE
        // AND unlocked (not during the screen-off lock transition)!
        val inScreenOffLockGrace = !powerManager.isInteractive ||
            (launchedFromScreenOffMs > 0L && (SystemClock.uptimeMillis() - launchedFromScreenOffMs) < 1200L)
        if (!keyguardManager.isKeyguardLocked && !inScreenOffLockGrace) {
            finishNoAnim()
            return
        }
        isActiveOnScreen = true
        isDismissing = false
        rootContainer.translationY = 0f
        rootContainer.alpha = 1f
        applyEdgeToEdgeFullscreen()
        syncPrefsToRenderer()

        glView.onResume()
        glView.requestRender()

        hasBaseline = false
        hasAccelInit = false
        if (gyroEnabled) {
            tiltSensor?.let {
                sensorManager.registerListener(this, it, if (snappyGyro) 10_000 else SensorManager.SENSOR_DELAY_GAME)
            }
        }
        tickHandler.removeCallbacks(clockTicker)
        tickHandler.postDelayed(clockTicker, 1000L)
    }

    override fun onPause() {
        super.onPause()
        isActiveOnScreen = false
        sensorManager.unregisterListener(this)
        tickHandler.removeCallbacks(clockTicker)
        glView.onPause()
    }

    override fun onDestroy() {
        super.onDestroy()
        isActiveOnScreen = false
        sensorManager.unregisterListener(this)
        tickHandler.removeCallbacks(clockTicker)
        unlockReceiver?.let {
            try { unregisterReceiver(it) } catch (_: Exception) {}
        }
        unlockReceiver = null
        renderer.releaseVideo()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // Ignore back press while locked so native clock doesn't peek through
        if (!keyguardManager.isKeyguardLocked) {
            finishNoAnim()
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (isDismissing) return true
        gestureDetector.onTouchEvent(event)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragStartY = event.rawY
                isDraggingUp = false
            }
            MotionEvent.ACTION_MOVE -> {
                val dy = event.rawY - dragStartY
                if (dy < -12f) {
                    isDraggingUp = true
                    rootContainer.translationY = dy
                    val progress = (abs(dy) / (resources.displayMetrics.heightPixels * 0.38f)).coerceIn(0f, 1f)
                    rootContainer.alpha = 1f - progress * 0.65f
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (isDraggingUp) {
                    val dy = event.rawY - dragStartY
                    val threshold = resources.displayMetrics.heightPixels * 0.16f
                    if (abs(dy) >= threshold) {
                        dismissAndUnlock()
                    } else {
                        rootContainer.animate().translationY(0f).alpha(1f).setDuration(180).start()
                    }
                    isDraggingUp = false
                }
            }
        }
        return true
    }

    private fun dismissAndUnlock() {
        if (isDismissing) return
        isDismissing = true
        rootContainer.animate()
            .translationY(-resources.displayMetrics.heightPixels * 0.25f)
            .alpha(0f)
            .setDuration(160)
            .withEndAction {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && keyguardManager.isKeyguardLocked) {
                    try {
                        keyguardManager.requestDismissKeyguard(
                            this,
                            object : KeyguardManager.KeyguardDismissCallback() {
                                override fun onDismissSucceeded() { finishNoAnim() }
                                override fun onDismissCancelled() {
                                    isDismissing = false
                                    rootContainer.translationY = 0f
                                    rootContainer.alpha = 1f
                                }
                                override fun onDismissError() { finishNoAnim() }
                            }
                        )
                    } catch (_: Throwable) {
                        finishNoAnim()
                    }
                } else {
                    finishNoAnim()
                }
            }
            .start()
    }

    private fun registerUnlockReceiver() {
        val filter = IntentFilter(Intent.ACTION_USER_PRESENT)
        unlockReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action == Intent.ACTION_USER_PRESENT) {
                    finishNoAnim()
                }
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(unlockReceiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            registerReceiver(unlockReceiver, filter)
        }
    }

    private fun finishNoAnim() {
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    override fun onSensorChanged(event: SensorEvent) {
        val pitch: Float
        val roll: Float
        if (usingAccelFallback || event.sensor.type == Sensor.TYPE_ACCELEROMETER || event.sensor.type == Sensor.TYPE_GRAVITY) {
            val ax = event.values[0]; val ay = event.values[1]; val az = event.values[2]
            if (!hasAccelInit) {
                accelG[0] = ax; accelG[1] = ay; accelG[2] = az
                hasAccelInit = true
            } else {
                val gAlpha = if (snappyGyro) 0.24f else 0.14f
                accelG[0] += (ax - accelG[0]) * gAlpha
                accelG[1] += (ay - accelG[1]) * gAlpha
                accelG[2] += (az - accelG[2]) * gAlpha
            }
            pitch = atan2(accelG[1].toDouble(), accelG[2].toDouble()).toFloat()
            roll = atan2(-accelG[0].toDouble(), hypot(accelG[1].toDouble(), accelG[2].toDouble())).toFloat()
        } else {
            SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
            SensorManager.getOrientation(rotationMatrix, orientation)
            pitch = orientation[1]
            roll = orientation[2]
        }

        if (!hasBaseline) { basePitch = pitch; baseRoll = roll; hasBaseline = true }
        basePitch += (pitch - basePitch) * 0.008f
        baseRoll += (roll - baseRoll) * 0.008f
        val targetX = ((roll - baseRoll) * 2.35f).coerceIn(-1f, 1f)
        val targetY = ((pitch - basePitch) * 2.35f).coerceIn(-1f, 1f)

        val alpha = if (snappyGyro) 0.34f else 0.15f
        smoothX += (targetX - smoothX) * alpha
        smoothY += (targetY - smoothY) * alpha

        val deadzone = if (renderer.antiShimmerEnabled) 0.0014f else 0.0004f
        if (abs(smoothX - lastRenderedX) > deadzone || abs(smoothY - lastRenderedY) > deadzone) {
            lastRenderedX = smoothX
            lastRenderedY = smoothY
            renderer.tiltX = smoothX
            renderer.tiltY = smoothY
            glView.requestRender()
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    companion object {
        @Volatile
        var isActiveOnScreen = false
    }
}
