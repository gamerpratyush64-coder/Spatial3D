package com.boss.spatial3d

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var previewImage: ImageView
    private lateinit var progressBar: ProgressBar
    private lateinit var intensitySeek: SeekBar

    private val pickMedia = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            progressBar.visibility = View.VISIBLE
            lifecycleScope.launch {
                try {
                    val (photo, _) = DepthGenerator.processAndSave(this@MainActivity, uri)
                    previewImage.setImageBitmap(photo)
                    Toast.makeText(this@MainActivity, "3D Depth Map Ready!", Toast.LENGTH_SHORT).show()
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

        previewImage = findViewById(R.id.previewImage)
        progressBar = findViewById(R.id.progressBar)
        intensitySeek = findViewById(R.id.intensitySeek)

        val prefs = getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)

        intensitySeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                val intensity = 0.01f + (progress / 100f) * 0.06f
                val zoom = 1.04f + (progress / 100f) * 0.10f
                prefs.edit().putFloat("intensity", intensity).putFloat("zoom", zoom).apply()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        findViewById<Button>(R.id.btnPickPhoto).setOnClickListener {
            pickMedia.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }

        findViewById<Button>(R.id.btnSetWallpaper).setOnClickListener {
            val intent = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).apply {
                putExtra(
                    WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                    ComponentName(this@MainActivity, SpatialWallpaperService::class.java)
                )
            }
            startActivity(intent)
        }
    }
}

