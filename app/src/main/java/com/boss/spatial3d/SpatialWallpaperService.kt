package com.boss.spatial3d

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.opengl.GLSurfaceView
import android.os.Handler
import android.os.Looper
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder
import androidx.core.content.ContextCompat
import kotlin.math.abs

class SpatialWallpaperService : WallpaperService() {

    override fun onCreateEngine(): Engine = SpatialEngine()

    inner class SpatialEngine : Engine(), SensorEventListener {

        private var glSurfaceView: WallpaperGLSurfaceView? = null
        private lateinit var renderer: SpatialRenderer
        private lateinit var sensorManager: SensorManager
        private lateinit var keyguardManager: KeyguardManager
        private var rotationSensor: Sensor? = null
        private val mainHandler = Handler(Looper.getMainLooper())

        private val rotationMatrix = FloatArray(9)
        private val orientation = FloatArray(3)
        private var hasBaseline = false
        private var basePitch = 0f; private var baseRoll = 0f
        private var smoothX = 0f; private var smoothY = 0f
        private var lastRenderedX = 0f; private var lastRenderedY = 0f
        private var isOnDemandMode = true
        private var isVisibleNow = false

        private val secondTickRunnable = object : Runnable {
            override fun run() {
                if (isVisibleNow && isOnDemandMode && ClockStyleRenderer.needsSecondTicks(renderer.clockConfig.style)) {
                    renderer.needsClockRedraw = true
                    glSurfaceView?.requestRender()
                    mainHandler.postDelayed(this, 1000L)
                }
            }
        }

        private val lockReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_TIME_TICK,
                    Intent.ACTION_TIME_CHANGED -> {
                        renderer.needsClockRedraw = true
                        glSurfaceView?.requestRender()
                    }
                    Intent.ACTION_USER_PRESENT -> {
                        renderer.targetTransition = 1f
                        renderer.targetClockAlpha = 0f
                        glSurfaceView?.requestRender()
                    }
                    Intent.ACTION_SCREEN_OFF -> {
                        renderer.targetTransition = 0f
                        renderer.transitionProgress = 0f
                        val hasLockOverlay = renderer.clockConfig.enabled || CustomTextStore.load(applicationContext, "lock").isNotEmpty()
                        renderer.targetClockAlpha = if (hasLockOverlay) 1f else 0f
                        renderer.clockAlpha = renderer.targetClockAlpha
                        renderer.needsClockRedraw = true
                        glSurfaceView?.requestRender()
                    }
                    Intent.ACTION_SCREEN_ON -> {
                        val locked = isPreview || keyguardManager.isKeyguardLocked
                        renderer.targetTransition = if (locked) 0f else 1f
                        if (locked) renderer.transitionProgress = 0f
                        val hasLockOverlay = renderer.clockConfig.enabled || CustomTextStore.load(applicationContext, "lock").isNotEmpty()
                        val show = hasLockOverlay && locked
                        renderer.targetClockAlpha = if (show) 1f else 0f
                        if (show) renderer.clockAlpha = 1f
                        renderer.needsClockRedraw = true
                        glSurfaceView?.requestRender()
                    }
                }
            }
        }

        inner class WallpaperGLSurfaceView(context: Context) : GLSurfaceView(context) {
            override fun getHolder(): SurfaceHolder = this@SpatialEngine.surfaceHolder
            fun onDestroy() = super.onDetachedFromWindow()
        }

        override fun onCreate(surfaceHolder: SurfaceHolder?) {
            super.onCreate(surfaceHolder)
            renderer = SpatialRenderer(applicationContext).apply {
                onRequestAnotherFrame = { glSurfaceView?.requestRender() }
            }
            sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
            keyguardManager = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
            rotationSensor = sensorManager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
                ?: sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)

            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_TIME_TICK)
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(Intent.ACTION_USER_PRESENT)
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
            }
            ContextCompat.registerReceiver(applicationContext, lockReceiver, filter, ContextCompat.RECEIVER_EXPORTED)

            glSurfaceView = WallpaperGLSurfaceView(applicationContext).apply {
                setEGLContextClientVersion(2)
                setRenderer(renderer)
                renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
            }
        }

        override fun onVisibilityChanged(visible: Boolean) {
            super.onVisibilityChanged(visible)
            isVisibleNow = visible
            if (visible) {
                val prefs = getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
                renderer.intensity = prefs.getFloat("intensity", 0.035f)
                renderer.zoom = prefs.getFloat("zoom", 1.05f)
                renderer.useVideoBg = prefs.getBoolean("use_video_bg", false)
                renderer.useSeparateHome = prefs.getBoolean("use_separate_home", true)
                renderer.antiShimmerEnabled = prefs.getBoolean("anti_shimmer", true)
                renderer.liteMaskRam = prefs.getBoolean("lite_mask_ram", true)
                renderer.clockConfig = ClockConfig.load(applicationContext)
                renderer.transitionConfig = TransitionConfig.load(applicationContext)
                renderer.needsReload = true
                renderer.needsClockRedraw = true

                // Switchable Rendering Mode: 0 = Smart On-Demand, 1 = Continuous 60 FPS (Live Video always continuous)
                val renderPref = prefs.getInt("render_mode", 0)
                isOnDemandMode = (renderPref == 0) && !renderer.useVideoBg
                glSurfaceView?.renderMode = if (isOnDemandMode) {
                    GLSurfaceView.RENDERMODE_WHEN_DIRTY
                } else {
                    GLSurfaceView.RENDERMODE_CONTINUOUSLY
                }

                val locked = isPreview || keyguardManager.isKeyguardLocked
                renderer.targetTransition = if (locked) 0f else 1f
                if (locked) renderer.transitionProgress = 0f
                val hasLockOverlay = renderer.clockConfig.enabled || CustomTextStore.load(applicationContext, "lock").isNotEmpty()
                val showClock = hasLockOverlay && locked
                renderer.targetClockAlpha = if (showClock) 1f else 0f
                if (showClock) renderer.clockAlpha = 1f

                hasBaseline = false
                rotationSensor?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
                renderer.resumeVideo()
                glSurfaceView?.onResume()
                glSurfaceView?.requestRender()

                mainHandler.removeCallbacks(secondTickRunnable)
                if (isOnDemandMode && ClockStyleRenderer.needsSecondTicks(renderer.clockConfig.style)) {
                    mainHandler.postDelayed(secondTickRunnable, 1000L)
                }
            } else {
                mainHandler.removeCallbacks(secondTickRunnable)
                sensorManager.unregisterListener(this)
                renderer.pauseVideo()
                glSurfaceView?.onPause()
            }
        }

        override fun onSensorChanged(event: SensorEvent) {
            SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
            SensorManager.getOrientation(rotationMatrix, orientation)
            val pitch = orientation[1]; val roll = orientation[2]
            if (!hasBaseline) { basePitch = pitch; baseRoll = roll; hasBaseline = true }
            basePitch += (pitch - basePitch) * 0.022f
            baseRoll += (roll - baseRoll) * 0.022f
            val targetX = ((roll - baseRoll) * 2.2f).coerceIn(-1f, 1f)
            val targetY = ((pitch - basePitch) * 2.2f).coerceIn(-1f, 1f)

            // Smooth low-pass damping + anti-shimmer deadzone to eliminate sub-pixel micro-jitter
            smoothX += (targetX - smoothX) * 0.12f
            smoothY += (targetY - smoothY) * 0.12f

            val deadzone = if (renderer.antiShimmerEnabled) 0.0032f else 0.0005f
            if (abs(smoothX - lastRenderedX) > deadzone || abs(smoothY - lastRenderedY) > deadzone) {
                lastRenderedX = smoothX
                lastRenderedY = smoothY
                renderer.tiltX = smoothX
                renderer.tiltY = smoothY
                if (isOnDemandMode) glSurfaceView?.requestRender()
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

        override fun onDestroy() {
            super.onDestroy()
            mainHandler.removeCallbacks(secondTickRunnable)
            try { applicationContext.unregisterReceiver(lockReceiver) } catch (_: Exception) {}
            sensorManager.unregisterListener(this)
            renderer.releaseVideo()
            glSurfaceView?.onDestroy()
        }
    }
}
