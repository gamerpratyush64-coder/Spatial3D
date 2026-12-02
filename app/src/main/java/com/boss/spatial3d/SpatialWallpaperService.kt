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
import android.os.PowerManager
import android.os.SystemClock
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder
import androidx.core.content.ContextCompat
import java.io.File
import kotlin.math.abs

class SpatialWallpaperService : WallpaperService() {

    override fun onCreateEngine(): Engine = SpatialEngine()

    inner class SpatialEngine : Engine(), SensorEventListener {

        private var glSurfaceView: WallpaperGLSurfaceView? = null
        private lateinit var renderer: SpatialRenderer
        private lateinit var sensorManager: SensorManager
        private lateinit var keyguardManager: KeyguardManager
        private lateinit var powerManager: PowerManager
        private var rotationSensor: Sensor? = null
        private val mainHandler = Handler(Looper.getMainLooper())

        private val rotationMatrix = FloatArray(9)
        private val orientation = FloatArray(3)
        private var usingAccelFallback = false
        private val accelG = FloatArray(3)
        private var hasAccelInit = false
        private var hasBaseline = false
        private var basePitch = 0f; private var baseRoll = 0f
        private var smoothX = 0f; private var smoothY = 0f
        private var lastRenderedX = 0f; private var lastRenderedY = 0f
        private var isOnDemandMode = true
        private var isVisibleNow = false
        private var isTransitionBoosting = false
        private var isGlPaused = false
        private var snappyGyro = true
        private var gyroEnabled = true

        private var pendingUnlockAnim = false
        private var unlockTimestampMs = 0L
        private var screenOnTimestampMs = 0L
        private var wasAwakeOnLockscreen = false
        private var hiddenSinceMs = 0L
        private var lastTextureSignature = ""
        private var lastOverlaySignature = ""

        private val deferredPauseRunnable = Runnable {
            if ((!isVisibleNow || !powerManager.isInteractive) && !isGlPaused) {
                isGlPaused = true
                glSurfaceView?.renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
                glSurfaceView?.onPause()
            }
        }

        private val delayedReleaseVideoRunnable = Runnable {
            if (!isVisibleNow || !powerManager.isInteractive) {
                renderer.releaseVideo()
            }
        }

        private val secondTickRunnable = object : Runnable {
            override fun run() {
                if (isVisibleNow && isOnDemandMode && !isTransitionBoosting &&
                    ClockStyleRenderer.needsSecondTicks(renderer.clockConfig.style)
                ) {
                    renderer.needsClockRedraw = true
                    glSurfaceView?.requestRender()
                    mainHandler.postDelayed(this, 1000L)
                }
            }
        }

        private fun setRenderBoost(boost: Boolean) {
            isTransitionBoosting = boost
            val sv = glSurfaceView ?: return
            if (!isVisibleNow || !powerManager.isInteractive) {
                sv.renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
                return
            }
            if (boost || !isOnDemandMode || (renderer.useVideoBg && !renderer.isBatterySaverPaused)) {
                sv.renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
            } else {
                sv.renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
            }
        }

        // Pre-renders Lockscreen frame into SurfaceFlinger's front buffer while display is off
        // so pressing Power to wake NEVER flashes the stale Homescreen frame!
        private fun preRenderLockscreenFrameAndPause() {
            mainHandler.removeCallbacks(deferredPauseRunnable)
            mainHandler.removeCallbacks(delayedReleaseVideoRunnable)
            mainHandler.removeCallbacks(secondTickRunnable)
            pendingUnlockAnim = false
            isTransitionBoosting = false
            glSurfaceView?.renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY

            renderer.targetTransition = 0f
            renderer.transitionProgress = 0f
            val hasLockOverlay = renderer.clockConfig.enabled || CustomTextStore.load(applicationContext, if (renderer.useVideoBg) "live_lock" else "lock").isNotEmpty()
            renderer.targetClockAlpha = if (hasLockOverlay) 1f else 0f
            renderer.clockAlpha = renderer.targetClockAlpha
            renderer.tiltX = 0f
            renderer.tiltY = 0f

            // In Live Video mode, NEVER wake GL or keep hardware MediaCodec alive while the screen is off!
            if (renderer.useVideoBg) {
                renderer.isSurfaceVisible = false
                renderer.releaseVideo()
                if (!isGlPaused) {
                    isGlPaused = true
                    glSurfaceView?.onPause()
                }
                return
            }

            if (isGlPaused) {
                isGlPaused = false
                glSurfaceView?.onResume()
            }
            glSurfaceView?.requestRender()
            mainHandler.postDelayed(deferredPauseRunnable, 65L)
        }

        private fun snapToHomescreenImmediately() {
            mainHandler.removeCallbacks(deferredPauseRunnable)
            pendingUnlockAnim = false
            wasAwakeOnLockscreen = false
            setRenderBoost(false)
            renderer.targetTransition = 1f
            renderer.transitionProgress = 1f
            renderer.targetClockAlpha = 0f
            renderer.clockAlpha = 0f
            if (isGlPaused) {
                isGlPaused = false
                glSurfaceView?.onResume()
            }
            glSurfaceView?.requestRender()
        }

        private fun isDirectOffToHomeUnlock(): Boolean {
            val now = SystemClock.uptimeMillis()
            // If screen was off or just woke up < 650ms ago (direct fingerprint unlock from black screen)
            return !wasAwakeOnLockscreen || (screenOnTimestampMs > 0L && (now - screenOnTimestampMs) < 650L)
        }

        private fun triggerImmediateUnlockTransition() {
            if (renderer.targetTransition >= 0.99f) return
            unlockTimestampMs = SystemClock.uptimeMillis()
            pendingUnlockAnim = false
            if (isDirectOffToHomeUnlock()) {
                snapToHomescreenImmediately()
                return
            }
            wasAwakeOnLockscreen = false
            if (renderer.transitionProgress < 0.14f) renderer.transitionProgress = 0.14f
            renderer.targetTransition = 1f
            renderer.targetClockAlpha = 0f
            setRenderBoost(true)
            glSurfaceView?.requestRender()
        }

        private val lockReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_TIME_TICK,
                    Intent.ACTION_TIME_CHANGED -> {
                        renderer.needsClockRedraw = true
                        if (isVisibleNow) glSurfaceView?.requestRender()
                    }
                    Intent.ACTION_USER_PRESENT -> {
                        unlockTimestampMs = SystemClock.uptimeMillis()
                        if (isDirectOffToHomeUnlock()) {
                            // Direct fingerprint unlock from screen-off -> snap straight to Homescreen with zero lock flash
                            snapToHomescreenImmediately()
                        } else if (isVisibleNow) {
                            triggerImmediateUnlockTransition()
                        } else {
                            pendingUnlockAnim = true
                            renderer.targetTransition = 1f
                            renderer.targetClockAlpha = 0f
                        }
                    }
                    Intent.ACTION_SCREEN_OFF -> {
                        wasAwakeOnLockscreen = false
                        screenOnTimestampMs = 0L
                        sensorManager.unregisterListener(this@SpatialEngine)
                        renderer.isSurfaceVisible = false
                        if (renderer.useVideoBg) renderer.releaseVideo()
                        preRenderLockscreenFrameAndPause()
                    }
                    Intent.ACTION_SCREEN_ON -> {
                        screenOnTimestampMs = SystemClock.uptimeMillis()
                        val locked = isPreview || keyguardManager.isKeyguardLocked
                        if (locked) {
                            wasAwakeOnLockscreen = true
                            pendingUnlockAnim = false
                            renderer.targetTransition = 0f
                            renderer.transitionProgress = 0f
                            val hasLockOverlay = renderer.clockConfig.enabled || CustomTextStore.load(applicationContext, if (renderer.useVideoBg) "live_lock" else "lock").isNotEmpty()
                            renderer.targetClockAlpha = if (hasLockOverlay) 1f else 0f
                            renderer.clockAlpha = renderer.targetClockAlpha
                            if (isVisibleNow) glSurfaceView?.requestRender()
                        } else {
                            snapToHomescreenImmediately()
                        }
                    }
                    PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> {
                        val prefs = getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
                        val detect = prefs.getBoolean("video_battery_saver_detect", false)
                        val pauseNow = detect && powerManager.isPowerSaveMode
                        renderer.isBatterySaverPaused = pauseNow
                        setRenderBoost(false)
                        if (pauseNow) {
                            renderer.pauseVideo()
                        } else if (isVisibleNow && renderer.useVideoBg) {
                            glSurfaceView?.queueEvent { renderer.resumeVideo() }
                            glSurfaceView?.requestRender()
                        }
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
                onAnimatingChanged = { animating ->
                    mainHandler.post { setRenderBoost(animating) }
                }
            }
            sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
            keyguardManager = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
            powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
            rotationSensor = sensorManager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
                ?: sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
                ?: sensorManager.getDefaultSensor(Sensor.TYPE_GRAVITY)
                ?: sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            usingAccelFallback = rotationSensor?.type == Sensor.TYPE_ACCELEROMETER ||
                rotationSensor?.type == Sensor.TYPE_GRAVITY

            val lockedNow = isPreview || keyguardManager.isKeyguardLocked
            renderer.targetTransition = if (lockedNow) 0f else 1f
            renderer.transitionProgress = renderer.targetTransition
            val initLive = getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE).getBoolean("use_video_bg", false)
                val hasLockOverlay = ClockConfig.load(applicationContext, initLive).enabled || CustomTextStore.load(applicationContext, if (initLive) "live_lock" else "lock").isNotEmpty()
            renderer.targetClockAlpha = if (lockedNow && hasLockOverlay) 1f else 0f
            renderer.clockAlpha = renderer.targetClockAlpha

            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_TIME_TICK)
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(Intent.ACTION_USER_PRESENT)
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            }
            ContextCompat.registerReceiver(applicationContext, lockReceiver, filter, ContextCompat.RECEIVER_EXPORTED)

            val initPrefs = getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
            renderer.depthEffectEnabled = initPrefs.getBoolean("depth_effect_enabled", true)
            renderer.liveDepthEffectEnabled = initPrefs.getBoolean("live_depth_effect_enabled", false)
            renderer.dynamicVideoTracking = initPrefs.getBoolean("dynamic_video_tracking", true)
            renderer.preventVideoPause = initPrefs.getBoolean("prevent_video_pause", true)
            glSurfaceView = WallpaperGLSurfaceView(applicationContext).apply {
                setEGLContextClientVersion(2)
                preserveEGLContextOnPause = initPrefs.getBoolean("preserve_egl_context", true)
                setRenderer(renderer)
                renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
            }
        }

        private fun computeTextureSignature(
            useVideo: Boolean,
            antiShimmer: Boolean,
            liteMask: Boolean,
            lowRam: Boolean,
            resScalePct: Int,
            useSeparateHome: Boolean
        ): String {
            val dir = applicationContext.filesDir
            val p = File(dir, "photo.png").lastModified()
            val d = File(dir, "depth.png").lastModified()
            val b = File(dir, "bg.png").lastModified()
            val hp = File(dir, "home_photo.png").lastModified()
            val hd = File(dir, "home_depth.png").lastModified()
            val hb = File(dir, "home_bg.png").lastModified()
            val v = File(dir, "bg_video.mp4").lastModified()
            val hv = File(dir, "home_video.mp4").lastModified()
            val lvd = File(dir, "lock_video_depth.png").lastModified()
            val hvd = File(dir, "home_video_depth.png").lastModified()
            val lseq = File(dir, "lock_video_frames/meta.txt").lastModified()
            val hseq = File(dir, "home_video_frames/meta.txt").lastModified()
            val dynTrack = getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE).getBoolean("dynamic_video_tracking", true)
            val sepVid = getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE).getBoolean("use_separate_home_video", true)
            val lvc = VideoCropConfig.load(applicationContext, "lock").signature()
            val hvc = VideoCropConfig.load(applicationContext, "home").signature()
            return "$useVideo|$sepVid|$dynTrack|$lvc|$hvc|$lvd|$hvd|$lseq|$hseq|$antiShimmer|$liteMask|$lowRam|$resScalePct|$useSeparateHome|$p|$d|$b|$hp|$hd|$hb|$v|$hv"
        }

        private fun computeOverlaySignature(): String {
            val p = getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
            val isLive = p.getBoolean("use_video_bg", false)
            val cfg = ClockConfig.load(applicationContext, isLive)
            val lTxt = p.getString(if (isLive) "live_lock_custom_texts_json" else "lock_custom_texts_json", "") ?: ""
            val hTxt = p.getString(if (isLive) "live_home_custom_texts_json" else "home_custom_texts_json", "") ?: ""
            return "$isLive|${cfg.hashCode()}|$lTxt|$hTxt"
        }

        override fun onVisibilityChanged(visible: Boolean) {
            super.onVisibilityChanged(visible)
            isVisibleNow = visible
            if (visible) {
                mainHandler.removeCallbacks(deferredPauseRunnable)
                mainHandler.removeCallbacks(delayedReleaseVideoRunnable)

                val prefs = getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
                renderer.intensity = prefs.getFloat("intensity", 0.035f)
                renderer.zoom = prefs.getFloat("zoom", 1.05f)
                val useVideo = prefs.getBoolean("use_video_bg", false)
                val antiShimmer = prefs.getBoolean("anti_shimmer", true)
                val liteMask = prefs.getBoolean("lite_mask_ram", true)
                renderer.useVideoBg = useVideo
                renderer.useSeparateHomeVideo = prefs.getBoolean("use_separate_home_video", true)
                renderer.useSeparateHome = prefs.getBoolean("use_separate_home", true)
                renderer.depthEffectEnabled = prefs.getBoolean("depth_effect_enabled", true)
                renderer.liveDepthEffectEnabled = prefs.getBoolean("live_depth_effect_enabled", false)
                renderer.dynamicVideoTracking = prefs.getBoolean("dynamic_video_tracking", true)
                renderer.preventVideoPause = prefs.getBoolean("prevent_video_pause", true)
                val maxDisplayHz = AppThemeConfig.getDeviceMaxRefreshRate(applicationContext)
                val targetVideoFps = AppThemeConfig.getSavedVideoTargetFps(applicationContext)
                renderer.displayMaxFps = maxDisplayHz
                renderer.videoTargetFps = targetVideoFps
                val detectBatterySaver = prefs.getBoolean("video_battery_saver_detect", false)
                renderer.isBatterySaverPaused = detectBatterySaver && powerManager.isPowerSaveMode
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                    try {
                        val hintFps = if (useVideo && !renderer.isBatterySaverPaused) targetVideoFps.toFloat() else 0f
                        surfaceHolder?.surface?.setFrameRate(
                            hintFps,
                            android.view.Surface.FRAME_RATE_COMPATIBILITY_DEFAULT
                        )
                    } catch (_: Throwable) {}
                }
                glSurfaceView?.preserveEGLContextOnPause = prefs.getBoolean("preserve_egl_context", true)
                renderer.antiShimmerEnabled = antiShimmer
                renderer.liteMaskRam = liteMask
                snappyGyro = prefs.getBoolean("snappy_gyro", true)
                gyroEnabled = prefs.getBoolean("gyro_enabled", true)
                renderer.clockConfig = ClockConfig.load(applicationContext, useVideo)
                renderer.transitionConfig = TransitionConfig.load(applicationContext)

                val lowRam = AppThemeConfig.isLowRamMode(applicationContext)
                val resScalePct = AppThemeConfig.getResolutionScalePercent(applicationContext)
                val texSig = computeTextureSignature(useVideo, antiShimmer, liteMask, lowRam, resScalePct, renderer.useSeparateHome)
                if (texSig != lastTextureSignature) {
                    lastTextureSignature = texSig
                    renderer.needsReload = true
                    renderer.needsClockRedraw = true
                }

                val ovSig = computeOverlaySignature()
                if (ovSig != lastOverlaySignature) {
                    lastOverlaySignature = ovSig
                    renderer.needsClockRedraw = true
                }

                val renderPref = prefs.getInt("render_mode", 0)
                isOnDemandMode = (renderPref == 0) && !renderer.useVideoBg
                setRenderBoost(false)

                val locked = isPreview || keyguardManager.isKeyguardLocked
                val hasLockOverlay = renderer.clockConfig.enabled || CustomTextStore.load(applicationContext, if (renderer.useVideoBg) "live_lock" else "lock").isNotEmpty()

                if (locked) {
                    if (powerManager.isInteractive) {
                        wasAwakeOnLockscreen = true
                        if (screenOnTimestampMs == 0L) screenOnTimestampMs = SystemClock.uptimeMillis()
                    }
                    pendingUnlockAnim = false
                    renderer.targetTransition = 0f
                    renderer.transitionProgress = 0f
                    renderer.targetClockAlpha = if (hasLockOverlay) 1f else 0f
                    renderer.clockAlpha = renderer.targetClockAlpha
                } else {
                    val justUnlocked = pendingUnlockAnim && !isDirectOffToHomeUnlock() && (SystemClock.uptimeMillis() - unlockTimestampMs) < 900L
                    pendingUnlockAnim = false
                    wasAwakeOnLockscreen = false
                    renderer.targetTransition = 1f
                    renderer.targetClockAlpha = 0f
                    if (justUnlocked) {
                        if (renderer.transitionProgress < 0.14f) renderer.transitionProgress = 0.14f
                        setRenderBoost(true)
                    } else {
                        renderer.transitionProgress = 1f
                        renderer.clockAlpha = 0f
                    }
                }

                hasBaseline = false; hasAccelInit = false
                if (gyroEnabled) {
                    rotationSensor?.let { sensorManager.registerListener(this, it, if (snappyGyro) 10_000 else SensorManager.SENSOR_DELAY_GAME) }
                } else {
                    sensorManager.unregisterListener(this)
                    smoothX = 0f; smoothY = 0f; lastRenderedX = 0f; lastRenderedY = 0f
                    renderer.tiltX = 0f; renderer.tiltY = 0f
                }
                val wasHiddenLong = hiddenSinceMs > 0L && (SystemClock.uptimeMillis() - hiddenSinceMs) >= 20_000L
                hiddenSinceMs = 0L
                renderer.isSurfaceVisible = true
                if (wasHiddenLong && renderer.useVideoBg) {
                    renderer.markDecoderStaleForRebuild()
                }
                if (isGlPaused) {
                    isGlPaused = false
                    glSurfaceView?.onResume()
                }
                glSurfaceView?.queueEvent {
                    renderer.resumeVideo()
                }
                glSurfaceView?.requestRender()

                mainHandler.removeCallbacks(secondTickRunnable)
                if (isOnDemandMode && ClockStyleRenderer.needsSecondTicks(renderer.clockConfig.style)) {
                    mainHandler.postDelayed(secondTickRunnable, 1000L)
                }
            } else {
                mainHandler.removeCallbacks(secondTickRunnable)
                setRenderBoost(false)
                sensorManager.unregisterListener(this)
                hiddenSinceMs = SystemClock.uptimeMillis()
                renderer.isSurfaceVisible = false
                glSurfaceView?.renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY

                if (!powerManager.isInteractive || keyguardManager.isKeyguardLocked) {
                    // Screen is turning off -> release hardware MediaCodec completely & pause GL for 0mW overnight sleep!
                    if (renderer.useVideoBg) renderer.releaseVideo()
                    preRenderLockscreenFrameAndPause()
                } else {
                    // Switched to a foreground app -> pause video & GL immediately, then release hardware decoder after 15s
                    renderer.pauseVideo()
                    mainHandler.removeCallbacks(deferredPauseRunnable)
                    mainHandler.removeCallbacks(delayedReleaseVideoRunnable)
                    if (renderer.useVideoBg) {
                        mainHandler.postDelayed(delayedReleaseVideoRunnable, 15_000L)
                    }
                    if (!isGlPaused) {
                        isGlPaused = true
                        glSurfaceView?.onPause()
                    }
                }
            }
        }

        override fun onSensorChanged(event: SensorEvent) {
            if (!isPreview && renderer.targetTransition < 0.5f && !keyguardManager.isKeyguardLocked) {
                triggerImmediateUnlockTransition()
            }

            val pitch: Float
            val roll: Float
            if (usingAccelFallback || event.sensor.type == Sensor.TYPE_ACCELEROMETER || event.sensor.type == Sensor.TYPE_GRAVITY) {
                val ax = event.values[0]
                val ay = event.values[1]
                val az = event.values[2]
                if (!hasAccelInit) {
                    accelG[0] = ax; accelG[1] = ay; accelG[2] = az
                    hasAccelInit = true
                } else {
                    val gAlpha = if (snappyGyro) 0.24f else 0.14f
                    accelG[0] += (ax - accelG[0]) * gAlpha
                    accelG[1] += (ay - accelG[1]) * gAlpha
                    accelG[2] += (az - accelG[2]) * gAlpha
                }
                pitch = kotlin.math.atan2(accelG[1].toDouble(), accelG[2].toDouble()).toFloat()
                roll = kotlin.math.atan2(-accelG[0].toDouble(), kotlin.math.hypot(accelG[1].toDouble(), accelG[2].toDouble())).toFloat()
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
                if (isOnDemandMode && !isTransitionBoosting) glSurfaceView?.requestRender()
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

        override fun onDestroy() {
            super.onDestroy()
            mainHandler.removeCallbacks(secondTickRunnable)
            mainHandler.removeCallbacks(deferredPauseRunnable)
            mainHandler.removeCallbacks(delayedReleaseVideoRunnable)
            try { applicationContext.unregisterReceiver(lockReceiver) } catch (_: Exception) {}
            sensorManager.unregisterListener(this)
            renderer.releaseVideo()
            glSurfaceView?.onDestroy()
        }
    }
}
