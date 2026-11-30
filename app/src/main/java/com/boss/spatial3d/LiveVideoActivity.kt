package com.boss.spatial3d

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.os.Bundle
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.switchmaterial.SwitchMaterial
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

class LiveVideoActivity : AppCompatActivity() {

    private lateinit var ivLockThumb: ImageView
    private lateinit var ivHomeThumb: ImageView
    private lateinit var tvLockSurface: TextureView
    private lateinit var tvHomeSurface: TextureView
    private lateinit var lockEmptyHint: TextView
    private lateinit var homeEmptyHint: TextView
    private lateinit var lockProgress: ProgressBar
    private lateinit var homeProgress: ProgressBar
    private lateinit var btnClearLock: TextView
    private lateinit var btnClearHome: TextView
    private lateinit var btnCropLock: TextView
    private lateinit var btnCropHome: TextView
    private lateinit var btnMaskLock: TextView
    private lateinit var btnMaskHome: TextView
    private lateinit var tvLockMeta: TextView
    private lateinit var tvLiveModeBadge: TextView
    private lateinit var switchPreventPause: SwitchMaterial
    private lateinit var switchPreserveEgl: SwitchMaterial
    private lateinit var switchDualLive: SwitchMaterial
    private lateinit var switchDepthEffect: SwitchMaterial
    private lateinit var switchDynamicTracking: SwitchMaterial
    private lateinit var tvDualHint: TextView

    private var pendingTarget = "lock"
    private var previewPlayer: MediaPlayer? = null
    private var previewSurface: Surface? = null
    private var activePreviewTarget = "lock"

    private val pickVideo = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            val target = pendingTarget
            val pb = if (target == "home") homeProgress else lockProgress
            pb.visibility = View.VISIBLE
            lifecycleScope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        val outFile = File(filesDir, if (target == "home") "home_video.mp4" else "bg_video.mp4")
                        contentResolver.openInputStream(uri)?.use { input ->
                            FileOutputStream(outFile).use { output -> input.copyTo(output) }
                        }
                        val otherFile = File(filesDir, if (target == "home") "bg_video.mp4" else "home_video.mp4")
                        if (!otherFile.exists() && outFile.exists()) {
                            outFile.copyTo(otherFile, overwrite = true)
                        }
                    }
                    val savedFile = File(filesDir, if (target == "home") "home_video.mp4" else "bg_video.mp4")
                    DepthGenerator.generateVideoDepthMask(this@LiveVideoActivity, savedFile, target)
                    if (target == "lock" && !File(filesDir, "home_video_frames/meta.txt").exists()) {
                        DepthGenerator.copyVideoDepthSequence(this@LiveVideoActivity, "lock", "home")
                    }
                    val otherPfx = if (target == "home") "lock_video_" else "home_video_"
                    val curPfx = if (target == "home") "home_video_" else "lock_video_"
                    if (!File(filesDir, "${otherPfx}depth.png").exists() && File(filesDir, "${curPfx}depth.png").exists()) {
                        withContext(Dispatchers.IO) {
                            File(filesDir, "${curPfx}photo.png").copyTo(File(filesDir, "${otherPfx}photo.png"), overwrite = true)
                            File(filesDir, "${curPfx}depth.png").copyTo(File(filesDir, "${otherPfx}depth.png"), overwrite = true)
                        }
                    }

                    val prefs = getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE).edit()
                        .putBoolean("use_video_bg", true)
                    if (target == "home") prefs.putBoolean("use_separate_home_video", true)
                    prefs.apply()

                    VideoCropConfig.reset(this@LiveVideoActivity, target)
                    activePreviewTarget = target
                    refreshCardsAndPreview()
                    startActivity(Intent(this@LiveVideoActivity, VideoCropActivity::class.java).apply {
                        putExtra("target", target)
                    })
                } catch (e: Throwable) {
                    Toast.makeText(this@LiveVideoActivity, "Video Error: ${e.message}", Toast.LENGTH_LONG).show()
                } finally {
                    pb.visibility = View.GONE
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_live_video)

        ivLockThumb = findViewById(R.id.ivLockVideoThumb)
        ivHomeThumb = findViewById(R.id.ivHomeVideoThumb)
        tvLockSurface = findViewById(R.id.tvLockVideoSurface)
        tvHomeSurface = findViewById(R.id.tvHomeVideoSurface)
        lockEmptyHint = findViewById(R.id.lockVideoEmptyHint)
        homeEmptyHint = findViewById(R.id.homeVideoEmptyHint)
        lockProgress = findViewById(R.id.lockVideoProgress)
        homeProgress = findViewById(R.id.homeVideoProgress)
        btnClearLock = findViewById(R.id.btnClearLockVideo)
        btnClearHome = findViewById(R.id.btnClearHomeVideo)
        btnCropLock = findViewById(R.id.btnCropLockVideoPill)
        btnCropHome = findViewById(R.id.btnCropHomeVideoPill)
        btnMaskLock = findViewById(R.id.btnMaskLockVideoPill)
        btnMaskHome = findViewById(R.id.btnMaskHomeVideoPill)
        tvLockMeta = findViewById(R.id.tvLockVideoMeta)
        tvLiveModeBadge = findViewById(R.id.tvLiveModeBadge)
        switchPreventPause = findViewById(R.id.switchPreventVideoPause)
        switchPreserveEgl = findViewById(R.id.switchPreserveEgl)
        switchDualLive = findViewById(R.id.switchDualLiveVideo)
        switchDepthEffect = findViewById(R.id.switchLiveDepthEffect)
        switchDynamicTracking = findViewById(R.id.switchDynamicVideoTracking)
        tvDualHint = findViewById(R.id.tvDualVideoHint)

        findViewById<MaterialButton>(R.id.btnLiveBack).setOnClickListener { finish() }
        findViewById<MaterialButton>(R.id.btnCancelLiveVideo).setOnClickListener { finish() }

        val launchLockPicker = View.OnClickListener {
            pendingTarget = "lock"
            pickVideo.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
        }
        val launchHomePicker = View.OnClickListener {
            pendingTarget = "home"
            pickVideo.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
        }

        findViewById<TextView>(R.id.btnPickLockVideoPill).setOnClickListener(launchLockPicker)
        findViewById<TextView>(R.id.btnPickHomeVideoPill).setOnClickListener(launchHomePicker)

        findViewById<MaterialCardView>(R.id.cardLockVideo).setOnClickListener {
            if (File(filesDir, "bg_video.mp4").exists()) {
                activePreviewTarget = "lock"
                startLiveCardPreview()
            } else {
                launchLockPicker.onClick(it)
            }
        }
        findViewById<MaterialCardView>(R.id.cardHomeVideo).setOnClickListener {
            if (File(filesDir, "home_video.mp4").exists()) {
                activePreviewTarget = "home"
                startLiveCardPreview()
            } else {
                launchHomePicker.onClick(it)
            }
        }

        btnClearLock.setOnClickListener {
            releasePreviewPlayer()
            File(filesDir, "bg_video.mp4").delete()
            File(filesDir, "lock_video_photo.png").delete()
            File(filesDir, "lock_video_depth.png").delete()
            DepthGenerator.clearVideoDepthSequence(this, "lock")
            VideoCropConfig.reset(this, "lock")
            refreshCardsAndPreview()
            Toast.makeText(this, "Lock video cleared", Toast.LENGTH_SHORT).show()
        }
        btnClearHome.setOnClickListener {
            releasePreviewPlayer()
            File(filesDir, "home_video.mp4").delete()
            File(filesDir, "home_video_photo.png").delete()
            File(filesDir, "home_video_depth.png").delete()
            DepthGenerator.clearVideoDepthSequence(this, "home")
            VideoCropConfig.reset(this, "home")
            refreshCardsAndPreview()
            Toast.makeText(this, "Home video cleared", Toast.LENGTH_SHORT).show()
        }

        btnCropLock.setOnClickListener {
            if (!File(filesDir, "bg_video.mp4").exists()) {
                Toast.makeText(this, "Pick a Lock Video first", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            startActivity(Intent(this, VideoCropActivity::class.java).apply { putExtra("target", "lock") })
        }
        btnCropHome.setOnClickListener {
            if (!File(filesDir, "home_video.mp4").exists()) {
                Toast.makeText(this, "Pick a Home Video first", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            startActivity(Intent(this, VideoCropActivity::class.java).apply { putExtra("target", "home") })
        }
        btnMaskLock.setOnClickListener { openVideoMagicMask("lock") }
        btnMaskHome.setOnClickListener { openVideoMagicMask("home") }

        findViewById<TextView>(R.id.btnLiveHomeTextPill).setOnClickListener {
            getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE).edit().putBoolean("use_video_bg", true).apply()
            startActivity(Intent(this, ClockStudioActivity::class.java).apply { putExtra("target", "home") })
        }

        findViewById<MaterialCardView>(R.id.cardLiveClockStudio).setOnClickListener {
            getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE).edit().putBoolean("use_video_bg", true).apply()
            startActivity(Intent(this, ClockStudioActivity::class.java).apply { putExtra("target", "lock") })
        }

        findViewById<MaterialCardView>(R.id.cardLiveMirror).setOnClickListener {
            val lockFile = File(filesDir, "bg_video.mp4")
            if (!lockFile.exists()) {
                Toast.makeText(this, "Pick a Lock Video first", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            lifecycleScope.launch {
                withContext(Dispatchers.IO) {
                    lockFile.copyTo(File(filesDir, "home_video.mp4"), overwrite = true)
                    VideoCropConfig.copy(this@LiveVideoActivity, "lock", "home")
                    val lvp = File(filesDir, "lock_video_photo.png")
                    val lvd = File(filesDir, "lock_video_depth.png")
                    if (lvp.exists()) lvp.copyTo(File(filesDir, "home_video_photo.png"), overwrite = true)
                    if (lvd.exists()) lvd.copyTo(File(filesDir, "home_video_depth.png"), overwrite = true)
                    DepthGenerator.copyVideoDepthSequence(this@LiveVideoActivity, "lock", "home")
                }
                refreshCardsAndPreview()
                Toast.makeText(this@LiveVideoActivity, "Mirrored Lock Video → Home Video!", Toast.LENGTH_SHORT).show()
            }
        }

        val prefs = getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
        switchPreventPause.isChecked = prefs.getBoolean("prevent_video_pause", true)
        switchPreserveEgl.isChecked = prefs.getBoolean("preserve_egl_context", true)
        switchDualLive.isChecked = prefs.getBoolean("use_separate_home_video", true)
        switchDepthEffect.isChecked = prefs.getBoolean("depth_effect_enabled", true)
        switchDynamicTracking.isChecked = prefs.getBoolean("dynamic_video_tracking", true)

        updateDualHint(switchDualLive.isChecked)

        switchPreventPause.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean("prevent_video_pause", checked).apply()
        }
        switchPreserveEgl.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean("preserve_egl_context", checked).apply()
        }
        switchDualLive.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean("use_separate_home_video", checked).apply()
            updateDualHint(checked)
        }
        switchDepthEffect.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean("depth_effect_enabled", checked).apply()
        }
        switchDynamicTracking.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean("dynamic_video_tracking", checked).apply()
        }
        findViewById<MaterialButton>(R.id.btnRetrackVideoMotion).setOnClickListener {
            val lockVid = File(filesDir, "bg_video.mp4")
            val homeVid = File(filesDir, "home_video.mp4")
            if (!lockVid.exists() && !homeVid.exists()) {
                Toast.makeText(this, "Pick a Lock or Home video first", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            lockProgress.visibility = View.VISIBLE
            homeProgress.visibility = View.VISIBLE
            Toast.makeText(this, "Tracking moving subject across video frames...", Toast.LENGTH_SHORT).show()
            lifecycleScope.launch {
                try {
                    if (lockVid.exists()) DepthGenerator.generateVideoDepthMask(this@LiveVideoActivity, lockVid, "lock")
                    if (homeVid.exists()) DepthGenerator.generateVideoDepthMask(this@LiveVideoActivity, homeVid, "home")
                    Toast.makeText(this@LiveVideoActivity, "Motion depth sequence updated!", Toast.LENGTH_LONG).show()
                } catch (e: Throwable) {
                    Toast.makeText(this@LiveVideoActivity, "Tracking error: ${e.message}", Toast.LENGTH_LONG).show()
                } finally {
                    lockProgress.visibility = View.GONE
                    homeProgress.visibility = View.GONE
                }
            }
        }

        findViewById<MaterialButton>(R.id.btnApplyLiveVideo).setOnClickListener { applyLiveVideoWallpaper() }

        findViewById<MaterialButton>(R.id.btnSwitchToStatic).setOnClickListener {
            prefs.edit().putBoolean("use_video_bg", false).apply()
            Toast.makeText(this, "Switched back to Static 3D Wallpaper", Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    override fun onResume() {
        super.onResume()
        AppThemeConfig.applyToActivity(this)
        styleThemeAccents()
        val prefs = getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
        switchDepthEffect.isChecked = prefs.getBoolean("depth_effect_enabled", true)
        refreshCardsAndPreview()
    }

    private fun styleThemeAccents() {
        val pal = AppThemeConfig.getPalette(this)
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        val thumbColors = ColorStateList(states, intArrayOf(pal.accent, Color.parseColor("#938F99")))
        val trackColors = ColorStateList(states, intArrayOf(pal.container, Color.parseColor("#35343C")))

        listOf(switchPreventPause, switchPreserveEgl, switchDualLive, switchDepthEffect, switchDynamicTracking).forEach { sw ->
            sw.thumbTintList = thumbColors
            sw.trackTintList = trackColors
        }

        listOf(R.id.tvHeaderVideoSlots, R.id.tvHeaderEngineFixes, R.id.tvHeaderAiVisuals).forEach { id ->
            findViewById<TextView>(id).setTextColor(pal.accent)
        }
        findViewById<ImageView>(R.id.ivDepthLayerIcon).imageTintList = ColorStateList.valueOf(pal.accent)
        findViewById<ImageView>(R.id.ivMotionTrackIcon).imageTintList = ColorStateList.valueOf(pal.accent)
        findViewById<MaterialButton>(R.id.btnRetrackVideoMotion).setTextColor(pal.accent)
        btnCropLock.setTextColor(pal.accent)
        btnCropHome.setTextColor(pal.accent)
    }

    override fun onPause() {
        super.onPause()
        releasePreviewPlayer()
    }

    override fun onDestroy() {
        super.onDestroy()
        releasePreviewPlayer()
    }

    private fun openVideoMagicMask(target: String) {
        val file = File(filesDir, if (target == "home") "home_video.mp4" else "bg_video.mp4")
        if (!file.exists()) {
            Toast.makeText(this, "Pick a video first", Toast.LENGTH_SHORT).show()
            return
        }
        val maskTarget = if (target == "home") "home_video" else "lock_video"
        val maskFile = File(filesDir, "${maskTarget}_depth.png")
        val pb = if (target == "home") homeProgress else lockProgress
        if (!maskFile.exists()) {
            pb.visibility = View.VISIBLE
            lifecycleScope.launch {
                try {
                    DepthGenerator.generateVideoDepthMask(this@LiveVideoActivity, file, target)
                    startActivity(Intent(this@LiveVideoActivity, MaskEditorActivity::class.java).apply {
                        putExtra("target", maskTarget)
                    })
                } catch (e: Throwable) {
                    Toast.makeText(this@LiveVideoActivity, "Depth error: ${e.message}", Toast.LENGTH_LONG).show()
                } finally {
                    pb.visibility = View.GONE
                }
            }
        } else {
            startActivity(Intent(this, MaskEditorActivity::class.java).apply {
                putExtra("target", maskTarget)
            })
        }
    }

    private fun updateDualHint(dualOn: Boolean) {
        tvDualHint.text = if (dualOn) {
            "ON: Plays different looping videos on Lockscreen and Homescreen."
        } else {
            "OFF: Plays your Lock Video continuously on both screens."
        }
    }

    private fun refreshCardsAndPreview() {
        val lockFile = File(filesDir, "bg_video.mp4")
        val homeFile = File(filesDir, "home_video.mp4")
        val isVideoActive = getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE).getBoolean("use_video_bg", false)
        tvLiveModeBadge.text = if (isVideoActive) "Active • v5.3" else "Spatial3D v5.3"

        lifecycleScope.launch {
            val lockInfo = withContext(Dispatchers.IO) { extractVideoThumbAndMeta(lockFile) }
            val homeInfo = withContext(Dispatchers.IO) { extractVideoThumbAndMeta(homeFile) }

            val lockReady = lockInfo != null
            if (lockInfo != null) {
                ivLockThumb.setImageBitmap(lockInfo.first)
                lockEmptyHint.visibility = View.GONE
                btnClearLock.visibility = View.VISIBLE
                tvLockMeta.text = "▶ ${lockInfo.second}"
                tvLockMeta.visibility = View.VISIBLE
            } else {
                ivLockThumb.setImageDrawable(null)
                lockEmptyHint.visibility = View.VISIBLE
                btnClearLock.visibility = View.GONE
                tvLockMeta.visibility = View.GONE
            }
            btnCropLock.alpha = if (lockReady) 1f else 0.45f
            btnMaskLock.alpha = if (lockReady) 1f else 0.45f

            val homeReady = homeInfo != null
            if (homeInfo != null) {
                ivHomeThumb.setImageBitmap(homeInfo.first)
                homeEmptyHint.visibility = View.GONE
                btnClearHome.visibility = View.VISIBLE
            } else {
                ivHomeThumb.setImageDrawable(null)
                homeEmptyHint.visibility = View.VISIBLE
                btnClearHome.visibility = View.GONE
            }
            btnCropHome.alpha = if (homeReady) 1f else 0.45f
            btnMaskHome.alpha = if (homeReady) 1f else 0.45f

            startLiveCardPreview()
        }
    }

    private fun extractVideoThumbAndMeta(file: File): Pair<Bitmap, String>? {
        if (!file.exists() || file.length() < 1024L) return null
        val mmr = MediaMetadataRetriever()
        return try {
            mmr.setDataSource(file.absolutePath)
            val frame = mmr.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: return null
            val durMs = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val secs = (durMs / 1000L).coerceAtLeast(1L)
            Pair(frame, "${secs}s")
        } catch (_: Throwable) {
            null
        } finally {
            try { mmr.release() } catch (_: Throwable) {}
        }
    }

    private fun startLiveCardPreview() {
        releasePreviewPlayer()
        val lockFile = File(filesDir, "bg_video.mp4")
        val homeFile = File(filesDir, "home_video.mp4")

        val chosenTarget = when {
            activePreviewTarget == "home" && homeFile.exists() -> "home"
            lockFile.exists() -> "lock"
            homeFile.exists() -> "home"
            else -> {
                tvLockSurface.visibility = View.GONE
                tvHomeSurface.visibility = View.GONE
                return
            }
        }
        val videoFile = if (chosenTarget == "home") homeFile else lockFile
        val targetView = if (chosenTarget == "home") tvHomeSurface else tvLockSurface
        val otherView = if (chosenTarget == "home") tvLockSurface else tvHomeSurface

        otherView.visibility = View.GONE
        targetView.visibility = View.VISIBLE

        fun bindAndPlay(st: SurfaceTexture) {
            releasePreviewPlayer()
            try {
                val s = Surface(st)
                previewSurface = s
                previewPlayer = MediaPlayer().apply {
                    setDataSource(videoFile.absolutePath)
                    setSurface(s)
                    isLooping = true
                    setVolume(0f, 0f)
                    setOnVideoSizeChangedListener { _, vw, vh ->
                        val vCrop = VideoCropConfig.load(this@LiveVideoActivity, chosenTarget)
                        vCrop.applyToTextureView(targetView, vw, vh)
                    }
                    setOnPreparedListener { mp -> mp.start() }
                    prepareAsync()
                }
            } catch (_: Throwable) {
                targetView.visibility = View.GONE
            }
        }

        if (targetView.isAvailable && targetView.surfaceTexture != null) {
            bindAndPlay(targetView.surfaceTexture!!)
        } else {
            targetView.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                    bindAndPlay(surface)
                }
                override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {}
                override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                    releasePreviewPlayer()
                    return true
                }
                override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}
            }
        }
    }

    private fun releasePreviewPlayer() {
        try { previewPlayer?.stop() } catch (_: Throwable) {}
        try { previewPlayer?.release() } catch (_: Throwable) {}
        previewPlayer = null
        try { previewSurface?.release() } catch (_: Throwable) {}
        previewSurface = null
    }

    private fun applyLiveVideoWallpaper() {
        val lockExists = File(filesDir, "bg_video.mp4").exists()
        val homeExists = File(filesDir, "home_video.mp4").exists()
        if (!lockExists && !homeExists) {
            Toast.makeText(this, "Pick at least one Lock or Home video first!", Toast.LENGTH_SHORT).show()
            return
        }
        getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE).edit()
            .putBoolean("use_video_bg", true)
            .putBoolean("prevent_video_pause", switchPreventPause.isChecked)
            .putBoolean("preserve_egl_context", switchPreserveEgl.isChecked)
            .putBoolean("use_separate_home_video", switchDualLive.isChecked)
            .putBoolean("depth_effect_enabled", switchDepthEffect.isChecked)
            .putBoolean("dynamic_video_tracking", switchDynamicTracking.isChecked)
            .apply()

        val needLockMask = switchDepthEffect.isChecked && lockExists && (!File(filesDir, "lock_video_depth.png").exists() || (switchDynamicTracking.isChecked && !File(filesDir, "lock_video_frames/meta.txt").exists()))
        val needHomeMask = switchDepthEffect.isChecked && homeExists && (!File(filesDir, "home_video_depth.png").exists() || (switchDynamicTracking.isChecked && !File(filesDir, "home_video_frames/meta.txt").exists()))
        if (needLockMask || needHomeMask) {
            lockProgress.visibility = View.VISIBLE
            lifecycleScope.launch {
                try {
                    if (needLockMask) DepthGenerator.generateVideoDepthMask(this@LiveVideoActivity, File(filesDir, "bg_video.mp4"), "lock")
                    if (needHomeMask) DepthGenerator.generateVideoDepthMask(this@LiveVideoActivity, File(filesDir, "home_video.mp4"), "home")
                } catch (_: Throwable) {} finally {
                    lockProgress.visibility = View.GONE
                    launchWallpaperChooser()
                }
            }
            return
        }
        launchWallpaperChooser()
    }

    private fun launchWallpaperChooser() {
        try {
            val intent = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).apply {
                putExtra(
                    WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                    ComponentName(this@LiveVideoActivity, SpatialWallpaperService::class.java)
                )
            }
            startActivity(intent)
        } catch (_: Exception) {
            try { startActivity(Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER)) } catch (_: Exception) {}
        }
    }
}
