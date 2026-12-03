package com.boss.spatial3d

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.switchmaterial.SwitchMaterial
import kotlinx.coroutines.launch

class SettingsActivity : AppCompatActivity() {

    private var renderMode = 0
    private var antiShimmer = true
    private var liteMask = true
    private var gyroEnabled = true
    private var snappyGyro = true
    private var lockOverlayEnabled = false
    private var lowRamMode = false
    private var lowRamScalePct = 55
    private var chosenThemeIdx = 0
    private var chosenBtnScale = 1.0f
    private var chosenTxtScale = 1.0f

    private lateinit var btnOnDemand: MaterialButton
    private lateinit var btnContinuous: MaterialButton
    private lateinit var tvRenderHint: TextView
    private lateinit var swShimmer: SwitchMaterial
    private lateinit var swLiteMask: SwitchMaterial
    private lateinit var swGyro: SwitchMaterial
    private lateinit var swSnappyGyro: SwitchMaterial
    private lateinit var swLockOverlay: SwitchMaterial
    private lateinit var swLowRam: SwitchMaterial
    private lateinit var cardResScale: MaterialCardView
    private lateinit var tvResScaleVal: TextView
    private lateinit var seekResScale: SeekBar
    private lateinit var tvResSummary: TextView
    private lateinit var themeSwatchRow: LinearLayout
    private lateinit var tvBtnScaleVal: TextView
    private lateinit var seekBtnScale: SeekBar
    private lateinit var tvTxtScaleVal: TextView
    private lateinit var seekTxtScale: SeekBar
    private lateinit var tvAiStatus: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        val prefs = getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
        renderMode = prefs.getInt("render_mode", 0)
        antiShimmer = prefs.getBoolean("anti_shimmer", true)
        liteMask = prefs.getBoolean("lite_mask_ram", true)
        gyroEnabled = prefs.getBoolean("gyro_enabled", true)
        snappyGyro = prefs.getBoolean("snappy_gyro", true)
        lockOverlayEnabled = LockOverlayService.isEnabled(this)
        lowRamMode = AppThemeConfig.isLowRamMode(this)
        lowRamScalePct = AppThemeConfig.getResolutionScalePercent(this)
        chosenThemeIdx = AppThemeConfig.getPaletteIndex(this)
        chosenBtnScale = AppThemeConfig.getButtonScale(this)
        chosenTxtScale = AppThemeConfig.getTextScale(this)

        btnOnDemand = findViewById(R.id.btnSetOnDemand)
        btnContinuous = findViewById(R.id.btnSetContinuous)
        tvRenderHint = findViewById(R.id.tvSetRenderHint)
        swShimmer = findViewById(R.id.swSetShimmer)
        swLiteMask = findViewById(R.id.swSetLiteMask)
        swGyro = findViewById(R.id.swSetGyro)
        swSnappyGyro = findViewById(R.id.swSetSnappyGyro)
        swLockOverlay = findViewById(R.id.swSetLockOverlay)
        swLowRam = findViewById(R.id.swSetLowRam)
        cardResScale = findViewById(R.id.cardSetResScale)
        tvResScaleVal = findViewById(R.id.tvSetResScaleVal)
        seekResScale = findViewById(R.id.seekSetResScale)
        tvResSummary = findViewById(R.id.tvSetResSummary)
        themeSwatchRow = findViewById(R.id.setThemeSwatchRow)
        tvBtnScaleVal = findViewById(R.id.tvSetBtnScaleVal)
        seekBtnScale = findViewById(R.id.seekSetBtnScale)
        tvTxtScaleVal = findViewById(R.id.tvSetTxtScaleVal)
        seekTxtScale = findViewById(R.id.seekSetTxtScale)
        tvAiStatus = findViewById(R.id.tvSetAiStatus)

        findViewById<MaterialButton>(R.id.btnSettingsBack).setOnClickListener { finish() }
        findViewById<MaterialButton>(R.id.btnSetCancel).setOnClickListener { finish() }

        val totalRamGb = String.format(java.util.Locale.US, "%.1f", AppThemeConfig.getDeviceTotalRamGb(this))
        findViewById<TextView>(R.id.tvSetRamDetected).text =
            "Detected: ${totalRamGb} GB RAM • Unlocks custom resolution & AI scale"

        swShimmer.isChecked = antiShimmer
        swLiteMask.isChecked = liteMask
        swGyro.isChecked = gyroEnabled
        swSnappyGyro.isChecked = snappyGyro
        swLockOverlay.isChecked = lockOverlayEnabled
        swLowRam.isChecked = lowRamMode
        cardResScale.visibility = View.VISIBLE

        swShimmer.setOnCheckedChangeListener { _, c -> antiShimmer = c }
        swLiteMask.setOnCheckedChangeListener { _, c -> liteMask = c }
        swGyro.setOnCheckedChangeListener { _, c -> gyroEnabled = c }
        swSnappyGyro.setOnCheckedChangeListener { _, c -> snappyGyro = c }
        swLockOverlay.setOnCheckedChangeListener { _, c -> lockOverlayEnabled = c }
        swLowRam.setOnCheckedChangeListener { _, c ->
            lowRamMode = c
            lowRamScalePct = if (c) 55 else 100
            seekResScale.progress = ((lowRamScalePct - 35) / 5).coerceIn(0, 13)
            tvResScaleVal.text = "$lowRamScalePct%"
            tvResSummary.text = AppThemeConfig.formatResolutionScaleSummary(this, lowRamScalePct, lowRamMode)
        }

        tvResScaleVal.text = "$lowRamScalePct%"
        tvResSummary.text = AppThemeConfig.formatResolutionScaleSummary(this@SettingsActivity, lowRamScalePct, lowRamMode)
        seekResScale.progress = ((lowRamScalePct - 35) / 5).coerceIn(0, 13)
        seekResScale.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                lowRamScalePct = (35 + p * 5).coerceIn(35, 100)
                tvResScaleVal.text = "$lowRamScalePct%"
                tvResSummary.text = AppThemeConfig.formatResolutionScaleSummary(this@SettingsActivity, lowRamScalePct, lowRamMode)
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        btnOnDemand.setOnClickListener { renderMode = 0; syncModeBtns() }
        btnContinuous.setOnClickListener { renderMode = 1; syncModeBtns() }

        tvBtnScaleVal.text = "${(chosenBtnScale * 100).toInt()}%"
        seekBtnScale.progress = ((chosenBtnScale - 0.85f) * 100f).toInt().coerceIn(0, 40)
        seekBtnScale.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                chosenBtnScale = 0.85f + p / 100f
                tvBtnScaleVal.text = "${(chosenBtnScale * 100).toInt()}%"
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        tvTxtScaleVal.text = "${(chosenTxtScale * 100).toInt()}%"
        seekTxtScale.progress = ((chosenTxtScale - 0.85f) * 100f).toInt().coerceIn(0, 40)
        seekTxtScale.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                chosenTxtScale = 0.85f + p / 100f
                tvTxtScaleVal.text = "${(chosenTxtScale * 100).toInt()}%"
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        findViewById<LinearLayout>(R.id.rowSetRemoveOsClock).setOnClickListener {
            AppThemeConfig.showRemoveOsClockDialog(this)
        }

        findViewById<MaterialCardView>(R.id.cardSetAiModules).setOnClickListener {
            showAiModelsDialog()
        }

        findViewById<MaterialButton>(R.id.btnSetSave).setOnClickListener {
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

            if (lockOverlayEnabled && !Settings.canDrawOverlays(this)) {
                LockOverlayService.setEnabled(this, true)
                Toast.makeText(this, "Grant 'Display over other apps' for Spatial3D to activate Lock Overlay", Toast.LENGTH_LONG).show()
                try {
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                } catch (_: Exception) {}
            } else {
                LockOverlayService.setEnabled(this, lockOverlayEnabled)
                Toast.makeText(this, "Settings saved!", Toast.LENGTH_SHORT).show()
            }
            finish()
        }

        rebuildThemeSwatches()
        syncModeBtns()
        refreshAiSummary()
        UiAnimator.animateScreenEntrance(this)
        findViewById<View>(android.R.id.content)?.let { UiAnimator.attachSpringPress(it) }
    }

    override fun onResume() {
        super.onResume()
        AppThemeConfig.applyToActivity(this)
        applyAccentToHeaders()
        syncModeBtns()
        refreshAiSummary()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun activePal(): ThemePalette =
        AppThemeConfig.PALETTES.getOrElse(chosenThemeIdx) { AppThemeConfig.PALETTES[0] }

    private fun applyAccentToHeaders() {
        val pal = activePal()
        listOf(R.id.tvSetHdrEngine, R.id.tvSetHdrCompat, R.id.tvSetHdrTheme).forEach { id ->
            findViewById<TextView>(id).setTextColor(pal.accent)
        }
        tvResScaleVal.setTextColor(pal.accent)
        tvBtnScaleVal.setTextColor(pal.accent)
        tvTxtScaleVal.setTextColor(pal.accent)
    }

    private fun syncModeBtns() {
        val pal = activePal()
        val onBg = ColorStateList.valueOf(pal.accent)
        val offBg = ColorStateList.valueOf(Color.parseColor("#242630"))
        btnOnDemand.backgroundTintList = if (renderMode == 0) onBg else offBg
        btnOnDemand.setTextColor(if (renderMode == 0) pal.onAccent else Color.parseColor("#E6E1E5"))
        btnContinuous.backgroundTintList = if (renderMode == 1) onBg else offBg
        btnContinuous.setTextColor(if (renderMode == 1) pal.onAccent else Color.parseColor("#E6E1E5"))
        tvRenderHint.text = if (renderMode == 0) {
            "GPU sleeps when phone is still; wakes instantly on tilt or transition."
        } else {
            "Constant 60 FPS rendering while Lockscreen or Homescreen is visible."
        }
    }

    private fun rebuildThemeSwatches() {
        themeSwatchRow.removeAllViews()
        AppThemeConfig.PALETTES.forEachIndexed { idx, pal ->
            val sel = idx == chosenThemeIdx
            themeSwatchRow.addView(MaterialCardView(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(44), dp(38)).apply { marginEnd = dp(8) }
                radius = dp(13).toFloat()
                setCardBackgroundColor(pal.accent)
                strokeWidth = dp(if (sel) 3 else 1)
                strokeColor = if (sel) Color.WHITE else Color.parseColor("#3E404C")
                setOnClickListener {
                    chosenThemeIdx = idx
                    rebuildThemeSwatches()
                    applyAccentToHeaders()
                    syncModeBtns()
                }
            })
        }
    }

    private fun refreshAiSummary() {
        val activeName = AppThemeConfig.getAiModelLabel(AppThemeConfig.getActiveAiModel(this))
        val r = OnnxAiEngine.isRmbgReady(this)
        val m = OnnxAiEngine.isMiganReady(this)
        val pack = if (r && m) "AI Plus Pack Installed ✓" else "AI Plus Pack Not Downloaded"
        tvAiStatus.text = "Active: $activeName • $pack"
    }

    private fun showAiModelsDialog() {
        val pal = activePal()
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
                radius = dp(16).toFloat()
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
                gravity = Gravity.CENTER_VERTICAL
            }
            val titleCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            titleCol.addView(TextView(this).apply {
                text = title; textSize = 13.5f; setTextColor(Color.WHITE)
                setTypeface(null, android.graphics.Typeface.BOLD)
            })
            val tvBadge = TextView(this).apply {
                text = "$sizeLabel • Checking..."; textSize = 11f; setPadding(0, dp(2), 0, 0)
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
                text = subtitle; textSize = 11.5f; setTextColor(Color.parseColor("#CAC4D0"))
                setLineSpacing(2f, 1.15f); setPadding(0, dp(6), 0, 0)
            })
            card.addView(inner)
            return Triple(card, tvBadge, sw)
        }

        val (rmbgCard, tvRmbgBadge, swRmbg) = buildModelCard(
            "RMBG-1.4 Auto-Cutout", "44 MB",
            "Studio-grade neural subject segmentation for cars, hair, and AI Magic Circle."
        ) { OnnxAiEngine.setRmbgEnabled(this, it) }

        val (miganCard, tvMiganBadge, swMigan) = buildModelCard(
            "MI-GAN Magic Eraser", "28 MB",
            "Generative neural background reconstruction & crop boundary outpainting."
        ) { OnnxAiEngine.setMiganEnabled(this, it) }

        val progBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(10)).apply {
                topMargin = dp(4); bottomMargin = dp(6)
            }
            max = 100
            progressTintList = ColorStateList.valueOf(pal.accent)
            visibility = View.GONE
        }
        val tvProg = TextView(this).apply {
            textSize = 11.5f; setTextColor(pal.accent); setPadding(dp(2), 0, 0, dp(8)); visibility = View.GONE
        }

        val btnDownloadAll = MaterialButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(46)).apply {
                topMargin = dp(4); bottomMargin = dp(10)
            }
            text = "Download Pro AI Pack (~72 MB)"; textSize = 12.5f; cornerRadius = dp(23)
            backgroundTintList = ColorStateList.valueOf(pal.accent); setTextColor(pal.onAccent)
        }
        val btnReprocess = MaterialButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(44)).apply {
                bottomMargin = dp(10)
            }
            text = "Re-Run AI on Current Wallpapers"; textSize = 12f; cornerRadius = dp(22)
            backgroundTintList = ColorStateList.valueOf(Color.parseColor("#2B2930")); setTextColor(Color.parseColor("#E6E1E5"))
        }
        val btnDeleteModels = MaterialButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(42))
            text = "Delete Downloaded AI Models"; textSize = 12f; cornerRadius = dp(21)
            backgroundTintList = ColorStateList.valueOf(Color.parseColor("#3B1D22")); setTextColor(Color.parseColor("#FFB4AB"))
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
            refreshAiSummary()
        }

        swRmbg.setOnCheckedChangeListener { _, checked -> OnnxAiEngine.setRmbgEnabled(this, checked); refreshStatus() }
        swMigan.setOnCheckedChangeListener { _, checked -> OnnxAiEngine.setMiganEnabled(this, checked); refreshStatus() }

        refreshStatus()
        root.addView(TextView(this).apply {
            text = "ACTIVE SEGMENTATION MODEL (1 AT A TIME)"
            textSize = 10.5f
            letterSpacing = 0.08f
            setTextColor(pal.accent)
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(dp(2), 0, 0, dp(8))
        })
        root.addView(AppThemeConfig.buildThreeAiModelSelectorView(
            context = this,
            onNeedDownloadAiPlus = { btnDownloadAll.performClick() },
            onChanged = { refreshStatus() }
        ))
        root.addView(miganCard)
        root.addView(progBar)
        root.addView(tvProg)
        root.addView(btnDownloadAll)
        root.addView(btnReprocess)
        root.addView(btnDeleteModels)

        val dlg = AppThemeConfig.stylePopupDialog(this, AlertDialog.Builder(this)
            .setTitle("Pro AI Modules (ONNX)")
            .setView(ScrollView(this).apply { addView(root) })
            .setNegativeButton("Done", null)
            .create())

        btnDeleteModels.setOnClickListener {
            AppThemeConfig.stylePopupDialog(this, AlertDialog.Builder(this)
                .setTitle("Delete Pro AI Models?")
                .setMessage("This will permanently remove the downloaded RMBG-1.4 and MI-GAN model files (~72 MB).\n\nTip: You can also just toggle a module OFF above to keep it saved.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Delete") { _, _ ->
                    OnnxAiEngine.deleteModels(this)
                    refreshStatus()
                    Toast.makeText(this, "AI models deleted (~72 MB freed)", Toast.LENGTH_SHORT).show()
                }
                .create()).show()
        }

        btnDownloadAll.setOnClickListener {
            btnDownloadAll.isEnabled = false
            btnReprocess.isEnabled = false
            btnDeleteModels.isEnabled = false
            progBar.visibility = View.VISIBLE
            tvProg.visibility = View.VISIBLE
            lifecycleScope.launch {
                try {
                    if (!OnnxAiEngine.isRmbgReady(this@SettingsActivity)) {
                        tvProg.text = "Downloading RMBG-1.4 Auto-Cutout (44 MB)..."
                        OnnxAiEngine.downloadRmbg(this@SettingsActivity) { pct ->
                            runOnUiThread { progBar.progress = pct; tvProg.text = "Downloading RMBG-1.4 Auto-Cutout: $pct%" }
                        }
                        OnnxAiEngine.setRmbgEnabled(this@SettingsActivity, true)
                    }
                    if (!OnnxAiEngine.isMiganReady(this@SettingsActivity)) {
                        tvProg.text = "Downloading MI-GAN AI Magic Eraser (28 MB)..."
                        OnnxAiEngine.downloadMigan(this@SettingsActivity) { pct ->
                            runOnUiThread { progBar.progress = pct; tvProg.text = "Downloading MI-GAN AI Magic Eraser: $pct%" }
                        }
                        OnnxAiEngine.setMiganEnabled(this@SettingsActivity, true)
                    }
                    tvProg.text = "Pro AI Ready!"
                    Toast.makeText(this@SettingsActivity, "RMBG-1.4 & MI-GAN AI Installed!", Toast.LENGTH_LONG).show()
                } catch (e: Exception) {
                    tvProg.text = "Download failed: ${e.message}"
                    Toast.makeText(this@SettingsActivity, "Download error: ${e.message}", Toast.LENGTH_LONG).show()
                } finally {
                    progBar.visibility = View.GONE
                    btnDeleteModels.isEnabled = true
                    refreshStatus()
                }
            }
        }

        btnReprocess.setOnClickListener {
            dlg.dismiss()
            Toast.makeText(this, "Re-processing wallpapers with active AI...", Toast.LENGTH_SHORT).show()
            lifecycleScope.launch {
                try {
                    DepthGenerator.reprocessCurrentWithAi(this@SettingsActivity, "lock")
                    DepthGenerator.reprocessCurrentWithAi(this@SettingsActivity, "home")
                    Toast.makeText(this@SettingsActivity, "Re-processed with active AI modules!", Toast.LENGTH_LONG).show()
                } catch (e: Exception) {
                    Toast.makeText(this@SettingsActivity, "AI Error: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }

        dlg.show()
    }
}
