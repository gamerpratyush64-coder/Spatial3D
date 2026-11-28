package com.boss.spatial3d

import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.os.Bundle
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.switchmaterial.SwitchMaterial
import kotlinx.coroutines.launch

class ClockStudioActivity : AppCompatActivity() {

    private lateinit var imgPreview: ImageView
    private lateinit var styleContainer: LinearLayout
    private lateinit var colorContainer: LinearLayout
    private lateinit var switchEnable: SwitchMaterial
    private lateinit var switchStacked: SwitchMaterial
    private lateinit var switchDualTone: SwitchMaterial
    private lateinit var switchBehindSubject: SwitchMaterial
    private lateinit var btnDateTop: MaterialButton
    private lateinit var btnDateBottom: MaterialButton
    private lateinit var btnDateOff: MaterialButton
    private lateinit var btnFontCond: MaterialButton
    private lateinit var btnFontSans: MaterialButton
    private lateinit var btnFontSerif: MaterialButton
    private lateinit var btnFontMono: MaterialButton
    private lateinit var seekSize: SeekBar
    private lateinit var tvSizeVal: TextView
    private lateinit var seekYPos: SeekBar
    private lateinit var tvYPosVal: TextView

    private var config = ClockConfig()
    private var previewPhoto: Bitmap? = null
    private var previewMask: Bitmap? = null
    private var fgCutout: Bitmap? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_clock_studio)

        config = ClockConfig.load(this)

        imgPreview = findViewById(R.id.imgClockPreview)
        styleContainer = findViewById(R.id.clockStyleContainer)
        colorContainer = findViewById(R.id.clockColorContainer)
        switchEnable = findViewById(R.id.switchStudioEnable)
        switchStacked = findViewById(R.id.switchStudioStacked)
        switchDualTone = findViewById(R.id.switchStudioDualTone)
        switchBehindSubject = findViewById(R.id.switchStudioBehind)
        btnDateTop = findViewById(R.id.btnDateTop)
        btnDateBottom = findViewById(R.id.btnDateBottom)
        btnDateOff = findViewById(R.id.btnDateOff)
        btnFontCond = findViewById(R.id.btnFontCond)
        btnFontSans = findViewById(R.id.btnFontSans)
        btnFontSerif = findViewById(R.id.btnFontSerif)
        btnFontMono = findViewById(R.id.btnFontMono)
        seekSize = findViewById(R.id.seekStudioSize)
        tvSizeVal = findViewById(R.id.tvStudioSizeVal)
        seekYPos = findViewById(R.id.seekStudioYPos)
        tvYPosVal = findViewById(R.id.tvStudioYPosVal)

        findViewById<MaterialButton>(R.id.btnStudioBack).setOnClickListener { finish() }
        findViewById<MaterialButton>(R.id.btnStudioReset).setOnClickListener {
            config = ClockConfig()
            syncUiFromConfig()
            renderLivePreview()
            Toast.makeText(this, "Reset to default", Toast.LENGTH_SHORT).show()
        }
        findViewById<MaterialButton>(R.id.btnStudioApply).setOnClickListener {
            ClockConfig.save(this, config)
            Toast.makeText(this, "Clock face saved!", Toast.LENGTH_SHORT).show()
            finish()
        }

        switchEnable.setOnCheckedChangeListener { _, checked ->
            config = config.copy(enabled = checked)
            renderLivePreview()
        }
        switchStacked.setOnCheckedChangeListener { _, checked ->
            config = config.copy(stacked = checked)
            renderLivePreview()
        }
        switchDualTone.setOnCheckedChangeListener { _, checked ->
            config = config.copy(dualTone = checked)
            renderLivePreview()
        }
        switchBehindSubject.setOnCheckedChangeListener { _, checked ->
            config = config.copy(behindSubject = checked)
            renderLivePreview()
        }

        btnDateTop.setOnClickListener { config = config.copy(datePos = 0); updateDateButtons(); renderLivePreview() }
        btnDateBottom.setOnClickListener { config = config.copy(datePos = 1); updateDateButtons(); renderLivePreview() }
        btnDateOff.setOnClickListener { config = config.copy(datePos = 2); updateDateButtons(); renderLivePreview() }

        btnFontCond.setOnClickListener { config = config.copy(fontId = 0); updateFontButtons(); renderLivePreview() }
        btnFontSans.setOnClickListener { config = config.copy(fontId = 1); updateFontButtons(); renderLivePreview() }
        btnFontSerif.setOnClickListener { config = config.copy(fontId = 2); updateFontButtons(); renderLivePreview() }
        btnFontMono.setOnClickListener { config = config.copy(fontId = 3); updateFontButtons(); renderLivePreview() }

        seekSize.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                val factor = 0.55f + (p / 100f) * 0.95f
                tvSizeVal.text = "${(factor * 100).toInt()}%"
                config = config.copy(sizeFactor = factor)
                renderLivePreview()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        seekYPos.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                val pct = 15 + p
                tvYPosVal.text = "$pct%"
                config = config.copy(yPos = pct / 100f)
                renderLivePreview()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        syncUiFromConfig()

        lifecycleScope.launch {
            val active = DepthGenerator.loadActivePreview(this@ClockStudioActivity)
            if (active != null) {
                previewPhoto = active.first
                previewMask = active.second
                fgCutout = buildForegroundCutout(active.first, active.second)
            }
            renderLivePreview()
        }
    }

    private fun buildForegroundCutout(photo: Bitmap, mask: Bitmap): Bitmap {
        val w = photo.width
        val h = photo.height
        val scaledMask = if (mask.width != w || mask.height != h) {
            Bitmap.createScaledBitmap(mask, w, h, true)
        } else mask
        val n = w * h
        val pArr = IntArray(n)
        val mArr = IntArray(n)
        photo.getPixels(pArr, 0, w, 0, 0, w, h)
        scaledMask.getPixels(mArr, 0, w, 0, 0, w, h)
        if (scaledMask !== mask) scaledMask.recycle()
        for (i in 0 until n) {
            val a = Color.red(mArr[i])
            pArr[i] = (pArr[i] and 0x00FFFFFF) or (a shl 24)
        }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(pArr, 0, w, 0, 0, w, h)
        return out
    }

    private fun syncUiFromConfig() {
        switchEnable.isChecked = config.enabled
        switchStacked.isChecked = config.stacked
        switchDualTone.isChecked = config.dualTone
        switchBehindSubject.isChecked = config.behindSubject

        val sizeProg = ((config.sizeFactor - 0.55f) / 0.95f * 100f).toInt().coerceIn(0, 100)
        seekSize.progress = sizeProg
        tvSizeVal.text = "${(config.sizeFactor * 100).toInt()}%"

        val yProg = ((config.yPos * 100f) - 15f).toInt().coerceIn(0, 65)
        seekYPos.progress = yProg
        tvYPosVal.text = "${15 + yProg}%"

        buildStyleChips()
        buildColorSwatches()
        updateDateButtons()
        updateFontButtons()
    }

    private fun buildStyleChips() {
        styleContainer.removeAllViews()
        ClockStyleRenderer.STYLE_NAMES.forEachIndexed { idx, name ->
            val selected = config.style == idx
            val btn = MaterialButton(this).apply {
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    dp(42)
                )
                lp.marginEnd = dp(8)
                layoutParams = lp
                text = name
                textSize = 12f
                setTextColor(Color.WHITE)
                cornerRadius = dp(14)
                backgroundTintList = ColorStateList.valueOf(
                    Color.parseColor(if (selected) "#FF3B5C" else "#1E2533")
                )
                setOnClickListener {
                    config = config.copy(style = idx)
                    buildStyleChips()
                    renderLivePreview()
                }
            }
            styleContainer.addView(btn)
        }
    }

    private fun buildColorSwatches() {
        colorContainer.removeAllViews()
        ClockStyleRenderer.PRESET_COLORS.forEach { colorVal ->
            val selected = config.colorInt == colorVal
            val card = MaterialCardView(this).apply {
                val lp = LinearLayout.LayoutParams(dp(38), dp(38))
                lp.marginEnd = dp(10)
                layoutParams = lp
                radius = dp(19).toFloat()
                setCardBackgroundColor(colorVal)
                strokeWidth = dp(if (selected) 3 else 1)
                strokeColor = Color.parseColor(if (selected) "#FF3B5C" else "#475569")
                setOnClickListener {
                    config = config.copy(colorInt = colorVal)
                    buildColorSwatches()
                    renderLivePreview()
                }
            }
            colorContainer.addView(card)
        }
    }

    private fun updateDateButtons() {
        val active = ColorStateList.valueOf(Color.parseColor("#FF3B5C"))
        val inactive = ColorStateList.valueOf(Color.parseColor("#1E2533"))
        btnDateTop.backgroundTintList = if (config.datePos == 0) active else inactive
        btnDateBottom.backgroundTintList = if (config.datePos == 1) active else inactive
        btnDateOff.backgroundTintList = if (config.datePos == 2) active else inactive
    }

    private fun updateFontButtons() {
        val active = ColorStateList.valueOf(Color.parseColor("#0284C7"))
        val inactive = ColorStateList.valueOf(Color.parseColor("#1E2533"))
        btnFontCond.backgroundTintList = if (config.fontId == 0) active else inactive
        btnFontSans.backgroundTintList = if (config.fontId == 1) active else inactive
        btnFontSerif.backgroundTintList = if (config.fontId == 2) active else inactive
        btnFontMono.backgroundTintList = if (config.fontId == 3) active else inactive
    }

    private fun renderLivePreview() {
        val w = 540
        val h = 1120
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.parseColor("#0D1017"))

        val photo = previewPhoto
        if (photo != null) {
            drawCenterCrop(canvas, photo, w, h)
        }

        if (config.behindSubject) {
            ClockStyleRenderer.drawClock(canvas, w, h, config)
            fgCutout?.let { drawCenterCrop(canvas, it, w, h) }
        } else {
            fgCutout?.let { drawCenterCrop(canvas, it, w, h) }
            ClockStyleRenderer.drawClock(canvas, w, h, config)
        }

        imgPreview.setImageBitmap(out)
    }

    private fun drawCenterCrop(canvas: Canvas, bmp: Bitmap, dstW: Int, dstH: Int) {
        val scale = maxOf(dstW.toFloat() / bmp.width, dstH.toFloat() / bmp.height)
        val dw = bmp.width * scale
        val dh = bmp.height * scale
        val left = (dstW - dw) * 0.5f
        val top = (dstH - dh) * 0.5f
        val dst = android.graphics.RectF(left, top, left + dw, top + dh)
        canvas.drawBitmap(bmp, null, dst, null)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
