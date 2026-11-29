package com.boss.spatial3d

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

class MainActivity : AppCompatActivity() {

    private lateinit var maskEditorView: MaskEditorView
    private lateinit var emptyHint: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var btnResetZoom: MaterialButton
    private lateinit var editToolbar: LinearLayout
    private lateinit var btnToolSmart: MaterialButton
    private lateinit var btnToolLasso: MaterialButton
    private lateinit var btnToolBrush: MaterialButton
    private lateinit var btnMaskUndo: MaterialButton
    private lateinit var btnBrushAdd: MaterialButton
    private lateinit var btnBrushErase: MaterialButton
    private lateinit var btnLassoIsolate: MaterialButton
    private lateinit var btnSaveMask: MaterialButton
    private lateinit var recentsEmpty: TextView
    private lateinit var recentsContainer: LinearLayout
    private lateinit var tvIntensityValue: TextView
    private lateinit var intensitySeek: SeekBar
    private lateinit var seekOpenClockSlider: SeekBar
    private lateinit var tvModeBadge: TextView

    private val pickPhoto = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            exitEditMode()
            progressBar.visibility = View.VISIBLE
            lifecycleScope.launch {
                try {
                    val (photo, mask, _) = DepthGenerator.processAndSave(this@MainActivity, uri)
                    getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
                        .edit().putBoolean("use_video_bg", false).apply()
                    maskEditorView.setImageAndMask(photo, mask)
                    maskEditorView.clockPreviewConfig = ClockConfig.load(this@MainActivity)
                    emptyHint.visibility = View.GONE
                    updateModeBadge()
                    refreshRecents()
                    Toast.makeText(this@MainActivity, "3D Depth Ready!", Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    Toast.makeText(this@MainActivity, "Error: ${e.message}", Toast.LENGTH_LONG).show()
                } finally {
                    progressBar.visibility = View.GONE
                }
            }
        }
    }

    private val pickVideo = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            exitEditMode()
            progressBar.visibility = View.VISIBLE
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
                    updateModeBadge()
                    Toast.makeText(this@MainActivity, "Live Video Wallpaper Ready! Tap Apply.", Toast.LENGTH_LONG).show()
                } catch (e: Exception) {
                    Toast.makeText(this@MainActivity, "Video Error: ${e.message}", Toast.LENGTH_LONG).show()
                } finally {
                    progressBar.visibility = View.GONE
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        maskEditorView = findViewById(R.id.maskEditorView)
        emptyHint = findViewById(R.id.emptyHint)
        progressBar = findViewById(R.id.progressBar)
        btnResetZoom = findViewById(R.id.btnResetZoom)
        editToolbar = findViewById(R.id.editToolbar)
        btnToolSmart = findViewById(R.id.btnToolSmart)
        btnToolLasso = findViewById(R.id.btnToolLasso)
        btnToolBrush = findViewById(R.id.btnToolBrush)
        btnMaskUndo = findViewById(R.id.btnMaskUndo)
        btnBrushAdd = findViewById(R.id.btnBrushAdd)
        btnBrushErase = findViewById(R.id.btnBrushErase)
        btnLassoIsolate = findViewById(R.id.btnLassoIsolate)
        btnSaveMask = findViewById(R.id.btnSaveMask)
        recentsEmpty = findViewById(R.id.recentsEmpty)
        recentsContainer = findViewById(R.id.recentsContainer)
        tvIntensityValue = findViewById(R.id.tvIntensityValue)
        intensitySeek = findViewById(R.id.intensitySeek)
        seekOpenClockSlider = findViewById(R.id.seekOpenClockSlider)
        tvModeBadge = findViewById(R.id.tvModeBadge)

        val prefs = getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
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

        // Tap directly on clock face in hero preview to open Clock Studio
        maskEditorView.onClockTapped = { openClockStudio() }

        // OxygenOS-style Slide-to-Open Clock Studio bar
        seekOpenClockSlider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                if (fromUser && p >= 82) {
                    sb?.progress = 0
                    openClockStudio()
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {
                if ((sb?.progress ?: 0) < 82) sb?.progress = 0
            }
        })

        // Hero card bottom bar: Pick Photo | Pick Video
        findViewById<TextView>(R.id.btnHeroPickPhoto).setOnClickListener {
            pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
        findViewById<TextView>(R.id.btnHeroPickVideo).setOnClickListener {
            pickVideo.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
        }

        // Bento Grid Cards
        findViewById<MaterialCardView>(R.id.cardClockStudio).setOnClickListener { openClockStudio() }
        findViewById<MaterialCardView>(R.id.cardFixMask).setOnClickListener { toggleMaskEditor() }

        // Floating white "Apply" pill on hero preview
        findViewById<MaterialButton>(R.id.btnSetWallpaper).setOnClickListener {
            val intent = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).apply {
                putExtra(
                    WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                    ComponentName(this@MainActivity, SpatialWallpaperService::class.java)
                )
            }
            startActivity(intent)
        }

        btnResetZoom.setOnClickListener { maskEditorView.resetZoom() }

        btnToolSmart.setOnClickListener {
            maskEditorView.toolMode = MaskEditorView.ToolMode.SMART_AUTO
            if (maskEditorView.editAction == MaskEditorView.EditAction.ISOLATE) maskEditorView.editAction = MaskEditorView.EditAction.ADD
            updateEditorButtons()
        }
        btnToolLasso.setOnClickListener { maskEditorView.toolMode = MaskEditorView.ToolMode.LASSO; updateEditorButtons() }
        btnToolBrush.setOnClickListener {
            maskEditorView.toolMode = MaskEditorView.ToolMode.BRUSH
            if (maskEditorView.editAction == MaskEditorView.EditAction.ISOLATE) maskEditorView.editAction = MaskEditorView.EditAction.ADD
            updateEditorButtons()
        }
        btnMaskUndo.setOnClickListener {
            if (!maskEditorView.undo()) Toast.makeText(this, "Nothing to undo", Toast.LENGTH_SHORT).show()
        }
        btnBrushAdd.setOnClickListener { maskEditorView.editAction = MaskEditorView.EditAction.ADD; updateEditorButtons() }
        btnBrushErase.setOnClickListener { maskEditorView.editAction = MaskEditorView.EditAction.ERASE; updateEditorButtons() }
        btnLassoIsolate.setOnClickListener {
            maskEditorView.toolMode = MaskEditorView.ToolMode.LASSO
            maskEditorView.editAction = MaskEditorView.EditAction.ISOLATE
            updateEditorButtons()
        }
        btnSaveMask.setOnClickListener {
            val edited = maskEditorView.exportMaskBitmap() ?: return@setOnClickListener
            progressBar.visibility = View.VISIBLE
            lifecycleScope.launch {
                try {
                    val updated = DepthGenerator.saveEditedMask(this@MainActivity, edited)
                    edited.recycle()
                    if (updated != null) {
                        maskEditorView.setImageAndMask(updated.first, updated.second)
                        maskEditorView.clockPreviewConfig = ClockConfig.load(this@MainActivity)
                    }
                    exitEditMode()
                    Toast.makeText(this@MainActivity, "Mask saved!", Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    Toast.makeText(this@MainActivity, "Error: ${e.message}", Toast.LENGTH_LONG).show()
                } finally {
                    progressBar.visibility = View.GONE
                }
            }
        }

        lifecycleScope.launch {
            val active = DepthGenerator.loadActivePreview(this@MainActivity)
            if (active != null) {
                maskEditorView.setImageAndMask(active.first, active.second)
                maskEditorView.clockPreviewConfig = ClockConfig.load(this@MainActivity)
                emptyHint.visibility = View.GONE
            }
            updateModeBadge()
            refreshRecents()
        }
    }

    override fun onResume() {
        super.onResume()
        maskEditorView.clockPreviewConfig = ClockConfig.load(this)
        updateModeBadge()
    }

    private fun openClockStudio() {
        startActivity(Intent(this, ClockStudioActivity::class.java))
    }

    private fun toggleMaskEditor() {
        if (maskEditorView.editMode) {
            exitEditMode()
        } else {
            maskEditorView.editMode = true
            maskEditorView.toolMode = MaskEditorView.ToolMode.SMART_AUTO
            maskEditorView.editAction = MaskEditorView.EditAction.ADD
            updateEditorButtons()
            editToolbar.visibility = View.VISIBLE
            btnResetZoom.visibility = View.VISIBLE
            Toast.makeText(this, "Circle object to auto-snap • Pinch 2 fingers to zoom", Toast.LENGTH_SHORT).show()
        }
    }

    private fun exitEditMode() {
        maskEditorView.editMode = false
        editToolbar.visibility = View.GONE
        btnResetZoom.visibility = View.GONE
    }

    private fun updateModeBadge() {
        val isVideo = getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE).getBoolean("use_video_bg", false)
        tvModeBadge.text = if (isVideo) "LIVE VIDEO MODE" else "3D DEPTH MODE"
    }

    private fun updateEditorButtons() {
        val inactive = ColorStateList.valueOf(Color.parseColor("#2C2C2E"))
        btnToolSmart.backgroundTintList = if (maskEditorView.toolMode == MaskEditorView.ToolMode.SMART_AUTO) ColorStateList.valueOf(Color.parseColor("#9333EA")) else inactive
        btnToolLasso.backgroundTintList = if (maskEditorView.toolMode == MaskEditorView.ToolMode.LASSO) ColorStateList.valueOf(Color.parseColor("#0284C7")) else inactive
        btnToolBrush.backgroundTintList = if (maskEditorView.toolMode == MaskEditorView.ToolMode.BRUSH) ColorStateList.valueOf(Color.parseColor("#0284C7")) else inactive

        val action = maskEditorView.editAction
        btnBrushAdd.backgroundTintList = if (action == MaskEditorView.EditAction.ADD) ColorStateList.valueOf(Color.parseColor("#00B862")) else inactive
        btnBrushErase.backgroundTintList = if (action == MaskEditorView.EditAction.ERASE) ColorStateList.valueOf(Color.parseColor("#E53955")) else inactive
        btnLassoIsolate.backgroundTintList = if (action == MaskEditorView.EditAction.ISOLATE) ColorStateList.valueOf(Color.parseColor("#0284C7")) else inactive
    }

    private fun refreshRecents() {
        val items = DepthGenerator.listRecents(this)
        val activeId = getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE).getString("active_id", null)
        recentsContainer.removeAllViews()
        recentsEmpty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE

        for (item in items) {
            val isActive = item.id == activeId
            val card = MaterialCardView(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(68), dp(112)).apply { marginEnd = dp(10) }
                radius = dp(16).toFloat(); cardElevation = 0f
                strokeWidth = dp(if (isActive) 2 else 1)
                strokeColor = Color.parseColor(if (isActive) "#FFFFFF" else "#2C2C2E")
                setCardBackgroundColor(Color.parseColor("#1C1C1E"))
            }
            val img = ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT)
                scaleType = ImageView.ScaleType.CENTER_CROP
                setImageBitmap(BitmapFactory.decodeFile(item.thumbFile.absolutePath))
            }
            card.addView(img)
            card.setOnClickListener {
                exitEditMode(); progressBar.visibility = View.VISIBLE
                lifecycleScope.launch {
                    val loaded = DepthGenerator.applyRecent(this@MainActivity, item.id)
                    if (loaded != null) {
                        getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE).edit().putBoolean("use_video_bg", false).apply()
                        maskEditorView.setImageAndMask(loaded.first, loaded.second)
                        maskEditorView.clockPreviewConfig = ClockConfig.load(this@MainActivity)
                        emptyHint.visibility = View.GONE
                        updateModeBadge(); refreshRecents()
                    }
                    progressBar.visibility = View.GONE
                }
            }
            card.setOnLongClickListener {
                DepthGenerator.deleteRecent(this, item.id); refreshRecents()
                Toast.makeText(this, "Removed from recents", Toast.LENGTH_SHORT).show()
                true
            }
            recentsContainer.addView(card)
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
