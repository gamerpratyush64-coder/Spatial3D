package com.boss.spatial3d

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.switchmaterial.SwitchMaterial
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

class WallpaperCropActivity : AppCompatActivity() {

    private lateinit var cropView: WallpaperCropView
    private lateinit var progressBar: ProgressBar
    private lateinit var tvZoomVal: TextView
    private lateinit var seekZoom: SeekBar
    private lateinit var aspectContainer: LinearLayout
    private lateinit var switchAiOutpaint: SwitchMaterial
    private lateinit var btnSave: MaterialButton
    private lateinit var btnTopConfirm: MaterialButton

    private var target = "lock"
    private var selectedAspect = WallpaperCropView.AspectMode.SCREEN
    private var suppressSeek = false
    private var loadedBitmap: Bitmap? = null

    private val aspectItems = listOf(
        WallpaperCropView.AspectMode.SCREEN to "Screen (Fit)",
        WallpaperCropView.AspectMode.RATIO_9_16 to "9:16",
        WallpaperCropView.AspectMode.ORIGINAL to "Original",
        WallpaperCropView.AspectMode.FREE to "Free",
        WallpaperCropView.AspectMode.RATIO_16_9 to "16:9",
        WallpaperCropView.AspectMode.RATIO_1_1 to "1:1"
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_wallpaper_crop)

        target = intent.getStringExtra("target") ?: "lock"
        val uriStr = intent.getStringExtra("image_uri")
        if (uriStr.isNullOrEmpty()) {
            finish()
            return
        }

        cropView = findViewById(R.id.wallpaperCropView)
        progressBar = findViewById(R.id.cropProgressBar)
        tvZoomVal = findViewById(R.id.tvCropZoomVal)
        seekZoom = findViewById(R.id.seekCropZoom)
        aspectContainer = findViewById(R.id.cropAspectContainer)
        switchAiOutpaint = findViewById(R.id.switchCropAiOutpaint)
        btnSave = findViewById(R.id.btnCropSave)
        btnTopConfirm = findViewById(R.id.btnCropTopConfirm)

        findViewById<TextView>(R.id.tvCropTitle).text =
            if (target == "home") "Adjust Homescreen" else "Adjust Lockscreen"

        findViewById<MaterialButton>(R.id.btnCropBack).setOnClickListener { finish() }
        findViewById<MaterialButton>(R.id.btnCropCancel).setOnClickListener { finish() }
        findViewById<MaterialButton>(R.id.btnCropRotate90).setOnClickListener { cropView.rotate90() }
        findViewById<MaterialButton>(R.id.btnCropFlipH).setOnClickListener { cropView.flipHorizontal() }

        cropView.onZoomChanged = { pct ->
            suppressSeek = true
            tvZoomVal.text = "$pct%"
            seekZoom.progress = (pct - 50).coerceIn(0, 300)
            suppressSeek = false
        }

        seekZoom.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                if (suppressSeek) return
                val pct = 50 + p
                tvZoomVal.text = "$pct%"
                cropView.setZoomPercent(pct)
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        val confirmAction = View.OnClickListener { saveCropAndFinish() }
        btnSave.setOnClickListener(confirmAction)
        btnTopConfirm.setOnClickListener(confirmAction)

        buildAspectChips()
        loadSelectedPhoto(Uri.parse(uriStr))
    }

    override fun onResume() {
        super.onResume()
        AppThemeConfig.applyToActivity(this)
        buildAspectChips()
    }

    private fun loadSelectedPhoto(uri: Uri) {
        progressBar.visibility = View.VISIBLE
        btnSave.isEnabled = false
        btnTopConfirm.isEnabled = false
        lifecycleScope.launch {
            try {
                val bmp = DepthGenerator.loadUprightBitmap(this@WallpaperCropActivity, uri, maxDim = AppThemeConfig.getMaxPhotoDim(this@WallpaperCropActivity))
                loadedBitmap = bmp
                cropView.setImageBitmap(bmp)
                btnSave.isEnabled = true
                btnTopConfirm.isEnabled = true
            } catch (e: Throwable) {
                Toast.makeText(this@WallpaperCropActivity, "Failed to open photo: ${e.message}", Toast.LENGTH_LONG).show()
                finish()
            } finally {
                progressBar.visibility = View.GONE
            }
        }
    }

    private fun buildAspectChips() {
        aspectContainer.removeAllViews()
        val pal = AppThemeConfig.getPalette(this)
        aspectItems.forEach { (mode, label) ->
            val sel = mode == selectedAspect
            aspectContainer.addView(MaterialButton(this).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(38)).apply { marginEnd = dp(8) }
                text = label
                textSize = 11.5f
                cornerRadius = dp(12)
                insetTop = 0; insetBottom = 0
                backgroundTintList = ColorStateList.valueOf(if (sel) pal.accent else Color.parseColor("#2B2930"))
                setTextColor(if (sel) pal.onAccent else Color.parseColor("#E6E1E5"))
                setOnClickListener {
                    selectedAspect = mode
                    cropView.setAspectMode(mode)
                    buildAspectChips()
                }
            })
        }
    }

    private fun saveCropAndFinish() {
        if (!btnSave.isEnabled) return
        val rendered = cropView.renderCroppedWithEmptyMask(maxOutDim = AppThemeConfig.getMaxCropOutDim(this)) ?: return
        val (rawCropped, emptyMask, hasEmptyBorders) = rendered
        val useOutpaint = switchAiOutpaint.isChecked && hasEmptyBorders

        btnSave.isEnabled = false
        btnTopConfirm.isEnabled = false
        progressBar.visibility = View.VISIBLE

        lifecycleScope.launch {
            try {
                val outFile = withContext(Dispatchers.IO) {
                    val finalBmp = if (useOutpaint) {
                        val filled = OnnxAiEngine.outpaintBoundaries(this@WallpaperCropActivity, rawCropped, emptyMask)
                        if (filled !== rawCropped && !rawCropped.isRecycled) rawCropped.recycle()
                        filled
                    } else {
                        rawCropped
                    }
                    if (!emptyMask.isRecycled) emptyMask.recycle()

                    val f = File(cacheDir, "cropped_wallpaper_${System.currentTimeMillis()}.png")
                    FileOutputStream(f).use { fos ->
                        finalBmp.compress(Bitmap.CompressFormat.PNG, 100, fos)
                    }
                    if (!finalBmp.isRecycled) finalBmp.recycle()
                    OnnxAiEngine.releaseSessions()
                    f
                }

                val resIntent = Intent().apply {
                    putExtra("cropped_path", outFile.absolutePath)
                    putExtra("target", target)
                }
                setResult(RESULT_OK, resIntent)
                finish()
            } catch (e: Throwable) {
                if (!rawCropped.isRecycled) rawCropped.recycle()
                if (!emptyMask.isRecycled) emptyMask.recycle()
                Toast.makeText(this@WallpaperCropActivity, "Crop failed: ${e.message}", Toast.LENGTH_LONG).show()
                btnSave.isEnabled = true
                btnTopConfirm.isEnabled = true
            } finally {
                progressBar.visibility = View.GONE
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        loadedBitmap?.let { if (!it.isRecycled) it.recycle() }
        loadedBitmap = null
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
