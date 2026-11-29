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
import android.widget.HorizontalScrollView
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
import kotlin.math.abs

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
    private lateinit var recentsScroll: HorizontalScrollView
    private lateinit var recentsContainer: LinearLayout
    private lateinit var tvIntensityValue: TextView
    private lateinit var intensitySeek: SeekBar
    private lateinit var tvTargetPill: TextView
    private lateinit var tvDualModeState: TextView

    private var currentTarget = "lock" // "lock" or "home"

    private val pickPhoto = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            exitEditMode()
            progressBar.visibility = View.VISIBLE
            lifecycleScope.launch {
                try {
                    val (photo, mask, _) = DepthGenerator.processAndSave(this@MainActivity, uri, currentTarget)
                    val prefs = getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE).edit()
                        .putBoolean("use_video_bg", false)
                    if (currentTarget == "home") prefs.putBoolean("use_separate_home", true)
                    prefs.apply()

                    maskEditorView.setImageAndMask(photo, mask)
                    updateClockPreviewOverlay()
                    emptyHint.visibility = View.GONE
                    updateDualModeBadge()
                    refreshRecents()
                    val label = if (currentTarget == "home") "Homescreen" else "Lockscreen"
                    Toast.makeText(this@MainActivity, "$label 3D Depth Ready!", Toast.LENGTH_SHORT).show()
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
                    Toast.makeText(this@MainActivity, "Live Video Wallpaper Ready! Tap Apply 3D.", Toast.LENGTH_LONG).show()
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
        recentsScroll = findViewById(R.id.recentsScroll)
        recentsContainer = findViewById(R.id.recentsContainer)
        tvIntensityValue = findViewById(R.id.tvIntensityValue)
        intensitySeek = findViewById(R.id.intensitySeek)
        tvTargetPill = findViewById(R.id.tvTargetPill)
        tvDualModeState = findViewById(R.id.tvDualModeState)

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

        // Tap clock on preview to open Clock Studio
        maskEditorView.onClockTapped = { openClockStudio() }

        // Toggle between Lockscreen and Homescreen preview
        tvTargetPill.setOnClickListener {
            switchTarget(if (currentTarget == "lock") "home" else "lock")
        }

        // Top-right Bento Cards
        findViewById<MaterialCardView>(R.id.cardClockStudio).setOnClickListener { openClockStudio() }
        findViewById<MaterialCardView>(R.id.cardFixMask).setOnClickListener { toggleMaskEditor() }

        // Middle 2-Column Bento Cards: Lockscreen Photo & Homescreen Photo
        findViewById<MaterialCardView>(R.id.cardPickLock).setOnClickListener {
            currentTarget = "lock"
            tvTargetPill.text = "Lockscreen >"
            pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
        findViewById<MaterialCardView>(R.id.cardPickHome).setOnClickListener {
            currentTarget = "home"
            tvTargetPill.text = "Homescreen >"
            pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }

        // Bottom 3-Column Mini Bento Tiles
        findViewById<MaterialCardView>(R.id.tileApply3D).setOnClickListener {
            val intent = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).apply {
                putExtra(
                    WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                    ComponentName(this@MainActivity, SpatialWallpaperService::class.java)
                )
            }
            startActivity(intent)
        }
        findViewById<MaterialCardView>(R.id.tileLiveVideo).setOnClickListener {
            pickVideo.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
        }
        findViewById<MaterialCardView>(R.id.tileDualMode).setOnClickListener {
            val current = prefs.getBoolean("use_separate_home", false)
            prefs.edit().putBoolean("use_separate_home", !current).apply()
            updateDualModeBadge()
            Toast.makeText(this, if (!current) "Separate Lock & Home ON" else "Same Wallpaper for Both", Toast.LENGTH_SHORT).show()
        }

        // OnePlus-style Carousel scale effect on scroll
        recentsScroll.viewTreeObserver.addOnScrollChangedListener { updateCarouselScale() }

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
                    val updated = DepthGenerator.saveEditedMask(this@MainActivity, edited, currentTarget)
                    edited.recycle()
                    if (updated != null) {
                        maskEditorView.setImageAndMask(updated.first, updated.second)
                        updateClockPreviewOverlay()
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

        updateDualModeBadge()
        loadTargetPreview()
    }

    override fun onResume() {
        super.onResume()
        updateClockPreviewOverlay()
        updateDualModeBadge()
    }

    private fun switchTarget(target: String) {
        exitEditMode()
        currentTarget = target
        tvTargetPill.text = if (target == "home") "Homescreen >" else "Lockscreen >"
        loadTargetPreview()
    }

    private fun loadTargetPreview() {
        lifecycleScope.launch {
            val active = DepthGenerator.loadActivePreview(this@MainActivity, currentTarget)
            if (active != null) {
                maskEditorView.setImageAndMask(active.first, active.second)
                updateClockPreviewOverlay()
                emptyHint.visibility = View.GONE
            } else {
                emptyHint.visibility = View.VISIBLE
            }
            refreshRecents()
        }
    }

    private fun updateClockPreviewOverlay() {
        val cfg = ClockConfig.load(this)
        maskEditorView.clockPreviewConfig = if (currentTarget == "home") {
            cfg.copy(enabled = false, customText = "")
        } else {
            cfg
        }
    }

    private fun updateDualModeBadge() {
        val on = getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE).getBoolean("use_separate_home", false)
        tvDualModeState.text = if (on) "Dual: ON" else "Dual: OFF"
    }

    private fun openClockStudio() { startActivity(Intent(this, ClockStudioActivity::class.java)) }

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
        val activeKey = if (currentTarget == "home") "active_home_id" else "active_id"
        val activeId = getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE).getString(activeKey, null)

        recentsContainer.removeAllViews()
        recentsEmpty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE

        for (item in items) {
            val isActive = item.id == activeId
            val card = MaterialCardView(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(106), dp(184)).apply { marginEnd = dp(12) }
                radius = dp(20).toFloat(); cardElevation = 0f
                strokeWidth = dp(if (isActive) 2 else 1)
                strokeColor = Color.parseColor(if (isActive) "#FF6B6B" else "#2C2C2E")
                setCardBackgroundColor(Color.parseColor("#161618"))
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
                    val loaded = DepthGenerator.applyRecent(this@MainActivity, item.id, currentTarget)
                    if (loaded != null) {
                        val ed = getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE).edit()
                            .putBoolean("use_video_bg", false)
                        if (currentTarget == "home") ed.putBoolean("use_separate_home", true)
                        ed.apply()
                        maskEditorView.setImageAndMask(loaded.first, loaded.second)
                        updateClockPreviewOverlay()
                        emptyHint.visibility = View.GONE
                        updateDualModeBadge()
                        refreshRecents()
                        val label = if (currentTarget == "home") "Homescreen" else "Lockscreen"
                        Toast.makeText(this@MainActivity, "Applied to $label!", Toast.LENGTH_SHORT).show()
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
            child.scaleX = scale
            child.scaleY = scale
            child.alpha = 0.68f + factor * 0.32f
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
