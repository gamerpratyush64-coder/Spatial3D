package com.boss.spatial3d

import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.EditText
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

    private lateinit var clockPreviewView: ClockPreviewView
    private lateinit var optionsDrawer: LinearLayout
    private lateinit var optionsScroll: ScrollView
    private lateinit var drawerHandleBar: LinearLayout
    private lateinit var tvDrawerToggleHint: TextView
    private lateinit var seekOptionsSlider: SeekBar

    private lateinit var styleContainer: LinearLayout
    private lateinit var colorContainer: LinearLayout
    private lateinit var textFontContainer: LinearLayout
    private lateinit var autoChipsRow: LinearLayout

    private lateinit var etCustomText: EditText
    private lateinit var seekTextSize: SeekBar
    private lateinit var tvTextSizeVal: TextView
    private lateinit var seekTextY: SeekBar
    private lateinit var tvTextYVal: TextView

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
    private lateinit var btnTextDepthBehind: MaterialButton
    private lateinit var btnTextDepthFront: MaterialButton

    private lateinit var btnDateTop: MaterialButton
    private lateinit var btnDateBottom: MaterialButton
    private lateinit var btnDateOff: MaterialButton
    private lateinit var btnFontCond: MaterialButton
    private lateinit var btnFontSans: MaterialButton
    private lateinit var btnFontSerif: MaterialButton
    private lateinit var btnFontMono: MaterialButton

    private lateinit var switchEnable: SwitchMaterial
    private lateinit var switchDualTone: SwitchMaterial
    private lateinit var seekSize: SeekBar
    private lateinit var tvSizeVal: TextView
    private lateinit var seekYPos: SeekBar
    private lateinit var tvYPosVal: TextView

    private var config = ClockConfig()
    private var suppressSeekCallbacks = false
    private var isDrawerOpen = false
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
                config = config.copy(customFontPath = path, fontId = 4, customTextFontId = 8)
                buildTextFontChips()
                updateToggleButtons()
                updatePreview()
                Toast.makeText(this, "Custom font loaded for Clock & Text!", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this, "Invalid font file: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_clock_studio)

        config = ClockConfig.load(this)

        clockPreviewView = findViewById(R.id.clockPreviewView)
        optionsDrawer = findViewById(R.id.optionsDrawer)
        optionsScroll = findViewById(R.id.optionsScroll)
        drawerHandleBar = findViewById(R.id.drawerHandleBar)
        tvDrawerToggleHint = findViewById(R.id.tvDrawerToggleHint)
        seekOptionsSlider = findViewById(R.id.seekOptionsSlider)

        styleContainer = findViewById(R.id.clockStyleContainer)
        colorContainer = findViewById(R.id.clockColorContainer)
        textFontContainer = findViewById(R.id.textFontContainer)
        autoChipsRow = findViewById(R.id.autoChipsRow)

        etCustomText = findViewById(R.id.etCustomDepthText)
        seekTextSize = findViewById(R.id.seekCustomTextSize)
        tvTextSizeVal = findViewById(R.id.tvCustomTextSizeVal)
        seekTextY = findViewById(R.id.seekCustomTextY)
        tvTextYVal = findViewById(R.id.tvCustomTextYVal)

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
        btnTextDepthBehind = findViewById(R.id.btnTextDepthBehind)
        btnTextDepthFront = findViewById(R.id.btnTextDepthFront)

        btnDateTop = findViewById(R.id.btnDateTop)
        btnDateBottom = findViewById(R.id.btnDateBottom)
        btnDateOff = findViewById(R.id.btnDateOff)
        btnFontCond = findViewById(R.id.btnFontCond)
        btnFontSans = findViewById(R.id.btnFontSans)
        btnFontSerif = findViewById(R.id.btnFontSerif)
        btnFontMono = findViewById(R.id.btnFontMono)

        switchEnable = findViewById(R.id.switchStudioEnable)
        switchDualTone = findViewById(R.id.switchStudioDualTone)
        seekSize = findViewById(R.id.seekStudioSize)
        tvSizeVal = findViewById(R.id.tvStudioSizeVal)
        seekYPos = findViewById(R.id.seekStudioYPos)
        tvYPosVal = findViewById(R.id.tvStudioYPosVal)

        // Tap clock or custom text -> open options drawer! Tap background -> hide drawer!
        clockPreviewView.onElementTapped = { setDrawerOpen(true) }
        clockPreviewView.onBackgroundTapped = { if (isDrawerOpen) setDrawerOpen(false) }

        // 2-finger pinch & drag for BOTH Clock AND Custom Text
        clockPreviewView.onClockTransformChanged = { x, y, size ->
            config = config.copy(xPos = x, yPos = y, sizeFactor = size)
            syncSlidersFromConfig()
        }
        clockPreviewView.onTextTransformChanged = { x, y, size ->
            config = config.copy(customTextX = x, customTextY = y, customTextSize = size)
            syncSlidersFromConfig()
        }

        // Slide-up / tap handle bar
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

        // Slider under preview to open/close options menu
        seekOptionsSlider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                if (!fromUser) return
                if (!isDrawerOpen && p >= 65) setDrawerOpen(true)
                else if (isDrawerOpen && p <= 25) setDrawerOpen(false)
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {
                sb?.progress = if (isDrawerOpen) 100 else 0
            }
        })

        etCustomText.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (suppressSeekCallbacks) return
                try {
                    config = config.copy(customText = s?.toString() ?: "")
                    updatePreview()
                } catch (_: Exception) {}
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        seekTextSize.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                if (suppressSeekCallbacks) return
                val factor = 0.45f + (p / 100f) * 1.45f
                tvTextSizeVal.text = "${(factor * 100).toInt()}%"
                config = config.copy(customTextSize = factor)
                updatePreview()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        seekTextY.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                if (suppressSeekCallbacks) return
                val pct = 12 + p
                tvTextYVal.text = "$pct%"
                config = config.copy(customTextY = pct / 100f)
                updatePreview()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        findViewById<MaterialButton>(R.id.btnStudioBack).setOnClickListener { finish() }
        findViewById<MaterialButton>(R.id.btnStudioReset).setOnClickListener {
            config = ClockConfig()
            syncUiFromConfig()
            updatePreview()
            Toast.makeText(this, "Reset to default", Toast.LENGTH_SHORT).show()
        }
        findViewById<MaterialButton>(R.id.btnStudioApply).setOnClickListener {
            ClockConfig.save(this, config)
            Toast.makeText(this, "Flux Clock & Text saved!", Toast.LENGTH_SHORT).show()
            finish()
        }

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
        btnTextDepthBehind.setOnClickListener { config = config.copy(customTextBehind = true); updateToggleButtons(); updatePreview() }
        btnTextDepthFront.setOnClickListener { config = config.copy(customTextBehind = false); updateToggleButtons(); updatePreview() }

        btnDateTop.setOnClickListener { config = config.copy(datePos = 0); updateToggleButtons(); updatePreview() }
        btnDateBottom.setOnClickListener { config = config.copy(datePos = 1); updateToggleButtons(); updatePreview() }
        btnDateOff.setOnClickListener { config = config.copy(datePos = 2); updateToggleButtons(); updatePreview() }

        btnFontCond.setOnClickListener { config = config.copy(fontId = 0); updateToggleButtons(); updatePreview() }
        btnFontSans.setOnClickListener { config = config.copy(fontId = 1); updateToggleButtons(); updatePreview() }
        btnFontSerif.setOnClickListener { config = config.copy(fontId = 2); updateToggleButtons(); updatePreview() }
        btnFontMono.setOnClickListener { config = config.copy(fontId = 3); updateToggleButtons(); updatePreview() }

        switchEnable.setOnCheckedChangeListener { _, checked -> config = config.copy(enabled = checked); updatePreview() }
        switchDualTone.setOnCheckedChangeListener { _, checked -> config = config.copy(dualTone = checked); updatePreview() }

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

        // Start with options HIDDEN so the huge preview fills the screen
        setDrawerOpen(false)
        syncUiFromConfig()
        updatePreview()

        lifecycleScope.launch {
            val active = DepthGenerator.loadActivePreview(this@ClockStudioActivity, "lock")
            if (active != null) {
                val fg = buildForegroundCutout(active.first, active.second)
                clockPreviewView.setWallpaperLayers(active.first, fg)
            }
        }
    }

    private fun setDrawerOpen(open: Boolean) {
        isDrawerOpen = open
        optionsScroll.visibility = if (open) View.VISIBLE else View.GONE
        seekOptionsSlider.progress = if (open) 100 else 0
        tvDrawerToggleHint.text = if (open) "▼ Slide down or tap wallpaper to hide options" else "▲ Tap clock or slide to customize"
    }

    private fun updatePreview() { clockPreviewView.config = config }

    private fun syncSlidersFromConfig() {
        suppressSeekCallbacks = true
        seekSize.progress = ((config.sizeFactor - 0.45f) / 1.30f * 100f).toInt().coerceIn(0, 100)
        tvSizeVal.text = "${(config.sizeFactor * 100).toInt()}%"
        val yProg = ((config.yPos * 100f) - 12f).toInt().coerceIn(0, 74)
        seekYPos.progress = yProg
        tvYPosVal.text = "${12 + yProg}%"

        seekTextSize.progress = ((config.customTextSize - 0.45f) / 1.45f * 100f).toInt().coerceIn(0, 100)
        tvTextSizeVal.text = "${(config.customTextSize * 100).toInt()}%"
        val tyProg = ((config.customTextY * 100f) - 12f).toInt().coerceIn(0, 76)
        seekTextY.progress = tyProg
        tvTextYVal.text = "${12 + tyProg}%"
        suppressSeekCallbacks = false
    }

    private fun showColorWheelDialog() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(8))
            gravity = Gravity.CENTER_HORIZONTAL
        }
        val hexLabel = TextView(this).apply {
            textSize = 14f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            text = String.format("#%06X", 0xFFFFFF and config.colorInt)
        }
        val wheel = ColorWheelView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(240), dp(240))
            setInitialColor(config.colorInt)
        }
        val brightLabel = TextView(this).apply {
            text = "Brightness"; textSize = 12f; setTextColor(Color.parseColor("#A0ABC0")); setPadding(0, dp(12), 0, dp(4))
        }
        val brightSeek = SeekBar(this).apply {
            max = 100; val hsv = FloatArray(3); Color.colorToHSV(config.colorInt, hsv)
            progress = (hsv[2] * 100f).toInt().coerceIn(5, 100)
        }
        var chosenColor = config.colorInt
        wheel.onColorSelected = { c ->
            chosenColor = c; hexLabel.text = String.format("#%06X", 0xFFFFFF and c); hexLabel.setTextColor(c)
            config = config.copy(autoColor = false, colorInt = c); updatePreview()
        }
        brightSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) { wheel.setBrightness(p / 100f) }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })
        container.addView(hexLabel); container.addView(wheel); container.addView(brightLabel); container.addView(brightSeek)
        AlertDialog.Builder(this)
            .setTitle("Custom Clock & Text Color")
            .setView(container)
            .setPositiveButton("Use Color") { _, _ ->
                config = config.copy(autoColor = false, colorInt = chosenColor)
                buildColorSwatches(); updatePreview()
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
        etCustomText.setText(config.customText)
        switchEnable.isChecked = config.enabled
        switchDualTone.isChecked = config.dualTone
        suppressSeekCallbacks = false
        syncSlidersFromConfig()
        buildStyleChips()
        buildTextFontChips()
        buildColorSwatches()
        updateToggleButtons()
    }

    private fun buildTextFontChips() {
        textFontContainer.removeAllViews()
        ClockStyleRenderer.TEXT_FONT_NAMES.forEachIndexed { idx, name ->
            val selected = config.customTextFontId == idx
            val btn = MaterialButton(this).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(36)).apply { marginEnd = dp(6) }
                text = name; textSize = 11f; setTextColor(Color.WHITE); cornerRadius = dp(12)
                backgroundTintList = ColorStateList.valueOf(Color.parseColor(if (selected) "#0284C7" else "#2C2C2E"))
                setOnClickListener {
                    config = config.copy(customTextFontId = idx)
                    buildTextFontChips()
                    updatePreview()
                }
            }
            textFontContainer.addView(btn)
        }
    }

    private fun buildStyleChips() {
        styleContainer.removeAllViews()
        for (spec in ClockStyleRenderer.listCustomClocks(this)) {
            val selected = config.customClockId == spec.id
            val btn = MaterialButton(this).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(38)).apply { marginEnd = dp(8) }
                text = "★ ${spec.name}"; textSize = 12f; setTextColor(Color.WHITE); cornerRadius = dp(14)
                backgroundTintList = ColorStateList.valueOf(Color.parseColor(if (selected) "#9333EA" else "#1E2533"))
                setOnClickListener { config = config.copy(customClockId = spec.id); buildStyleChips(); updatePreview() }
                setOnLongClickListener {
                    ClockStyleRenderer.deleteCustomClock(this@ClockStudioActivity, spec.id)
                    if (config.customClockId == spec.id) config = config.copy(customClockId = null)
                    buildStyleChips(); updatePreview()
                    Toast.makeText(this@ClockStudioActivity, "Deleted ${spec.name}", Toast.LENGTH_SHORT).show()
                    true
                }
            }
            styleContainer.addView(btn)
        }
        ClockStyleRenderer.STYLE_NAMES.forEachIndexed { idx, name ->
            val selected = config.customClockId == null && config.style == idx
            val btn = MaterialButton(this).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(38)).apply { marginEnd = dp(8) }
                text = name; textSize = 12f; setTextColor(Color.WHITE); cornerRadius = dp(14)
                backgroundTintList = ColorStateList.valueOf(Color.parseColor(if (selected) "#FF3B5C" else "#1E2533"))
                setOnClickListener { config = config.copy(style = idx, customClockId = null); buildStyleChips(); updatePreview() }
            }
            styleContainer.addView(btn)
        }
    }

    private fun buildColorSwatches() {
        colorContainer.removeAllViews()
        val wheelCard = MaterialCardView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(64), dp(38)).apply { marginEnd = dp(10) }
            radius = dp(19).toFloat(); setCardBackgroundColor(Color.parseColor("#2A1B3D"))
            strokeWidth = dp(2); strokeColor = Color.parseColor("#A855F7")
            addView(TextView(context).apply { text = "Wheel"; textSize = 11f; setTextColor(Color.WHITE); gravity = Gravity.CENTER })
            setOnClickListener { showColorWheelDialog() }
        }
        colorContainer.addView(wheelCard)

        val autoCard = MaterialCardView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(38)).apply { marginEnd = dp(10) }
            radius = dp(19).toFloat(); setCardBackgroundColor(Color.parseColor("#1E2533"))
            strokeWidth = dp(if (config.autoColor) 3 else 1)
            strokeColor = Color.parseColor(if (config.autoColor) "#FF3B5C" else "#475569")
            addView(TextView(context).apply { text = "Auto"; textSize = 11f; setTextColor(Color.WHITE); gravity = Gravity.CENTER })
            setOnClickListener { config = config.copy(autoColor = true); buildColorSwatches(); updatePreview() }
        }
        colorContainer.addView(autoCard)

        ClockStyleRenderer.PRESET_COLORS.forEach { colorVal ->
            val selected = !config.autoColor && config.colorInt == colorVal
            val card = MaterialCardView(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(38), dp(38)).apply { marginEnd = dp(10) }
                radius = dp(19).toFloat(); setCardBackgroundColor(colorVal)
                strokeWidth = dp(if (selected) 3 else 1)
                strokeColor = Color.parseColor(if (selected) "#FF3B5C" else "#475569")
                setOnClickListener { config = config.copy(autoColor = false, colorInt = colorVal); buildColorSwatches(); updatePreview() }
            }
            colorContainer.addView(card)
        }
    }

    private fun updateToggleButtons() {
        val pink = ColorStateList.valueOf(Color.parseColor("#FF3B5C"))
        val blue = ColorStateList.valueOf(Color.parseColor("#0284C7"))
        val chipOn = ColorStateList.valueOf(Color.parseColor("#4C1D2D"))
        val off = ColorStateList.valueOf(Color.parseColor("#1E2533"))

        btnFaceWide.backgroundTintList = if (!config.stacked) pink else off
        btnFaceStacked.backgroundTintList = if (config.stacked) pink else off
        btnAlignLeft.backgroundTintList = if (config.alignment == 1) pink else off
        btnAlignCenter.backgroundTintList = if (config.alignment == 0) pink else off
        btnAlignRight.backgroundTintList = if (config.alignment == 2) pink else off
        btnInfoAuto.backgroundTintList = if (config.infoMode == 0) pink else off
        btnInfoDate.backgroundTintList = if (config.infoMode == 1) pink else off
        btnInfoOff.backgroundTintList = if (config.infoMode == 2) pink else off
        autoChipsRow.visibility = if (config.infoMode == 0) View.VISIBLE else View.GONE
        btnChipBattery.backgroundTintList = if (config.showBattery) chipOn else off
        btnChipAlarm.backgroundTintList = if (config.showAlarm) chipOn else off
        btnChipWeekday.backgroundTintList = if (config.showWeekday) chipOn else off
        btnDepthBehind.backgroundTintList = if (config.behindSubject) pink else off
        btnDepthFront.backgroundTintList = if (!config.behindSubject) pink else off
        btnTextDepthBehind.backgroundTintList = if (config.customTextBehind) pink else off
        btnTextDepthFront.backgroundTintList = if (!config.customTextBehind) pink else off
        btnDateTop.backgroundTintList = if (config.datePos == 0) pink else off
        btnDateBottom.backgroundTintList = if (config.datePos == 1) pink else off
        btnDateOff.backgroundTintList = if (config.datePos == 2) pink else off
        btnFontCond.backgroundTintList = if (config.fontId == 0) blue else off
        btnFontSans.backgroundTintList = if (config.fontId == 1) blue else off
        btnFontSerif.backgroundTintList = if (config.fontId == 2) blue else off
        btnFontMono.backgroundTintList = if (config.fontId == 3) blue else off
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
