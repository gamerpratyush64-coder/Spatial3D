package com.boss.spatial3d

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.opengl.GLSurfaceView
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder

class SpatialWallpaperService : WallpaperService() {

    override fun onCreateEngine(): Engine = SpatialEngine()

    inner class SpatialEngine : Engine(), SensorEventListener {

        private var glSurfaceView: WallpaperGLSurfaceView? = null
        private lateinit var renderer: SpatialRenderer
        private lateinit var sensorManager: SensorManager
        private var rotationSensor: Sensor? = null

        private val rotationMatrix = FloatArray(9)
        private val orientation = FloatArray(3)

        private var hasBaseline = false
        private var basePitch = 0f
        private var baseRoll = 0f
        private var smoothX = 0f
        private var smoothY = 0f

        inner class WallpaperGLSurfaceView(context: Context) : GLSurfaceView(context) {
            override fun getHolder(): SurfaceHolder = this@SpatialEngine.surfaceHolder
            fun onDestroy() = super.onDetachedFromWindow()
        }

        override fun onCreate(surfaceHolder: SurfaceHolder?) {
            super.onCreate(surfaceHolder)
            renderer = SpatialRenderer(applicationContext)
            sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
            rotationSensor = sensorManager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
                ?: sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)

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
                renderer.zoom = prefs.getFloat("zoom", 1.08f)
                renderer.needsReload = true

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
            sensorManager.unregisterListener(this)
            glSurfaceView?.onDestroy()
        }
    }
}
