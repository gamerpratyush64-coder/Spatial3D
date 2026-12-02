package com.boss.spatial3d

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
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
    private lateinit var tvLiveAodSub: TextView
    private lateinit var switchPreventPause: SwitchMaterial
    private lateinit var switchPreserveEgl: SwitchMaterial
    private lateinit var switchDualLive: SwitchMaterial
    private lateinit var switchDepthEffect: SwitchMaterial
    private lateinit var switchDynamicTracking: SwitchMaterial
    private lateinit var tvDualHint: TextView
    private lateinit var tvVideoFpsValue: TextView
    private lateinit var tvVideoFpsHint: TextView
    private lateinit var seekVideoFps: SeekBar
    private lateinit var switchBatterySaverDetect: SwitchMaterial
    private lateinit var switchLiveShowClock: SwitchMaterial
    private lateinit var liveRecentsEmpty: TextView
    private lateinit var liveRecentsContainer: LinearLayout

    private var deviceMaxHz = 60
    private var fpsOptions = intArrayOf(15, 24, 30, 45, 60)
    private var pendingTarget = "lock"
    private var previewPlayer: MediaPlayer? = null
    private var previewSurface: Surface? = null
    private var activePreviewTarget = "lock"

    private val pickVideo = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            val target = pendingTarget
            val pb = if (target == "home") homeProgress else lockProgress
            // CRITICAL CRASH FIX: Release active preview MediaPlayer BEFORE overwriting the video file!
            releasePreviewPlayer()
            pb.visibility = View.VISIBLE
            lifecycleScope.launch {
                try {
                    val outFile = File(filesDir, if (target == "home") "home_video.mp4" else "bg_video.mp4")
                    withContext(Dispatchers.IO) {
                        val tmpFile = File(filesDir, "${outFile.name}.tmp")
                        contentResolver.openInputStream(uri)?.use { input ->
                            java.io.BufferedOutputStream(FileOutputStream(tmpFile), 65536).use { output ->
                                input.copyTo(output, 65536)
                                output.flush()
                            }
                        } ?: throw IllegalStateException("Could not open selected video")
                        if (!tmpFile.renameTo(outFile)) {
                            tmpFile.copyTo(outFile, overwrite = true)
                            tmpFile.delete()
                        }
                        val otherFile = File(filesDir, if (target == "home") "bg_video.mp4" else "home_video.mp4")
                        if (!otherFile.exists() && outFile.exists()) {
                            outFile.copyTo(otherFile, overwrite = true)
                        }
                    }

                    val sp = getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
                    val liveDepthOn = sp.getBoolean("live_depth_effect_enabled", false)
                    val trackOn = sp.getBoolean("dynamic_video_tracking", true)

                    // Only generate full-resolution hero mask + 0.25s tracking if Experimental 3D Depth Effect is ON!
                    if (liveDepthOn) {
                        DepthGenerator.generateVideoHeroMaskFast(this@LiveVideoActivity, outFile, target)
                        val otherPfx = if (target == "home") "lock_video_" else "home_video_"
                        val curPfx = if (target == "home") "home_video_" else "lock_video_"
                        if (!File(filesDir, "${otherPfx}depth.png").exists() && File(filesDir, "${curPfx}depth.png").exists()) {
                            withContext(Dispatchers.IO) {
                                File(filesDir, "${curPfx}photo.png").copyTo(File(filesDir, "${otherPfx}photo.png"), overwrite = true)
                                File(filesDir, "${curPfx}depth.png").copyTo(File(filesDir, "${otherPfx}depth.png"), overwrite = true)
                            }
                        }
                        if (trackOn) {
                            val appCtx = applicationContext
                            kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
                                try {
                                    DepthGenerator.generateVideoDepthMask(appCtx, outFile, target, skipHero = true)
                                    if (target == "lock" && !File(appCtx.filesDir, "home_video_frames/meta.txt").exists()) {
                                        DepthGenerator.copyVideoDepthSequence(appCtx, "lock", "home")
                                    }
                                } catch (_: Throwable) {}
                            }
                        }
                    }

                    val ed = sp.edit()
                    if (target == "home") ed.putBoolean("use_separate_home_video", true)
                    ed.apply()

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
        tvLiveAodSub = findViewById(R.id.tvLiveAodSub)
        switchPreventPause = findViewById(R.id.switchPreventVideoPause)
        switchPreserveEgl = findViewById(R.id.switchPreserveEgl)
        switchDualLive = findViewById(R.id.switchDualLiveVideo)
        switchDepthEffect = findViewById(R.id.switchLiveDepthEffect)
        switchDynamicTracking = findViewById(R.id.switchDynamicVideoTracking)
        tvDualHint = findViewById(R.id.tvDualVideoHint)
        tvVideoFpsValue = findViewById(R.id.tvVideoFpsValue)
        tvVideoFpsHint = findViewById(R.id.tvVideoFpsHint)
        seekVideoFps = findViewById(R.id.seekVideoFps)
        switchBatterySaverDetect = findViewById(R.id.switchBatterySaverDetect)
        switchLiveShowClock = findViewById(R.id.switchLiveShowClock)
        liveRecentsEmpty = findViewById(R.id.liveRecentsEmpty)
        liveRecentsContainer = findViewById(R.id.liveRecentsContainer)

        deviceMaxHz = AppThemeConfig.getDeviceMaxRefreshRate(this)
        fpsOptions = AppThemeConfig.getVideoFpsOptions(this)
        seekVideoFps.max = fpsOptions.lastIndex
        tvVideoFpsHint.text = "Display max: ${deviceMaxHz}Hz • Steps: ${fpsOptions.joinToString(" / ")} FPS (lower saves battery)"

        // Top Bar & Equal Mode Switcher
        findViewById<MaterialCardView>(R.id.btnLiveSettingsTag).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        findViewById<MaterialButton>(R.id.btnLiveTabStatic).setOnClickListener {
            startActivity(Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            })
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }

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
            } else launchLockPicker.onClick(it)
        }
        findViewById<MaterialCardView>(R.id.cardHomeVideo).setOnClickListener {
            if (File(filesDir, "home_video.mp4").exists()) {
                activePreviewTarget = "home"
                startLiveCardPreview()
            } else launchHomePicker.onClick(it)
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

        // Separate Live Clock & Text Studio (is_live = true -> NEVER affects Static Clock/Text!)
        findViewById<TextView>(R.id.btnLiveHomeTextPill).setOnClickListener {
            startActivity(Intent(this, ClockStudioActivity::class.java).apply {
                putExtra("target", "home")
                putExtra("is_live", true)
            })
        }
        findViewById<MaterialCardView>(R.id.cardLiveClockStudio).setOnClickListener {
            startActivity(Intent(this, ClockStudioActivity::class.java).apply {
                putExtra("target", "lock")
                putExtra("is_live", true)
            })
        }

        // Separate Live Always-On Display (NEVER affects Static AOD!)
        findViewById<MaterialCardView>(R.id.cardLiveAodStudio).setOnClickListener {
            showLiveAodDialog()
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
        switchDepthEffect.isChecked = prefs.getBoolean("live_depth_effect_enabled", false)
        switchDynamicTracking.isChecked = prefs.getBoolean("dynamic_video_tracking", true)
        switchBatterySaverDetect.isChecked = prefs.getBoolean("video_battery_saver_detect", false)
        switchLiveShowClock.isChecked = ClockConfig.load(this, true).enabled

        val savedFps = AppThemeConfig.getSavedVideoTargetFps(this)
        val fpsIdx = fpsOptions.indexOfFirst { it >= savedFps }.let { if (it < 0) fpsOptions.lastIndex else it }
        seekVideoFps.progress = fpsIdx
        tvVideoFpsValue.text = formatFpsLabel(fpsOptions[fpsIdx])
        seekVideoFps.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                val fps = fpsOptions[p.coerceIn(0, fpsOptions.lastIndex)]
                tvVideoFpsValue.text = formatFpsLabel(fps)
                prefs.edit().putInt("video_target_fps", fps).apply()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        updateDualHint(switchDualLive.isChecked)

        switchPreventPause.setOnCheckedChangeListener { _, checked -> prefs.edit().putBoolean("prevent_video_pause", checked).apply() }
        switchPreserveEgl.setOnCheckedChangeListener { _, checked -> prefs.edit().putBoolean("preserve_egl_context", checked).apply() }
        switchDualLive.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean("use_separate_home_video", checked).apply()
            updateDualHint(checked)
        }
        switchDepthEffect.setOnCheckedChangeListener { _, checked -> prefs.edit().putBoolean("live_depth_effect_enabled", checked).apply() }
        switchDynamicTracking.setOnCheckedChangeListener { _, checked -> prefs.edit().putBoolean("dynamic_video_tracking", checked).apply() }
        switchBatterySaverDetect.setOnCheckedChangeListener { _, checked -> prefs.edit().putBoolean("video_battery_saver_detect", checked).apply() }
        switchLiveShowClock.setOnCheckedChangeListener { _, checked ->
            val liveCfg = ClockConfig.load(this, true).copy(enabled = checked)
            ClockConfig.save(this, liveCfg, true)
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

        findViewById<MaterialButton>(R.id.btnSaveLivePackage).setOnClickListener {
            lockProgress.visibility = View.VISIBLE
            lifecycleScope.launch {
                try {
                    val savedId = DepthGenerator.saveCurrentLiveVideoPackage(this@LiveVideoActivity)
                    if (savedId != null) {
                        refreshLiveRecents()
                        Toast.makeText(this@LiveVideoActivity, "Saved to Recent Live Packages!", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this@LiveVideoActivity, "Pick a Lock or Home video first", Toast.LENGTH_SHORT).show()
                    }
                } catch (e: Throwable) {
                    Toast.makeText(this@LiveVideoActivity, "Save error: ${e.message}", Toast.LENGTH_LONG).show()
                } finally {
                    lockProgress.visibility = View.GONE
                }
            }
        }

        findViewById<MaterialButton>(R.id.btnLiveAiModelPicker).setOnClickListener {
            showLiveAiModelPopup()
        }
        findViewById<MaterialButton>(R.id.btnApplyLiveVideo).setOnClickListener { applyLiveVideoWallpaper() }
        UiAnimator.animateScreenEntrance(this)
        findViewById<View>(android.R.id.content)?.let { UiAnimator.attachSpringPress(it) }
    }

    private fun showLiveAiModelPopup() {
        val pal = AppThemeConfig.getPalette(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(14))
        }
        root.addView(TextView(this).apply {
            text = "LIVE VIDEO AI SEGMENTATION"
            textSize = 11f
            letterSpacing = 0.08f
            setTextColor(pal.accent)
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(dp(4), 0, 0, dp(4))
        })
        root.addView(TextView(this).apply {
            text = "Select Active AI Model (1 at a time)"
            textSize = 17.5f
            setTextColor(Color.WHITE)
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(dp(4), 0, 0, dp(12))
        })
        var dlgRef: AlertDialog? = null
        val selector = AppThemeConfig.buildThreeAiModelSelectorView(
            context = this,
            onNeedDownloadAiPlus = {
                dlgRef?.dismiss()
                startActivity(Intent(this, SettingsActivity::class.java))
            },
            onChanged = { model ->
                val lbl = AppThemeConfig.getAiModelLabel(model)
                findViewById<MaterialButton>(R.id.btnLiveAiModelPicker).text = "AI Model: $lbl"
                Toast.makeText(this, "Switched to $lbl — tap Re-Track to rebuild video depth", Toast.LENGTH_SHORT).show()
            }
        )
        root.addView(selector)
        val dlg = AppThemeConfig.stylePopupDialog(
            this,
            AlertDialog.Builder(this).setView(root).setPositiveButton("Done", null).create()
        )
        dlgRef = dlg
        dlg.show()
    }

    override fun onResume() {
        super.onResume()
        AppThemeConfig.applyToActivity(this)
        styleThemeAccents()
        val prefs = getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
        switchDepthEffect.isChecked = prefs.getBoolean("live_depth_effect_enabled", false)
        switchLiveShowClock.isChecked = ClockConfig.load(this, true).enabled
        tvLiveAodSub.text = AodConfig.summary(this, true)
        findViewById<MaterialButton>(R.id.btnLiveAiModelPicker).text = "AI Model: ${AppThemeConfig.getAiModelLabel(AppThemeConfig.getActiveAiModel(this))}"
        refreshCardsAndPreview()
        refreshLiveRecents()
    }

    private fun styleThemeAccents() {
        val pal = AppThemeConfig.getPalette(this)
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        val thumbColors = ColorStateList(states, intArrayOf(pal.accent, Color.parseColor("#938F99")))
        val trackColors = ColorStateList(states, intArrayOf(pal.container, Color.parseColor("#35343C")))

        listOf(
            switchPreventPause, switchPreserveEgl, switchDualLive,
            switchDepthEffect, switchDynamicTracking, switchBatterySaverDetect, switchLiveShowClock
        ).forEach { sw ->
            sw.thumbTintList = thumbColors
            sw.trackTintList = trackColors
        }

        listOf(
            R.id.tvHeaderVideoSlots, R.id.tvHeaderLiveStudio,
            R.id.tvHeaderEngineFixes, R.id.tvHeaderAiVisuals, R.id.tvHeaderLiveRecents
        ).forEach { id ->
            findViewById<TextView>(id).setTextColor(pal.accent)
        }
        findViewById<ImageView>(R.id.ivDepthLayerIcon).imageTintList = ColorStateList.valueOf(pal.accent)
        findViewById<ImageView>(R.id.ivMotionTrackIcon).imageTintList = ColorStateList.valueOf(pal.accent)
        findViewById<ImageView>(R.id.ivLiveClockToggleIcon).imageTintList = ColorStateList.valueOf(pal.accent)
        findViewById<MaterialButton>(R.id.btnRetrackVideoMotion).setTextColor(pal.accent)
        findViewById<MaterialButton>(R.id.btnSaveLivePackage).iconTint = ColorStateList.valueOf(pal.accent)
        tvVideoFpsValue.setTextColor(pal.accent)
        seekVideoFps.progressTintList = ColorStateList.valueOf(pal.accent)
        seekVideoFps.thumbTintList = ColorStateList.valueOf(pal.onContainer)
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

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun formatFpsLabel(fps: Int): String = when {
        fps >= deviceMaxHz -> "$fps FPS • Display Max"
        fps <= 15 -> "$fps FPS • Ultra Saver"
        fps <= 24 -> "$fps FPS • Cinema Saver"
        fps <= 30 -> "$fps FPS • Balanced"
        fps <= 45 -> "$fps FPS • Smooth"
        fps <= 60 -> "$fps FPS • Standard"
        fps <= 90 -> "$fps FPS • High"
        else -> "$fps FPS • Ultra"
    }

    private fun showLiveAodDialog() {
        var cfg = AodConfig.load(this, true)
        val aodPal = AppThemeConfig.getPalette(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(8))
        }

        val swEnable = SwitchMaterial(this).apply {
            text = "Enable Live Video Always-On Display"
            setTextColor(Color.WHITE)
            isChecked = cfg.enabled
            setOnCheckedChangeListener { _, checked -> cfg = cfg.copy(enabled = checked) }
        }
        root.addView(swEnable)

        root.addView(TextView(this).apply {
            text = "Live AOD Style"
            textSize = 12f; setTextColor(Color.parseColor("#A0ABC0")); setPadding(0, dp(10), 0, dp(6))
        })
        val modeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val btnClockOnly = MaterialButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginEnd = dp(6) }
            text = "Clock Only"; textSize = 11f; cornerRadius = dp(12)
        }
        val btnFullScreen = MaterialButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f)
            text = "Full-Screen AOD"; textSize = 11f; cornerRadius = dp(12)
        }
        modeRow.addView(btnClockOnly); modeRow.addView(btnFullScreen)
        root.addView(modeRow)

        root.addView(TextView(this).apply {
            text = "Display Panel Compatibility"
            textSize = 12f; setTextColor(Color.parseColor("#A0ABC0")); setPadding(0, dp(12), 0, dp(6))
        })
        val panelRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val btnOled = MaterialButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginEnd = dp(6) }
            text = "OLED (Pixel Shift)"; textSize = 11f; cornerRadius = dp(12)
        }
        val btnLcd = MaterialButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f)
            text = "LCD (Low Dim)"; textSize = 11f; cornerRadius = dp(12)
        }
        panelRow.addView(btnOled); panelRow.addView(btnLcd)
        root.addView(panelRow)

        val brightRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(12), 0, dp(4))
        }
        val tvBrightVal = TextView(this).apply {
            text = "${cfg.brightnessPct}%"; textSize = 12f; setTextColor(aodPal.accent)
        }
        brightRow.addView(TextView(this).apply {
            text = "AOD Brightness (LCD uses ultra-low range)"
            textSize = 11f; setTextColor(Color.parseColor("#A0ABC0"))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        brightRow.addView(tvBrightVal)
        root.addView(brightRow)

        val seekBright = SeekBar(this).apply {
            max = 99
            progress = (cfg.brightnessPct - 1).coerceIn(0, 99)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    val pct = p + 1
                    tvBrightVal.text = "$pct%"
                    cfg = cfg.copy(brightnessPct = pct)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        root.addView(seekBright)

        root.addView(TextView(this).apply {
            text = "Auto-Off Timer"
            textSize = 12f; setTextColor(Color.parseColor("#A0ABC0")); setPadding(0, dp(10), 0, dp(6))
        })
        val timeoutRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val timeoutOpts = listOf(Pair("30s", 30), Pair("60s", 60), Pair("2m", 120), Pair("Always", 0))
        val timeoutBtns = mutableListOf<Pair<MaterialButton, Int>>()
        timeoutOpts.forEachIndexed { i, (lbl, sec) ->
            val b = MaterialButton(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f).apply { if (i < 3) marginEnd = dp(5) }
                text = lbl; textSize = 11f; cornerRadius = dp(10); setPadding(0, 0, 0, 0)
            }
            timeoutRow.addView(b)
            timeoutBtns.add(Pair(b, sec))
        }
        root.addView(timeoutRow)

        AppThemeConfig.applyToViewTree(this, root)

        fun syncButtons() {
            val active = ColorStateList.valueOf(aodPal.accent)
            val off = ColorStateList.valueOf(Color.parseColor("#23242C"))
            val onTxt = aodPal.onAccent
            val offTxt = Color.parseColor("#E6E1E5")
            btnClockOnly.backgroundTintList = if (!cfg.fullScreen) active else off
            btnClockOnly.setTextColor(if (!cfg.fullScreen) onTxt else offTxt)
            btnFullScreen.backgroundTintList = if (cfg.fullScreen) active else off
            btnFullScreen.setTextColor(if (cfg.fullScreen) onTxt else offTxt)
            btnOled.backgroundTintList = if (cfg.panelMode == 0) active else off
            btnOled.setTextColor(if (cfg.panelMode == 0) onTxt else offTxt)
            btnLcd.backgroundTintList = if (cfg.panelMode == 1) active else off
            btnLcd.setTextColor(if (cfg.panelMode == 1) onTxt else offTxt)
            timeoutBtns.forEach { (b, sec) ->
                val sel = cfg.timeoutSec == sec
                b.backgroundTintList = if (sel) active else off
                b.setTextColor(if (sel) onTxt else offTxt)
            }
        }

        btnClockOnly.setOnClickListener { cfg = cfg.copy(fullScreen = false); syncButtons() }
        btnFullScreen.setOnClickListener { cfg = cfg.copy(fullScreen = true); syncButtons() }
        btnOled.setOnClickListener { cfg = cfg.copy(panelMode = 0); syncButtons() }
        btnLcd.setOnClickListener {
            cfg = cfg.copy(panelMode = 1, brightnessPct = cfg.brightnessPct.coerceAtMost(15))
            seekBright.progress = (cfg.brightnessPct - 1).coerceIn(0, 99)
            tvBrightVal.text = "${cfg.brightnessPct}%"
            syncButtons()
        }
        timeoutBtns.forEach { (b, sec) -> b.setOnClickListener { cfg = cfg.copy(timeoutSec = sec); syncButtons() } }
        syncButtons()

        AppThemeConfig.stylePopupDialog(
            this,
            AlertDialog.Builder(this)
                .setTitle("Live Always-On Display")
                .setView(root)
                .setPositiveButton("Save Live AOD") { _, _ ->
                    AodConfig.save(this, cfg, true)
                    tvLiveAodSub.text = AodConfig.summary(this, true)
                    val isVideoActive = getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE).getBoolean("use_video_bg", false)
                    if (isVideoActive) applyLiveAodServiceState(cfg)
                    else Toast.makeText(this, "Live AOD saved (activates when Live Video is applied)", Toast.LENGTH_SHORT).show()
                }
                .setNeutralButton("Preview Now") { _, _ ->
                    AodConfig.save(this, cfg, true)
                    tvLiveAodSub.text = AodConfig.summary(this, true)
                    startActivity(Intent(this, AodActivity::class.java).apply { putExtra("is_live", true) })
                }
                .setNegativeButton("Cancel", null)
                .create()
        ).show()
    }

    private fun applyLiveAodServiceState(cfg: AodConfig) {
        val svcIntent = Intent(this, AodService::class.java)
        if (cfg.enabled) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Grant 'Display over other apps' so Live AOD opens on screen off", Toast.LENGTH_LONG).show()
                try { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) } catch (_: Exception) {}
            }
            try {
                ContextCompat.startForegroundService(this, svcIntent)
                Toast.makeText(this, "Live AOD Enabled (${AodConfig.summary(this, true)})", Toast.LENGTH_SHORT).show()
            } catch (_: Exception) {}
        } else {
            try { stopService(svcIntent) } catch (_: Exception) {}
        }
    }

    private fun refreshLiveRecents() {
        val items = DepthGenerator.listLiveVideoPackages(this)
        val activeId = getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE).getString("active_live_pkg_id", null)
        val pal = AppThemeConfig.getPalette(this)
        liveRecentsContainer.removeAllViews()
        liveRecentsEmpty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE

        for (item in items) {
            val isActive = item.id == activeId
            val card = MaterialCardView(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(116), dp(172)).apply { marginEnd = dp(10) }
                radius = dp(18).toFloat()
                cardElevation = 0f
                strokeWidth = dp(if (isActive) 2 else 1)
                strokeColor = if (isActive) pal.accent else Color.parseColor("#2F313D")
                setCardBackgroundColor(Color.parseColor("#0E0F13"))
            }
            val frame = FrameLayout(this)
            val splitRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
            }
            val lockImg = ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, FrameLayout.LayoutParams.MATCH_PARENT, 1f)
                scaleType = ImageView.ScaleType.CENTER_CROP
                item.lockThumb?.let { setImageBitmap(BitmapFactory.decodeFile(it.absolutePath)) }
            }
            splitRow.addView(lockImg)
            if (item.homeThumb != null) {
                splitRow.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(1), FrameLayout.LayoutParams.MATCH_PARENT)
                    setBackgroundColor(Color.parseColor("#AA000000"))
                })
                splitRow.addView(ImageView(this).apply {
                    layoutParams = LinearLayout.LayoutParams(0, FrameLayout.LayoutParams.MATCH_PARENT, 1f)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    setImageBitmap(BitmapFactory.decodeFile(item.homeThumb.absolutePath))
                })
            }
            frame.addView(splitRow)

            frame.addView(TextView(this).apply {
                text = if (item.isDual) "▶ Dual" else "▶ Single"
                textSize = 10f
                setTextColor(Color.WHITE)
                setBackgroundColor(Color.parseColor("#B80B0D10"))
                setPadding(dp(7), dp(3), dp(7), dp(3))
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    android.view.Gravity.BOTTOM or android.view.Gravity.CENTER_HORIZONTAL
                ).apply { bottomMargin = dp(8) }
            })

            card.addView(frame)
            card.setOnClickListener {
                lockProgress.visibility = View.VISIBLE
                lifecycleScope.launch {
                    val ok = DepthGenerator.applyLiveVideoPackage(this@LiveVideoActivity, item.id)
                    lockProgress.visibility = View.GONE
                    if (ok) {
                        val prefs = getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
                        switchDualLive.isChecked = prefs.getBoolean("use_separate_home_video", true)
                        refreshCardsAndPreview()
                        refreshLiveRecents()
                        Toast.makeText(this@LiveVideoActivity, "Live Video Package loaded!", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            card.setOnLongClickListener {
                AppThemeConfig.stylePopupDialog(
                    this,
                    AlertDialog.Builder(this)
                        .setTitle("Delete Live Package?")
                        .setMessage("Remove this saved Lock + Home live video package?")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Delete") { _, _ ->
                            DepthGenerator.deleteLiveVideoPackage(this, item.id)
                            refreshLiveRecents()
                            Toast.makeText(this, "Live package deleted", Toast.LENGTH_SHORT).show()
                        }
                        .create()
                ).show()
                true
            }
            liveRecentsContainer.addView(card)
        }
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
                    DepthGenerator.generateVideoHeroMaskFast(this@LiveVideoActivity, file, target)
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
        tvLiveModeBadge.text = if (isVideoActive) "Active • v6.0" else "v6.0"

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
            .putBoolean("live_depth_effect_enabled", switchDepthEffect.isChecked)
            .putBoolean("dynamic_video_tracking", switchDynamicTracking.isChecked)
            .apply()

        // Sync Live AOD service state cleanly on Apply!
        applyLiveAodServiceState(AodConfig.load(this, true))

        val needLockHero = switchDepthEffect.isChecked && lockExists && !File(filesDir, "lock_video_depth.png").exists()
        val needHomeHero = switchDepthEffect.isChecked && homeExists && !File(filesDir, "home_video_depth.png").exists()
        if (switchDepthEffect.isChecked && switchDynamicTracking.isChecked) {
            val appCtx = applicationContext
            val needLockSeq = lockExists && !File(filesDir, "lock_video_frames/meta.txt").exists()
            val needHomeSeq = homeExists && !File(filesDir, "home_video_frames/meta.txt").exists()
            if (needLockSeq || needHomeSeq) {
                kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
                    try {
                        if (needLockSeq) DepthGenerator.generateVideoDepthMask(appCtx, File(appCtx.filesDir, "bg_video.mp4"), "lock", skipHero = true)
                        if (needHomeSeq) DepthGenerator.generateVideoDepthMask(appCtx, File(appCtx.filesDir, "home_video.mp4"), "home", skipHero = true)
                    } catch (_: Throwable) {}
                }
            }
        }
        if (needLockHero || needHomeHero) {
            lockProgress.visibility = View.VISIBLE
            lifecycleScope.launch {
                try {
                    if (needLockHero) DepthGenerator.generateVideoHeroMaskFast(this@LiveVideoActivity, File(filesDir, "bg_video.mp4"), "lock")
                    if (needHomeHero) DepthGenerator.generateVideoHeroMaskFast(this@LiveVideoActivity, File(filesDir, "home_video.mp4"), "home")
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
