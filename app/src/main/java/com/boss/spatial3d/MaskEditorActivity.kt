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

        tvTitle.text = if (target == "home") "Magic Mask • Homescreen" else "Magic Mask • Lockscreen"

        findViewById<MaterialButton>(R.id.btnMaskBack).setOnClickListener { finish() }
        findViewById<MaterialButton>(R.id.btnResetZoom).setOnClickListener { maskEditorView.resetZoom() }

        btnToolSmart.setOnClickListener {
            maskEditorView.toolMode = MaskEditorView.ToolMode.SMART_AUTO
            if (maskEditorView.editAction == MaskEditorView.EditAction.ISOLATE) maskEditorView.editAction = MaskEditorView.EditAction.ADD
            updateEditorButtons()
        }
        btnToolLasso.setOnClickListener {
            maskEditorView.toolMode = MaskEditorView.ToolMode.LASSO
            updateEditorButtons()
        }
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
                    DepthGenerator.saveEditedMask(this@MaskEditorActivity, edited, target)
                    edited.recycle()
                    Toast.makeText(this@MaskEditorActivity, "Mask saved!", Toast.LENGTH_SHORT).show()
                    finish()
                } catch (e: Exception) {
                    Toast.makeText(this@MaskEditorActivity, "Save failed: ${e.message}", Toast.LENGTH_LONG).show()
                } finally {
                    progressBar.visibility = View.GONE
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
            maskEditorView.setImageAndMask(active.first, active.second)
            maskEditorView.editMode = true
            maskEditorView.toolMode = MaskEditorView.ToolMode.SMART_AUTO
            maskEditorView.editAction = MaskEditorView.EditAction.ADD
            updateEditorButtons()
        }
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
}
