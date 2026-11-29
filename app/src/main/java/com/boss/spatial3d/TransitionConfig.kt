package com.boss.spatial3d

import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.util.Locale

data class CustomTransitionSpec(
    val id: String,
    val name: String,
    val baseMode: Int = 1,
    val zoomAmount: Float = 0.25f,
    val slideX: Float = 0f,
    val slideY: Float = 0f,
    val blurStrength: Float = 0f,
    val durationMs: Int = 650
)

data class TransitionConfig(
    val mode: Int = 1,
    val durationMs: Int = 550,
    val customId: String? = null,
    val zoomAmount: Float = 0.25f,
    val slideX: Float = 0f,
    val slideY: Float = 0f,
    val blurStrength: Float = 0f
) {
    companion object {
        val BUILTIN_NAMES = listOf(
            "Crossfade",
            "Depth Zoom",
            "Curtain Lift",
            "Radial Iris",
            "Blur Morph",
            "Split Reveal",
            "3D Flip",
            "Vortex Twist",
            "Pixel Dissolve",
            "Glitch RGB"
        )

        private fun getDir(context: Context): File =
            File(context.filesDir, "custom_transitions").apply { mkdirs() }

        fun load(context: Context): TransitionConfig {
            val p = context.getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
            return TransitionConfig(
                mode = p.getInt("trans_mode", 1).coerceIn(0, BUILTIN_NAMES.lastIndex),
                durationMs = p.getInt("trans_duration", 550).coerceIn(200, 2000),
                customId = p.getString("trans_custom_id", null),
                zoomAmount = p.getFloat("trans_zoom", 0.25f),
                slideX = p.getFloat("trans_slide_x", 0f),
                slideY = p.getFloat("trans_slide_y", 0f),
                blurStrength = p.getFloat("trans_blur", 0f)
            )
        }

        fun save(context: Context, c: TransitionConfig) {
            context.getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE).edit()
                .putInt("trans_mode", c.mode.coerceIn(0, BUILTIN_NAMES.lastIndex))
                .putInt("trans_duration", c.durationMs.coerceIn(200, 2000))
                .putString("trans_custom_id", c.customId)
                .putFloat("trans_zoom", c.zoomAmount)
                .putFloat("trans_slide_x", c.slideX)
                .putFloat("trans_slide_y", c.slideY)
                .putFloat("trans_blur", c.blurStrength)
                .apply()
        }

        fun getActiveLabel(context: Context): String {
            val c = load(context)
            if (c.customId != null) {
                val spec = listCustom(context).firstOrNull { it.id == c.customId }
                if (spec != null) return "★ ${spec.name}"
            }
            return BUILTIN_NAMES.getOrElse(c.mode) { "Depth Zoom" }
        }

        fun importJson(context: Context, uri: Uri): CustomTransitionSpec {
            val raw = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                ?: throw IllegalStateException("Could not read transition JSON")
            val j = JSONObject(raw)
            val id = "trn_${System.currentTimeMillis()}"
            j.put("id", id)
            File(getDir(context), "$id.json").writeText(j.toString(2))
            return parseSpec(id, j)
        }

        fun listCustom(context: Context): List<CustomTransitionSpec> {
            return getDir(context).listFiles { f -> f.extension.equals("json", ignoreCase = true) }
                ?.sortedBy { it.name }
                ?.mapNotNull { file ->
                    try { parseSpec(file.nameWithoutExtension, JSONObject(file.readText())) } catch (_: Exception) { null }
                } ?: emptyList()
        }

        fun deleteCustom(context: Context, id: String) {
            File(getDir(context), "$id.json").delete()
        }

        private fun parseSpec(id: String, j: JSONObject): CustomTransitionSpec {
            val baseStr = j.optString("type", "").lowercase(Locale.US)
            val baseMode = when (baseStr) {
                "fade", "crossfade" -> 0
                "zoom", "depth_zoom" -> 1
                "curtain", "slide" -> 2
                "iris", "radial" -> 3
                "blur", "morph" -> 4
                "split" -> 5
                "flip", "3d_flip" -> 6
                "vortex", "twist" -> 7
                "pixel", "dissolve" -> 8
                "glitch", "rgb" -> 9
                else -> j.optInt("baseMode", 1).coerceIn(0, BUILTIN_NAMES.lastIndex)
            }
            return CustomTransitionSpec(
                id = id,
                name = j.optString("name", "Custom Transition"),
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
