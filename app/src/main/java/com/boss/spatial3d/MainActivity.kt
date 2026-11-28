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
import com.google.android.material.switchmaterial.SwitchMaterial
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var maskEditorView: MaskEditorView
    private lateinit var emptyHint: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var btnToggleEdit: MaterialButton
    private lateinit var editToolbar: LinearLayout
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

    private lateinit var switchDepthClock: SwitchMaterial
    private lateinit var clockControlsGroup: LinearLayout
    private lateinit var tvClockYValue: TextView
    private lateinit var clockYSeek: SeekBar
    private lateinit var tvClockSizeValue: TextView
    private lateinit var clockSizeSeek: SeekBar
    private lateinit var btnClockBlack: MaterialButton
    private lateinit var btnClockWhite: MaterialButton
    private lateinit var btnClockRed: MaterialButton

    private val pickMedia = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            exitEditMode()
            progressBar.visibility = View.VISIBLE
            lifecycleScope.launch {
                try {
                    val (photo, mask, _) = DepthGenerator.processAndSave(this@MainActivity, uri)
                    maskEditorView.setImageAndMask(photo, mask)
                    emptyHint.visibility = View.GONE
                    btnToggleEdit.visibility = View.VISIBLE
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        maskEditorView = findViewById(R.id.maskEditorView)
        emptyHint = findViewById(R.id.emptyHint)
        progressBar = findViewById(R.id.progressBar)
        btnToggleEdit = findViewById(R.id.btnToggleEdit)
        editToolbar = findViewById(R.id.editToolbar)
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

        switchDepthClock = findViewById(R.id.switchDepthClock)
        clockControlsGroup = findViewById(R.id.clockControlsGroup)
        tvClockYValue = findViewById(R.id.tvClockYValue)
        clockYSeek = findViewById(R.id.clockYSeek)
        tvClockSizeValue = findViewById(R.id.tvClockSizeValue)
        clockSizeSeek = findViewById(R.id.clockSizeSeek)
        btnClockBlack = findViewById(R.id.btnClockBlack)
        btnClockWhite = findViewById(R.id.btnClockWhite)
        btnClockRed = findViewById(R.id.btnClockRed)

        val prefs = getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)

        // Depth Intensity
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

        // Lockscreen Depth Clock controls
        val clockEnabled = prefs.getBoolean("clock_enabled", true)
        switchDepthClock.isChecked = clockEnabled
        clockControlsGroup.visibility = if (clockEnabled) View.VISIBLE else View.GONE

        switchDepthClock.setOnCheckedChangeListener { _, isChecked ->
            clockControlsGroup.visibility = if (isChecked) View.VISIBLE else View.GONE
            prefs.edit().putBoolean("clock_enabled", isChecked).apply()
        }

        val savedY = ((prefs.getFloat("clock_y", 0.36f) - 0.15f) * 100f).toInt().coerceIn(0, 65)
        clockYSeek.progress = savedY
        tvClockYValue.text = "${15 + savedY}%"

        clockYSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                val pct = 15 + progress
                tvClockYValue.text = "$pct%"
                prefs.edit().putFloat("clock_y", pct / 100f).apply()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        val savedSize = ((prefs.getFloat("clock_size", 1.0f) - 0.6f) / 0.8f * 100f).toInt().coerceIn(0, 100)
        clockSizeSeek.progress = savedSize
        tvClockSizeValue.text = "${60 + (savedSize * 80 / 100)}%"

        clockSizeSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                val factor = 0.6f + (progress / 100f) * 0.8f
                tvClockSizeValue.text = "${(factor * 100).toInt()}%"
                prefs.edit().putFloat("clock_size", factor).apply()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        val savedColor = prefs.getInt("clock_color", 0)
        updateClockColorButtons(savedColor)

        btnClockBlack.setOnClickListener {
            prefs.edit().putInt("clock_color", 0).apply()
            updateClockColorButtons(0)
        }
        btnClockWhite.setOnClickListener {
            prefs.edit().putInt("clock_color", 1).apply()
            updateClockColorButtons(1)
        }
        btnClockRed.setOnClickListener {
            prefs.edit().putInt("clock_color", 2).apply()
            updateClockColorButtons(2)
        }

        // Mask Editor (Lasso / Circle to Select + Brush + Undo)
        btnToggleEdit.setOnClickListener {
            if (maskEditorView.editMode) {
                exitEditMode()
            } else {
                maskEditorView.editMode = true
                maskEditorView.toolMode = MaskEditorView.ToolMode.LASSO
                maskEditorView.editAction = MaskEditorView.EditAction.ADD
                updateEditorButtons()
                editToolbar.visibility = View.VISIBLE
                btnToggleEdit.text = "Cancel"
                Toast.makeText(this, "Circle parts to Add, Cut, or Isolate", Toast.LENGTH_SHORT).show()
            }
        }

        btnToolLasso.setOnClickListener {
            maskEditorView.toolMode = MaskEditorView.ToolMode.LASSO
            updateEditorButtons()
        }

        btnToolBrush.setOnClickListener {
            maskEditorView.toolMode = MaskEditorView.ToolMode.BRUSH
            if (maskEditorView.editAction == MaskEditorView.EditAction.ISOLATE) {
                maskEditorView.editAction = MaskEditorView.EditAction.ADD
            }
            updateEditorButtons()
        }

        btnMaskUndo.setOnClickListener {
            if (!maskEditorView.undo()) {
                Toast.makeText(this, "Nothing to undo", Toast.LENGTH_SHORT).show()
            }
        }

        btnBrushAdd.setOnClickListener {
            maskEditorView.editAction = MaskEditorView.EditAction.ADD
            updateEditorButtons()
        }

        btnBrushErase.setOnClickListener {
            maskEditorView.editAction = MaskEditorView.EditAction.ERASE
            updateEditorButtons()
        }

        btnLassoIsolate.setOnClickListener {
            maskEditorView.toolMode = MaskEditorView.ToolMode.LASSO
            maskEditorView.editAction = MaskEditorView.EditAction.ISOLATE
            updateEditorButtons()
            Toast.makeText(this, "Circle the subject to keep only what's inside", Toast.LENGTH_SHORT).show()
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
                    }
                    exitEditMode()
                    Toast.makeText(this@MainActivity, "Mask saved! Wallpaper updated.", Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    Toast.makeText(this@MainActivity, "Error: ${e.message}", Toast.LENGTH_LONG).show()
                } finally {
                    progressBar.visibility = View.GONE
                }
            }
        }

        findViewById<MaterialButton>(R.id.btnPickPhoto).setOnClickListener {
            pickMedia.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }

        findViewById<MaterialButton>(R.id.btnSetWallpaper).setOnClickListener {
            val intent = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).apply {
                putExtra(
                    WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                    ComponentName(this@MainActivity, SpatialWallpaperService::class.java)
                )
            }
            startActivity(intent)
        }

        lifecycleScope.launch {
            val active = DepthGenerator.loadActivePreview(this@MainActivity)
            if (active != null) {
                maskEditorView.setImageAndMask(active.first, active.second)
                emptyHint.visibility = View.GONE
                btnToggleEdit.visibility = View.VISIBLE
            }
            refreshRecents()
        }
    }

    private fun updateClockColorButtons(mode: Int) {
        val active = ColorStateList.valueOf(Color.parseColor("#FF3B5C"))
        val inactive = ColorStateList.valueOf(Color.parseColor("#1E2533"))
        btnClockBlack.backgroundTintList = if (mode == 0) active else inactive
        btnClockWhite.backgroundTintList = if (mode == 1) active else inactive
        btnClockRed.backgroundTintList = if (mode == 2) active else inactive
    }

    private fun exitEditMode() {
        maskEditorView.editMode = false
        editToolbar.visibility = View.GONE
        btnToggleEdit.text = "Fix Mask"
    }

    private fun updateEditorButtons() {
        val inactive = ColorStateList.valueOf(Color.parseColor("#1E2533"))
        val isLasso = maskEditorView.toolMode == MaskEditorView.ToolMode.LASSO
        btnToolLasso.backgroundTintList = if (isLasso) ColorStateList.valueOf(Color.parseColor("#0284C7")) else inactive
        btnToolBrush.backgroundTintList = if (!isLasso) ColorStateList.valueOf(Color.parseColor("#0284C7")) else inactive

        val action = maskEditorView.editAction
        btnBrushAdd.backgroundTintList = if (action == MaskEditorView.EditAction.ADD) ColorStateList.valueOf(Color.parseColor("#00B862")) else inactive
        btnBrushErase.backgroundTintList = if (action == MaskEditorView.EditAction.ERASE) ColorStateList.valueOf(Color.parseColor("#E53955")) else inactive
        btnLassoIsolate.backgroundTintList = if (action == MaskEditorView.EditAction.ISOLATE) ColorStateList.valueOf(Color.parseColor("#0284C7")) else inactive
    }

    private fun refreshRecents() {
        val items = DepthGenerator.listRecents(this)
        val activeId = getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
            .getString("active_id", null)

        recentsContainer.removeAllViews()
        recentsEmpty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE

        for (item in items) {
            val isActive = item.id == activeId
            val card = MaterialCardView(this).apply {
                val lp = LinearLayout.LayoutParams(dp(68), dp(112))
                lp.marginEnd = dp(10)
                layoutParams = lp
                radius = dp(14).toFloat()
                cardElevation = 0f
                strokeWidth = dp(if (isActive) 2 else 1)
                strokeColor = Color.parseColor(if (isActive) "#FF3B5C" else "#2A3346")
                setCardBackgroundColor(Color.parseColor("#141821"))
            }

            val img = ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.MATCH_PARENT
                )
                scaleType = ImageView.ScaleType.CENTER_CROP
                setImageBitmap(BitmapFactory.decodeFile(item.thumbFile.absolutePath))
            }

            card.addView(img)
            card.setOnClickListener {
                exitEditMode()
                progressBar.visibility = View.VISIBLE
                lifecycleScope.launch {
                    val loaded = DepthGenerator.applyRecent(this@MainActivity, item.id)
                    if (loaded != null) {
                        maskEditorView.setImageAndMask(loaded.first, loaded.second)
                        emptyHint.visibility = View.GONE
                        btnToggleEdit.visibility = View.VISIBLE
                        refreshRecents()
                        Toast.makeText(this@MainActivity, "Switched wallpaper!", Toast.LENGTH_SHORT).show()
                    }
                    progressBar.visibility = View.GONE
                }
            }
            card.setOnLongClickListener {
                DepthGenerator.deleteRecent(this, item.id)
                refreshRecents()
                Toast.makeText(this, "Removed from recents", Toast.LENGTH_SHORT).show()
                true
            }
            recentsContainer.addView(card)
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
