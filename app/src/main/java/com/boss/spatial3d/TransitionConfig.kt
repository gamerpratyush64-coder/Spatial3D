package com.boss.spatial3d

import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.util.Locale

data class CustomTransitionSpec(
    val id: String,
    val name: String,
    val baseMode: Int = 1,          // 0=Crossfade, 1=ZoomDive, 2=SlideUp, 3=RadialWipe, 4=BlurMorph, 5=SplitCurtain
    val zoomAmount: Float = 0.22f,  // 0.0..0.6
    val slideX: Float = 0.0f,       // -1.0..1.0
    val slideY: Float = 0.0f,       // -1.0..1.0
    val blurStrength: Float = 0.0f, // 0.0..1.0
    val durationMs: Int = 650
)

data class TransitionConfig(
    val mode: Int = 1,                  // Default: Zoom Dive
    val durationMs: Int = 650,          // 250..1600 ms
    val customId: String? = null,
    val zoomAmount: Float = 0.22f,
    val slideX: Float = 0.0f,
    val slideY: Float = 0.0f,
    val blurStrength: Float = 0.0f
) {
    companion object {
        val BUILTIN_NAMES = listOf(
            "Crossfade",
            "Zoom Dive",
            "Slide Up",
            "Radial Wipe",
            "Blur Morph",
            "Split Curtain"
        )

        fun load(context: Context): TransitionConfig {
            val p = context.getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
            return TransitionConfig(
                mode = p.getInt("trans_mode", 1),
                durationMs = p.getInt("trans_duration", 650).coerceIn(200, 2000),
                customId = p.getString("trans_custom_id", null),
                zoomAmount = p.getFloat("trans_zoom", 0.22f),
                slideX = p.getFloat("trans_slide_x", 0.0f),
                slideY = p.getFloat("trans_slide_y", 0.0f),
                blurStrength = p.getFloat("trans_blur", 0.0f)
            )
        }

        fun save(context: Context, c: TransitionConfig) {
            context.getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE).edit()
                .putInt("trans_mode", c.mode)
                .putInt("trans_duration", c.durationMs)
                .putString("trans_custom_id", c.customId)
                .putFloat("trans_zoom", c.zoomAmount)
                .putFloat("trans_slide_x", c.slideX)
                .putFloat("trans_slide_y", c.slideY)
                .putFloat("trans_blur", c.blurStrength)
                .apply()
        }

        private fun getDir(context: Context): File =
            File(context.filesDir, "custom_transitions").apply { mkdirs() }

        fun importJson(context: Context, uri: Uri): CustomTransitionSpec {
            val raw = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                ?: throw IllegalStateException("Could not read transition file")
            val j = JSONObject(raw)
            val id = "tr_${System.currentTimeMillis()}"
            j.put("id", id)
            File(getDir(context), "$id.json").writeText(j.toString(2))
            return parseSpec(id, j)
        }

        fun listCustom(context: Context): List<CustomTransitionSpec> {
            return getDir(context).listFiles { f -> f.extension.equals("json", ignoreCase = true) }
                ?.sortedBy { it.name }
                ?.mapNotNull { f ->
                    try { parseSpec(f.nameWithoutExtension, JSONObject(f.readText())) } catch (_: Exception) { null }
                } ?: emptyList()
        }

        fun deleteCustom(context: Context, id: String) {
            File(getDir(context), "$id.json").delete()
        }

        fun getActiveLabel(context: Context): String {
            val cfg = load(context)
            if (!cfg.customId.isNullOrEmpty()) {
                val found = listCustom(context).firstOrNull { it.id == cfg.customId }
                if (found != null) return "★ ${found.name}"
            }
            return BUILTIN_NAMES.getOrElse(cfg.mode) { "Zoom Dive" }
        }

        private fun parseSpec(id: String, j: JSONObject): CustomTransitionSpec {
            val typeStr = j.optString("type", "zoom_dive").lowercase(Locale.US)
            val baseMode = when (typeStr) {
                "crossfade", "fade" -> 0
                "zoom_dive", "zoom" -> 1
                "slide_up", "slide" -> 2
                "radial_wipe", "radial" -> 3
                "blur_morph", "blur" -> 4
                "split_curtain", "curtain" -> 5
                else -> j.optInt("baseMode", 1).coerceIn(0, 5)
            }
            return CustomTransitionSpec(
                id = id,
                name = j.optString("name", "Custom Transition").trim().ifEmpty { "Custom Transition" },
                baseMode = baseMode,
                zoomAmount = j.optDouble("zoomAmount", 0.25).toFloat().coerceIn(0f, 0.7f),
                slideX = j.optDouble("slideX", 0.0).toFloat().coerceIn(-1f, 1f),
                slideY = j.optDouble("slideY", 0.0).toFloat().coerceIn(-1f, 1f),
                blurStrength = j.optDouble("blurStrength", 0.0).toFloat().coerceIn(0f, 1f),
                durationMs = j.optInt("durationMs", 650).coerceIn(200, 2000)
            )
        }
    }
}
