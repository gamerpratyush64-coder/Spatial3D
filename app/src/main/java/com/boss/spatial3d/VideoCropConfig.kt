package com.boss.spatial3d

import android.content.Context
import android.graphics.Matrix
import android.view.TextureView
import kotlin.math.max

data class VideoCropConfig(
    val zoom: Float = 1.0f,
    val panX: Float = 0f,
    val panY: Float = 0f,
    val rotDeg: Int = 0,
    val flipH: Boolean = false
) {
    fun effectiveRatio(videoW: Int, videoH: Int): Float {
        if (videoW <= 0 || videoH <= 0) return 0.46f
        return if ((rotDeg % 180) != 0) {
            videoH.toFloat() / videoW.toFloat()
        } else {
            videoW.toFloat() / videoH.toFloat()
        }
    }

    fun maxPanLimits(videoW: Int, videoH: Int, boxRatio: Float): Pair<Float, Float> {
        val effRatio = effectiveRatio(videoW, videoH)
        val scaleX = if (effRatio > boxRatio) boxRatio / effRatio else 1f
        val scaleY = if (effRatio < boxRatio) effRatio / boxRatio else 1f
        val maxX = max(0f, (zoom / scaleX - 1f) * 0.5f)
        val maxY = max(0f, (zoom / scaleY - 1f) * 0.5f)
        return Pair(maxX, maxY)
    }

    fun clamped(videoW: Int, videoH: Int, boxRatio: Float): VideoCropConfig {
        val z = zoom.coerceIn(1.0f, 3.5f)
        val tmp = copy(zoom = z)
        val (maxX, maxY) = tmp.maxPanLimits(videoW, videoH, boxRatio)
        return tmp.copy(
            panX = panX.coerceIn(-maxX, maxX),
            panY = panY.coerceIn(-maxY, maxY),
            rotDeg = ((rotDeg % 360) + 360) % 360
        )
    }

    /**
     * Applies this exact crop/zoom/pan/rotate/flip transform to a TextureView covering a target box
     * (boxW x boxH) centered at (centerX, centerY) inside the TextureView.
     */
    fun applyToTextureView(
        view: TextureView,
        videoW: Int,
        videoH: Int,
        boxW: Float = view.width.toFloat(),
        boxH: Float = view.height.toFloat(),
        centerX: Float = view.width * 0.5f,
        centerY: Float = view.height * 0.5f
    ) {
        val vw = view.width.toFloat()
        val vh = view.height.toFloat()
        if (vw <= 0f || vh <= 0f || boxW <= 0f || boxH <= 0f || videoW <= 0 || videoH <= 0) return

        val rotated90 = (rotDeg % 180) != 0
        val effW = if (rotated90) videoH.toFloat() else videoW.toFloat()
        val effH = if (rotated90) videoW.toFloat() else videoH.toFloat()
        val coverScale = max(boxW / effW, boxH / effH) * zoom.coerceIn(1.0f, 3.5f)

        val m = Matrix()
        // 1) Undo TextureView default stretch so video is in true aspect pixels centered at (centerX, centerY)
        m.postTranslate(centerX - vw * 0.5f, centerY - vh * 0.5f)
        m.postScale(videoW / vw, videoH / vh, centerX, centerY)
        // 2) Rotate clockwise
        if (rotDeg != 0) m.postRotate(rotDeg.toFloat(), centerX, centerY)
        // 3) Flip horizontal
        if (flipH) m.postScale(-1f, 1f, centerX, centerY)
        // 4) Cover target box * zoom
        m.postScale(coverScale, coverScale, centerX, centerY)
        // 5) Pan in box-fraction units
        m.postTranslate(panX * boxW, panY * boxH)

        view.setTransform(m)
    }

    fun signature(): String = "${(zoom * 100).toInt()}_${(panX * 1000).toInt()}_${(panY * 1000).toInt()}_${rotDeg}_$flipH"

    companion object {
        private fun pfx(target: String): String = if (target == "home") "home_vcrop_" else "lock_vcrop_"

        fun load(context: Context, target: String): VideoCropConfig {
            val p = context.getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
            val k = pfx(target)
            return VideoCropConfig(
                zoom = p.getFloat("${k}zoom", 1.0f).coerceIn(1.0f, 3.5f),
                panX = p.getFloat("${k}pan_x", 0f),
                panY = p.getFloat("${k}pan_y", 0f),
                rotDeg = ((p.getInt("${k}rot", 0) % 360) + 360) % 360,
                flipH = p.getBoolean("${k}flip_h", false)
            )
        }

        fun save(context: Context, target: String, cfg: VideoCropConfig) {
            val k = pfx(target)
            context.getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE).edit()
                .putFloat("${k}zoom", cfg.zoom.coerceIn(1.0f, 3.5f))
                .putFloat("${k}pan_x", cfg.panX)
                .putFloat("${k}pan_y", cfg.panY)
                .putInt("${k}rot", ((cfg.rotDeg % 360) + 360) % 360)
                .putBoolean("${k}flip_h", cfg.flipH)
                .apply()
        }

        fun reset(context: Context, target: String) {
            save(context, target, VideoCropConfig())
        }

        fun copy(context: Context, fromTarget: String, toTarget: String) {
            save(context, toTarget, load(context, fromTarget))
        }
    }
}
