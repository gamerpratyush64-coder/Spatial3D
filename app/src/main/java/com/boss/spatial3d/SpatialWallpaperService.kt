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
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder
import androidx.core.content.ContextCompat

class SpatialWallpaperService : WallpaperService() {

    override fun onCreateEngine(): Engine = SpatialEngine()

    inner class SpatialEngine : Engine(), SensorEventListener {

        private var glSurfaceView: WallpaperGLSurfaceView? = null
        private lateinit var renderer: SpatialRenderer
        private lateinit var sensorManager: SensorManager
        private lateinit var keyguardManager: KeyguardManager
        private var rotationSensor: Sensor? = null

        private val rotationMatrix = FloatArray(9)
        private val orientation = FloatArray(3)

        private var hasBaseline = false
        private var basePitch = 0f
        private var baseRoll = 0f
        private var smoothX = 0f
        private var smoothY = 0f

        private val lockReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_TIME_TICK,
                    Intent.ACTION_TIME_CHANGED -> {
                        renderer.needsClockRedraw = true
                    }
                    Intent.ACTION_USER_PRESENT -> {
                        renderer.targetClockAlpha = 0f
                    }
                    Intent.ACTION_SCREEN_OFF -> {
                        val show = renderer.clockEnabled
                        renderer.targetClockAlpha = if (show) 1f else 0f
                        renderer.clockAlpha = renderer.targetClockAlpha
                        renderer.needsClockRedraw = true
                    }
                    Intent.ACTION_SCREEN_ON -> {
                        val show = renderer.clockEnabled && (isPreview || keyguardManager.isKeyguardLocked)
                        renderer.targetClockAlpha = if (show) 1f else 0f
                        if (show) renderer.clockAlpha = 1f
                        renderer.needsClockRedraw = true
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
            renderer = SpatialRenderer(applicationContext)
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
            ContextCompat.registerReceiver(
                applicationContext,
                lockReceiver,
                filter,
                ContextCompat.RECEIVER_EXPORTED
            )

            glSurfaceView = WallpaperGLSurfaceView(applicationContext).apply {
                setEGLContextClientVersion(2)
                setRenderer(renderer)
                renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
            }
        }

        override fun onVisibilityChanged(visible: Boolean) {
            super.onVisibilityChanged(visible)
            if (visible) {
                val prefs = getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
                renderer.intensity = prefs.getFloat("intensity", 0.035f)
                renderer.zoom = prefs.getFloat("zoom", 1.05f)
                renderer.clockEnabled = prefs.getBoolean("clock_enabled", true)
                renderer.clockYPos = prefs.getFloat("clock_y", 0.36f)
                renderer.clockSizeFactor = prefs.getFloat("clock_size", 1.0f)
                renderer.clockColorMode = prefs.getInt("clock_color", 0)
                renderer.needsReload = true
                renderer.needsClockRedraw = true

                val showClock = renderer.clockEnabled && (isPreview || keyguardManager.isKeyguardLocked)
                renderer.targetClockAlpha = if (showClock) 1f else 0f
                if (showClock) renderer.clockAlpha = 1f

                hasBaseline = false
                rotationSensor?.let {
                    sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
                }
                glSurfaceView?.onResume()
            } else {
                sensorManager.unregisterListener(this)
                glSurfaceView?.onPause()
            }
        }

        override fun onSensorChanged(event: SensorEvent) {
            SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
            SensorManager.getOrientation(rotationMatrix, orientation)

            val pitch = orientation[1]
            val roll = orientation[2]

            if (!hasBaseline) {
                basePitch = pitch
                baseRoll = roll
                hasBaseline = true
            }

            basePitch += (pitch - basePitch) * 0.025f
            baseRoll += (roll - baseRoll) * 0.025f

            val targetX = ((roll - baseRoll) * 2.2f).coerceIn(-1f, 1f)
            val targetY = ((pitch - basePitch) * 2.2f).coerceIn(-1f, 1f)

            smoothX += (targetX - smoothX) * 0.14f
            smoothY += (targetY - smoothY) * 0.14f

            renderer.tiltX = smoothX
            renderer.tiltY = smoothY
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

        override fun onDestroy() {
            super.onDestroy()
            try {
                applicationContext.unregisterReceiver(lockReceiver)
            } catch (_: Exception) {
            }
            sensorManager.unregisterListener(this)
            glSurfaceView?.onDestroy()
        }
    }
}
