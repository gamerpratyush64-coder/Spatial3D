package com.boss.spatial3d

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.switchmaterial.SwitchMaterial
import kotlinx.coroutines.launch

class ClockStudioActivity : AppCompatActivity() {

    private lateinit var tvStudioTitle: TextView
    private lateinit var clockPreviewView: ClockPreviewView
    private lateinit var optionsDrawer: LinearLayout
    private lateinit var optionsScroll: ScrollView
    private lateinit var drawerHandleBar: LinearLayout
    private lateinit var tvDrawerToggleHint: TextView
    private lateinit var seekOptionsSlider: SeekBar

    private lateinit var studioTabRow: LinearLayout
    private lateinit var btnTabClock: MaterialButton
    private lateinit var btnTabText: MaterialButton
    private lateinit var clockOptionsGroup: LinearLayout
    private lateinit var textOptionsGroup: LinearLayout

    // Multi-Text controls (NO EditText inside sliders — double-tap / hold on screen opens keyboard!)
    private lateinit var textItemsChipsContainer: LinearLayout
    private lateinit var btnAddTextPill: MaterialButton
    private lateinit var btnDeleteTextPill: MaterialButton
    private lateinit var textFontContainer: LinearLayout
    private lateinit var textColorContainer: LinearLayout
    private lateinit var seekTextAlpha: SeekBar
    private lateinit var tvTextAlphaVal: TextView
    private lateinit var seekTextSize: SeekBar
    private lateinit var tvTextSizeVal: TextView
    private lateinit var btnTextDepthBehind: MaterialButton
    private lateinit var btnTextDepthFront: MaterialButton

    // Clock controls
    private lateinit var styleContainer: LinearLayout
    private lateinit var colorContainer: LinearLayout
    private lateinit var autoChipsRow: LinearLayout
    private lateinit var btnImportClock: MaterialButton
    private lateinit var btnImportFont: MaterialButton
    private lateinit var btnFaceWide: MaterialButton
    private lateinit var btnFaceStacked: MaterialButton
    private lateinit var btnAlignLeft: MaterialButton
    private lateinit var btnAlignCenter: MaterialButton
    private lateinit var btnAlignRight: MaterialButton
    private lateinit var btnInfoAuto: MaterialButton
    private lateinit var btnInfoDate: MaterialButton
    private lateinit var btnInfoOff: MaterialButton
    private lateinit var btnChipBattery: MaterialButton
    private lateinit var btnChipAlarm: MaterialButton
    private lateinit var btnChipWeekday: MaterialButton
    private lateinit var btnDepthBehind: MaterialButton
    private lateinit var btnDepthFront: MaterialButton
    private lateinit var btnDateTop: MaterialButton
    private lateinit var btnDateBottom: MaterialButton
    private lateinit var btnDateOff: MaterialButton
    private lateinit var clockFontContainer: LinearLayout
    private lateinit var switchEnable: SwitchMaterial
    private lateinit var switchShowOnHome: SwitchMaterial
    private lateinit var switchDualTone: SwitchMaterial
    private lateinit var switchAdaptiveResize: SwitchMaterial
    private lateinit var seekClockAlpha: SeekBar
    private lateinit var tvClockAlphaVal: TextView
    private lateinit var seekSize: SeekBar
    private lateinit var tvSizeVal: TextView
    private lateinit var seekYPos: SeekBar
    private lateinit var tvYPosVal: TextView
    private lateinit var seekClockRotX: SeekBar
    private lateinit var tvClockRotXVal: TextView
    private lateinit var seekClockRotY: SeekBar
    private lateinit var tvClockRotYVal: TextView
    private lateinit var seekClockRotZ: SeekBar
    private lateinit var tvClockRotZVal: TextView
    private lateinit var btnResetClock3d: MaterialButton
    private lateinit var seekTextRotX: SeekBar
    private lateinit var tvTextRotXVal: TextView
    private lateinit var seekTextRotY: SeekBar
    private lateinit var tvTextRotYVal: TextView
    private lateinit var seekTextRotZ: SeekBar
    private lateinit var tvTextRotZVal: TextView
    private lateinit var btnResetText3d: MaterialButton

    private var targetMode = "lock"
    private var isLiveMode = false
    private fun textStoreKey(): String = if (isLiveMode) (if (targetMode == "home") "live_home" else "live_lock") else targetMode
    private var config = ClockConfig()
    private var textItems = mutableListOf<CustomTextItem>()
    private var selectedTextId: String? = null
    private var activeTab = "clock" // "clock" or "text"

    private var suppressSeekCallbacks = false
    private var isDrawerOpen = false
    private var loadedPhotoBmp: Bitmap? = null
    private var handleDownY = 0f

    private val pickClockJson = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                val spec = ClockStyleRenderer.importCustomClockJson(this, uri)
                config = config.copy(customClockId = spec.id)
                buildStyleChips()
                updatePreview()
                Toast.makeText(this, "Imported clock: ${spec.name}", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this, "Invalid clock JSON: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private val pickFontFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                val path = ClockStyleRenderer.importCustomFont(this, uri)
                config = config.copy(customFontPath = path, fontId = 4)
                updateSelectedText { it.copy(fontId = 8) }
                buildTextFontChips()
                buildClockFontChips()
                updateToggleButtons()
                updatePreview()
                Toast.makeText(this, "Custom font loaded!", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this, "Invalid font file: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_clock_studio)

        targetMode = intent.getStringExtra("target") ?: "lock"
        isLiveMode = intent.getBooleanExtra("is_live", false)
        config = ClockConfig.load(this, isLiveMode)
        textItems = CustomTextStore.load(this, textStoreKey())
        selectedTextId = textItems.firstOrNull()?.id
        activeTab = if (targetMode == "home") "text" else "clock"

        tvStudioTitle = findViewById(R.id.tvStudioTitle)
        clockPreviewView = findViewById(R.id.clockPreviewView)
        optionsDrawer = findViewById(R.id.optionsDrawer)
        optionsScroll = findViewById(R.id.optionsScroll)
        drawerHandleBar = findViewById(R.id.drawerHandleBar)
        tvDrawerToggleHint = findViewById(R.id.tvDrawerToggleHint)
        seekOptionsSlider = findViewById(R.id.seekOptionsSlider)

        studioTabRow = findViewById(R.id.studioTabRow)
        btnTabClock = findViewById(R.id.btnTabClock)
        btnTabText = findViewById(R.id.btnTabText)
        clockOptionsGroup = findViewById(R.id.clockOptionsGroup)
        textOptionsGroup = findViewById(R.id.textOptionsGroup)

        textItemsChipsContainer = findViewById(R.id.textItemsChipsContainer)
        btnAddTextPill = findViewById(R.id.btnAddTextPill)
        btnDeleteTextPill = findViewById(R.id.btnDeleteTextPill)
        textFontContainer = findViewById(R.id.textFontContainer)
        textColorContainer = findViewById(R.id.textColorContainer)
        seekTextAlpha = findViewById(R.id.seekCustomTextAlpha)
        tvTextAlphaVal = findViewById(R.id.tvCustomTextAlphaVal)
        seekTextSize = findViewById(R.id.seekCustomTextSize)
        tvTextSizeVal = findViewById(R.id.tvCustomTextSizeVal)
        btnTextDepthBehind = findViewById(R.id.btnTextDepthBehind)
        btnTextDepthFront = findViewById(R.id.btnTextDepthFront)

        styleContainer = findViewById(R.id.clockStyleContainer)
        colorContainer = findViewById(R.id.clockColorContainer)
        autoChipsRow = findViewById(R.id.autoChipsRow)
        btnImportClock = findViewById(R.id.btnImportClock)
        btnImportFont = findViewById(R.id.btnImportFont)
        btnFaceWide = findViewById(R.id.btnFaceWide)
        btnFaceStacked = findViewById(R.id.btnFaceStacked)
        btnAlignLeft = findViewById(R.id.btnAlignLeft)
        btnAlignCenter = findViewById(R.id.btnAlignCenter)
        btnAlignRight = findViewById(R.id.btnAlignRight)
        btnInfoAuto = findViewById(R.id.btnInfoAuto)
        btnInfoDate = findViewById(R.id.btnInfoDate)
        btnInfoOff = findViewById(R.id.btnInfoOff)
        btnChipBattery = findViewById(R.id.btnChipBattery)
        btnChipAlarm = findViewById(R.id.btnChipAlarm)
        btnChipWeekday = findViewById(R.id.btnChipWeekday)
        btnDepthBehind = findViewById(R.id.btnDepthBehind)
        btnDepthFront = findViewById(R.id.btnDepthFront)
        btnDateTop = findViewById(R.id.btnDateTop)
        btnDateBottom = findViewById(R.id.btnDateBottom)
        btnDateOff = findViewById(R.id.btnDateOff)
        clockFontContainer = findViewById(R.id.clockFontContainer)
        switchEnable = findViewById(R.id.switchStudioEnable)
        switchShowOnHome = findViewById(R.id.switchStudioShowOnHome)
        switchDualTone = findViewById(R.id.switchStudioDualTone)
        switchAdaptiveResize = findViewById(R.id.switchStudioAdaptiveResize)
        seekClockAlpha = findViewById(R.id.seekClockAlpha)
        tvClockAlphaVal = findViewById(R.id.tvClockAlphaVal)
        seekSize = findViewById(R.id.seekStudioSize)
        tvSizeVal = findViewById(R.id.tvStudioSizeVal)
        seekYPos = findViewById(R.id.seekStudioYPos)
        tvYPosVal = findViewById(R.id.tvStudioYPosVal)
        seekClockRotX = findViewById(R.id.seekClockRotX)
        tvClockRotXVal = findViewById(R.id.tvClockRotXVal)
        seekClockRotY = findViewById(R.id.seekClockRotY)
        tvClockRotYVal = findViewById(R.id.tvClockRotYVal)
        seekClockRotZ = findViewById(R.id.seekClockRotZ)
        tvClockRotZVal = findViewById(R.id.tvClockRotZVal)
        btnResetClock3d = findViewById(R.id.btnResetClock3d)
        seekTextRotX = findViewById(R.id.seekTextRotX)
        tvTextRotXVal = findViewById(R.id.tvTextRotXVal)
        seekTextRotY = findViewById(R.id.seekTextRotY)
        tvTextRotYVal = findViewById(R.id.tvTextRotYVal)
        seekTextRotZ = findViewById(R.id.seekTextRotZ)
        tvTextRotZVal = findViewById(R.id.tvTextRotZVal)
        btnResetText3d = findViewById(R.id.btnResetText3d)

        tvStudioTitle.text = when {
            isLiveMode && targetMode == "home" -> "Live Home Text"
            isLiveMode -> "Live Clock & Text"
            targetMode == "home" -> "Homescreen Text"
            else -> "Clock & Text"
        }
        studioTabRow.visibility = if (targetMode == "home") View.GONE else View.VISIBLE
        clockPreviewView.targetMode = targetMode

        findViewById<MaterialButton>(R.id.btnStudioBack).setOnClickListener { finish() }
        findViewById<MaterialButton>(R.id.btnTopAddText).setOnClickListener { showDirectKeyboardDialog(null) }
        findViewById<MaterialButton>(R.id.btnStudioReset).setOnClickListener {
            if (targetMode == "home") {
                textItems.clear()
                selectedTextId = null
            } else {
                config = ClockConfig()
                textItems.clear()
                selectedTextId = null
            }
            syncUiFromConfig()
            updatePreview()
            Toast.makeText(this, "Reset to default", Toast.LENGTH_SHORT).show()
        }
        findViewById<MaterialButton>(R.id.btnStudioApply).setOnClickListener {
            if (targetMode == "lock") ClockConfig.save(this, config, isLiveMode)
            CustomTextStore.save(this, textStoreKey(), textItems)
            Toast.makeText(this, if (targetMode == "home") "Homescreen Text saved!" else "Clock & Text saved!", Toast.LENGTH_SHORT).show()
            finish()
        }

        // Preview interactions: Single-tap opens options for that element, Double-tap/Hold opens Direct Keyboard!
        clockPreviewView.onElementTapped = { target, txtId ->
            if (target == ClockPreviewView.ActiveTarget.TEXT && txtId != null) {
                selectedTextId = txtId
                switchTab("text")
            } else if (targetMode == "lock") {
                switchTab("clock")
            }
            syncTextControls()
            setDrawerOpen(true)
        }
        clockPreviewView.onTextEditRequested = { item ->
            selectedTextId = item.id
            showDirectKeyboardDialog(item)
        }
        clockPreviewView.onBackgroundTapped = { if (isDrawerOpen) setDrawerOpen(false) }

        clockPreviewView.onClockTransformChanged = { x, y, size ->
            config = config.copy(xPos = x, yPos = y, sizeFactor = size)
            if (config.autoColor) {
                loadedPhotoBmp?.let { ClockStyleRenderer.computeAndSaveAutoColor(this, it, x, y) }
            }
            syncSlidersFromConfig()
        }
        clockPreviewView.onTextTransformChanged = { id, x, y, size ->
            val idx = textItems.indexOfFirst { it.id == id }
            if (idx >= 0) {
                val changedSelection = selectedTextId != id
                textItems[idx] = textItems[idx].copy(xPos = x, yPos = y, sizeFactor = size)
                selectedTextId = id
                if (changedSelection) syncTextControls() else syncTextSlidersOnly(textItems[idx])
            }
        }

        // Handle bar & bottom slider
        drawerHandleBar.setOnClickListener { setDrawerOpen(!isDrawerOpen) }
        drawerHandleBar.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> { handleDownY = ev.rawY; false }
                MotionEvent.ACTION_UP -> {
                    val dy = ev.rawY - handleDownY
                    if (dy < -40f) { setDrawerOpen(true); true }
                    else if (dy > 40f) { setDrawerOpen(false); true }
                    else false
                }
                else -> false
            }
        }
        seekOptionsSlider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                if (!fromUser) return
                if (!isDrawerOpen && p >= 65) setDrawerOpen(true)
                else if (isDrawerOpen && p <= 25) setDrawerOpen(false)
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) { sb?.progress = if (isDrawerOpen) 100 else 0 }
        })

        btnTabClock.setOnClickListener { switchTab("clock") }
        btnTabText.setOnClickListener { switchTab("text") }

        // Multi-Text actions
        btnAddTextPill.setOnClickListener { showDirectKeyboardDialog(null) }
        btnDeleteTextPill.setOnClickListener {
            val id = selectedTextId ?: return@setOnClickListener
            textItems.removeAll { it.id == id }
            selectedTextId = textItems.firstOrNull()?.id
            syncTextControls()
            updatePreview()
        }

        seekTextAlpha.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                if (suppressSeekCallbacks) return
                val pct = 15 + p
                tvTextAlphaVal.text = "$pct%"
                updateSelectedText { it.copy(alphaPct = pct) }
                updatePreview()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        seekTextSize.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                if (suppressSeekCallbacks) return
                val factor = 0.40f + (p / 100f) * 1.60f
                tvTextSizeVal.text = "${(factor * 100).toInt()}%"
                updateSelectedText { it.copy(sizeFactor = factor) }
                updatePreview()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        btnTextDepthBehind.setOnClickListener { updateSelectedText { it.copy(behindSubject = true) }; syncTextControls(); updatePreview() }
        btnTextDepthFront.setOnClickListener { updateSelectedText { it.copy(behindSubject = false) }; syncTextControls(); updatePreview() }

        // Clock controls
        findViewById<MaterialButton>(R.id.btnHideOsClock).setOnClickListener { showHideOsClockDialog() }
        btnImportClock.setOnClickListener { pickClockJson.launch(arrayOf("application/json", "text/plain", "*/*")) }
        btnImportFont.setOnClickListener { pickFontFile.launch(arrayOf("font/ttf", "font/otf", "application/octet-stream", "*/*")) }
        btnFaceWide.setOnClickListener { config = config.copy(stacked = false); updateToggleButtons(); updatePreview() }
        btnFaceStacked.setOnClickListener { config = config.copy(stacked = true); updateToggleButtons(); updatePreview() }
        btnAlignLeft.setOnClickListener { config = config.copy(alignment = 1, xPos = 0.28f); updateToggleButtons(); updatePreview() }
        btnAlignCenter.setOnClickListener { config = config.copy(alignment = 0, xPos = 0.50f); updateToggleButtons(); updatePreview() }
        btnAlignRight.setOnClickListener { config = config.copy(alignment = 2, xPos = 0.72f); updateToggleButtons(); updatePreview() }
        btnInfoAuto.setOnClickListener { config = config.copy(infoMode = 0); updateToggleButtons(); updatePreview() }
        btnInfoDate.setOnClickListener { config = config.copy(infoMode = 1); updateToggleButtons(); updatePreview() }
        btnInfoOff.setOnClickListener { config = config.copy(infoMode = 2); updateToggleButtons(); updatePreview() }
        btnChipBattery.setOnClickListener { config = config.copy(showBattery = !config.showBattery); updateToggleButtons(); updatePreview() }
        btnChipAlarm.setOnClickListener { config = config.copy(showAlarm = !config.showAlarm); updateToggleButtons(); updatePreview() }
        btnChipWeekday.setOnClickListener { config = config.copy(showWeekday = !config.showWeekday); updateToggleButtons(); updatePreview() }
        btnDepthBehind.setOnClickListener { config = config.copy(behindSubject = true); updateToggleButtons(); updatePreview() }
        btnDepthFront.setOnClickListener { config = config.copy(behindSubject = false); updateToggleButtons(); updatePreview() }
        btnDateTop.setOnClickListener { config = config.copy(datePos = 0); updateToggleButtons(); updatePreview() }
        btnDateBottom.setOnClickListener { config = config.copy(datePos = 1); updateToggleButtons(); updatePreview() }
        btnDateOff.setOnClickListener { config = config.copy(datePos = 2); updateToggleButtons(); updatePreview() }

        switchEnable.setOnCheckedChangeListener { _, checked -> config = config.copy(enabled = checked); updatePreview() }
        switchShowOnHome.setOnCheckedChangeListener { _, checked ->
            config = config.copy(showOnHome = checked, enabled = if (checked) true else config.enabled)
            if (checked && !switchEnable.isChecked) switchEnable.isChecked = true
            updatePreview()
        }
        switchDualTone.setOnCheckedChangeListener { _, checked -> config = config.copy(dualTone = checked); updatePreview() }
        switchAdaptiveResize.setOnCheckedChangeListener { _, checked -> config = config.copy(adaptiveResize = checked); updatePreview() }

        seekClockAlpha.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                if (suppressSeekCallbacks) return
                val pct = 15 + p
                tvClockAlphaVal.text = "$pct%"
                config = config.copy(clockAlphaPct = pct)
                updatePreview()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        seekSize.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                if (suppressSeekCallbacks) return
                val factor = 0.45f + (p / 100f) * 1.30f
                tvSizeVal.text = "${(factor * 100).toInt()}%"
                config = config.copy(sizeFactor = factor)
                updatePreview()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        seekYPos.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                if (suppressSeekCallbacks) return
                val pct = 12 + p
                tvYPosVal.text = "$pct%"
                config = config.copy(yPos = pct / 100f)
                updatePreview()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })


        fun bindRotSeek(sb: SeekBar, offset: Int, onDeg: (Float) -> Unit) {
            sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    if (suppressSeekCallbacks) return
                    onDeg((p - offset).toFloat())
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }

        bindRotSeek(seekClockRotX, 55) { deg ->
            tvClockRotXVal.text = "${deg.toInt()}°"
            config = config.copy(rotX = deg)
            updatePreview()
        }
        bindRotSeek(seekClockRotY, 55) { deg ->
            tvClockRotYVal.text = "${deg.toInt()}°"
            config = config.copy(rotY = deg)
            updatePreview()
        }
        bindRotSeek(seekClockRotZ, 180) { deg ->
            tvClockRotZVal.text = "${deg.toInt()}°"
            config = config.copy(rotZ = deg)
            updatePreview()
        }
        btnResetClock3d.setOnClickListener {
            config = config.copy(rotX = 0f, rotY = 0f, rotZ = 0f)
            syncSlidersFromConfig()
            updatePreview()
        }
        val resetClockX = View.OnClickListener { config = config.copy(rotX = 0f); syncSlidersFromConfig(); updatePreview() }
        val resetClockY = View.OnClickListener { config = config.copy(rotY = 0f); syncSlidersFromConfig(); updatePreview() }
        val resetClockZ = View.OnClickListener { config = config.copy(rotZ = 0f); syncSlidersFromConfig(); updatePreview() }
        findViewById<MaterialButton>(R.id.btnResetClockRotX).setOnClickListener(resetClockX)
        findViewById<MaterialButton>(R.id.btnResetClockRotY).setOnClickListener(resetClockY)
        findViewById<MaterialButton>(R.id.btnResetClockRotZ).setOnClickListener(resetClockZ)
        tvClockRotXVal.setOnClickListener(resetClockX)
        tvClockRotYVal.setOnClickListener(resetClockY)
        tvClockRotZVal.setOnClickListener(resetClockZ)

        bindRotSeek(seekTextRotX, 55) { deg ->
            tvTextRotXVal.text = "${deg.toInt()}°"
            updateSelectedText { it.copy(rotX = deg) }
            updatePreview()
        }
        bindRotSeek(seekTextRotY, 55) { deg ->
            tvTextRotYVal.text = "${deg.toInt()}°"
            updateSelectedText { it.copy(rotY = deg) }
            updatePreview()
        }
        bindRotSeek(seekTextRotZ, 180) { deg ->
            tvTextRotZVal.text = "${deg.toInt()}°"
            updateSelectedText { it.copy(rotZ = deg) }
            updatePreview()
        }
        btnResetText3d.setOnClickListener {
            updateSelectedText { it.copy(rotX = 0f, rotY = 0f, rotZ = 0f) }
            syncTextSlidersOnly(textItems.firstOrNull { it.id == selectedTextId })
            updatePreview()
        }
        val resetTextX = View.OnClickListener { updateSelectedText { it.copy(rotX = 0f) }; syncTextSlidersOnly(textItems.firstOrNull { it.id == selectedTextId }); updatePreview() }
        val resetTextY = View.OnClickListener { updateSelectedText { it.copy(rotY = 0f) }; syncTextSlidersOnly(textItems.firstOrNull { it.id == selectedTextId }); updatePreview() }
        val resetTextZ = View.OnClickListener { updateSelectedText { it.copy(rotZ = 0f) }; syncTextSlidersOnly(textItems.firstOrNull { it.id == selectedTextId }); updatePreview() }
        findViewById<MaterialButton>(R.id.btnResetTextRotX).setOnClickListener(resetTextX)
        findViewById<MaterialButton>(R.id.btnResetTextRotY).setOnClickListener(resetTextY)
        findViewById<MaterialButton>(R.id.btnResetTextRotZ).setOnClickListener(resetTextZ)
        tvTextRotXVal.setOnClickListener(resetTextX)
        tvTextRotYVal.setOnClickListener(resetTextY)
        tvTextRotZVal.setOnClickListener(resetTextZ)

        setDrawerOpen(false)
        switchTab(activeTab)
        syncUiFromConfig()
        updatePreview()

        lifecycleScope.launch {
            val useVideo = isLiveMode
            val lockVid = java.io.File(filesDir, "bg_video.mp4")
            val homeVid = java.io.File(filesDir, "home_video.mp4")
            val videoFile = if (targetMode == "home" && homeVid.exists()) homeVid else if (lockVid.exists()) lockVid else homeVid
            if (useVideo && videoFile.exists()) {
                val vidTarget = if (targetMode == "home" && homeVid.exists()) "home_video" else "lock_video"
                val vidMaskFile = java.io.File(filesDir, "${vidTarget}_depth.png")
                if (!vidMaskFile.exists()) {
                    DepthGenerator.generateVideoDepthMask(
                        this@ClockStudioActivity,
                        videoFile,
                        if (vidTarget == "home_video") "home" else "lock"
                    )
                }
                val vidActive = DepthGenerator.loadActivePreview(this@ClockStudioActivity, vidTarget)
                if (vidActive != null) {
                    loadedPhotoBmp = vidActive.first
                    val fg = buildForegroundCutout(vidActive.first, vidActive.second)
                    clockPreviewView.setWallpaperLayers(vidActive.first, fg)
                    if (config.autoColor) {
                        ClockStyleRenderer.computeAndSaveAutoColor(this@ClockStudioActivity, vidActive.first, config.xPos, config.yPos)
                        buildColorSwatches()
                        updatePreview()
                    }
                    return@launch
                }
                val frame = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    try {
                        val mmr = android.media.MediaMetadataRetriever()
                        mmr.setDataSource(videoFile.absolutePath)
                        val bmp = mmr.getFrameAtTime(0L, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                        mmr.release()
                        bmp
                    } catch (_: Throwable) { null }
                }
                if (frame != null) {
                    loadedPhotoBmp = frame
                    clockPreviewView.setWallpaperLayers(frame, null)
                    if (config.autoColor) {
                        ClockStyleRenderer.computeAndSaveAutoColor(this@ClockStudioActivity, frame, config.xPos, config.yPos)
                        buildColorSwatches()
                        updatePreview()
                    }
                    return@launch
                }
            }

            val active = DepthGenerator.loadActivePreview(this@ClockStudioActivity, targetMode)
            if (active != null) {
                loadedPhotoBmp = active.first
                val fg = buildForegroundCutout(active.first, active.second)
                clockPreviewView.setWallpaperLayers(active.first, fg)
                if (config.autoColor) {
                    ClockStyleRenderer.computeAndSaveAutoColor(this@ClockStudioActivity, active.first, config.xPos, config.yPos)
                    buildColorSwatches()
                    updatePreview()
                }
            }
        }
    }

    // Direct Keyboard Dialog opened when double-tapping / holding text on screen or tapping "+ Text"

    private fun showHideOsClockDialog() {
        val brand = (android.os.Build.MANUFACTURER ?: "Android").trim()
        val lower = brand.lowercase()

        val guide = when {
            lower.contains("samsung") -> """
                Detected: Samsung (One UI)

                Method 1 (Cleanest — No Shadow):
                1. Install Good Lock → ClockFace from Galaxy Store.
                2. Open ClockFace → Lock screen → Create your own (+).
                3. Delete the default clock, add Text with a single space (" "), save & Apply.

                Method 2 (Fastest — One UI 7/8+):
                1. Long-press Lock screen → tap Clock → Color Wheel.
                2. Slide Opacity to 0% and shrink clock to smallest size.
            """.trimIndent()
            lower.contains("xiaomi") || lower.contains("redmi") || lower.contains("poco") -> """
                Detected: $brand (HyperOS / MIUI)

                1. Open Themes app → search "Invisible Clock" or "Blank Lockscreen" and apply to Lock style.
                2. Or long-press Lock screen → Customize → pick minimal clock and set opacity/size to minimum.
                3. On custom ROMs (AxionOS / AOSP): Settings → Lock screen → disable default clock or use Minimal style.
            """.trimIndent()
            lower.contains("vivo") || lower.contains("iqoo") -> """
                Detected: $brand (FuntouchOS / OriginOS)

                1. Open Settings → Lock screen & wallpaper → Lock screen settings → Lock screen style.
                2. Pick the smallest/cleanest clock style, or long-press the lock screen to shrink/fade the clock.
                3. If FuntouchOS doesn't allow hiding the clock completely, tap "Use OS Clock Instead" below so your Spatial3D 3D wallpaper & Custom Text work with zero clock overlap!
            """.trimIndent()
            lower.contains("oneplus") || lower.contains("oppo") || lower.contains("realme") -> """
                Detected: $brand (OxygenOS / ColorOS / Realme UI)

                1. Settings → Wallpapers & style → Flux themes / Lock screen clock.
                2. Pick the smallest clock or set clock color transparency to minimum.
                3. Or tap "Use OS Clock Instead" below to keep the native Flux clock with Spatial3D's 3D depth wallpaper.
            """.trimIndent()
            else -> """
                Detected: $brand (Android)

                Android restricts third-party apps from removing the system lockscreen clock directly.
                1. Tap "Open Lock Settings" below to hide or minimize the clock in your ROM/OS settings.
                2. Or tap "Use OS Clock Instead" to hide Spatial3D's clock so only your clean OS clock shows over the 3D wallpaper.
            """.trimIndent()
        }

        val adbCmd = "adb shell settings put secure lock_screen_show_notifications 0"

        val pal = AppThemeConfig.getPalette(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(8))
        }
        root.addView(TextView(this).apply {
            text = guide
            textSize = 12f
            setTextColor(Color.parseColor("#E6E1E5"))
            setLineSpacing(3f, 1.15f)
            setPadding(0, 0, 0, dp(12))
        })

        val btnForceRoot = MaterialButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(46)).apply { bottomMargin = dp(8) }
            text = "⚡ Force Remove OS Clock (Root / su)"
            textSize = 12f; cornerRadius = dp(13)
            backgroundTintList = ColorStateList.valueOf(pal.accent)
            setTextColor(pal.onAccent)
            setOnClickListener {
                val (ok, msg) = AppThemeConfig.runForceOsClockRoot(hide = true)
                Toast.makeText(this@ClockStudioActivity, msg, Toast.LENGTH_LONG).show()
            }
        }
        val btnRestoreRoot = MaterialButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(42)).apply { bottomMargin = dp(8) }
            text = "↩ Restore Default OS Clock (Root)"
            textSize = 11.5f; cornerRadius = dp(13)
            backgroundTintList = ColorStateList.valueOf(Color.parseColor("#2B2930"))
            setTextColor(Color.parseColor("#E6E1E5"))
            setOnClickListener {
                val (_, msg) = AppThemeConfig.runForceOsClockRoot(hide = false)
                Toast.makeText(this@ClockStudioActivity, msg, Toast.LENGTH_LONG).show()
            }
        }
        val btnCopyAdb = MaterialButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(42))
            text = "📋 Copy Non-Root ADB / Shizuku Command"
            textSize = 11.5f; cornerRadius = dp(13)
            backgroundTintList = ColorStateList.valueOf(pal.container)
            setTextColor(pal.onContainer)
            setOnClickListener {
                val cb = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cb.setPrimaryClip(android.content.ClipData.newPlainText("ADB Hide Clock", AppThemeConfig.getAdbForceHideCommand()))
                Toast.makeText(this@ClockStudioActivity, "ADB command copied! Run via PC ADB or Shizuku.", Toast.LENGTH_LONG).show()
            }
        }
        root.addView(btnForceRoot)
        root.addView(btnRestoreRoot)
        root.addView(btnCopyAdb)

        AlertDialog.Builder(this)
            .setTitle("Force Disable Default OS Clock")
            .setView(root)
            .setPositiveButton("Open Lock Settings") { _, _ ->
                try {
                    startActivity(android.content.Intent(android.provider.Settings.ACTION_DISPLAY_SETTINGS))
                } catch (_: Exception) {
                    try { startActivity(android.content.Intent(android.provider.Settings.ACTION_SETTINGS)) } catch (_: Exception) {}
                }
            }
            .setNeutralButton("Use OS Clock Instead") { _, _ ->
                config = config.copy(enabled = false)
                switchEnable.isChecked = false
                updatePreview()
                Toast.makeText(this, "Spatial3D clock hidden — no overlap with OS clock!", Toast.LENGTH_LONG).show()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showDirectKeyboardDialog(existing: CustomTextItem?) {
        val input = EditText(this).apply {
            setText(existing?.text ?: "")
            hint = "Type custom text (use Enter for lines)"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#938F99"))
            setPadding(dp(18), dp(14), dp(18), dp(14))
            setSelection(text.length)
        }
        val builder = AlertDialog.Builder(this)
            .setTitle(if (existing == null) "Add Custom Text" else "Edit Text")
            .setView(input)
            .setPositiveButton("Done") { _, _ ->
                val txt = input.text.toString().trim()
                if (existing == null) {
                    if (txt.isNotEmpty()) {
                        val yOff = (0.58f + (textItems.size % 3) * 0.11f).coerceAtMost(0.84f)
                        val newItem = CustomTextItem(
                            id = "txt_${System.currentTimeMillis()}",
                            text = txt,
                            xPos = 0.50f,
                            yPos = yOff,
                            colorInt = config.colorInt
                        )
                        textItems.add(newItem)
                        selectedTextId = newItem.id
                        switchTab("text")
                        syncTextControls()
                        updatePreview()
                    }
                } else {
                    if (txt.isEmpty()) {
                        textItems.removeAll { it.id == existing.id }
                        selectedTextId = textItems.firstOrNull()?.id
                    } else {
                        val idx = textItems.indexOfFirst { it.id == existing.id }
                        if (idx >= 0) textItems[idx] = textItems[idx].copy(text = txt)
                    }
                    syncTextControls()
                    updatePreview()
                }
            }
            .setNegativeButton("Cancel", null)

        if (existing != null) {
            builder.setNeutralButton("Delete") { _, _ ->
                textItems.removeAll { it.id == existing.id }
                selectedTextId = textItems.firstOrNull()?.id
                syncTextControls()
                updatePreview()
            }
        }

        val dlg = builder.create()
        dlg.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        dlg.show()
        input.requestFocus()
    }

    private fun updateSelectedText(transform: (CustomTextItem) -> CustomTextItem) {
        val id = selectedTextId ?: return
        val idx = textItems.indexOfFirst { it.id == id }
        if (idx >= 0) textItems[idx] = transform(textItems[idx])
    }

    private fun switchTab(tab: String) {
        activeTab = if (targetMode == "home") "text" else tab
        clockOptionsGroup.visibility = if (activeTab == "clock") View.VISIBLE else View.GONE
        textOptionsGroup.visibility = if (activeTab == "text") View.VISIBLE else View.GONE

        val pal = AppThemeConfig.getPalette(this)
        val onBg = ColorStateList.valueOf(pal.accent)
        val offBg = ColorStateList.valueOf(Color.parseColor("#2B2930"))
        val onFg = pal.onAccent
        val offFg = Color.parseColor("#E6E1E5")
        btnTabClock.backgroundTintList = if (activeTab == "clock") onBg else offBg
        btnTabClock.setTextColor(if (activeTab == "clock") onFg else offFg)
        btnTabClock.iconTint = ColorStateList.valueOf(if (activeTab == "clock") onFg else offFg)
        btnTabText.backgroundTintList = if (activeTab == "text") onBg else offBg
        btnTabText.setTextColor(if (activeTab == "text") onFg else offFg)
        btnTabText.iconTint = ColorStateList.valueOf(if (activeTab == "text") onFg else offFg)
    }

    private fun setDrawerOpen(open: Boolean) {
        isDrawerOpen = open
        if (open) {
            // Open halfway so ~50% of the wallpaper preview remains clearly visible!
            val halfTrayH = (resources.displayMetrics.heightPixels * 0.28f).toInt().coerceIn(dp(175), dp(245))
            val lp = optionsScroll.layoutParams
            if (lp.height != halfTrayH) {
                lp.height = halfTrayH
                optionsScroll.layoutParams = lp
            }
        }
        optionsScroll.visibility = if (open) View.VISIBLE else View.GONE
        studioTabRow.visibility = if (open && targetMode != "home") View.VISIBLE else View.GONE
        tvDrawerToggleHint.text = if (open) "▼ Swipe down or tap wallpaper to hide" else "▲ Tap or swipe up to style"
    }

    private fun updatePreview() {
        clockPreviewView.config = config
        clockPreviewView.textItems = textItems.toMutableList()
        clockPreviewView.selectedTextId = selectedTextId
        clockPreviewView.invalidate()
    }

    private fun syncSlidersFromConfig() {
        suppressSeekCallbacks = true
        seekClockAlpha.progress = (config.clockAlphaPct - 15).coerceIn(0, 85)
        tvClockAlphaVal.text = "${config.clockAlphaPct}%"
        seekSize.progress = ((config.sizeFactor - 0.45f) / 1.30f * 100f).toInt().coerceIn(0, 100)
        tvSizeVal.text = "${(config.sizeFactor * 100).toInt()}%"
        val yProg = ((config.yPos * 100f) - 12f).toInt().coerceIn(0, 74)
        seekYPos.progress = yProg
        tvYPosVal.text = "${12 + yProg}%"
        seekClockRotX.progress = (config.rotX.toInt() + 55).coerceIn(0, 110)
        tvClockRotXVal.text = "${config.rotX.toInt()}°"
        seekClockRotY.progress = (config.rotY.toInt() + 55).coerceIn(0, 110)
        tvClockRotYVal.text = "${config.rotY.toInt()}°"
        seekClockRotZ.progress = (config.rotZ.toInt() + 180).coerceIn(0, 360)
        tvClockRotZVal.text = "${config.rotZ.toInt()}°"
        suppressSeekCallbacks = false
    }

    private fun syncTextSlidersOnly(sel: CustomTextItem?) {
        suppressSeekCallbacks = true
        val alpha = sel?.alphaPct ?: 90
        seekTextAlpha.progress = (alpha - 15).coerceIn(0, 85)
        tvTextAlphaVal.text = "$alpha%"
        val sz = sel?.sizeFactor ?: 1.0f
        seekTextSize.progress = ((sz - 0.40f) / 1.60f * 100f).toInt().coerceIn(0, 100)
        tvTextSizeVal.text = "${(sz * 100).toInt()}%"
        val rx = sel?.rotX?.toInt() ?: 0
        val ry = sel?.rotY?.toInt() ?: 0
        val rz = sel?.rotZ?.toInt() ?: 0
        seekTextRotX.progress = (rx + 55).coerceIn(0, 110); tvTextRotXVal.text = "${rx}°"
        seekTextRotY.progress = (ry + 55).coerceIn(0, 110); tvTextRotYVal.text = "${ry}°"
        seekTextRotZ.progress = (rz + 180).coerceIn(0, 360); tvTextRotZVal.text = "${rz}°"
        suppressSeekCallbacks = false
    }

    private fun syncTextControls() {
        val sel = textItems.firstOrNull { it.id == selectedTextId }
        btnDeleteTextPill.isEnabled = sel != null
        btnDeleteTextPill.alpha = if (sel != null) 1f else 0.4f

        buildTextItemChips()
        buildTextFontChips()
        buildTextColorSwatches()

        suppressSeekCallbacks = true
        val alpha = sel?.alphaPct ?: 90
        seekTextAlpha.progress = (alpha - 15).coerceIn(0, 85)
        tvTextAlphaVal.text = "$alpha%"

        val sz = sel?.sizeFactor ?: 1.0f
        seekTextSize.progress = ((sz - 0.40f) / 1.60f * 100f).toInt().coerceIn(0, 100)
        tvTextSizeVal.text = "${(sz * 100).toInt()}%"
        val rx = sel?.rotX?.toInt() ?: 0
        val ry = sel?.rotY?.toInt() ?: 0
        val rz = sel?.rotZ?.toInt() ?: 0
        seekTextRotX.progress = (rx + 55).coerceIn(0, 110); tvTextRotXVal.text = "${rx}°"
        seekTextRotY.progress = (ry + 55).coerceIn(0, 110); tvTextRotYVal.text = "${ry}°"
        seekTextRotZ.progress = (rz + 180).coerceIn(0, 360); tvTextRotZVal.text = "${rz}°"
        suppressSeekCallbacks = false

        val pal = AppThemeConfig.getPalette(this)
        val onBg = ColorStateList.valueOf(pal.accent)
        val offBg = ColorStateList.valueOf(Color.parseColor("#2B2930"))
        val behind = sel?.behindSubject ?: true
        btnTextDepthBehind.backgroundTintList = if (behind) onBg else offBg
        btnTextDepthBehind.setTextColor(if (behind) pal.onAccent else Color.parseColor("#E6E1E5"))
        btnTextDepthBehind.iconTint = ColorStateList.valueOf(if (behind) pal.onAccent else Color.parseColor("#E6E1E5"))
        btnTextDepthFront.backgroundTintList = if (!behind) onBg else offBg
        btnTextDepthFront.setTextColor(if (!behind) pal.onAccent else Color.parseColor("#E6E1E5"))
        btnTextDepthFront.iconTint = ColorStateList.valueOf(if (!behind) pal.onAccent else Color.parseColor("#E6E1E5"))
    }

    private fun buildTextItemChips() {
        textItemsChipsContainer.removeAllViews()
        if (textItems.isEmpty()) {
            textItemsChipsContainer.addView(TextView(this).apply {
                text = "Tap '+ Text' above to add custom text (double-tap text on screen to edit)"
                textSize = 12.5f
                setTextColor(Color.parseColor("#938F99"))
            })
            return
        }
        textItems.forEachIndexed { idx, item ->
            val selected = item.id == selectedTextId
            val preview = item.text.replace("\n", " ").take(14)
            textItemsChipsContainer.addView(MaterialButton(this).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(44)).apply { marginEnd = dp(8) }
                text = "#${idx + 1} $preview"
                textSize = 12.5f
                cornerRadius = dp(13)
                val pal = AppThemeConfig.getPalette(this@ClockStudioActivity)
                backgroundTintList = ColorStateList.valueOf(if (selected) pal.accent else Color.parseColor("#2B2930"))
                setTextColor(if (selected) pal.onAccent else Color.parseColor("#E6E1E5"))
                setOnClickListener {
                    selectedTextId = item.id
                    syncTextControls()
                    updatePreview()
                }
                setOnLongClickListener {
                    selectedTextId = item.id
                    showDirectKeyboardDialog(item)
                    true
                }
            })
        }
    }

    private fun buildClockFontChips() {
        clockFontContainer.removeAllViews()
        val pal = AppThemeConfig.getPalette(this)
        ClockStyleRenderer.CLOCK_FONT_OPTIONS.forEach { (fontId, name) ->
            val selected = config.fontId == fontId
            val label = if (fontId == 4 && !config.customFontPath.isNullOrEmpty()) "★ Custom .ttf ✓" else name
            clockFontContainer.addView(MaterialButton(this).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40)).apply { marginEnd = dp(8) }
                text = label
                textSize = 12f
                cornerRadius = dp(12)
                insetTop = 0; insetBottom = 0
                backgroundTintList = ColorStateList.valueOf(if (selected) pal.accent else Color.parseColor("#2B2930"))
                setTextColor(if (selected) pal.onAccent else Color.parseColor("#E6E1E5"))
                setOnClickListener {
                    if (fontId == 4 && config.customFontPath.isNullOrEmpty()) {
                        pickFontFile.launch(arrayOf("font/ttf", "font/otf", "application/octet-stream", "*/*"))
                    } else {
                        config = config.copy(fontId = fontId)
                        buildClockFontChips()
                        updatePreview()
                    }
                }
                if (fontId == 4) {
                    setOnLongClickListener {
                        pickFontFile.launch(arrayOf("font/ttf", "font/otf", "application/octet-stream", "*/*"))
                        true
                    }
                }
            })
        }
    }

    private fun buildTextFontChips() {
        textFontContainer.removeAllViews()
        val activeFont = textItems.firstOrNull { it.id == selectedTextId }?.fontId ?: 0
        ClockStyleRenderer.TEXT_FONT_OPTIONS.forEach { (idx, name) ->
            val selected = activeFont == idx
            textFontContainer.addView(MaterialButton(this).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(44)).apply { marginEnd = dp(6) }
                text = name; textSize = 12.5f; cornerRadius = dp(13)
                val pal = AppThemeConfig.getPalette(this@ClockStudioActivity)
                backgroundTintList = ColorStateList.valueOf(if (selected) pal.accent else Color.parseColor("#2B2930"))
                setTextColor(if (selected) pal.onAccent else Color.parseColor("#E6E1E5"))
                setOnClickListener {
                    updateSelectedText { it.copy(fontId = idx) }
                    buildTextFontChips()
                    updatePreview()
                }
            })
        }
    }

    private fun buildTextColorSwatches() {
        textColorContainer.removeAllViews()
        val selColor = textItems.firstOrNull { it.id == selectedTextId }?.colorInt ?: Color.WHITE

        val pal = AppThemeConfig.getPalette(this)
        textColorContainer.addView(MaterialCardView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(64), dp(38)).apply { marginEnd = dp(10) }
            radius = dp(12).toFloat(); setCardBackgroundColor(pal.container)
            strokeWidth = dp(1); strokeColor = pal.accent
            addView(TextView(context).apply { text = "Wheel"; textSize = 11.5f; setTextColor(pal.onContainer); gravity = Gravity.CENTER })
            setOnClickListener { showColorWheelDialog(forText = true) }
        })

        ClockStyleRenderer.PRESET_COLORS.forEach { colorVal ->
            val selected = selColor == colorVal
            textColorContainer.addView(MaterialCardView(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(38), dp(38)).apply { marginEnd = dp(10) }
                radius = dp(12).toFloat(); setCardBackgroundColor(colorVal)
                strokeWidth = dp(if (selected) 3 else 1)
                strokeColor = if (selected) pal.accent else Color.parseColor("#49454F")
                setOnClickListener {
                    updateSelectedText { it.copy(colorInt = colorVal) }
                    buildTextColorSwatches()
                    updatePreview()
                }
            })
        }
    }

    private fun showColorWheelDialog(forText: Boolean) {
        val initColor = if (forText) (textItems.firstOrNull { it.id == selectedTextId }?.colorInt ?: Color.WHITE) else config.colorInt
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(8))
            gravity = Gravity.CENTER_HORIZONTAL
        }
        val hexLabel = TextView(this).apply {
            textSize = 14f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            text = String.format("#%06X", 0xFFFFFF and initColor)
        }
        val wheel = ColorWheelView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(240), dp(240))
            setInitialColor(initColor)
        }
        val brightLabel = TextView(this).apply {
            text = "Brightness"; textSize = 13f; setTextColor(Color.parseColor("#CAC4D0")); setPadding(0, dp(12), 0, dp(4))
        }
        val brightSeek = SeekBar(this).apply {
            max = 100; val hsv = FloatArray(3); Color.colorToHSV(initColor, hsv)
            progress = (hsv[2] * 100f).toInt().coerceIn(5, 100)
        }
        var chosenColor = initColor
        wheel.onColorSelected = { c ->
            chosenColor = c; hexLabel.text = String.format("#%06X", 0xFFFFFF and c); hexLabel.setTextColor(c)
            if (forText) updateSelectedText { it.copy(colorInt = c) } else config = config.copy(autoColor = false, colorInt = c)
            updatePreview()
        }
        brightSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) { wheel.setBrightness(p / 100f) }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })
        container.addView(hexLabel); container.addView(wheel); container.addView(brightLabel); container.addView(brightSeek)
        AlertDialog.Builder(this)
            .setTitle(if (forText) "Custom Text Color" else "Custom Clock Color")
            .setView(container)
            .setPositiveButton("Use Color") { _, _ ->
                if (forText) {
                    updateSelectedText { it.copy(colorInt = chosenColor) }
                    buildTextColorSwatches()
                } else {
                    config = config.copy(autoColor = false, colorInt = chosenColor)
                    buildColorSwatches()
                }
                updatePreview()
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun buildForegroundCutout(photo: Bitmap, mask: Bitmap): Bitmap {
        val w = photo.width; val h = photo.height
        val scaledMask = if (mask.width != w || mask.height != h) Bitmap.createScaledBitmap(mask, w, h, true) else mask
        val n = w * h; val pArr = IntArray(n); val mArr = IntArray(n)
        photo.getPixels(pArr, 0, w, 0, 0, w, h); scaledMask.getPixels(mArr, 0, w, 0, 0, w, h)
        if (scaledMask !== mask) scaledMask.recycle()
        for (i in 0 until n) pArr[i] = (pArr[i] and 0x00FFFFFF) or (Color.red(mArr[i]) shl 24)
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { setPixels(pArr, 0, w, 0, 0, w, h) }
    }

    private fun syncUiFromConfig() {
        suppressSeekCallbacks = true
        switchEnable.isChecked = config.enabled
        switchShowOnHome.isChecked = config.showOnHome
        switchDualTone.isChecked = config.dualTone
        switchAdaptiveResize.isChecked = config.adaptiveResize
        suppressSeekCallbacks = false
        syncSlidersFromConfig()
        syncTextControls()
        buildStyleChips()
        buildColorSwatches()
        syncTextControls()
        updateToggleButtons()
    }

    private fun buildStyleChips() {
        styleContainer.removeAllViews()
        val pal = AppThemeConfig.getPalette(this)

        fun addVisualStyleCard(
            title: String,
            styleIdx: Int,
            customId: String?,
            selected: Boolean,
            onClick: () -> Unit,
            onLongClick: (() -> Boolean)? = null
        ) {
            val card = MaterialCardView(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(92), dp(104)).apply { marginEnd = dp(10) }
                radius = dp(14).toFloat()
                setCardBackgroundColor(Color.parseColor(if (selected) "#272833" else "#16171D"))
                strokeWidth = dp(if (selected) 2 else 1)
                strokeColor = if (selected) pal.accent else Color.parseColor("#32333E")
                cardElevation = 0f
                setOnClickListener { onClick() }
                if (onLongClick != null) setOnLongClickListener { onLongClick() }
            }

            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(6), dp(6), dp(6), dp(6))
            }

            val previewImg = ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
                scaleType = ImageView.ScaleType.FIT_CENTER
                val bmp = ClockStyleRenderer.renderStylePreviewBitmap(
                    context = this@ClockStudioActivity,
                    styleIdx = styleIdx,
                    customClockId = customId,
                    width = 164,
                    height = 122,
                    colorInt = if (selected) pal.accent else Color.WHITE
                )
                setImageBitmap(bmp)
            }

            val tvName = TextView(this).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(4)
                }
                text = title
                textSize = 10.5f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                gravity = Gravity.CENTER
                setTextColor(if (selected) pal.accent else Color.parseColor("#CAC4D0"))
                if (selected) setTypeface(null, android.graphics.Typeface.BOLD)
            }

            col.addView(previewImg)
            col.addView(tvName)
            card.addView(col)
            styleContainer.addView(card)
        }

        for (spec in ClockStyleRenderer.listCustomClocks(this)) {
            val selected = config.customClockId == spec.id
            addVisualStyleCard(
                title = "★ ${spec.name}",
                styleIdx = 0,
                customId = spec.id,
                selected = selected,
                onClick = { config = config.copy(customClockId = spec.id); buildStyleChips(); updatePreview() },
                onLongClick = {
                    ClockStyleRenderer.deleteCustomClock(this@ClockStudioActivity, spec.id)
                    if (config.customClockId == spec.id) config = config.copy(customClockId = null)
                    buildStyleChips(); updatePreview()
                    Toast.makeText(this@ClockStudioActivity, "Deleted ${spec.name}", Toast.LENGTH_SHORT).show()
                    true
                }
            )
        }

        ClockStyleRenderer.STYLE_NAMES.forEachIndexed { idx, name ->
            val selected = config.customClockId == null && config.style == idx
            addVisualStyleCard(
                title = name,
                styleIdx = idx,
                customId = null,
                selected = selected,
                onClick = { config = config.copy(style = idx, customClockId = null); buildStyleChips(); updatePreview() }
            )
        }
    }

    private fun buildColorSwatches() {
        colorContainer.removeAllViews()
        val pal = AppThemeConfig.getPalette(this)

        colorContainer.addView(MaterialCardView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(64), dp(38)).apply { marginEnd = dp(10) }
            radius = dp(12).toFloat(); setCardBackgroundColor(pal.container)
            strokeWidth = dp(1); strokeColor = pal.accent
            addView(TextView(context).apply { text = "Wheel"; textSize = 11.5f; setTextColor(pal.onContainer); gravity = Gravity.CENTER })
            setOnClickListener { showColorWheelDialog(forText = false) }
        })

        // Working Auto Color pill showing the real extracted contrast color
        val autoColor = ClockStyleRenderer.loadAutoExtractedColor(this)
        val autoLuma = 0.299 * Color.red(autoColor) + 0.587 * Color.green(autoColor) + 0.114 * Color.blue(autoColor)
        colorContainer.addView(MaterialCardView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(58), dp(38)).apply { marginEnd = dp(10) }
            radius = dp(12).toFloat()
            setCardBackgroundColor(if (config.autoColor) autoColor else Color.parseColor("#2B2930"))
            strokeWidth = dp(if (config.autoColor) 3 else 1)
            strokeColor = if (config.autoColor) pal.accent else Color.parseColor("#49454F")
            addView(TextView(context).apply {
                text = "Auto"; textSize = 11.5f; gravity = Gravity.CENTER
                setTextColor(if (config.autoColor && autoLuma > 145) Color.parseColor("#111318") else Color.WHITE)
            })
            setOnClickListener {
                val bmp = loadedPhotoBmp
                if (bmp != null) {
                    ClockStyleRenderer.computeAndSaveAutoColor(this@ClockStudioActivity, bmp, config.xPos, config.yPos)
                }
                config = config.copy(autoColor = true)
                buildColorSwatches()
                updatePreview()
            }
        })

        ClockStyleRenderer.PRESET_COLORS.forEach { colorVal ->
            val selected = !config.autoColor && config.colorInt == colorVal
            colorContainer.addView(MaterialCardView(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(38), dp(38)).apply { marginEnd = dp(10) }
                radius = dp(12).toFloat(); setCardBackgroundColor(colorVal)
                strokeWidth = dp(if (selected) 3 else 1)
                strokeColor = if (selected) pal.accent else Color.parseColor("#49454F")
                setOnClickListener { config = config.copy(autoColor = false, colorInt = colorVal); buildColorSwatches(); updatePreview() }
            })
        }
    }

    override fun onResume() {
        super.onResume()
        AppThemeConfig.applyToActivity(this)
        switchTab(activeTab)
        buildStyleChips()
        buildColorSwatches()
        updateToggleButtons()
    }

    private fun stylePill(btn: MaterialButton, selected: Boolean) {
        val pal = AppThemeConfig.getPalette(this)
        val fg = if (selected) pal.onAccent else Color.parseColor("#E6E1E5")
        btn.backgroundTintList = ColorStateList.valueOf(if (selected) pal.accent else Color.parseColor("#2B2930"))
        btn.setTextColor(fg)
        btn.iconTint = ColorStateList.valueOf(fg)
    }

    private fun updateToggleButtons() {
        stylePill(btnFaceWide, !config.stacked)
        stylePill(btnFaceStacked, config.stacked)
        stylePill(btnAlignLeft, config.alignment == 1)
        stylePill(btnAlignCenter, config.alignment == 0)
        stylePill(btnAlignRight, config.alignment == 2)
        stylePill(btnInfoAuto, config.infoMode == 0)
        stylePill(btnInfoDate, config.infoMode == 1)
        stylePill(btnInfoOff, config.infoMode == 2)
        autoChipsRow.visibility = if (config.infoMode == 0) View.VISIBLE else View.GONE
        stylePill(btnChipBattery, config.showBattery)
        stylePill(btnChipAlarm, config.showAlarm)
        stylePill(btnChipWeekday, config.showWeekday)
        stylePill(btnDepthBehind, config.behindSubject)
        stylePill(btnDepthFront, !config.behindSubject)
        stylePill(btnDateTop, config.datePos == 0)
        stylePill(btnDateBottom, config.datePos == 1)
        stylePill(btnDateOff, config.datePos == 2)
        buildClockFontChips()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
