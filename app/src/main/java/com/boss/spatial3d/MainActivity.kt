package com.boss.spatial3d

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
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
import kotlin.math.abs

class MainActivity : AppCompatActivity() {

    private lateinit var lockPreviewView: MaskEditorView
    private lateinit var homePreviewView: MaskEditorView
    private lateinit var lockEmptyHint: TextView
    private lateinit var homeEmptyHint: TextView
    private lateinit var lockProgress: ProgressBar
    private lateinit var homeProgress: ProgressBar

    private lateinit var tvTransitionSub: TextView
    private lateinit var tvAodSub: TextView
    private lateinit var tvDualModeState: TextView
    private lateinit var recentsEmpty: TextView
    private lateinit var recentsScroll: HorizontalScrollView
    private lateinit var recentsContainer: LinearLayout
    private lateinit var tvIntensityValue: TextView
    private lateinit var intensitySeek: SeekBar
    private lateinit var switchMainDepthEffect: SwitchMaterial
    private lateinit var switchMainShowClock: SwitchMaterial

    private var pendingPickTarget = "lock"

    private val cropPhotoLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) {
            val data = result.data ?: return@registerForActivityResult
            val croppedPath = data.getStringExtra("cropped_path") ?: return@registerForActivityResult
            val target = data.getStringExtra("target") ?: pendingPickTarget
            val croppedFile = File(croppedPath)
            if (!croppedFile.exists()) return@registerForActivityResult

            val prog = if (target == "home") homeProgress else lockProgress
            prog.visibility = View.VISIBLE
            lifecycleScope.launch {
                try {
                    val (photo, mask, usedFallback) = DepthGenerator.processAndSaveFromFile(this@MainActivity, croppedFile, target)
                    croppedFile.delete()
                    val ed = getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE).edit()
                        .putBoolean("use_video_bg", false)
                    if (target == "home") ed.putBoolean("use_separate_home", true)
                    ed.apply()

                    if (target == "home") {
                        homePreviewView.setImageAndMask(photo, mask)
                        homePreviewView.clockPreviewConfig = ClockConfig().copy(enabled = false, customText = "")
                        homeEmptyHint.visibility = View.GONE
                    } else {
                        lockPreviewView.setImageAndMask(photo, mask)
                        lockPreviewView.clockPreviewConfig = ClockConfig.load(this@MainActivity)
                        lockEmptyHint.visibility = View.GONE
                    }

                    loadBothPreviews()
                    updateDualModeBadge()
                    refreshRecents()

                    val label = if (target == "home") "Homescreen" else "Lockscreen"
                    val msg = if (usedFallback) {
                        "$label ready! (AI model downloading — use Magic Mask to refine if needed)"
                    } else {
                        "$label 3D Depth Ready!"
                    }
                    Toast.makeText(this@MainActivity, msg, Toast.LENGTH_LONG).show()
                } catch (e: Throwable) {
                    Toast.makeText(this@MainActivity, "Setup Error: ${e.message}", Toast.LENGTH_LONG).show()
                } finally {
                    prog.visibility = View.GONE
                }
            }
        }
    }

    private val pickPhoto = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            val intent = Intent(this, WallpaperCropActivity::class.java).apply {
                putExtra("image_uri", uri.toString())
                putExtra("target", pendingPickTarget)
            }
            cropPhotoLauncher.launch(intent)
        }
    }

    private val pickVideo = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            lockProgress.visibility = View.VISIBLE
            lifecycleScope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        val outFile = File(filesDir, "bg_video.mp4")
                        contentResolver.openInputStream(uri)?.use { input ->
                            FileOutputStream(outFile).use { output -> input.copyTo(output) }
                        } ?: throw IllegalStateException("Could not open video")
                    }
                    getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
                        .edit().putBoolean("use_video_bg", true).apply()
                    Toast.makeText(this@MainActivity, "Live Video Wallpaper Ready! Tap Apply 3D.", Toast.LENGTH_LONG).show()
                } catch (e: Exception) {
                    Toast.makeText(this@MainActivity, "Video Error: ${e.message}", Toast.LENGTH_LONG).show()
                } finally {
                    lockProgress.visibility = View.GONE
                }
            }
        }
    }

    private val pickTransitionJson = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                val spec = TransitionConfig.importJson(this, uri)
                val cfg = TransitionConfig(
                    mode = spec.baseMode,
                    durationMs = spec.durationMs,
                    customId = spec.id,
                    zoomAmount = spec.zoomAmount,
                    slideX = spec.slideX,
                    slideY = spec.slideY,
                    blurStrength = spec.blurStrength
                )
                TransitionConfig.save(this, cfg)
                updateTransitionBadge()
                Toast.makeText(this, "Imported transition: ${spec.name}", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this, "Invalid transition JSON: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        UiAnimator.playAppLaunchAnimationIfNeeded(this)

        lockPreviewView = findViewById(R.id.lockPreviewView)
        homePreviewView = findViewById(R.id.homePreviewView)
        lockEmptyHint = findViewById(R.id.lockEmptyHint)
        homeEmptyHint = findViewById(R.id.homeEmptyHint)
        lockProgress = findViewById(R.id.lockProgress)
        homeProgress = findViewById(R.id.homeProgress)

        tvTransitionSub = findViewById(R.id.tvTransitionSub)
        tvAodSub = findViewById(R.id.tvAodSub)
        tvDualModeState = findViewById(R.id.tvDualModeState)
        recentsEmpty = findViewById(R.id.recentsEmpty)
        recentsScroll = findViewById(R.id.recentsScroll)
        recentsContainer = findViewById(R.id.recentsContainer)
        tvIntensityValue = findViewById(R.id.tvIntensityValue)
        intensitySeek = findViewById(R.id.intensitySeek)
        switchMainDepthEffect = findViewById(R.id.switchMainDepthEffect)
        switchMainShowClock = findViewById(R.id.switchMainShowClock)

        val prefs = getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
        switchMainDepthEffect.isChecked = prefs.getBoolean("depth_effect_enabled", true)
        switchMainDepthEffect.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean("depth_effect_enabled", checked).apply()
        }
        switchMainShowClock.isChecked = prefs.getBoolean("clock_enabled", true)
        switchMainShowClock.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean("clock_enabled", checked).apply()
            loadBothPreviews()
        }
        val savedProgress = prefs.getInt("intensity_progress", 45)
        intensitySeek.progress = savedProgress
        tvIntensityValue.text = "$savedProgress%"

        intensitySeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                tvIntensityValue.text = "$progress%"
                val intensity = 0.01f + (progress / 100f) * 0.06f
                val zoom = 1.02f + (progress / 100f) * 0.07f
                prefs.edit()
                    .putInt("intensity_progress", progress)
                    .putFloat("intensity", intensity)
                    .putFloat("zoom", zoom)
                    .apply()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        lockPreviewView.onClockTapped = { openClockStudio() }
        findViewById<TextView>(R.id.btnPickLockPill).setOnClickListener {
            pendingPickTarget = "lock"
            pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
        lockEmptyHint.setOnClickListener {
            pendingPickTarget = "lock"
            pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }

        homePreviewView.onClockTapped = {
            pendingPickTarget = "home"
            pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
        findViewById<TextView>(R.id.btnPickHomePill).setOnClickListener {
            pendingPickTarget = "home"
            pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
        homeEmptyHint.setOnClickListener {
            pendingPickTarget = "home"
            pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }

        findViewById<MaterialCardView>(R.id.btnSettingsTag).setOnClickListener { startActivity(Intent(this, SettingsActivity::class.java)) }
        findViewById<TextView>(R.id.btnHomeTextPill).setOnClickListener { openHomeTextStudio() }
        findViewById<TextView>(R.id.btnRotateLockPill).setOnClickListener { rotateWallpaper90("lock") }
        findViewById<TextView>(R.id.btnRotateHomePill).setOnClickListener { rotateWallpaper90("home") }
        findViewById<MaterialCardView>(R.id.btnInfoTag).setOnClickListener { showChangelogDialog() }
        findViewById<MaterialCardView>(R.id.cardClockStudio).setOnClickListener { openClockStudio() }
        findViewById<MaterialCardView>(R.id.cardFixMask).setOnClickListener { showMagicMaskChooser() }
        findViewById<MaterialCardView>(R.id.cardTransition).setOnClickListener { showTransitionDialog() }
        findViewById<MaterialCardView>(R.id.cardAodStudio).setOnClickListener { showAodDialog() }
        findViewById<MaterialButton>(R.id.btnApply3D).setOnClickListener { applyLiveWallpaper() }

        findViewById<MaterialButton>(R.id.btnModeTabLive).setOnClickListener {
            startActivity(Intent(this, LiveVideoActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            })
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
        findViewById<MaterialCardView>(R.id.tileDualMode).setOnClickListener {
            val current = prefs.getBoolean("use_separate_home", true)
            prefs.edit().putBoolean("use_separate_home", !current).apply()
            updateDualModeBadge()
            Toast.makeText(this, if (!current) "Separate Lock & Home ON" else "Same Wallpaper for Both", Toast.LENGTH_SHORT).show()
        }
        findViewById<MaterialCardView>(R.id.tileSaveTheme).setOnClickListener {
            if (!DepthGenerator.hasAnyWallpaper(this)) {
                Toast.makeText(this, "Pick at least one wallpaper first!", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            lifecycleScope.launch {
                val id = DepthGenerator.saveCurrentAsThemePackage(this@MainActivity)
                prefs.edit().putString("active_theme_id", id).apply()
                refreshRecents()
                Toast.makeText(this@MainActivity, "Saved Lock + Home as Theme Package!", Toast.LENGTH_SHORT).show()
            }
        }

        recentsScroll.viewTreeObserver.addOnScrollChangedListener { updateCarouselScale() }

        DepthGenerator.ensureAiModelInstalled(this)
        updateDualModeBadge()
        updateTransitionBadge()
        updateAodBadge()
        loadBothPreviews()
        refreshRecents()
        UiAnimator.animateScreenEntrance(this)
        findViewById<View>(android.R.id.content)?.let { UiAnimator.attachSpringPress(it) }
    }

    override fun onResume() {
        super.onResume()
        AppThemeConfig.applyToActivity(this)
        LockOverlayService.sync(this)
        if (::switchMainDepthEffect.isInitialized) {
            val sp = getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
            switchMainDepthEffect.isChecked = sp.getBoolean("depth_effect_enabled", true)
            switchMainShowClock.isChecked = sp.getBoolean("clock_enabled", true)
        }
        loadBothPreviews()
        updateDualModeBadge()
        updateTransitionBadge()
        updateAodBadge()
    }


    private fun showChangelogDialog() {
        val scroll = android.widget.ScrollView(this)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(14))
        }

        val infoText = TextView(this).apply {
            text = """
                Spatial3D • Version 6.0 (V6)
                Developer: dev.pr@tyush.404
                Engine: OpenGL ES 2.0 + 3-Model AI Engine (Native v1 / Native v2 Experimental / AI Plus)

                ━━ v6.0 (Current) ━━
                • Fixed Magic Mask Save crash (atomic buffered writes, zero-OOM dimension peek, safe inpaint fallback) & Live Video selection crash (safe preview MediaPlayer release + atomic video copy) with ZERO resolution drop
                • Fixed Live Video 3D Depth Effect (true foreground/background 3D parallax + drop shadow + 0.25s moving object tracking), listed as Experimental and OFF by default
                • Added 3 mutually exclusive AI Models (only 1 active at a time) across Static & Live Magic Mask + Settings: Native AI v1 (Classic), Native AI v2 (Experimental — faster & sharper bilateral refinement), and AI Plus (RMBG-1.4 ONNX)
                • Added V6 "3D Depth-Parallax Aperture" Launch Animation (floating 3-layer gyro depth preview with live time -> smooth zoom-through aperture reveal) + faithful staggered card entrances & spring press feedback
                • Fixed Live Video stuttering & OnePlus/OxygenOS playback failure: moved MediaPlayer creation/callbacks & SurfaceTexture.onFrameAvailable strictly onto Main Looper (fixes OxygenOS hang), switched Live Video to lock-free event-driven rendering (removed GLThread sleep), and switched setDataSource to FileDescriptor

                ━━ v5.7 ━━
                • Equal Top-Level Static 3D & Live Video UI: elevated Live Video out from below Static into a 50/50 top segmented mode switcher ([ Static 3D | Live Video ]) with identical Personalize header, Studio & Customization cards, and sticky Apply pill
                • 100% Independent Clock Faces, Custom Texts, Always-On Display (AOD), and Apply Buttons for Static 3D vs Live Video (changing a clock face, AOD, or applying in one mode never touches the other!)

                ━━ v5.6 ━━
                • Added "Adaptive Doom" clock face (Style 25): One UI 8.5/9.5-style tall condensed clock with per-digit object-aware vertical resizing that hugs the wallpaper subject's contour (e.g., shorter over a hood/head, stretching tall down open sides)
                • Added "Adaptive Object Resize (Doom Auto-Fit)" ON/OFF toggle in Clock Studio
                • Added "Frosted Round" clock face (Style 26): giant stacked 2-row plush pill-rounded vector digits with smoky grey faded gradient fill
                • Fixed Static Wallpaper / Gyro subject disappearing when 3D Depth Effect is toggled OFF (now renders intact full photo with gyro parallax instead of the erased MI-GAN background)

                ━━ v5.5.2 ━━
                • Fixed overnight battery drain in Live Video mode: releases hardware MediaPlayer/MediaCodec immediately on screen-off (and after 15s behind foreground apps) so Android enters true deep sleep overnight
                • Fixed GL thread waking in RENDERMODE_CONTINUOUSLY during screen-off transitions (now strictly forces RENDERMODE_WHEN_DIRTY and pauses GL immediately when screen turns off)

                ━━ v5.5.1 ━━
                • Fixed Live Video staying paused after watching long movies/videos (10–20+ min): automatically rebuilds a fresh hardware MediaPlayer when returning after ≥20s in the background, added a 2.5s prepareAsync() anti-deadlock timeout, and added OnCompletionListener loop recovery
                • Changed Battery Saver Detection default to OFF (opt-in) so low-battery Power Save Mode never silently freezes live video unless you turn it ON

                ━━ v5.5 ━━
                • Device-Specific Video Refresh Rate Slider: auto-detects each phone's maximum display refresh rate (60Hz → max 60 FPS, 90Hz → max 90 FPS, 120Hz → max 120 FPS, 144Hz → max 144 FPS) and hints Surface.setFrameRate() on Android 11+
                • Unified v5.x Material You theming across every screen, new v5.4/v5.5 control, Recent Packages, Always-On Display, and Unlock Transitions dialogs + fixed multi-switch accent re-tinting

                ━━ v5.4 ━━
                • Added Recent Live Video Packages in Live Video Settings (save Lock + Home video combos with crops & depth masks; tap to apply, hold to delete)
                • Added Video Refresh Rate / Battery Saver slider (15 / 24 / 30 / 45 / 60 FPS) and Battery Saver Detection ON/OFF toggle (auto-pauses live video when Android Battery Saver is active)
                • Fixed AOD 30-second cycling loop (Auto-Off now enters pure-black sleep, clears KEEP_SCREEN_ON without flashing the Lockscreen, and suppresses AOD relaunch until unlock)
                • Added Show / Remove Spatial3D Clock Face ON/OFF switch in both Main Personalize (Static) and Live Video Settings
                • Moved Custom .ttf to the end of both Clock Font Family and Custom Text Font lists

                ━━ v5.3 ━━
                • Fixed Live Video depth flickering, translucent ghosting & unknown flashes: increased motion tracking density up to 45 keyframes (135ms step), added 3-frame temporal median anti-flicker filter + dark-frame dropout guard, added crisp thresholded GPU blending + 75ms playback lookahead, and relaxed watchdog to 1350ms so loop wraps never flash
                • Replaced stock flat gray popup dialogs (Magic Mask chooser, Transitions, AOD, About, Pro AI, Remove OS Clock) with Spatial3D v5.3 dark rounded Material You cards & pill buttons

                ━━ v5.2 ━━
                • Added Real-Time Dynamic Motion Depth Tracking for Live Video wallpapers: tracks moving bikers, cars, and subjects across the entire video loop using a multi-keyframe AI depth sequence synced to MediaPlayer playback with 60 FPS temporal cross-fading so Clock Faces & Custom Text dynamically tuck behind moving objects
                • Auto-upgrades existing Lock & Home live videos in the background + added "Dynamic Motion Tracking" toggle and "↻ Re-Track Moving Subject Across Video" button in Live Video Settings

                ━━ v5.1 ━━
                • Complete Material You / Android 17 UI Redesign across the Main Personalize screen and a brand-new full-screen Settings screen (grouped rounded section cards, clean list dividers, uppercase accent headers, sticky bottom pill CTA bar, and all OOS 17 icons preserved)
                • Added Rose Coral (System UI) accent palette in Settings → Appearance & Accent Color

                ━━ v5.0 ━━
                • Fixed Live Video wallpaper freezing on Homescreen after unlocking or backing out of apps: replaced dual competing decoders with a single active MediaPlayer + instant slot switcher, unconditional SurfaceTexture buffer draining, and a 650ms Frame-Heartbeat Watchdog
                • Added global 3D Depth Effect ON / OFF toggle (works across both Static 3D and Live Video wallpapers)
                • Redesigned Live Video Settings UI for Spatial3D v5 with Material You / OOS 17 section cards (ACTIVE VIDEO SLOTS, ENGINE & PAUSE FIXES, AI & VISUALS) and bottom Cancel / Save & Apply pill bar while keeping all OOS 17 icons

                ━━ v4.9.8 ━━
                • Fixed Live Video wallpaper staying paused/frozen when backing out of apps
                • Enabled preserveEGLContextOnPause, GL-thread-safe video resume, activeVideoSlot reset on pause, and automatic MediaPlayer decoder recovery if another app reclaimed the hardware video decoder

                ━━ v4.9.7 ━━
                • Fixed Clock & Custom Text 3D Depth Effect in Live Video wallpapers: automatically extracts a video keyframe and generates an AI subject depth mask (RMBG-1.4 / ML Kit) so Behind-Subject clocks and text tuck cleanly behind the live moving video subject
                • Added ⊞ Depth buttons on Lock & Home video cards to refine live video masks directly in Magic Mask (with instant save and zero inpaint lag)
                • Updated Clock Studio to preview live video depth occlusion in real time

                ━━ v4.9.6 ━━
                • Added Interactive Live Video Crop & Adjust Studio (auto-opens after picking a Lock/Home video, or tap ✂ Crop on either card)
                • Zero-loss GPU video framing: 2-finger pinch zoom (100%–350%), drag pan, Rule-of-Thirds screen frame, 90° Rotate, Horizontal Flip, and Reset — instant save with zero re-encoding lag or extra RAM
                • Separate saved video crop per Lockscreen and Homescreen slot (also synced by Mirror Lock → Home)

                ━━ v4.9.5 ━━
                • Added dedicated Live Wallpapers Studio window (tap Live Video tile) with side-by-side Lock & Home video preview cards matching the static Personalize UI
                • Added Separate Lock & Home Live Video support (Dual Video Mode): plays different looping videos on Lockscreen and Homescreen with automatic single-decoder pausing
                • Added Mirror Lock → Home, clear slot buttons, Clock & Text shortcut over Lock/Home video, and 1-tap Switch Back to Static 3D

                ━━ v4.9.4 ━━
                • Clock Faces now work on Live Wallpaper (Homescreen 3D Depth & Live Video): added "Show Clock on Live Wallpaper (Home & Video)" toggle in Clock Studio
                • Live Video wallpapers now display live-ticking Clock Faces on both Lockscreen and Homescreen, and Clock Studio previews your active Live Video frame
                • Updated developer credit to dev.pr@tyush.404

                ━━ v4.9.3 ━━
                • Fixed Full Lockscreen Overlay sometimes letting the native system clock peek through (fixed SCREEN_OFF race where overlay closed before Keyguard finished locking + added 350ms lock-verify & 140ms wake re-assertion)
                • Fixed direct Screen-OFF → Fingerprint → Home unlock flashing the Lockscreen wallpaper and playing a delayed transition (now snaps straight to Homescreen immediately while preserving Lock → Home transitions when unlocking from an awake lockscreen)

                ━━ v4.9.2 ━━
                • Toggling 2GB / Low-RAM Mode ON now unlocks a Resolution & AI Scale slider (35%–100% in 5% steps) with live pixel & color-format readout
                • Dynamically scales wallpaper textures, cropper export, clock/text overlays, MI-GAN AI ROI, texture bit-depth (RGB565 ≤85%, ARGB >85%), and ONNX thread count (1-thread ≤75%, 2-thread >75%)
                • Live Wallpaper now auto-reloads textures immediately when Low-RAM Mode or Resolution Scale is changed in Settings

                ━━ v4.9.1 ━━
                • Added Automatic 2GB / Low-RAM Mode (auto-enabled on ≤3 GB RAM phones like Samsung Galaxy A10s, plus manual ON/OFF toggle in Settings)
                • Cut Live Wallpaper VRAM by ~65% on 2GB phones: 1280px RGB_565 textures, 480px clock overlays, GL_LUMINANCE masks, no mipmaps, and skipping unused Home textures in Single Mode
                • Cut AI & Cropper peak RAM: 1280px decode/crop cap, 384px MI-GAN ROI, 1-thread ONNX inference, immediate session unload after each pass, and android:largeHeap="true"

                ━━ v4.9 ━━
                • Added Full Lockscreen Overlay Mode (ON / OFF toggle in Settings & Remove Native OS Clock): renders your entire 3D depth wallpaper, custom clock, custom text, and gyro/accelerometer tilt directly ABOVE the native OS lockscreen clock on unsupported devices (Galaxy A10s / One UI Core / FuntouchOS)
                • Smooth Swipe-Up or Double-Tap to unlock cleanly into Keyguard/Home + automatic dismissal on fingerprint/face unlock
                • Included v4.8 SpatialWallpaperService syntax fix

                ━━ v4.8 ━━
                • Fixed 3D tilt parallax on phones without a hardware gyroscope (such as Samsung Galaxy A10s) by adding an automatic Gravity/Accelerometer tilt fallback with low-pass smoothing
                • Redesigned Pro AI Modules manager into a spaced, clutter-free squircle card UI with individual ON/OFF toggle switches for RMBG-1.4 and MI-GAN
                • Added a safety confirmation dialog before deleting downloaded AI models (~72 MB)
                • Upgraded Remove Native OS Clock in both Settings and Clock Studio to a structured, card-based list of all removal methods (including Samsung One UI Core / A10s, Good Lock, ADB/Shizuku, Root, and Zero-Overlap mode)

                ━━ v4.7.1 ━━
                • Fixed RMBG-1.4 selecting unnecessary background pixels (smoke speckles, floating wall text, and thin paint drips) using a stricter 0.38–0.72 confidence curve, morphological opening, and connected-component island filtering

                ━━ v4.7 ━━
                • Fine-tuned MI-GAN Generative AI: upgraded ROI density to 640px, added 8-neighbor Laplacian unsharp + post-upscale detail pass, real background high-pass texture transfer (eliminates soft/blurry patches behind subjects), and tighter edge feathering
                • Added interactive Wallpaper Crop & Adjust studio when picking Lock/Home photos: 2-finger pinch zoom, drag pan, Rule-of-Thirds grid, Zoom slider, Aspect Ratio presets (Screen, 9:16, Original, Free, 16:9, 1:1), 90° Rotate, Horizontal Flip, and AI Generative Fill (Outpaint boundaries)

                ━━ v4.6.1 ━━
                • Fixed "Save failed: cannot use a recycled source in createBitmap" crash when saving full-frame masks with MI-GAN AI
                • Fixed Magic Mask AI crashes / OutOfMemory by making RMBG-1.4 & MI-GAN ONNX sessions mutually exclusive (never both in RAM at once), capping MI-GAN ROI to native 512px, and auto-releasing sessions on Save/exit
                • Fixed Magic Circle recycling editor bitmap on large loops + fixed invisible unselected icons in Magic Mask

                ━━ v4.6 ━━
                • Added explicit Default font option (keeps each clock face's native font) + separate Condensed override in Clock Font Family
                • Replaced chunky stacked import/OS-clock buttons with a sleek 1-row OOS 17 Quick Icon Strip (Upload Clock, Upload Font, OS Clock)
                • Upgraded Clock Studio top bar, Alignment, Face Layout, Depth Layer, and Main Settings header to compact OOS 17 squircle icon buttons

                ━━ v4.5 ━━
                • Half-Height Clock Studio Drawer: tray opens halfway (~50% wallpaper stays visible) with compact drag handle
                • Added 10 Clock Font Families (Condensed, Clean Sans, Editorial Serif, Tech Mono, Custom .ttf import, Poster Black, Sport Italic, Thin Hairline, Classic Italic, Medium Soft) applied across clock faces
                • Fixed blank X/Y/Z axis reset buttons with crisp OOS 17 reset icons
                • Fixed remaining hardcoded lavender theme leaks on Custom Text chips, fonts, color wheel, and selection brackets
                • Fixed invisible white-on-white icon on Apply 3D Live Wallpaper button and added OOS 17 icons to Transitions & Always-On cards

                ━━ v4.4 ━━
                • Visual Clock Face Preview Slider: live mini-preview cards with names underneath
                • Fixed Auto Color selection for clock face (samples actual wallpaper luminance & vibrant accent so clock stays readable on bright & dark wallpapers)
                • Added 6 trending Clock Faces (24 total): Liquid Glass, OOS Flux, Nothing Dot, Pixel Bold, Chromatic 3D, Retro Flip
                • Added 6 trending Text Fonts (20 total): Liquid Glass, Chrome Metal, Gradient Pop, Chromatic RGB, Editorial Serif, Bubble Bold
                • Fixed Clock Studio clipped tabs & theme accent consistency + added crisp OOS 17-style vector icons across buttons
                • Added Developer credit (dev.pr@tyush.404)

                ━━ v4.3 ━━
                • Added separate individual X, Y, and Z axis ↺ reset buttons (for both Clock and Custom Text)
                • Added App Theme Accent Color picker (8 Material You palettes) + Button Scale & Text Scale (85%–125%) in 🧠 AI & Engine Settings
                • Fixed 90° sideways photo import bug via automatic EXIF upright orientation + added 1-tap ↻ 90° manual rotate pills on Lock & Home cards
                • Added Force Remove Native OS Clock (1-tap Root su force-hide & restore + 1-tap ADB/Shizuku command copy)

                ━━ v4.2 ━━
                • Crisp AI Magic Eraser: MI-GAN now runs on a tight subject ROI crop (~2–3× sharper) with unsharp detail & local film grain matching to eliminate blurry AI patches
                • Added 5 new flagship Clock Faces (18 total): 3D Extrude, Neon Cyber, Kinetic Split, Swiss Bold, Glass Pill
                • Added 4 new Lock → Home GPU Transitions (10 total): 3D Flip, Vortex Twist, Pixel Dissolve, Glitch RGB
                • Added 5 new Custom Text styles (14 total): Neon Glow, 3D Shadow, Retro Pixel, Brush Script, Double Outline
                • Added true 3D Camera X / Y / Z Tilt & Rotation for both Clock Face and every Custom Text layer
                • Added Gyroscope 3D Movement ON / OFF toggle in 🧠 AI & Engine
                • Redesigned buttons into Gboard-style squircles with cleaner spacing and grouped cards (zero breaking changes)

                ━━ v4.1 ━━
                • Added on-device BRIA RMBG-1.4 neural segmentation (44 MB one-time download) — web-grade accuracy on white-on-white cars, hair, and artwork with zero gaps
                • Added on-device MI-GAN AI Magic Eraser (28 MB one-time download) — generative neural background reconstruction behind 3D subjects
                • Fixed Magic Circle acting like a simple lasso: now runs RMBG-1.4 / ML Kit AI on the circled crop, plus a rebuilt Sobel Edge-Barrier fallback
                • Added 🧠 AI & Engine Model Manager with live download progress and 1-tap Re-Run Pro AI on existing wallpapers

                ━━ v4.0 ━━
                • Fixed auto-selection on other phones/OS: added ML Kit auto-download manifest + ModuleInstallClient + smart Border-Contrast Saliency fallback (replaces green oval)
                • Fixed Magic Circle mesh/pinhole gaps with morphological closing & interior hole flood-fill + fixed Mask Editor button text wrapping
                • Fixed gyroscope delay with 100Hz sensor sampling, snappy 0.34f tracking, and Snappy Gyro toggle in ⚙ Engine
                • Added Disable Default OS Clock helper (auto-detects Samsung/Xiaomi/Vivo/OnePlus/AOSP + 1-tap Use OS Clock mode)

                ━━ v3.9 ━━
                • Replaced blurry diffusion background fill with PatchMatch Exemplar Texture Synthesis + full-resolution pixel reconstruction (generates real crisp background texture & drips with zero blur)
                • Fixed Homescreen wallpaper flashing for a split second when waking phone via power button (pre-renders Lockscreen frame into SurfaceFlinger front buffer on screen off before pausing GL)

                ━━ v3.8.2 ━━
                • Fixed background smudging/halo around subject edges (bg inpainting now composites strictly inside subject mask so real background is never touched)
                • Fixed Lock → Home unlock transition lag with early keyguard unlock detection, temporary 60Hz transition boost, ease-out cubic motion, and cached overlays

                ━━ v3.8.1 ━━
                • Fixed split-second Lockscreen + Clock flash when backing out of apps to Homescreen
                • Smart texture caching prevents reloading full-res PNGs on every return to Home

                ━━ v3.8 ━━
                • Fixed custom text drag & pinch lag (removed per-frame UI chip rebuilds)
                • Flexible text selection box that dynamically expands/shrinks to match text length, lines, and font
                • Fixed background inpainting halo/ghosting bug with wider 5px fringe erosion, full 220-pass core fill, and soft expanded blending
                • Restored all missing Clock Studio section headings (Alignment, Info Display, Font Family, Date Position)
                • Upgraded Clock Studio & Magic Mask buttons to larger native Pixel Material 3 touch targets (44dp–48dp)

                ━━ v3.7 ━━
                • Fixed object/car tilting shimmer with NPOT mipmaps, 5-tap mask edge AA, and gyro deadzone (zero resolution loss)
                • Added Engine Settings (⚙ Engine) to switch Smart On-Demand vs Continuous 60 FPS + Anti-Shimmer + 4× Lite Mask RAM
                • Added separate Opacity sliders for both Clock Face and Custom Texts
                • Added Multiple Custom Texts with direct keyboard on double-tap / long-press on screen
                • Added dedicated Homescreen Custom Text (+ Home Text) with full 3D behind/front depth
                • Redesigned Clock Studio and Magic Mask in Pixel Material You style

                ━━ v3.6 ━━
                • Added independent Text Depth Layer toggle (Behind Subject vs In Front)
                • Upgraded OpenGL live wallpaper shader with dual behind/front overlay passes so Clock and Custom Text can sit on opposite sides of the 3D subject
                • Synced split depth rendering across Clock Studio, Main Preview, and Full-Screen AOD

                ━━ v3.5 ━━
                • Fixed crash when opening Custom Text / soft keyboard with Gotham Inline clock active
                • Added adjustPan keyboard handling so the preview stays clean while typing
                • Added corner Info & Changelog tag (ⓘ v3.5)

                ━━ v3.4 ━━
                • Added Always-On Display (OLED Pixel Shift & LCD Ultra-Low Brightness)
                • Added Clock-Only AOD and Full-Screen Depth AOD options + Auto-Off timer
                • Built-in geometric vector Gotham Inline clock face (transparent inner grooves)

                ━━ v3.3 ━━
                • Full-height Flux Clock Studio preview
                • Tap clock/text or slide up to open collapsible options drawer
                • 2-finger pinch & drag positioning for both Clock and Custom Text
                • Added 9 Custom Text font styles

                ━━ v3.2 ━━
                • Fixed first-time wallpaper setup error with safe ML Kit fallback mask
                • 2 side-by-side Lockscreen & Homescreen preview windows
                • Unified Lock + Home Theme Packages in Recents
                • Dedicated full-screen Magic Mask editor window
                • Lock → Home GPU Transition Studio (6 styles, speed slider, .json import)

                ━━ v3.1 ━━
                • Personalize AMOLED Bento UI
                • Independent Lockscreen & Homescreen 3D depth wallpapers
                • OnePlus-style center-scaling Recent Wallpapers carousel

                ━━ v3.0 ━━
                • OxygenOS / ColorOS Flux UI
                • Custom Depth Text rendered behind 3D subject
                • Live Video Wallpaper support with gyroscope parallax
                • Magic Circle auto-snap object selection mask tool

                ━━ v2.0 – v2.2 ━━
                • 13 built-in lockscreen clock faces + Info Display chips
                • Custom .json clock face & .ttf font importer
                • Interactive HSV Color Wheel & 2-finger Google Lens–style clock editor
            """.trimIndent()
            textSize = 12.5f
            setTextColor(Color.parseColor("#E2E8F0"))
            setLineSpacing(4f, 1.15f)
        }
        box.addView(infoText)
        scroll.addView(box)

        AppThemeConfig.stylePopupDialog(this, AlertDialog.Builder(this)
            .setTitle("Spatial3D Info & Changelog")
            .setView(scroll)
            .setPositiveButton("Close", null)
            .create()).show()
    }



    private fun rotateWallpaper90(target: String) {
        val pb = if (target == "home") homeProgress else lockProgress
        pb.visibility = View.VISIBLE
        lifecycleScope.launch {
            try {
                val res = DepthGenerator.rotateWallpaper90(this@MainActivity, target)
                if (res != null) {
                    loadBothPreviews()
                    refreshRecents()
                    Toast.makeText(this@MainActivity, "Rotated 90°!", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this@MainActivity, "Pick a wallpaper first", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                Toast.makeText(this@MainActivity, "Rotate failed: ${e.message}", Toast.LENGTH_SHORT).show()
            } finally {
                pb.visibility = View.GONE
            }
        }
    }

    private fun openHomeTextStudio() {
        startActivity(Intent(this, ClockStudioActivity::class.java).apply {
            putExtra("target", "home")
        })
    }


    private fun showAiModelsDialog() {
        val pal = AppThemeConfig.getPalette(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(12))
        }

        root.addView(TextView(this).apply {
            text = "Toggle each neural module ON or OFF anytime without deleting your downloaded files."
            textSize = 12f
            setTextColor(Color.parseColor("#A0ABC0"))
            setLineSpacing(3f, 1.15f)
            setPadding(dp(2), 0, dp(2), dp(12))
        })

        // Helper to build a clean, spaced OOS 17 squircle card per AI model
        fun buildModelCard(
            title: String,
            sizeLabel: String,
            subtitle: String,
            onToggle: (Boolean) -> Unit
        ): Triple<MaterialCardView, TextView, SwitchMaterial> {
            val card = MaterialCardView(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(12) }
                radius = dp(14).toFloat()
                setCardBackgroundColor(Color.parseColor("#1D1E25"))
                strokeWidth = dp(1)
                strokeColor = Color.parseColor("#2E303B")
                cardElevation = 0f
            }
            val inner = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
            }
            val topRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
            }
            val titleCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            titleCol.addView(TextView(this).apply {
                text = title
                textSize = 13.5f
                setTextColor(Color.WHITE)
                setTypeface(null, android.graphics.Typeface.BOLD)
            })
            val tvBadge = TextView(this).apply {
                text = "$sizeLabel • Checking..."
                textSize = 11f
                setPadding(0, dp(2), 0, 0)
            }
            titleCol.addView(tvBadge)

            val sw = SwitchMaterial(this).apply {
                val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
                thumbTintList = ColorStateList(states, intArrayOf(pal.accent, Color.parseColor("#938F99")))
                trackTintList = ColorStateList(states, intArrayOf(pal.container, Color.parseColor("#35343C")))
                setOnCheckedChangeListener { _, checked -> onToggle(checked) }
            }

            topRow.addView(titleCol)
            topRow.addView(sw)
            inner.addView(topRow)

            inner.addView(TextView(this).apply {
                text = subtitle
                textSize = 11.5f
                setTextColor(Color.parseColor("#CAC4D0"))
                setLineSpacing(2f, 1.15f)
                setPadding(0, dp(6), 0, 0)
            })
            card.addView(inner)
            return Triple(card, tvBadge, sw)
        }

        val (rmbgCard, tvRmbgBadge, swRmbg) = buildModelCard(
            title = "RMBG-1.4 Auto-Cutout",
            sizeLabel = "44 MB",
            subtitle = "Studio-grade neural subject segmentation for cars, hair, and AI Magic Circle."
        ) { checked ->
            OnnxAiEngine.setRmbgEnabled(this, checked)
        }

        val (miganCard, tvMiganBadge, swMigan) = buildModelCard(
            title = "MI-GAN Magic Eraser",
            sizeLabel = "28 MB",
            subtitle = "Generative neural background reconstruction & crop boundary outpainting."
        ) { checked ->
            OnnxAiEngine.setMiganEnabled(this, checked)
        }

        val progBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(10)).apply {
                topMargin = dp(4); bottomMargin = dp(6)
            }
            max = 100
            progressTintList = ColorStateList.valueOf(pal.accent)
            visibility = View.GONE
        }
        val tvProg = TextView(this).apply {
            textSize = 11.5f
            setTextColor(pal.accent)
            setPadding(dp(2), 0, 0, dp(8))
            visibility = View.GONE
        }

        val btnDownloadAll = MaterialButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(46)).apply {
                topMargin = dp(4); bottomMargin = dp(10)
            }
            text = "Download Pro AI Pack (~72 MB)"
            textSize = 12.5f
            cornerRadius = dp(13)
            backgroundTintList = ColorStateList.valueOf(pal.accent)
            setTextColor(pal.onAccent)
        }

        val btnReprocess = MaterialButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(44)).apply {
                bottomMargin = dp(10)
            }
            text = "Re-Run AI on Current Wallpapers"
            textSize = 12f
            cornerRadius = dp(13)
            backgroundTintList = ColorStateList.valueOf(Color.parseColor("#2B2930"))
            setTextColor(Color.parseColor("#E6E1E5"))
        }

        val btnDeleteModels = MaterialButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(42))
            text = "Delete Downloaded AI Models"
            textSize = 12f
            cornerRadius = dp(13)
            backgroundTintList = ColorStateList.valueOf(Color.parseColor("#3B1D22"))
            setTextColor(Color.parseColor("#FFB4AB"))
        }

        fun refreshStatus() {
            val rReady = OnnxAiEngine.isRmbgReady(this)
            val mReady = OnnxAiEngine.isMiganReady(this)
            val rOn = OnnxAiEngine.isRmbgEnabled(this)
            val mOn = OnnxAiEngine.isMiganEnabled(this)

            tvRmbgBadge.text = when {
                rReady && rOn -> "44 MB • Installed • Active"
                rReady -> "44 MB • Installed • Paused (OFF)"
                else -> "44 MB • Not Downloaded"
            }
            tvRmbgBadge.setTextColor(Color.parseColor(if (rReady && rOn) "#6EE7B7" else if (rReady) "#FCD34D" else "#9CA3AF"))
            swRmbg.isEnabled = rReady
            swRmbg.isChecked = rReady && rOn

            tvMiganBadge.text = when {
                mReady && mOn -> "28 MB • Installed • Active"
                mReady -> "28 MB • Installed • Paused (OFF)"
                else -> "28 MB • Not Downloaded"
            }
            tvMiganBadge.setTextColor(Color.parseColor(if (mReady && mOn) "#6EE7B7" else if (mReady) "#FCD34D" else "#9CA3AF"))
            swMigan.isEnabled = mReady
            swMigan.isChecked = mReady && mOn

            btnDownloadAll.text = if (rReady && mReady) "All Pro AI Models Installed ✓" else "Download Pro AI Pack (~72 MB)"
            btnDownloadAll.isEnabled = !(rReady && mReady)
            btnReprocess.isEnabled = (rReady || mReady) && DepthGenerator.hasAnyWallpaper(this)
            btnDeleteModels.visibility = if (rReady || mReady) View.VISIBLE else View.GONE
        }

        // Update badge text immediately when user flips either switch
        swRmbg.setOnCheckedChangeListener { _, checked ->
            OnnxAiEngine.setRmbgEnabled(this, checked)
            refreshStatus()
        }
        swMigan.setOnCheckedChangeListener { _, checked ->
            OnnxAiEngine.setMiganEnabled(this, checked)
            refreshStatus()
        }

        refreshStatus()
        root.addView(rmbgCard)
        root.addView(miganCard)
        root.addView(progBar)
        root.addView(tvProg)
        root.addView(btnDownloadAll)
        root.addView(btnReprocess)
        root.addView(btnDeleteModels)

        val scroll = ScrollView(this).apply { addView(root) }
        val dlg = AlertDialog.Builder(this)
            .setTitle("Pro AI Modules (ONNX)")
            .setView(scroll)
            .setNegativeButton("Done", null)
            .create()

        btnDeleteModels.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Delete Pro AI Models?")
                .setMessage("This will permanently remove the downloaded RMBG-1.4 and MI-GAN model files (~72 MB). You will need to download them again to use Pro AI.\n\nTip: You can also just toggle a module OFF above to keep it saved.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Delete") { _, _ ->
                    OnnxAiEngine.deleteModels(this)
                    refreshStatus()
                    Toast.makeText(this, "AI models deleted (~72 MB freed)", Toast.LENGTH_SHORT).show()
                }
                .show()
        }

        btnDownloadAll.setOnClickListener {
            btnDownloadAll.isEnabled = false
            btnReprocess.isEnabled = false
            btnDeleteModels.isEnabled = false
            progBar.visibility = View.VISIBLE
            tvProg.visibility = View.VISIBLE
            lifecycleScope.launch {
                try {
                    if (!OnnxAiEngine.isRmbgReady(this@MainActivity)) {
                        tvProg.text = "Downloading RMBG-1.4 Auto-Cutout (44 MB)..."
                        OnnxAiEngine.downloadRmbg(this@MainActivity) { pct ->
                            runOnUiThread {
                                progBar.progress = pct
                                tvProg.text = "Downloading RMBG-1.4 Auto-Cutout: $pct%"
                            }
                        }
                        OnnxAiEngine.setRmbgEnabled(this@MainActivity, true)
                    }
                    if (!OnnxAiEngine.isMiganReady(this@MainActivity)) {
                        tvProg.text = "Downloading MI-GAN AI Magic Eraser (28 MB)..."
                        OnnxAiEngine.downloadMigan(this@MainActivity) { pct ->
                            runOnUiThread {
                                progBar.progress = pct
                                tvProg.text = "Downloading MI-GAN AI Magic Eraser: $pct%"
                            }
                        }
                        OnnxAiEngine.setMiganEnabled(this@MainActivity, true)
                    }
                    tvProg.text = "Pro AI Ready! Tap 'Re-Run AI' or pick any photo."
                    Toast.makeText(this@MainActivity, "RMBG-1.4 & MI-GAN AI Installed!", Toast.LENGTH_LONG).show()
                } catch (e: Exception) {
                    tvProg.text = "Download failed: ${e.message}"
                    Toast.makeText(this@MainActivity, "Download error: ${e.message}", Toast.LENGTH_LONG).show()
                } finally {
                    progBar.visibility = View.GONE
                    btnDeleteModels.isEnabled = true
                    refreshStatus()
                }
            }
        }

        btnReprocess.setOnClickListener {
            dlg.dismiss()
            lockProgress.visibility = View.VISIBLE
            homeProgress.visibility = View.VISIBLE
            lifecycleScope.launch {
                try {
                    DepthGenerator.reprocessCurrentWithAi(this@MainActivity, "lock")
                    DepthGenerator.reprocessCurrentWithAi(this@MainActivity, "home")
                    loadBothPreviews()
                    Toast.makeText(this@MainActivity, "Re-processed with active AI modules!", Toast.LENGTH_LONG).show()
                } catch (e: Exception) {
                    Toast.makeText(this@MainActivity, "AI Error: ${e.message}", Toast.LENGTH_LONG).show()
                } finally {
                    lockProgress.visibility = View.GONE
                    homeProgress.visibility = View.GONE
                }
            }
        }

        dlg.show()
    }

    private fun showEngineSettingsDialog() {
        val prefs = getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
        var renderMode = prefs.getInt("render_mode", 0)
        var antiShimmer = prefs.getBoolean("anti_shimmer", true)
        var liteMask = prefs.getBoolean("lite_mask_ram", true)
        var gyroEnabled = prefs.getBoolean("gyro_enabled", true)
        var snappyGyro = prefs.getBoolean("snappy_gyro", true)
        var lockOverlayEnabled = LockOverlayService.isEnabled(this)
        var lowRamMode = AppThemeConfig.isLowRamMode(this)
        var lowRamScalePct = AppThemeConfig.getResolutionScalePercent(this)
        val totalRamGb = String.format(java.util.Locale.US, "%.1f", AppThemeConfig.getDeviceTotalRamGb(this))

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(8))
        }

        root.addView(TextView(this).apply {
            text = "Rendering Mode (Full Native Resolution Always)"
            textSize = 12f; setTextColor(Color.parseColor("#CAC4D0")); setPadding(0, 0, 0, dp(8))
        })

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val btnOnDemand = MaterialButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(6) }
            text = "Smart On-Demand"; textSize = 11f; cornerRadius = dp(13)
        }
        val btnContinuous = MaterialButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f)
            text = "Continuous 60 FPS"; textSize = 11f; cornerRadius = dp(13)
        }
        row.addView(btnOnDemand); row.addView(btnContinuous)
        root.addView(row)

        val tvHint = TextView(this).apply {
            textSize = 11f; setTextColor(Color.parseColor("#938F99")); setPadding(0, dp(6), 0, dp(12))
        }
        root.addView(tvHint)

        val swShimmer = SwitchMaterial(this).apply {
            text = "Anti-Shimmer Filter (Mipmaps + Edge AA + Gyro Deadzone)"
            setTextColor(Color.WHITE)
            isChecked = antiShimmer
            setOnCheckedChangeListener { _, checked -> antiShimmer = checked }
        }
        root.addView(swShimmer)

        val swLiteMask = SwitchMaterial(this).apply {
            text = "Single-Channel Masks (4× Less Mask RAM, Zero Quality Loss)"
            setTextColor(Color.WHITE)
            isChecked = liteMask
            setOnCheckedChangeListener { _, checked -> liteMask = checked }
        }
        root.addView(swLiteMask)

        val swGyroEnabled = SwitchMaterial(this).apply {
            text = "Gyroscope 3D Parallax Movement (ON / OFF)"
            setTextColor(Color.WHITE)
            isChecked = gyroEnabled
            setOnCheckedChangeListener { _, checked -> gyroEnabled = checked }
        }
        root.addView(swGyroEnabled)

        val swSnappyGyro = SwitchMaterial(this).apply {
            text = "Snappy 100Hz Gyro (Zero Tilt Delay)"
            setTextColor(Color.WHITE)
            isChecked = snappyGyro
            setOnCheckedChangeListener { _, checked -> snappyGyro = checked }
        }
        root.addView(swSnappyGyro)

        val swLockOverlay = SwitchMaterial(this).apply {
            text = "Overlay 3D Wallpaper Above Native Clock (ON / OFF)"
            setTextColor(Color.WHITE)
            isChecked = lockOverlayEnabled
            setOnCheckedChangeListener { _, checked -> lockOverlayEnabled = checked }
        }
        root.addView(swLockOverlay)

        val pal = AppThemeConfig.getPalette(this)
        val lowRamSliderCard = MaterialCardView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4); bottomMargin = dp(8) }
            radius = dp(13).toFloat()
            setCardBackgroundColor(Color.parseColor("#1D1E25"))
            strokeWidth = dp(1)
            strokeColor = Color.parseColor("#2E303B")
            cardElevation = 0f
            visibility = if (lowRamMode) View.VISIBLE else View.GONE
        }
        val sliderInner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        val resHeaderRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(4))
        }
        val tvResScaleVal = TextView(this).apply {
            text = "$lowRamScalePct%"
            textSize = 12.5f
            setTextColor(pal.accent)
            setTypeface(null, android.graphics.Typeface.BOLD)
        }
        resHeaderRow.addView(TextView(this).apply {
            text = "Resolution & AI Scale"
            textSize = 12.5f
            setTextColor(Color.WHITE)
            setTypeface(null, android.graphics.Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        resHeaderRow.addView(tvResScaleVal)

        val tvResSummary = TextView(this).apply {
            text = AppThemeConfig.formatResolutionScaleSummary(lowRamScalePct)
            textSize = 11f
            setTextColor(Color.parseColor("#A0ABC0"))
            setLineSpacing(2f, 1.15f)
            setPadding(0, dp(4), 0, 0)
        }

        val seekResScale = SeekBar(this).apply {
            max = 13 // 35% to 100% in 5% steps
            progress = ((lowRamScalePct - 35) / 5).coerceIn(0, 13)
            progressTintList = ColorStateList.valueOf(pal.accent)
            thumbTintList = ColorStateList.valueOf(pal.onContainer)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    lowRamScalePct = (35 + p * 5).coerceIn(35, 100)
                    tvResScaleVal.text = "$lowRamScalePct%"
                    tvResSummary.text = AppThemeConfig.formatResolutionScaleSummary(lowRamScalePct)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }

        sliderInner.addView(resHeaderRow)
        sliderInner.addView(seekResScale)
        sliderInner.addView(tvResSummary)
        lowRamSliderCard.addView(sliderInner)

        val swLowRam = SwitchMaterial(this).apply {
            text = "2GB / Low-RAM Mode (Detected: ${totalRamGb} GB RAM)"
            setTextColor(Color.WHITE)
            isChecked = lowRamMode
            setOnCheckedChangeListener { _, checked ->
                lowRamMode = checked
                lowRamSliderCard.visibility = if (checked) View.VISIBLE else View.GONE
            }
        }
        root.addView(swLowRam)
        root.addView(lowRamSliderCard)

        fun syncModeBtns() {
            val onBg = ColorStateList.valueOf(Color.parseColor("#D0BCFF"))
            val offBg = ColorStateList.valueOf(Color.parseColor("#2B2930"))
            btnOnDemand.backgroundTintList = if (renderMode == 0) onBg else offBg
            btnOnDemand.setTextColor(Color.parseColor(if (renderMode == 0) "#381E72" else "#E6E1E5"))
            btnContinuous.backgroundTintList = if (renderMode == 1) onBg else offBg
            btnContinuous.setTextColor(Color.parseColor(if (renderMode == 1) "#381E72" else "#E6E1E5"))
            tvHint.text = if (renderMode == 0) {
                "GPU sleeps when phone is still; wakes instantly on tilt or transition."
            } else {
                "Constant 60 FPS rendering while Lockscreen or Homescreen is visible."
            }
        }
        btnOnDemand.setOnClickListener { renderMode = 0; syncModeBtns() }
        btnContinuous.setOnClickListener { renderMode = 1; syncModeBtns() }
        syncModeBtns()

        val rmbgOk = OnnxAiEngine.isRmbgReady(this)
        val miganOk = OnnxAiEngine.isMiganReady(this)
        // --- App Theme Color + Button Scale + Text Scale ---
        var chosenThemeIdx = AppThemeConfig.getPaletteIndex(this)
        var chosenBtnScale = AppThemeConfig.getButtonScale(this)
        var chosenTxtScale = AppThemeConfig.getTextScale(this)

        root.addView(TextView(this).apply {
            text = "App Theme Accent Color"
            textSize = 12f; setTextColor(Color.parseColor("#CAC4D0")); setPadding(0, dp(14), 0, dp(6))
        })

        val themeScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val themeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        themeScroll.addView(themeRow)
        root.addView(themeScroll)

        fun rebuildThemeSwatches() {
            themeRow.removeAllViews()
            AppThemeConfig.PALETTES.forEachIndexed { idx, pal ->
                val sel = idx == chosenThemeIdx
                themeRow.addView(MaterialCardView(this).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(42), dp(36)).apply { marginEnd = dp(8) }
                    radius = dp(11).toFloat()
                    setCardBackgroundColor(pal.accent)
                    strokeWidth = dp(if (sel) 3 else 1)
                    strokeColor = if (sel) Color.WHITE else Color.parseColor("#49454F")
                    setOnClickListener { chosenThemeIdx = idx; rebuildThemeSwatches() }
                })
            }
        }
        rebuildThemeSwatches()

        val btnScaleRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(12), 0, dp(2)) }
        val tvBtnScaleVal = TextView(this).apply { text = "${(chosenBtnScale * 100).toInt()}%"; textSize = 12f; setTextColor(Color.parseColor("#D0BCFF")) }
        btnScaleRow.addView(TextView(this).apply {
            text = "Button Scale"; textSize = 12f; setTextColor(Color.parseColor("#CAC4D0"))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        btnScaleRow.addView(tvBtnScaleVal); root.addView(btnScaleRow)
        root.addView(SeekBar(this).apply {
            max = 40; progress = ((chosenBtnScale - 0.85f) * 100f).toInt().coerceIn(0, 40)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    chosenBtnScale = 0.85f + p / 100f; tvBtnScaleVal.text = "${(chosenBtnScale * 100).toInt()}%"
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        })

        val txtScaleRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8), 0, dp(2)) }
        val tvTxtScaleVal = TextView(this).apply { text = "${(chosenTxtScale * 100).toInt()}%"; textSize = 12f; setTextColor(Color.parseColor("#D0BCFF")) }
        txtScaleRow.addView(TextView(this).apply {
            text = "Text Scale"; textSize = 12f; setTextColor(Color.parseColor("#CAC4D0"))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        txtScaleRow.addView(tvTxtScaleVal); root.addView(txtScaleRow)
        root.addView(SeekBar(this).apply {
            max = 40; progress = ((chosenTxtScale - 0.85f) * 100f).toInt().coerceIn(0, 40)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    chosenTxtScale = 0.85f + p / 100f; tvTxtScaleVal.text = "${(chosenTxtScale * 100).toInt()}%"
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        })

        val btnForceClockQuick = MaterialButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(44)).apply { topMargin = dp(12) }
            text = "Remove Native OS Clock (Options & Guide)"
            textSize = 12f; cornerRadius = dp(13)
            backgroundTintList = ColorStateList.valueOf(Color.parseColor("#2B2930"))
            setTextColor(Color.parseColor("#E6E1E5"))
            setOnClickListener {
                AppThemeConfig.showRemoveOsClockDialog(this@MainActivity)
            }
        }
        root.addView(btnForceClockQuick)

        val btnAiModels = MaterialButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(46)).apply { topMargin = dp(12) }
            text = if (rmbgOk && miganOk) "🧠 Pro AI Models: Installed ✓ (Manage)" else "⬇ Download Pro AI Models (RMBG-1.4 + MI-GAN)"
            textSize = 12f
            cornerRadius = dp(13)
            backgroundTintList = ColorStateList.valueOf(Color.parseColor(if (rmbgOk && miganOk) "#1E3A2F" else "#381E72"))
            setTextColor(Color.parseColor(if (rmbgOk && miganOk) "#A6F7C5" else "#EADDFF"))
            setOnClickListener { showAiModelsDialog() }
        }
        root.addView(btnAiModels)

        val dlgScroll = ScrollView(this).apply { addView(root) }
        AlertDialog.Builder(this)
            .setTitle("AI, Theme & Engine Settings")
            .setView(dlgScroll)
            .setPositiveButton("Save Settings") { _, _ ->
                prefs.edit()
                    .putInt("render_mode", renderMode)
                    .putBoolean("anti_shimmer", antiShimmer)
                    .putBoolean("lite_mask_ram", liteMask)
                    .putBoolean("gyro_enabled", gyroEnabled)
                    .putBoolean("snappy_gyro", snappyGyro)
                    .apply()
                AppThemeConfig.setPaletteIndex(this, chosenThemeIdx)
                AppThemeConfig.setButtonScale(this, chosenBtnScale)
                AppThemeConfig.setTextScale(this, chosenTxtScale)
                AppThemeConfig.setLowRamMode(this, lowRamMode)
                AppThemeConfig.setResolutionScalePercent(this, lowRamScalePct)
                AppThemeConfig.applyToActivity(this)
                if (lockOverlayEnabled && !android.provider.Settings.canDrawOverlays(this)) {
                    LockOverlayService.setEnabled(this, true)
                    Toast.makeText(this, "Grant 'Display over other apps' for Spatial3D to activate Lock Overlay", Toast.LENGTH_LONG).show()
                    try {
                        startActivity(Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:$packageName")))
                    } catch (_: Exception) {}
                } else {
                    LockOverlayService.setEnabled(this, lockOverlayEnabled)
                    Toast.makeText(this, "Theme & Engine settings saved!", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun openClockStudio() { startActivity(Intent(this, ClockStudioActivity::class.java).apply { putExtra("is_live", false) }) }

    private fun showMagicMaskChooser() {
        if (!DepthGenerator.hasAnyWallpaper(this)) {
            Toast.makeText(this, "Pick a Lockscreen or Homescreen photo first!", Toast.LENGTH_SHORT).show()
            return
        }
        val pal = AppThemeConfig.getPalette(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(16))
        }

        root.addView(TextView(this).apply {
            text = "MAGIC MASK"
            textSize = 11f
            letterSpacing = 0.08f
            setTextColor(pal.accent)
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(dp(4), 0, 0, dp(4))
        })
        root.addView(TextView(this).apply {
            text = "Select Wallpaper Mask"
            textSize = 19f
            setTextColor(Color.WHITE)
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(dp(4), 0, 0, dp(14))
        })

        var dialogRef: AlertDialog? = null

        fun addOptionCard(title: String, subtitle: String, iconRes: Int, onClick: () -> Unit) {
            val card = MaterialCardView(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
                radius = dp(18).toFloat()
                setCardBackgroundColor(Color.parseColor("#20212A"))
                strokeWidth = dp(1)
                strokeColor = Color.parseColor("#2F313D")
                cardElevation = 0f
                setOnClickListener {
                    dialogRef?.dismiss()
                    onClick()
                }
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(13), dp(14), dp(13))
            }
            row.addView(ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(12) }
                setImageResource(iconRes)
                imageTintList = ColorStateList.valueOf(pal.accent)
            })
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            col.addView(TextView(this).apply {
                text = title
                textSize = 14.5f
                setTextColor(Color.WHITE)
                setTypeface(null, android.graphics.Typeface.BOLD)
            })
            col.addView(TextView(this).apply {
                text = subtitle
                textSize = 11.5f
                setTextColor(Color.parseColor("#A0ABC0"))
                setPadding(0, dp(2), 0, 0)
            })
            row.addView(col)
            row.addView(TextView(this).apply {
                text = "›"
                textSize = 20f
                setTextColor(Color.parseColor("#7D8296"))
            })
            card.addView(row)
            root.addView(card)
        }

        addOptionCard(
            "Lockscreen Wallpaper Mask",
            "Edit AI cutout & depth edges for Lockscreen",
            R.drawable.ic_oos_magic
        ) {
            startActivity(Intent(this, MaskEditorActivity::class.java).apply { putExtra("target", "lock") })
        }

        addOptionCard(
            "Homescreen Wallpaper Mask",
            "Edit AI cutout & depth edges for Homescreen",
            R.drawable.ic_oos_behind
        ) {
            startActivity(Intent(this, MaskEditorActivity::class.java).apply { putExtra("target", "home") })
        }

        if (File(filesDir, "bg_video.mp4").exists() || File(filesDir, "home_video.mp4").exists()) {
            addOptionCard(
                "Live Video Depth Mask",
                "Open Live Video Settings to track or edit video mask",
                R.drawable.ic_oos_video
            ) {
                startActivity(Intent(this, LiveVideoActivity::class.java))
            }
        }

        root.addView(TextView(this).apply {
            text = "ACTIVE AI MODEL (ONLY 1 ON AT A TIME)"
            textSize = 10.5f
            letterSpacing = 0.08f
            setTextColor(pal.accent)
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(dp(4), dp(8), 0, dp(8))
        })
        val aiModelSelector = AppThemeConfig.buildThreeAiModelSelectorView(
            context = this,
            onNeedDownloadAiPlus = {
                dialogRef?.dismiss()
                startActivity(Intent(this, SettingsActivity::class.java))
            }
        )
        root.addView(aiModelSelector)

        val btnCancel = MaterialButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(46)).apply {
                topMargin = dp(4)
            }
            text = "Cancel"
            textSize = 13.5f
            cornerRadius = dp(23)
            backgroundTintList = ColorStateList.valueOf(Color.parseColor("#23242C"))
            setTextColor(Color.parseColor("#E6E1E5"))
            setOnClickListener { dialogRef?.dismiss() }
        }
        root.addView(btnCancel)

        val dlg = AppThemeConfig.stylePopupDialog(
            this,
            AlertDialog.Builder(this).setView(ScrollView(this).apply { addView(root) }).create()
        )
        dialogRef = dlg
        dlg.show()
    }

    private fun showAodDialog() {
        var cfg = AodConfig.load(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(8))
        }

        val swEnable = SwitchMaterial(this).apply {
            text = "Enable Always-On Display (on screen off)"
            setTextColor(Color.WHITE)
            isChecked = cfg.enabled
            setOnCheckedChangeListener { _, checked -> cfg = cfg.copy(enabled = checked) }
        }
        root.addView(swEnable)

        root.addView(TextView(this).apply {
            text = "AOD Style"
            textSize = 12f; setTextColor(Color.parseColor("#A0ABC0")); setPadding(0, dp(10), 0, dp(6))
        })
        val modeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val btnClockOnly = MaterialButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginEnd = dp(6) }
            text = "Clock Only"; textSize = 11f; setTextColor(Color.WHITE); cornerRadius = dp(12)
        }
        val btnFullScreen = MaterialButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f)
            text = "Full-Screen AOD"; textSize = 11f; setTextColor(Color.WHITE); cornerRadius = dp(12)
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
            text = "OLED (Pixel Shift)"; textSize = 11f; setTextColor(Color.WHITE); cornerRadius = dp(12)
        }
        val btnLcd = MaterialButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f)
            text = "LCD (Low Dim)"; textSize = 11f; setTextColor(Color.WHITE); cornerRadius = dp(12)
        }
        panelRow.addView(btnOled); panelRow.addView(btnLcd)
        root.addView(panelRow)

        val brightRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(12), 0, dp(4))
        }
        val tvBrightLabel = TextView(this).apply {
            text = "AOD Brightness (LCD uses ultra-low range)"
            textSize = 11f; setTextColor(Color.parseColor("#A0ABC0"))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val tvBrightVal = TextView(this).apply {
            text = "${cfg.brightnessPct}%"; textSize = 12f; setTextColor(AppThemeConfig.getPalette(this@MainActivity).accent)
        }
        brightRow.addView(tvBrightLabel); brightRow.addView(tvBrightVal)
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
                text = lbl; textSize = 11f; setTextColor(Color.WHITE); cornerRadius = dp(10)
                setPadding(0, 0, 0, 0)
            }
            timeoutRow.addView(b)
            timeoutBtns.add(Pair(b, sec))
        }
        root.addView(timeoutRow)

        val aodPal = AppThemeConfig.getPalette(this)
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

        AppThemeConfig.stylePopupDialog(this, AlertDialog.Builder(this)
            .setTitle("Always-On Display (OLED & LCD)")
            .setView(root)
            .setPositiveButton("Save AOD") { _, _ ->
                AodConfig.save(this, cfg)
                updateAodBadge()
                applyAodServiceState(cfg)
            }
            .setNeutralButton("Preview Now") { _, _ ->
                AodConfig.save(this, cfg)
                updateAodBadge()
                startActivity(Intent(this, AodActivity::class.java).apply { putExtra("is_live", false) })
            }
            .setNegativeButton("Cancel", null)
            .create()).show()
    }

    private fun applyAodServiceState(cfg: AodConfig) {
        val svcIntent = Intent(this, AodService::class.java)
        if (cfg.enabled) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Grant 'Display over other apps' so AOD opens on screen off", Toast.LENGTH_LONG).show()
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            }
            try {
                ContextCompat.startForegroundService(this, svcIntent)
                Toast.makeText(this, "AOD Enabled (${AodConfig.summary(this)})", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this, "AOD Saved (tap Preview to test): ${e.message}", Toast.LENGTH_SHORT).show()
            }
        } else {
            stopService(svcIntent)
            Toast.makeText(this, "AOD Disabled", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showTransitionDialog() {
        var cfg = TransitionConfig.load(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(14), dp(20), dp(8))
        }
        val btnImport = MaterialButton(this).apply {
            text = "+ Import Custom Transition (.json)"; textSize = 12f; setTextColor(Color.WHITE); cornerRadius = dp(12)
            backgroundTintList = ColorStateList.valueOf(Color.parseColor("#2A1B3D"))
            setOnClickListener { pickTransitionJson.launch(arrayOf("application/json", "text/plain", "*/*")) }
        }
        root.addView(btnImport)
        root.addView(TextView(this).apply {
            text = "Lock → Home Animation Style (Hold custom to delete)"
            textSize = 12f; setTextColor(Color.parseColor("#A0ABC0")); setPadding(0, dp(12), 0, dp(6))
        })
        val scroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val chipRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        scroll.addView(chipRow); root.addView(scroll)

        val speedRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(14), 0, dp(4)) }
        val trPal = AppThemeConfig.getPalette(this)
        val tvSpeedVal = TextView(this).apply { text = "${cfg.durationMs} ms"; textSize = 12f; setTextColor(trPal.accent) }
        speedRow.addView(TextView(this).apply {
            text = "Animation Speed (Duration)"; textSize = 12f; setTextColor(Color.parseColor("#A0ABC0"))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        speedRow.addView(tvSpeedVal); root.addView(speedRow)

        val speedSeek = SeekBar(this).apply {
            max = 140; progress = ((cfg.durationMs - 200) / 10).coerceIn(0, 140)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    val ms = 200 + p * 10; tvSpeedVal.text = "$ms ms"; cfg = cfg.copy(durationMs = ms)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        root.addView(speedSeek)

        fun rebuildChips() {
            chipRow.removeAllViews()
            for (spec in TransitionConfig.listCustom(this)) {
                val selected = cfg.customId == spec.id
                chipRow.addView(MaterialButton(this).apply {
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(38)).apply { marginEnd = dp(8) }
                    text = "★ ${spec.name}"; textSize = 11f; setTextColor(Color.WHITE); cornerRadius = dp(12)
                    backgroundTintList = ColorStateList.valueOf(Color.parseColor(if (selected) "#9333EA" else "#2C2C2E"))
                    setOnClickListener {
                        cfg = cfg.copy(mode = spec.baseMode, customId = spec.id, zoomAmount = spec.zoomAmount, slideX = spec.slideX, slideY = spec.slideY, blurStrength = spec.blurStrength, durationMs = spec.durationMs)
                        speedSeek.progress = ((cfg.durationMs - 200) / 10).coerceIn(0, 140); tvSpeedVal.text = "${cfg.durationMs} ms"
                        rebuildChips()
                    }
                    setOnLongClickListener {
                        TransitionConfig.deleteCustom(this@MainActivity, spec.id)
                        if (cfg.customId == spec.id) cfg = cfg.copy(customId = null)
                        rebuildChips(); Toast.makeText(this@MainActivity, "Deleted ${spec.name}", Toast.LENGTH_SHORT).show(); true
                    }
                })
            }
            TransitionConfig.BUILTIN_NAMES.forEachIndexed { idx, name ->
                val selected = cfg.customId == null && cfg.mode == idx
                chipRow.addView(MaterialButton(this).apply {
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(38)).apply { marginEnd = dp(8) }
                    text = name; textSize = 11f; setTextColor(if (selected) trPal.onAccent else Color.parseColor("#E6E1E5")); cornerRadius = dp(14)
                    backgroundTintList = ColorStateList.valueOf(if (selected) trPal.accent else Color.parseColor("#23242C"))
                    setOnClickListener { cfg = cfg.copy(mode = idx, customId = null, zoomAmount = 0.22f, slideX = 0f, slideY = 0f, blurStrength = 0.3f); rebuildChips() }
                })
            }
        }
        rebuildChips()

        AppThemeConfig.stylePopupDialog(this, AlertDialog.Builder(this)
            .setTitle("Lock → Home Transition")
            .setView(root)
            .setPositiveButton("Save Transition") { _, _ ->
                TransitionConfig.save(this, cfg); updateTransitionBadge()
                Toast.makeText(this, "Transition saved (${cfg.durationMs}ms)", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null).create()).show()
    }

    private fun applyLiveWallpaper() {
        val hasStatic = File(filesDir, "photo.png").exists() || File(filesDir, "home_photo.png").exists()
        if (!hasStatic) {
            Toast.makeText(this, "Pick a Static Lockscreen or Homescreen photo first!", Toast.LENGTH_SHORT).show()
            return
        }
        getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE).edit()
            .putBoolean("use_video_bg", false)
            .apply()
        val staticAod = AodConfig.load(this, false)
        if (staticAod.enabled) {
            try { ContextCompat.startForegroundService(this, Intent(this, AodService::class.java)) } catch (_: Exception) {}
        } else {
            try { stopService(Intent(this, AodService::class.java)) } catch (_: Exception) {}
        }
        try {
            val intent = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).apply {
                putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, ComponentName(this@MainActivity, SpatialWallpaperService::class.java))
            }
            startActivity(intent)
        } catch (_: Exception) {
            try { startActivity(Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER)) }
            catch (e: Exception) { Toast.makeText(this, "Could not open Wallpaper Picker: ${e.message}", Toast.LENGTH_LONG).show() }
        }
    }

    private fun loadBothPreviews() {
        lifecycleScope.launch {
            val cfg = ClockConfig.load(this@MainActivity)
            val lock = DepthGenerator.loadActivePreview(this@MainActivity, "lock")
            if (lock != null) {
                lockPreviewView.previewTarget = "lock"
                lockPreviewView.setImageAndMask(lock.first, lock.second)
                lockPreviewView.clockPreviewConfig = cfg
                lockPreviewView.previewTextItems = CustomTextStore.load(this@MainActivity, "lock")
                lockEmptyHint.visibility = View.GONE
            } else lockEmptyHint.visibility = View.VISIBLE

            val home = DepthGenerator.loadActivePreview(this@MainActivity, "home")
            if (home != null) {
                homePreviewView.previewTarget = "home"
                homePreviewView.setImageAndMask(home.first, home.second)
                homePreviewView.clockPreviewConfig = cfg
                homePreviewView.previewTextItems = CustomTextStore.load(this@MainActivity, "home")
                homeEmptyHint.visibility = View.GONE
            } else homeEmptyHint.visibility = View.VISIBLE
        }
    }

    private fun updateDualModeBadge() {
        val on = getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE).getBoolean("use_separate_home", true)
        tvDualModeState.text = if (on) "Dual: ON" else "Dual: OFF"
    }

    private fun updateTransitionBadge() {
        val cfg = TransitionConfig.load(this)
        tvTransitionSub.text = "${TransitionConfig.getActiveLabel(this)} • ${cfg.durationMs}ms"
    }

    private fun updateAodBadge() {
        tvAodSub.text = AodConfig.summary(this)
    }

    private fun refreshRecents() {
        val items = DepthGenerator.listThemePackages(this)
        val activeId = getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE).getString("active_theme_id", null)
        recentsContainer.removeAllViews()
        recentsEmpty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE

        for (item in items) {
            val isActive = item.id == activeId
            val card = MaterialCardView(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(122), dp(184)).apply { marginEnd = dp(12) }
                radius = dp(20).toFloat(); cardElevation = 0f
                strokeWidth = dp(if (isActive) 2 else 1)
                strokeColor = if (isActive) AppThemeConfig.getPalette(this@MainActivity).accent else Color.parseColor("#2F313D")
                setCardBackgroundColor(Color.parseColor("#161618"))
            }
            val frame = FrameLayout(this)
            val splitRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
            }
            val lockImg = ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
                scaleType = ImageView.ScaleType.CENTER_CROP
                item.lockThumb?.let { setImageBitmap(BitmapFactory.decodeFile(it.absolutePath)) }
            }
            splitRow.addView(lockImg)
            if (item.homeThumb != null) {
                splitRow.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(1), LinearLayout.LayoutParams.MATCH_PARENT)
                    setBackgroundColor(Color.parseColor("#66000000"))
                })
                splitRow.addView(ImageView(this).apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    setImageBitmap(BitmapFactory.decodeFile(item.homeThumb.absolutePath))
                })
            }
            frame.addView(splitRow)
            frame.addView(TextView(this).apply {
                text = if (item.isDual) "LOCK | HOME" else "THEME"; textSize = 9f; setTextColor(Color.WHITE)
                setBackgroundColor(Color.parseColor("#AA000000")); setPadding(dp(8), dp(3), dp(8), dp(3))
                layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(8) }
            })
            card.addView(frame)
            card.setOnClickListener {
                lockProgress.visibility = View.VISIBLE
                lifecycleScope.launch {
                    val ok = DepthGenerator.applyThemePackage(this@MainActivity, item.id)
                    lockProgress.visibility = View.GONE
                    if (ok) {
                        loadBothPreviews(); updateDualModeBadge(); refreshRecents()
                        Toast.makeText(this@MainActivity, "Theme Package Loaded (Lock + Home)!", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            card.setOnLongClickListener {
                DepthGenerator.deleteThemePackage(this, item.id); refreshRecents()
                Toast.makeText(this, "Theme Package deleted", Toast.LENGTH_SHORT).show(); true
            }
            recentsContainer.addView(card)
        }
        recentsContainer.post { updateCarouselScale() }
    }

    private fun updateCarouselScale() {
        val scrollW = recentsScroll.width
        if (scrollW <= 0) return
        val centerX = recentsScroll.scrollX + scrollW * 0.5f
        for (i in 0 until recentsContainer.childCount) {
            val child = recentsContainer.getChildAt(i)
            val childCenter = (child.left + child.right) * 0.5f
            val dist = abs(centerX - childCenter) / (scrollW * 0.65f)
            val factor = (1f - dist.coerceIn(0f, 1f))
            val scale = 0.88f + factor * 0.12f
            child.scaleX = scale; child.scaleY = scale; child.alpha = 0.68f + factor * 0.32f
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
