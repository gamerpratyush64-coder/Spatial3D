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

    fun isRmbgEnabled(context: Context): Boolean =
        context.getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
            .getBoolean("ai_rmbg_enabled", true)

    fun setRmbgEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
            .edit().putBoolean("ai_rmbg_enabled", enabled).apply()
        if (!enabled) {
            try { rmbgSession?.close() } catch (_: Throwable) {}
            rmbgSession = null
        }
    }

    fun isMiganEnabled(context: Context): Boolean =
        context.getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
            .getBoolean("ai_migan_enabled", true)

    fun setMiganEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
            .edit().putBoolean("ai_migan_enabled", enabled).apply()
        if (!enabled) {
            try { miganSession?.close() } catch (_: Throwable) {}
            miganSession = null
        }
    }

    fun isRmbgActive(context: Context): Boolean = isRmbgReady(context) && isRmbgEnabled(context)
    fun isMiganActive(context: Context): Boolean = isMiganReady(context) && isMiganEnabled(context)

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
                setIntraOpNumThreads(min(AppThemeConfig.getOnnxThreads(context), Runtime.getRuntime().availableProcessors().coerceAtLeast(1)))
                setInterOpNumThreads(1)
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
                setIntraOpNumThreads(min(AppThemeConfig.getOnnxThreads(context), Runtime.getRuntime().availableProcessors().coerceAtLeast(1)))
                setInterOpNumThreads(1)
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
        if (!isRmbgActive(context)) return null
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

                    // Step 1: Stricter confidence ramp (0.38..0.72) drops faint smoke/haze while keeping crisp edges
                    val softAlpha = FloatArray(n)
                    for (i in 0 until outLen) {
                        val norm = ((raw[i] - minV) / span).coerceIn(0f, 1f)
                        softAlpha[i] = ((norm - 0.38f) / 0.34f).coerceIn(0f, 1f)
                    }

                    // Step 2: Fast 512x512 Morphological Opening + Connected-Component Noise Filter
                    // Severs thin paint drips & smoke tendrils, drops detached text/speckles, then restores true edges
                    val cw = 512; val ch = 512; val cn = cw * ch
                    val bin = BooleanArray(cn)
                    for (y in 0 until ch) {
                        val sy = y * 2
                        val sRow = sy * sz
                        val cRow = y * cw
                        for (x in 0 until cw) {
                            val sx = x * 2
                            val avg = (softAlpha[sRow + sx] + softAlpha[sRow + sx + 1] +
                                softAlpha[sRow + sz + sx] + softAlpha[sRow + sz + sx + 1]) * 0.25f
                            bin[cRow + x] = avg >= 0.45f
                        }
                    }

                    // Separable box erode (r=3 on 512px) cleanly cuts 1-5px drips/text strokes without harming fingers
                    fun erodeH(src: BooleanArray, w: Int, h: Int, r: Int): BooleanArray {
                        val out = BooleanArray(w * h)
                        for (y in 0 until h) {
                            val row = y * w
                            for (x in 0 until w) {
                                var ok = true
                                val x0 = max(0, x - r); val x1 = min(w - 1, x + r)
                                for (k in x0..x1) { if (!src[row + k]) { ok = false; break } }
                                out[row + x] = ok
                            }
                        }
                        return out
                    }

                    fun erodeV(src: BooleanArray, w: Int, h: Int, r: Int): BooleanArray {
                        val out = BooleanArray(w * h)
                        for (y in 0 until h) {
                            val y0 = max(0, y - r); val y1 = min(h - 1, y + r)
                            val row = y * w
                            for (x in 0 until w) {
                                var ok = true
                                for (ny in y0..y1) { if (!src[ny * w + x]) { ok = false; break } }
                                out[row + x] = ok
                            }
                        }
                        return out
                    }

                    fun dilateH(src: BooleanArray, w: Int, h: Int, r: Int): BooleanArray {
                        val out = BooleanArray(w * h)
                        for (y in 0 until h) {
                            val row = y * w
                            for (x in 0 until w) {
                                var hit = false
                                val x0 = max(0, x - r); val x1 = min(w - 1, x + r)
                                for (k in x0..x1) { if (src[row + k]) { hit = true; break } }
                                out[row + x] = hit
                            }
                        }
                        return out
                    }

                    fun dilateV(src: BooleanArray, w: Int, h: Int, r: Int): BooleanArray {
                        val out = BooleanArray(w * h)
                        for (y in 0 until h) {
                            val y0 = max(0, y - r); val y1 = min(h - 1, y + r)
                            val row = y * w
                            for (x in 0 until w) {
                                var hit = false
                                for (ny in y0..y1) { if (src[ny * w + x]) { hit = true; break } }
                                out[row + x] = hit
                            }
                        }
                        return out
                    }

                    val eroded = erodeV(erodeH(bin, cw, ch, 3), cw, ch, 3)

                    // Connected-component labeling (BFS) to discard floating smoke specks & detached wall text
                    val compId = IntArray(cn)
                    val compAreas = ArrayList<Int>(64).apply { add(0) } // 1-indexed
                    val queue = IntArray(cn)
                    var curId = 0
                    var maxArea = 0

                    for (i in 0 until cn) {
                        if (eroded[i] && compId[i] == 0) {
                            curId++
                            var head = 0; var tail = 0
                            compId[i] = curId
                            queue[tail++] = i
                            while (head < tail) {
                                val c = queue[head++]
                                val cx = c % cw; val cy = c / cw
                                if (cx > 0 && eroded[c - 1] && compId[c - 1] == 0) { compId[c - 1] = curId; queue[tail++] = c - 1 }
                                if (cx + 1 < cw && eroded[c + 1] && compId[c + 1] == 0) { compId[c + 1] = curId; queue[tail++] = c + 1 }
                                if (cy > 0 && eroded[c - cw] && compId[c - cw] == 0) { compId[c - cw] = curId; queue[tail++] = c - cw }
                                if (cy + 1 < ch && eroded[c + cw] && compId[c + cw] == 0) { compId[c + cw] = curId; queue[tail++] = c + cw }
                            }
                            compAreas.add(tail)
                            if (tail > maxArea) maxArea = tail
                        }
                    }

                    // Keep only main subject(s) >= 3.5% of largest component and >= 0.4% of frame
                    val minKeepArea = max((maxArea * 0.035f).toInt(), (cn * 0.004f).toInt())
                    val keptCore = BooleanArray(cn)
                    var keptAny = false
                    if (maxArea > 0) {
                        for (i in 0 until cn) {
                            val id = compId[i]
                            if (id > 0 && compAreas[id] >= minKeepArea) {
                                keptCore[i] = true
                                keptAny = true
                            }
                        }
                    }

                    // Dilate surviving subject core back out (r=5) to restore exact outer edge envelope
                    val validEnvelope = if (keptAny) dilateV(dilateH(keptCore, cw, ch, 5), cw, ch, 5) else bin

                    // Step 3: Gate the crisp 1024x1024 softAlpha by validEnvelope -> razor edges, zero stray noise!
                    val maskPixels = IntArray(n)
                    for (y in 0 until sz) {
                        val row = y * sz
                        val envRow = (y ushr 1) * cw
                        for (x in 0 until sz) {
                            val i = row + x
                            val v = if (validEnvelope[envRow + (x ushr 1)]) {
                                (softAlpha[i] * 255f).toInt().coerceIn(0, 255)
                            } else {
                                0
                            }
                            maskPixels[i] = Color.rgb(v, v, v)
                        }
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
        } finally {
            if (AppThemeConfig.isLowRamMode(context)) releaseSessions()
        }
    }

    /**
     * Runs MI-GAN 512 Places2 generative neural inpainting (AI Magic Eraser) on-device.
     * v4.7 Fine-Tuned Crisp Upgrade:
     * 1) Runs MI-GAN at up to 640px on the cropped ROI (safe with mutually exclusive 2-thread sessions).
     * 2) Applies crisp Laplacian Unsharp detail restoration on the AI prediction before upscaling.
     * 3) Transfers REAL high-frequency background texture (high-pass residual from clean surrounding wall pixels)
     *    onto the generated area instead of synthetic static noise — eliminating soft/blurry patches behind subjects!
     * 4) Tighter 24-level mask feather for razor-sharp subject edges with zero blurry halo.
     */
    fun inpaintWithMigan(context: Context, rawBitmap: Bitmap, maskBitmap: Bitmap): Bitmap? {
        if (!isMiganActive(context)) return null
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

        val boxW = maxX - minX + 1
        val boxH = maxY - minY + 1
        val padX = max(52, (boxW * 0.28f).toInt())
        val padY = max(52, (boxH * 0.28f).toInt())
        val rx0 = max(0, minX - padX)
        val ry0 = max(0, minY - padY)
        val rx1 = min(origW, maxX + padX)
        val ry1 = min(origH, maxY + padY)
        val roiW = rx1 - rx0
        val roiH = ry1 - ry0
        if (roiW < 32 || roiH < 32) return null

        val roiImg = Bitmap.createBitmap(rawBitmap, rx0, ry0, roiW, roiH)
        val roiMask = Bitmap.createBitmap(maskBitmap, rx0, ry0, roiW, roiH)

        // 640px ROI cap gives ~1.6x more detail than 512px while staying safe in RAM (single active session)
        val maxRoi = AppThemeConfig.getMiganMaxRoi(context).toFloat()
        val scale = min(1f, maxRoi / max(roiW, roiH))
        val mw = max(64, ((roiW * scale).toInt() / 8) * 8)
        val mh = max(64, ((roiH * scale).toInt() / 8) * 8)
        val mn = mw * mh

        val smallImg = Bitmap.createScaledBitmap(roiImg, mw, mh, true)
        val smallMask = Bitmap.createScaledBitmap(roiMask, mw, mh, true)
        safeRecycle(roiImg, rawBitmap, smallImg)
        safeRecycle(roiMask, maskBitmap, smallMask)

        val imgPx = IntArray(mn)
        val maskPx = IntArray(mn)
        smallImg.getPixels(imgPx, 0, mw, 0, 0, mw, mh)
        smallMask.getPixels(maskPx, 0, mw, 0, 0, mw, mh)
        safeRecycle(smallImg, rawBitmap)
        safeRecycle(smallMask, maskBitmap)

        // Tight 2px dilation of erase region so dark subject rim is cleanly removed
        val eraseRaw = BooleanArray(mn) { Color.red(maskPx[it]) > 16 }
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

                        // Pass 1: Crisp 8-neighbor Laplacian Unsharp Mask inside erased region (restores vertical lines & edges)
                        val sharpPx = outPx.copyOf()
                        for (y in 1 until mh - 1) {
                            val row = y * mw
                            for (x in 1 until mw - 1) {
                                val i = row + x
                                if (!eraseDilated[i]) continue
                                val c = outPx[i]
                                val l = outPx[i - 1]; val rP = outPx[i + 1]
                                val u = outPx[i - mw]; val d = outPx[i + mw]
                                val ul = outPx[i - mw - 1]; val ur = outPx[i - mw + 1]
                                val dl = outPx[i + mw - 1]; val dr = outPx[i + mw + 1]
                                val avgR = (Color.red(l) + Color.red(rP) + Color.red(u) + Color.red(d) +
                                    Color.red(ul) + Color.red(ur) + Color.red(dl) + Color.red(dr)) / 8
                                val avgG = (Color.green(l) + Color.green(rP) + Color.green(u) + Color.green(d) +
                                    Color.green(ul) + Color.green(ur) + Color.green(dl) + Color.green(dr)) / 8
                                val avgB = (Color.blue(l) + Color.blue(rP) + Color.blue(u) + Color.blue(d) +
                                    Color.blue(ul) + Color.blue(ur) + Color.blue(dl) + Color.blue(dr)) / 8
                                val sr = (Color.red(c) + ((Color.red(c) - avgR) * 1.15f).toInt()).coerceIn(0, 255)
                                val sg = (Color.green(c) + ((Color.green(c) - avgG) * 1.15f).toInt()).coerceIn(0, 255)
                                val sb = (Color.blue(c) + ((Color.blue(c) - avgB) * 1.15f).toInt()).coerceIn(0, 255)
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

                        // Pass 2: Mild post-upscale sharpen on aiRoiPixels so upscaling doesn't soften edges
                        val crispRoi = aiRoiPixels.copyOf()
                        for (y in 1 until roiH - 1) {
                            val row = y * roiW
                            for (x in 1 until roiW - 1) {
                                val i = row + x
                                val c = aiRoiPixels[i]
                                val avgR = (Color.red(aiRoiPixels[i - 1]) + Color.red(aiRoiPixels[i + 1]) +
                                    Color.red(aiRoiPixels[i - roiW]) + Color.red(aiRoiPixels[i + roiW])) / 4
                                val avgG = (Color.green(aiRoiPixels[i - 1]) + Color.green(aiRoiPixels[i + 1]) +
                                    Color.green(aiRoiPixels[i - roiW]) + Color.green(aiRoiPixels[i + roiW])) / 4
                                val avgB = (Color.blue(aiRoiPixels[i - 1]) + Color.blue(aiRoiPixels[i + 1]) +
                                    Color.blue(aiRoiPixels[i - roiW]) + Color.blue(aiRoiPixels[i + roiW])) / 4
                                val sr = (Color.red(c) + ((Color.red(c) - avgR) * 0.45f).toInt()).coerceIn(0, 255)
                                val sg = (Color.green(c) + ((Color.green(c) - avgG) * 0.45f).toInt()).coerceIn(0, 255)
                                val sb = (Color.blue(c) + ((Color.blue(c) - avgB) * 0.45f).toInt()).coerceIn(0, 255)
                                crispRoi[i] = Color.rgb(sr, sg, sb)
                            }
                        }

                        val origPixels = IntArray(fullN)
                        rawBitmap.getPixels(origPixels, 0, origW, 0, 0, origW, origH)

                        // Pass 3: Harvest REAL high-frequency texture (high-pass residual) from clean background pixels
                        // so we inject authentic wallpaper grain/texture instead of blurry smoothness or fake noise!
                        val texSize = 64
                        val hpTile = IntArray(texSize * texSize)
                        var hpFilled = 0
                        for (y in 2 until origH - 2 step 3) {
                            if (hpFilled >= hpTile.size) break
                            val row = y * origW
                            for (x in 2 until origW - 2 step 3) {
                                val idx = row + x
                                if (Color.red(fullMaskPixels[idx]) < 8 &&
                                    Color.red(fullMaskPixels[idx - 2]) < 8 &&
                                    Color.red(fullMaskPixels[idx + 2]) < 8
                                ) {
                                    val c = origPixels[idx]
                                    val l0 = Color.green(c)
                                    val avgL = (Color.green(origPixels[idx - 1]) + Color.green(origPixels[idx + 1]) +
                                        Color.green(origPixels[idx - origW]) + Color.green(origPixels[idx + origW])) / 4
                                    val delta = (l0 - avgL).coerceIn(-16, 16)
                                    hpTile[hpFilled++] = delta
                                    if (hpFilled >= hpTile.size) break
                                }
                            }
                        }
                        val hasRealTexture = hpFilled > 128

                        // Composite crisp AI ROI + real harvested background texture strictly inside subject mask
                        for (y in ry0 until ry1) {
                            val row = y * origW
                            val roiRow = (y - ry0) * roiW
                            val ty = y and 63
                            for (x in rx0 until rx1) {
                                val i = row + x
                                val m = Color.red(fullMaskPixels[i])
                                if (m > 12) {
                                    // Tighter 24-level feather eliminates blurry halos around subject edges
                                    val t = ((m - 12) / 24f).coerceIn(0f, 1f)
                                    val o = origPixels[i]
                                    val a = crispRoi[roiRow + (x - rx0)]
                                    val texDelta = if (hasRealTexture) {
                                        val idxT = (ty * texSize + (x and 63)) % hpFilled
                                        (hpTile[idxT] * 0.85f * t).toInt()
                                    } else 0

                                    val nr = (Color.red(o) * (1f - t) + Color.red(a) * t + texDelta).toInt().coerceIn(0, 255)
                                    val ng = (Color.green(o) * (1f - t) + Color.green(a) * t + texDelta).toInt().coerceIn(0, 255)
                                    val nb = (Color.blue(o) * (1f - t) + Color.blue(a) * t + texDelta).toInt().coerceIn(0, 255)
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
        } finally {
            if (AppThemeConfig.isLowRamMode(context)) releaseSessions()
        }
    }

    /**
     * AI Generative Fill (Outpainting) for Wallpaper Cropper when the user zooms out past image boundaries.
     * emptyMask: white (255) = out-of-bounds empty margin to generate, black (0) = valid original photo pixels.
     */
    fun outpaintBoundaries(context: Context, canvasBmp: Bitmap, emptyMask: Bitmap): Bitmap {
        if (isMiganActive(context)) {
            val aiOut = try {
                inpaintWithMigan(context, canvasBmp, emptyMask)
            } catch (_: Throwable) {
                null
            }
            if (aiOut != null) return aiOut
        }

        // Fast seamless edge-clamp fallback if MI-GAN isn't downloaded yet
        val w = canvasBmp.width; val h = canvasBmp.height; val n = w * h
        val px = IntArray(n); val mPx = IntArray(n)
        canvasBmp.getPixels(px, 0, w, 0, 0, w, h)
        emptyMask.getPixels(mPx, 0, w, 0, 0, w, h)

        var minX = w; var maxX = -1; var minY = h; var maxY = -1
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                if (Color.red(mPx[row + x]) < 128) {
                    if (x < minX) minX = x; if (x > maxX) maxX = x
                    if (y < minY) minY = y; if (y > maxY) maxY = y
                }
            }
        }
        if (maxX <= minX || maxY <= minY) return canvasBmp.copy(Bitmap.Config.ARGB_8888, false)

        val out = px.copyOf()
        for (y in 0 until h) {
            val cy = y.coerceIn(minY, maxY)
            val row = y * w; val cRow = cy * w
            for (x in 0 until w) {
                val i = row + x
                if (Color.red(mPx[i]) >= 128) {
                    out[i] = px[cRow + x.coerceIn(minX, maxX)]
                }
            }
        }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { setPixels(out, 0, w, 0, 0, w, h) }
    }
}
