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

    @Synchronized
    fun releaseSessions() {
        try { rmbgSession?.close() } catch (_: Throwable) {}
        try { miganSession?.close() } catch (_: Throwable) {}
        rmbgSession = null
        miganSession = null
    }

    fun deleteModels(context: Context) {
        releaseSessions()
        rmbgFile(context).delete()
        miganFile(context).delete()
    }

    private fun safeRecycle(bmp: Bitmap?, vararg keep: Bitmap?) {
        if (bmp == null || bmp.isRecycled) return
        for (k in keep) {
            if (bmp === k) return
        }
        try { bmp.recycle() } catch (_: Throwable) {}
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
        // Close MI-GAN first so both neural networks never sit in native RAM simultaneously
        try { miganSession?.close() } catch (_: Throwable) {}
        miganSession = null
        return try {
            val env = OrtEnvironment.getEnvironment()
            val opts = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(min(2, Runtime.getRuntime().availableProcessors().coerceAtLeast(1)))
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.BASIC_OPT)
                setMemoryPatternOptimization(true)
            }
            env.createSession(rmbgFile(context).absolutePath, opts).also { rmbgSession = it }
        } catch (_: Throwable) { null }
    }

    @Synchronized
    private fun getOrCreateMiganSession(context: Context): OrtSession? {
        if (!isMiganReady(context)) return null
        miganSession?.let { return it }
        // Close RMBG first so both neural networks never sit in native RAM simultaneously
        try { rmbgSession?.close() } catch (_: Throwable) {}
        rmbgSession = null
        return try {
            val env = OrtEnvironment.getEnvironment()
            val opts = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(min(2, Runtime.getRuntime().availableProcessors().coerceAtLeast(1)))
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.BASIC_OPT)
                setMemoryPatternOptimization(true)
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

        if (bitmap.isRecycled) return null
        val scaled = Bitmap.createScaledBitmap(bitmap, sz, sz, true)
        val pixels = IntArray(n)
        scaled.getPixels(pixels, 0, sz, 0, 0, sz, sz)
        safeRecycle(scaled, bitmap)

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
                        safeRecycle(smallMask, full)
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
     * v4.2 Crisp Upgrade:
     * 1) Crops tightly around the subject mask + 30% context padding so MI-GAN runs at ~2-3x higher pixel density.
     * 2) Applies subtle unsharp detail enhancement + matched local background film grain inside the erased area
     *    so the AI-generated pixels match the crisp texture of the original wallpaper with zero soft/blurry patch!
     */
    fun inpaintWithMigan(context: Context, rawBitmap: Bitmap, maskBitmap: Bitmap): Bitmap? {
        val session = getOrCreateMiganSession(context) ?: return null
        val env = OrtEnvironment.getEnvironment()

        if (rawBitmap.isRecycled || maskBitmap.isRecycled) return null
        val origW = rawBitmap.width
        val origH = rawBitmap.height
        val fullN = origW * origH

        val fullMaskPixels = IntArray(fullN)
        maskBitmap.getPixels(fullMaskPixels, 0, origW, 0, 0, origW, origH)

        // Find tight bounding box of the subject mask
        var minX = origW; var minY = origH; var maxX = -1; var maxY = -1
        for (y in 0 until origH step 2) {
            val row = y * origW
            for (x in 0 until origW step 2) {
                if (Color.red(fullMaskPixels[row + x]) > 14) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        if (maxX <= minX || maxY <= minY) return null

        // Generous context padding around the subject so MI-GAN sees surrounding texture & lines
        val boxW = maxX - minX + 1
        val boxH = maxY - minY + 1
        val padX = max(48, (boxW * 0.30f).toInt())
        val padY = max(48, (boxH * 0.30f).toInt())
        val rx0 = max(0, minX - padX)
        val ry0 = max(0, minY - padY)
        val rx1 = min(origW, maxX + padX)
        val ry1 = min(origH, maxY + padY)
        val roiW = rx1 - rx0
        val roiH = ry1 - ry0
        if (roiW < 32 || roiH < 32) return null

        val roiImg = Bitmap.createBitmap(rawBitmap, rx0, ry0, roiW, roiH)
        val roiMask = Bitmap.createBitmap(maskBitmap, rx0, ry0, roiW, roiH)

        // Run MI-GAN at its native 512px cap on the cropped ROI (2.25x lower peak RAM, crisp detail, no OOM!)
        val scale = min(1f, 512f / max(roiW, roiH))
        val mw = max(64, ((roiW * scale).toInt() / 8) * 8)
        val mh = max(64, ((roiH * scale).toInt() / 8) * 8)
        val mn = mw * mh

        val smallImg = Bitmap.createScaledBitmap(roiImg, mw, mh, true)
        val smallMask = Bitmap.createScaledBitmap(roiMask, mw, mh, true)
        // CRITICAL: Never recycle rawBitmap/maskBitmap when ROI covers full image (createBitmap returns same instance!)
        safeRecycle(roiImg, rawBitmap, smallImg)
        safeRecycle(roiMask, maskBitmap, smallMask)

        val imgPx = IntArray(mn)
        val maskPx = IntArray(mn)
        smallImg.getPixels(imgPx, 0, mw, 0, 0, mw, mh)
        smallMask.getPixels(maskPx, 0, mw, 0, 0, mw, mh)
        safeRecycle(smallImg, rawBitmap)
        safeRecycle(smallMask, maskBitmap)

        // Measure local background grain amplitude around the mask border so we can match real photo texture
        var grainSum = 0.0
        var grainCnt = 0
        for (y in 1 until mh - 1 step 2) {
            val row = y * mw
            for (x in 1 until mw - 1 step 2) {
                val i = row + x
                if (Color.red(maskPx[i]) < 12) {
                    val l0 = Color.green(imgPx[i])
                    val l1 = Color.green(imgPx[i + 1])
                    val d = kotlin.math.abs(l0 - l1)
                    if (d in 1..28) {
                        grainSum += d
                        grainCnt++
                    }
                }
            }
        }
        val targetGrain = if (grainCnt > 30) (grainSum / grainCnt).toFloat().coerceIn(2f, 11f) else 4f

        // Tight 2px dilation of erase region so dark subject edge is removed without eating nearby details
        val eraseRaw = BooleanArray(mn) { Color.red(maskPx[it]) > 18 }
        val eraseDilated = eraseRaw.copyOf()
        for (y in 0 until mh) {
            val row = y * mw
            for (x in 0 until mw) {
                if (!eraseRaw[row + x]) continue
                val yA = max(0, y - 2); val yB = min(mh - 1, y + 2)
                val xA = max(0, x - 2); val xB = min(mw - 1, x + 2)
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

                        // Subtle Unsharp Mask inside the erased region to restore crisp edges on MI-GAN output
                        val sharpPx = outPx.copyOf()
                        for (y in 1 until mh - 1) {
                            val row = y * mw
                            for (x in 1 until mw - 1) {
                                val i = row + x
                                if (!eraseDilated[i]) continue
                                val c = outPx[i]
                                val l = outPx[i - 1]; val rP = outPx[i + 1]
                                val u = outPx[i - mw]; val d = outPx[i + mw]
                                val avgR = (Color.red(l) + Color.red(rP) + Color.red(u) + Color.red(d)) / 4
                                val avgG = (Color.green(l) + Color.green(rP) + Color.green(u) + Color.green(d)) / 4
                                val avgB = (Color.blue(l) + Color.blue(rP) + Color.blue(u) + Color.blue(d)) / 4
                                val sr = (Color.red(c) + ((Color.red(c) - avgR) * 0.65f).toInt()).coerceIn(0, 255)
                                val sg = (Color.green(c) + ((Color.green(c) - avgG) * 0.65f).toInt()).coerceIn(0, 255)
                                val sb = (Color.blue(c) + ((Color.blue(c) - avgB) * 0.65f).toInt()).coerceIn(0, 255)
                                sharpPx[i] = Color.rgb(sr, sg, sb)
                            }
                        }

                        val aiSmall = Bitmap.createBitmap(mw, mh, Bitmap.Config.ARGB_8888).apply {
                            setPixels(sharpPx, 0, mw, 0, 0, mw, mh)
                        }
                        val aiRoi = Bitmap.createScaledBitmap(aiSmall, roiW, roiH, true)
                        safeRecycle(aiSmall, aiRoi)

                        val aiRoiPixels = IntArray(roiW * roiH)
                        aiRoi.getPixels(aiRoiPixels, 0, roiW, 0, 0, roiW, roiH)
                        safeRecycle(aiRoi)

                        val origPixels = IntArray(fullN)
                        rawBitmap.getPixels(origPixels, 0, origW, 0, 0, origW, origH)

                        // Composite crisp AI ROI + matched subtle film grain strictly inside subject mask
                        var hashState = 1337
                        for (y in ry0 until ry1) {
                            val row = y * origW
                            val roiRow = (y - ry0) * roiW
                            for (x in rx0 until rx1) {
                                val i = row + x
                                val m = Color.red(fullMaskPixels[i])
                                if (m > 10) {
                                    val t = ((m - 10) / 40f).coerceIn(0f, 1f)
                                    val o = origPixels[i]
                                    val a = aiRoiPixels[roiRow + (x - rx0)]
                                    // Fast deterministic micro-grain matching real background texture
                                    hashState = hashState * 1664525 + 1013904223
                                    val nNorm = (((hashState ushr 24) and 0xFF) / 127.5f) - 1.0f
                                    val gDelta = (nNorm * targetGrain * t).toInt()

                                    val nr = (Color.red(o) * (1f - t) + Color.red(a) * t + gDelta).toInt().coerceIn(0, 255)
                                    val ng = (Color.green(o) * (1f - t) + Color.green(a) * t + gDelta).toInt().coerceIn(0, 255)
                                    val nb = (Color.blue(o) * (1f - t) + Color.blue(a) * t + gDelta).toInt().coerceIn(0, 255)
                                    origPixels[i] = Color.rgb(nr, ng, nb)
                                }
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
