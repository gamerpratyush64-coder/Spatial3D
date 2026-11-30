package com.boss.spatial3d

import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.launch

class MaskEditorActivity : AppCompatActivity() {

    private lateinit var maskEditorView: MaskEditorView
    private lateinit var progressBar: ProgressBar
    private lateinit var tvTitle: TextView
    private lateinit var btnToolSmart: MaterialButton
    private lateinit var btnToolLasso: MaterialButton
    private lateinit var btnToolBrush: MaterialButton
    private lateinit var btnMaskUndo: MaterialButton
    private lateinit var btnBrushAdd: MaterialButton
    private lateinit var btnBrushErase: MaterialButton
    private lateinit var btnLassoIsolate: MaterialButton
    private lateinit var btnSaveMask: MaterialButton

    private var target: String = "lock"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_mask_editor)

        target = intent.getStringExtra("target") ?: "lock"

        maskEditorView = findViewById(R.id.fullMaskEditorView)
        progressBar = findViewById(R.id.maskProgressBar)
        tvTitle = findViewById(R.id.tvMaskEditorTitle)
        btnToolSmart = findViewById(R.id.btnToolSmart)
        btnToolLasso = findViewById(R.id.btnToolLasso)
        btnToolBrush = findViewById(R.id.btnToolBrush)
        btnMaskUndo = findViewById(R.id.btnMaskUndo)
        btnBrushAdd = findViewById(R.id.btnBrushAdd)
        btnBrushErase = findViewById(R.id.btnBrushErase)
        btnLassoIsolate = findViewById(R.id.btnLassoIsolate)
        btnSaveMask = findViewById(R.id.btnSaveMask)

        tvTitle.text = when (target) {
            "home" -> "Magic Mask • Home"
            "lock_video" -> "Magic Mask • Lock Video"
            "home_video" -> "Magic Mask • Home Video"
            else -> "Magic Mask • Lock"
        }

        findViewById<MaterialButton>(R.id.btnMaskBack).setOnClickListener { finish() }
        findViewById<MaterialButton>(R.id.btnResetZoom).setOnClickListener { maskEditorView.resetZoom() }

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
            if (!btnSaveMask.isEnabled) return@setOnClickListener
            val edited = maskEditorView.exportMaskBitmap() ?: return@setOnClickListener
            btnSaveMask.isEnabled = false
            progressBar.visibility = View.VISIBLE
            lifecycleScope.launch {
                try {
                    DepthGenerator.saveEditedMask(this@MaskEditorActivity, edited, target)
                    if (!edited.isRecycled) edited.recycle()
                    Toast.makeText(this@MaskEditorActivity, "Mask saved!", Toast.LENGTH_SHORT).show()
                    finish()
                } catch (e: Throwable) {
                    if (!edited.isRecycled) edited.recycle()
                    Toast.makeText(this@MaskEditorActivity, "Save failed: ${e.message ?: e.javaClass.simpleName}", Toast.LENGTH_LONG).show()
                } finally {
                    progressBar.visibility = View.GONE
                    btnSaveMask.isEnabled = true
                }
            }
        }

        progressBar.visibility = View.VISIBLE
        lifecycleScope.launch {
            val active = DepthGenerator.loadActivePreview(this@MaskEditorActivity, target)
            progressBar.visibility = View.GONE
            if (active == null) {
                Toast.makeText(this@MaskEditorActivity, "Pick a wallpaper first!", Toast.LENGTH_SHORT).show()
                finish()
                return@launch
            }
            maskEditorView.onMagicCircleAiRequest = { photo, bounds, regionMask, eraseMode ->
                progressBar.visibility = View.VISIBLE
                lifecycleScope.launch {
                    try {
                        val aiRes = DepthGenerator.magicCircleAiSegment(this@MaskEditorActivity, photo, bounds)
                        maskEditorView.applyAiMagicCircleResult(
                            bounds = bounds,
                            regionMask = regionMask,
                            aiCropMask = aiRes?.first,
                            cropRect = aiRes?.second,
                            eraseMode = eraseMode
                        )
                    } catch (_: Throwable) {
                        maskEditorView.applyAiMagicCircleResult(bounds, regionMask, null, null, eraseMode)
                    } finally {
                        progressBar.visibility = View.GONE
                    }
                }
            }
            maskEditorView.setImageAndMask(active.first, active.second)
            maskEditorView.editMode = true
            maskEditorView.toolMode = MaskEditorView.ToolMode.SMART_AUTO
            maskEditorView.editAction = MaskEditorView.EditAction.ADD
            updateEditorButtons()
        }
    }

    override fun onResume() {
        super.onResume()
        AppThemeConfig.applyToActivity(this)
        updateEditorButtons()
    }

    override fun onDestroy() {
        super.onDestroy()
        OnnxAiEngine.releaseSessions()
    }

    private fun stylePill(btn: MaterialButton, selected: Boolean, activeBgHex: String? = null, activeTxtHex: String? = null) {
        val pal = AppThemeConfig.getPalette(this)
        val bg = if (selected) (if (activeBgHex != null) Color.parseColor(activeBgHex) else pal.accent) else Color.parseColor("#2B2930")
        val fg = if (selected) (if (activeTxtHex != null) Color.parseColor(activeTxtHex) else pal.onAccent) else Color.parseColor("#E6E1E5")
        btn.backgroundTintList = ColorStateList.valueOf(bg)
        btn.setTextColor(fg)
        btn.iconTint = ColorStateList.valueOf(fg)
    }

    private fun updateEditorButtons() {
        stylePill(btnToolSmart, maskEditorView.toolMode == MaskEditorView.ToolMode.SMART_AUTO)
        stylePill(btnToolLasso, maskEditorView.toolMode == MaskEditorView.ToolMode.LASSO)
        stylePill(btnToolBrush, maskEditorView.toolMode == MaskEditorView.ToolMode.BRUSH)

        val action = maskEditorView.editAction
        stylePill(btnBrushAdd, action == MaskEditorView.EditAction.ADD, "#A6F7C5", "#00391C")
        stylePill(btnBrushErase, action == MaskEditorView.EditAction.ERASE, "#F2B8B5", "#601410")
        stylePill(btnLassoIsolate, action == MaskEditorView.EditAction.ISOLATE, "#C2E7FF", "#003355")
    }
}
