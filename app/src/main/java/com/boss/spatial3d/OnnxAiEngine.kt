package com.boss.spatial3d

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.FloatBuffer
import kotlin.math.max
import kotlin.math.min

object OnnxAiEngine {

    private const val RMBG_FILE = "rmbg_1_4_quantized.onnx"
    private const val MIGAN_FILE = "migan_pipeline_v2.onnx"

    private val RMBG_URLS = listOf(
        "https://huggingface.co/briaai/RMBG-1.4/resolve/main/onnx/model_quantized.onnx"
    )
    private val MIGAN_URLS = listOf(
        "https://huggingface.co/andraniksargsyan/migan/resolve/main/migan_pipeline_v2.onnx",
        "https://huggingface.co/square-zero-labs/migan/resolve/main/migan_pipeline_v2.onnx"
    )

    private var rmbgSession: OrtSession? = null
    private var miganSession: OrtSession? = null

    private fun modelsDir(context: Context): File =
        File(context.filesDir, "ai_models").apply { mkdirs() }

    fun rmbgFile(context: Context): File = File(modelsDir(context), RMBG_FILE)
    fun miganFile(context: Context): File = File(modelsDir(context), MIGAN_FILE)

    fun isRmbgReady(context: Context): Boolean {
        val f = rmbgFile(context)
        return f.exists() && f.length() > 15_000_000L
    }

    fun isMiganReady(context: Context): Boolean {
        val f = miganFile(context)
        return f.exists() && f.length() > 10_000_000L
    }

    fun deleteModels(context: Context) {
        try { rmbgSession?.close() } catch (_: Exception) {}
        try { miganSession?.close() } catch (_: Exception) {}
        rmbgSession = null
        miganSession = null
        rmbgFile(context).delete()
        miganFile(context).delete()
    }

    suspend fun downloadRmbg(context: Context, onProgress: (Int) -> Unit) =
        downloadModelWithMirrors(RMBG_URLS, rmbgFile(context), onProgress)

    suspend fun downloadMigan(context: Context, onProgress: (Int) -> Unit) =
        downloadModelWithMirrors(MIGAN_URLS, miganFile(context), onProgress)

    private suspend fun downloadModelWithMirrors(
        urls: List<String>,
        destFile: File,
        onProgress: (Int) -> Unit
    ) = withContext(Dispatchers.IO) {
        var lastError: Exception? = null
        for (urlStr in urls) {
            val tmp = File(destFile.parentFile, destFile.name + ".tmp")
            try {
                if (tmp.exists()) tmp.delete()
                val conn = openRedirectedConnection(urlStr)
                val total = conn.contentLengthLong
                var downloaded = 0L
                var lastPct = -1

                conn.inputStream.use { input ->
                    FileOutputStream(tmp).use { out ->
                        val buf = ByteArray(32 * 1024)
                        while (true) {
                            val r = input.read(buf)
                            if (r < 0) break
                            out.write(buf, 0, r)
                            downloaded += r
                            if (total > 0L) {
                                val pct = ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
                                if (pct != lastPct) {
                                    lastPct = pct
                                    onProgress(pct)
                                }
                            }
                        }
                    }
                }
                conn.disconnect()

                if (tmp.length() < 5_000_000L) {
                    tmp.delete()
                    throw IllegalStateException("Downloaded file was incomplete")
                }
                if (destFile.exists()) destFile.delete()
                if (!tmp.renameTo(destFile)) {
                    tmp.copyTo(destFile, overwrite = true)
                    tmp.delete()
                }
                onProgress(100)
                return@withContext
            } catch (e: Exception) {
                tmp.delete()
                lastError = e
            }
        }
        throw lastError ?: IllegalStateException("Model download failed")
    }

    private fun openRedirectedConnection(urlStr: String, depth: Int = 0): HttpURLConnection {
        if (depth > 6) throw IllegalStateException("Too many redirects")
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = 20_000
            readTimeout = 45_000
            setRequestProperty("User-Agent", "Spatial3D-Android/4.1")
        }
        val code = conn.responseCode
        if (code in 300..399) {
            val loc = conn.getHeaderField("Location") ?: throw IllegalStateException("Missing redirect URL")
            val nextUrl = URL(URL(urlStr), loc).toString()
            conn.disconnect()
            return openRedirectedConnection(nextUrl, depth + 1)
        }
        if (code != HttpURLConnection.HTTP_OK) {
            conn.disconnect()
            throw IllegalStateException("HTTP $code")
        }
        return conn
    }

    @Synchronized
    private fun getOrCreateRmbgSession(context: Context): OrtSession? {
        if (!isRmbgReady(context)) return null
        rmbgSession?.let { return it }
        return try {
            val env = OrtEnvironment.getEnvironment()
            val opts = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(min(4, Runtime.getRuntime().availableProcessors().coerceAtLeast(1)))
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.BASIC_OPT)
            }
            env.createSession(rmbgFile(context).absolutePath, opts).also { rmbgSession = it }
        } catch (_: Throwable) { null }
    }

    @Synchronized
    private fun getOrCreateMiganSession(context: Context): OrtSession? {
        if (!isMiganReady(context)) return null
        miganSession?.let { return it }
        return try {
            val env = OrtEnvironment.getEnvironment()
            val opts = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(min(4, Runtime.getRuntime().availableProcessors().coerceAtLeast(1)))
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.BASIC_OPT)
            }
            env.createSession(miganFile(context).absolutePath, opts).also { miganSession = it }
        } catch (_: Throwable) { null }
    }

    /**
     * Runs BRIA RMBG-1.4 (1024x1024 IS-Net neural model) on-device to produce a studio-grade cutout mask.
     * Matches online background-removal websites on white-on-white cars, hair, artwork, and fine edges.
     */
    fun segmentWithRmbg(context: Context, bitmap: Bitmap): Bitmap? {
        val session = getOrCreateRmbgSession(context) ?: return null
        val env = OrtEnvironment.getEnvironment()
        val sz = 1024
        val n = sz * sz

        val scaled = Bitmap.createScaledBitmap(bitmap, sz, sz, true)
        val pixels = IntArray(n)
        scaled.getPixels(pixels, 0, sz, 0, 0, sz, sz)
        scaled.recycle()

        // RGB planar float32 normalized with mean=[0.5, 0.5, 0.5], std=[1.0, 1.0, 1.0]
        val floatData = FloatArray(3 * n)
        for (i in 0 until n) {
            val c = pixels[i]
            floatData[i] = (Color.red(c) / 255.0f) - 0.5f
            floatData[n + i] = (Color.green(c) / 255.0f) - 0.5f
            floatData[2 * n + i] = (Color.blue(c) / 255.0f) - 0.5f
        }

        val inputName = session.inputNames.firstOrNull() ?: return null
        val shape = longArrayOf(1L, 3L, sz.toLong(), sz.toLong())

        return try {
            OnnxTensor.createTensor(env, FloatBuffer.wrap(floatData), shape).use { inputTensor ->
                session.run(mapOf(inputName to inputTensor)).use { result ->
                    val outTensor = result[0] as? OnnxTensor ?: return null
                    val fb = outTensor.floatBuffer
                    val outLen = min(n, fb.remaining())
                    val raw = FloatArray(outLen)
                    fb.get(raw)

                    var minV = Float.MAX_VALUE
                    var maxV = -Float.MAX_VALUE
                    for (v in raw) {
                        if (v < minV) minV = v
                        if (v > maxV) maxV = v
                    }
                    val span = max(1e-5f, maxV - minV)

                    val maskPixels = IntArray(n)
                    for (i in 0 until outLen) {
                        val norm = ((raw[i] - minV) / span).coerceIn(0f, 1f)
                        // Clean contrast curve: removes faint background haze while keeping soft antialiased edges
                        val clean = ((norm - 0.08f) / 0.84f).coerceIn(0f, 1f)
                        val v = (clean * 255f).toInt().coerceIn(0, 255)
                        maskPixels[i] = Color.rgb(v, v, v)
                    }
                    val smallMask = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888).apply {
                        setPixels(maskPixels, 0, sz, 0, 0, sz, sz)
                    }
                    if (bitmap.width != sz || bitmap.height != sz) {
                        val full = Bitmap.createScaledBitmap(smallMask, bitmap.width, bitmap.height, true)
                        smallMask.recycle()
                        full
                    } else {
                        smallMask
                    }
                }
            }
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Runs MI-GAN 512 Places2 generative neural inpainting (AI Magic Eraser) on-device.
     * Inputs: image uint8 [1, 3, H, W] RGB planar; mask uint8 [1, 1, H, W] (255 = keep, 0 = erase/fill).
     */
    fun inpaintWithMigan(context: Context, rawBitmap: Bitmap, maskBitmap: Bitmap): Bitmap? {
        val session = getOrCreateMiganSession(context) ?: return null
        val env = OrtEnvironment.getEnvironment()

        val origW = rawBitmap.width
        val origH = rawBitmap.height
        val scale = min(1f, 768f / max(origW, origH))
        val mw = max(64, ((origW * scale).toInt() / 8) * 8)
        val mh = max(64, ((origH * scale).toInt() / 8) * 8)
        val mn = mw * mh

        val smallImg = Bitmap.createScaledBitmap(rawBitmap, mw, mh, true)
        val smallMask = Bitmap.createScaledBitmap(maskBitmap, mw, mh, true)
        val imgPx = IntArray(mn)
        val maskPx = IntArray(mn)
        smallImg.getPixels(imgPx, 0, mw, 0, 0, mw, mh)
        smallMask.getPixels(maskPx, 0, mw, 0, 0, mw, mh)
        smallImg.recycle(); smallMask.recycle()

        // Slight 3px dilation of the erase region so dark/colored subject rim is fully erased by AI
        val eraseRaw = BooleanArray(mn) { Color.red(maskPx[it]) > 18 }
        val eraseDilated = eraseRaw.copyOf()
        for (y in 0 until mh) {
            val row = y * mw
            for (x in 0 until mw) {
                if (!eraseRaw[row + x]) continue
                val yA = max(0, y - 3); val yB = min(mh - 1, y + 3)
                val xA = max(0, x - 3); val xB = min(mw - 1, x + 3)
                for (ny in yA..yB) {
                    val nr = ny * mw
                    for (nx in xA..xB) eraseDilated[nr + nx] = true
                }
            }
        }

        val imgBytes = ByteArray(3 * mn)
        val maskBytes = ByteArray(mn)
        for (i in 0 until mn) {
            val c = imgPx[i]
            imgBytes[i] = Color.red(c).toByte()
            imgBytes[mn + i] = Color.green(c).toByte()
            imgBytes[2 * mn + i] = Color.blue(c).toByte()
            // MI-GAN convention: 255 = keep background, 0 = erase & generate new pixels
            maskBytes[i] = if (eraseDilated[i]) 0.toByte() else 255.toByte()
        }

        val names = session.inputNames.toList()
        if (names.size < 2) return null
        val maskName = names.firstOrNull { it.contains("mask", ignoreCase = true) } ?: names[1]
        val imgName = names.firstOrNull { it != maskName } ?: names[0]

        val imgShape = longArrayOf(1L, 3L, mh.toLong(), mw.toLong())
        val maskShape = longArrayOf(1L, 1L, mh.toLong(), mw.toLong())

        return try {
            OnnxTensor.createTensor(env, ByteBuffer.wrap(imgBytes), imgShape, OnnxJavaType.UINT8).use { imgTensor ->
                OnnxTensor.createTensor(env, ByteBuffer.wrap(maskBytes), maskShape, OnnxJavaType.UINT8).use { maskTensor ->
                    session.run(mapOf(imgName to imgTensor, maskName to maskTensor)).use { result ->
                        val outTensor = result[0] as? OnnxTensor ?: return null
                        val outPx = IntArray(mn)
                        if (outTensor.info.type == OnnxJavaType.UINT8) {
                            val bb = outTensor.byteBuffer
                            val outBytes = ByteArray(min(3 * mn, bb.remaining()))
                            bb.get(outBytes)
                            if (outBytes.size < 3 * mn) return null
                            for (i in 0 until mn) {
                                val r = outBytes[i].toInt() and 0xFF
                                val g = outBytes[mn + i].toInt() and 0xFF
                                val b = outBytes[2 * mn + i].toInt() and 0xFF
                                outPx[i] = Color.rgb(r, g, b)
                            }
                        } else {
                            val fb = outTensor.floatBuffer
                            val outFloats = FloatArray(min(3 * mn, fb.remaining()))
                            fb.get(outFloats)
                            if (outFloats.size < 3 * mn) return null
                            val scale255 = if (outFloats.maxOrNull()?.let { it <= 1.5f } == true) 255f else 1f
                            for (i in 0 until mn) {
                                val r = (outFloats[i] * scale255).toInt().coerceIn(0, 255)
                                val g = (outFloats[mn + i] * scale255).toInt().coerceIn(0, 255)
                                val b = (outFloats[2 * mn + i] * scale255).toInt().coerceIn(0, 255)
                                outPx[i] = Color.rgb(r, g, b)
                            }
                        }

                        val aiSmall = Bitmap.createBitmap(mw, mh, Bitmap.Config.ARGB_8888).apply {
                            setPixels(outPx, 0, mw, 0, 0, mw, mh)
                        }
                        val aiFull = Bitmap.createScaledBitmap(aiSmall, origW, origH, true)
                        aiSmall.recycle()

                        // Composite AI-generated background strictly inside subject mask so real background keeps 100% native sharpness
                        val fullN = origW * origH
                        val origPixels = IntArray(fullN)
                        val aiPixels = IntArray(fullN)
                        val fullMaskPixels = IntArray(fullN)
                        rawBitmap.getPixels(origPixels, 0, origW, 0, 0, origW, origH)
                        aiFull.getPixels(aiPixels, 0, origW, 0, 0, origW, origH)
                        maskBitmap.getPixels(fullMaskPixels, 0, origW, 0, 0, origW, origH)
                        aiFull.recycle()

                        for (i in 0 until fullN) {
                            val m = Color.red(fullMaskPixels[i])
                            if (m > 10) {
                                val t = ((m - 10) / 42f).coerceIn(0f, 1f)
                                val o = origPixels[i]; val a = aiPixels[i]
                                origPixels[i] = Color.rgb(
                                    (Color.red(o) * (1f - t) + Color.red(a) * t).toInt(),
                                    (Color.green(o) * (1f - t) + Color.green(a) * t).toInt(),
                                    (Color.blue(o) * (1f - t) + Color.blue(a) * t).toInt()
                                )
                            }
                        }
                        Bitmap.createBitmap(origW, origH, Bitmap.Config.ARGB_8888).apply {
                            setPixels(origPixels, 0, origW, 0, 0, origW, origH)
                        }
                    }
                }
            }
        } catch (_: Throwable) {
            null
        }
    }
}
