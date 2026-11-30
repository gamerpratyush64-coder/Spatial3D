package com.boss.spatial3d

import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.os.Bundle
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

class VideoCropActivity : AppCompatActivity() {

    private lateinit var textureView: TextureView
    private lateinit var overlayView: VideoCropOverlayView
    private lateinit var tvZoomVal: TextView
    private lateinit var seekZoom: SeekBar

    private var target = "lock"
    private var cropCfg = VideoCropConfig()
    private var videoW = 1080
    private var videoH = 1920
    private var suppressSeek = false

    private var mediaPlayer: MediaPlayer? = null
    private var playerSurface: Surface? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_video_crop)

        target = intent.getStringExtra("target") ?: "lock"
        cropCfg = VideoCropConfig.load(this, target)

        textureView = findViewById(R.id.videoCropTexture)
        overlayView = findViewById(R.id.videoCropOverlay)
        tvZoomVal = findViewById(R.id.tvVCropZoomVal)
        seekZoom = findViewById(R.id.seekVCropZoom)

        findViewById<TextView>(R.id.tvVCropTitle).text =
            if (target == "home") "Crop Home Video" else "Crop Lock Video"

        findViewById<MaterialButton>(R.id.btnVCropBack).setOnClickListener { finish() }
        findViewById<MaterialButton>(R.id.btnVCropCancel).setOnClickListener { finish() }

        val saveAction = View.OnClickListener {
            VideoCropConfig.save(this, target, cropCfg)
            Toast.makeText(this, "Video crop saved!", Toast.LENGTH_SHORT).show()
            setResult(RESULT_OK)
            finish()
        }
        findViewById<MaterialButton>(R.id.btnVCropSave).setOnClickListener(saveAction)
        findViewById<MaterialButton>(R.id.btnVCropTopSave).setOnClickListener(saveAction)

        findViewById<MaterialButton>(R.id.btnVCropRotate90).setOnClickListener {
            cropCfg = cropCfg.copy(rotDeg = (cropCfg.rotDeg + 90) % 360)
            clampAndApplyTransform()
        }
        findViewById<MaterialButton>(R.id.btnVCropFlipH).setOnClickListener {
            cropCfg = cropCfg.copy(flipH = !cropCfg.flipH)
            clampAndApplyTransform()
        }
        findViewById<MaterialButton>(R.id.btnVCropReset).setOnClickListener {
            cropCfg = VideoCropConfig()
            syncZoomUi()
            clampAndApplyTransform()
        }

        overlayView.onPinchZoomDelta = { factor ->
            cropCfg = cropCfg.copy(zoom = (cropCfg.zoom * factor).coerceIn(1.0f, 3.5f))
            syncZoomUi()
            clampAndApplyTransform()
        }
        overlayView.onDragPanDelta = { dxFrac, dyFrac ->
            cropCfg = cropCfg.copy(panX = cropCfg.panX + dxFrac, panY = cropCfg.panY + dyFrac)
            clampAndApplyTransform()
        }
        overlayView.onCropRectReady = {
            clampAndApplyTransform()
        }

        seekZoom.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                if (suppressSeek) return
                val z = (100 + p) / 100f
                tvZoomVal.text = "${100 + p}%"
                cropCfg = cropCfg.copy(zoom = z)
                clampAndApplyTransform()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        syncZoomUi()
        setupVideoPreview()
    }

    override fun onResume() {
        super.onResume()
        AppThemeConfig.applyToActivity(this)
        try { mediaPlayer?.start() } catch (_: Throwable) {}
    }

    override fun onPause() {
        super.onPause()
        try { if (mediaPlayer?.isPlaying == true) mediaPlayer?.pause() } catch (_: Throwable) {}
    }

    override fun onDestroy() {
        super.onDestroy()
        releasePlayer()
    }

    private fun syncZoomUi() {
        suppressSeek = true
        val pct = (cropCfg.zoom * 100f).roundToInt().coerceIn(100, 350)
        tvZoomVal.text = "$pct%"
        seekZoom.progress = pct - 100
        suppressSeek = false
    }

    private fun boxRatio(): Float {
        val r = overlayView.cropRect
        if (r.width() > 4f && r.height() > 4f) return r.width() / r.height()
        val dm = resources.displayMetrics
        return (dm.widthPixels.toFloat() / max(1, dm.heightPixels).toFloat()).coerceIn(0.38f, 0.72f)
    }

    private fun clampAndApplyTransform() {
        cropCfg = cropCfg.clamped(videoW, videoH, boxRatio())
        val r = overlayView.cropRect
        if (r.width() > 4f && r.height() > 4f) {
            cropCfg.applyToTextureView(textureView, videoW, videoH, r.width(), r.height(), r.centerX(), r.centerY())
        } else {
            cropCfg.applyToTextureView(textureView, videoW, videoH)
        }
    }

    private fun setupVideoPreview() {
        val file = File(filesDir, if (target == "home") "home_video.mp4" else "bg_video.mp4")
        if (!file.exists()) {
            Toast.makeText(this, "Pick a video first", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        fun startOnSurface(st: SurfaceTexture) {
            releasePlayer()
            try {
                val s = Surface(st)
                playerSurface = s
                mediaPlayer = MediaPlayer().apply {
                    setDataSource(file.absolutePath)
                    setSurface(s)
                    isLooping = true
                    setVolume(0f, 0f)
                    setOnVideoSizeChangedListener { _, vw, vh ->
                        if (vw > 0 && vh > 0) {
                            videoW = vw
                            videoH = vh
                            clampAndApplyTransform()
                        }
                    }
                    setOnPreparedListener { mp ->
                        clampAndApplyTransform()
                        mp.start()
                    }
                    prepareAsync()
                }
            } catch (e: Throwable) {
                Toast.makeText(this, "Cannot play video: ${e.message}", Toast.LENGTH_LONG).show()
                finish()
            }
        }

        if (textureView.isAvailable && textureView.surfaceTexture != null) {
            startOnSurface(textureView.surfaceTexture!!)
        } else {
            textureView.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                    startOnSurface(surface)
                }
                override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
                    clampAndApplyTransform()
                }
                override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                    releasePlayer()
                    return true
                }
                override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}
            }
        }
    }

    private fun releasePlayer() {
        try { mediaPlayer?.stop() } catch (_: Throwable) {}
        try { mediaPlayer?.release() } catch (_: Throwable) {}
        mediaPlayer = null
        try { playerSurface?.release() } catch (_: Throwable) {}
        playerSurface = null
    }
}
