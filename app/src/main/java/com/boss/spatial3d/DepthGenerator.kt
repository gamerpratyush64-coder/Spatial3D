package com.boss.spatial3d

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.BufferedOutputStream
import java.io.FileOutputStream
import kotlin.coroutines.resume
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

data class ThemePackageItem(
    val id: String,
    val lockThumb: File?,
    val homeThumb: File?,
    val isDual: Boolean
)

data class LiveVideoPackageItem(
    val id: String,
    val lockThumb: File?,
    val homeThumb: File?,
    val isDual: Boolean
)

object DepthGenerator {

    private const val MAX_RECENTS = 12

    private fun prefixFor(target: String): String = when (target) {
        "home" -> "home_"
        "lock_video" -> "lock_video_"
        "home_video" -> "home_video_"
        else -> ""
    }


    fun ensureAiModelInstalled(context: Context) {
        try {
            val options = SubjectSegmenterOptions.Builder().enableForegroundConfidenceMask().build()
            val segmenter = SubjectSegmentation.getClient(options)
            val request = ModuleInstallRequest.newBuilder().addApi(segmenter).build()
            ModuleInstall.getClient(context).installModules(request)
                .addOnCompleteListener { try { segmenter.close() } catch (_: Exception) {} }
        } catch (_: Throwable) {}
    }

    fun hasAnyWallpaper(context: Context): Boolean {
        return File(context.filesDir, "photo.png").exists() ||
            File(context.filesDir, "home_photo.png").exists() ||
            File(context.filesDir, "bg_video.mp4").exists() ||
            File(context.filesDir, "home_video.mp4").exists()
    }

    suspend fun loadUprightBitmap(context: Context, uri: Uri, maxDim: Int = AppThemeConfig.getMaxPhotoDim(context)): Bitmap =
        withContext(Dispatchers.IO) {
            loadScaledBitmap(context, uri, maxDim)
        }

    suspend fun processAndSaveFromFile(context: Context, imageFile: File, target: String = "lock"): Triple<Bitmap, Bitmap, Boolean> =
        withContext(Dispatchers.IO) {
            val opts = BitmapFactory.Options().apply { inScaled = false; inPreferredConfig = Bitmap.Config.ARGB_8888 }
            val rawBitmap = BitmapFactory.decodeFile(imageFile.absolutePath, opts)
                ?: throw IllegalStateException("Could not decode cropped wallpaper")
            processAndSaveInternal(context, rawBitmap, target)
        }

    suspend fun processAndSave(context: Context, uri: Uri, target: String = "lock"): Triple<Bitmap, Bitmap, Boolean> =
        withContext(Dispatchers.IO) {
            val rawBitmap = loadScaledBitmap(context, uri, maxDim = AppThemeConfig.getMaxPhotoDim(context))
            processAndSaveInternal(context, rawBitmap, target)
        }

    private suspend fun processAndSaveInternal(context: Context, rawBitmap: Bitmap, target: String): Triple<Bitmap, Bitmap, Boolean> {
            val (maskBitmap, usedFallback) = generateCrispMaskSafe(context, rawBitmap)
            val bgBitmap = createInpaintedBackground(context, rawBitmap, maskBitmap)

            val pfx = prefixFor(target)
            val pOut = File(context.filesDir, "${pfx}photo.png")
            val dOut = File(context.filesDir, "${pfx}depth.png")
            val bOut = File(context.filesDir, "${pfx}bg.png")

            saveBitmap(rawBitmap, pOut)
            saveBitmap(maskBitmap, dOut)
            saveBitmap(bgBitmap, bOut)
            if (target == "lock") {
                val cfg = ClockConfig.load(context)
                ClockStyleRenderer.computeAndSaveAutoColor(context, rawBitmap, cfg.xPos, cfg.yPos)
            }

            // If this is the very first wallpaper ever set and the other screen has nothing yet, mirror it cleanly
            val otherPfx = if (target == "home") "" else "home_"
            val otherPhoto = File(context.filesDir, "${otherPfx}photo.png")
            if (!otherPhoto.exists()) {
                pOut.copyTo(otherPhoto, overwrite = true)
                dOut.copyTo(File(context.filesDir, "${otherPfx}depth.png"), overwrite = true)
                bOut.copyTo(File(context.filesDir, "${otherPfx}bg.png"), overwrite = true)
            }

            // Save/update the current Lock + Home pair as ONE unified Theme Package in Recents
            val themeId = saveCurrentAsThemePackageInternal(context)
            context.getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
                .edit().putString("active_theme_id", themeId).apply()

            val previewPhoto = makePreviewCopy(rawBitmap)
            val previewMask = makePreviewCopy(maskBitmap)
            rawBitmap.recycle(); maskBitmap.recycle(); bgBitmap.recycle()
            OnnxAiEngine.releaseSessions()

            return Triple(previewPhoto, previewMask, usedFallback)
    }

    suspend fun saveCurrentAsThemePackage(context: Context): String =
        withContext(Dispatchers.IO) { saveCurrentAsThemePackageInternal(context) }

    private fun saveCurrentAsThemePackageInternal(context: Context): String {
        val id = System.currentTimeMillis().toString()
        val themeDir = File(getRecentsRoot(context), id).apply { mkdirs() }

        val lockP = File(context.filesDir, "photo.png")
        val lockD = File(context.filesDir, "depth.png")
        val lockB = File(context.filesDir, "bg.png")
        if (lockP.exists() && lockD.exists()) {
            lockP.copyTo(File(themeDir, "lock_photo.png"), overwrite = true)
            lockD.copyTo(File(themeDir, "lock_depth.png"), overwrite = true)
            if (lockB.exists()) lockB.copyTo(File(themeDir, "lock_bg.png"), overwrite = true)
            decodePreview(lockP, 360)?.let { bmp ->
                saveThumb(bmp, File(themeDir, "lock_thumb.jpg"))
                bmp.recycle()
            }
        }

        val homeP = File(context.filesDir, "home_photo.png")
        val homeD = File(context.filesDir, "home_depth.png")
        val homeB = File(context.filesDir, "home_bg.png")
        if (homeP.exists() && homeD.exists()) {
            homeP.copyTo(File(themeDir, "home_photo.png"), overwrite = true)
            homeD.copyTo(File(themeDir, "home_depth.png"), overwrite = true)
            if (homeB.exists()) homeB.copyTo(File(themeDir, "home_bg.png"), overwrite = true)
            decodePreview(homeP, 360)?.let { bmp ->
                saveThumb(bmp, File(themeDir, "home_thumb.jpg"))
                bmp.recycle()
            }
        }

        pruneOldRecents(context)
        return id
    }


    fun getVideoFramesDir(context: Context, target: String): File {
        val dirName = if (target == "home" || target == "home_video") "home_video_frames" else "lock_video_frames"
        return File(context.filesDir, dirName)
    }

    fun clearVideoDepthSequence(context: Context, target: String) {
        getVideoFramesDir(context, target).deleteRecursively()
    }

    fun copyVideoDepthSequence(context: Context, fromTarget: String, toTarget: String) {
        val src = getVideoFramesDir(context, fromTarget)
        val dst = getVideoFramesDir(context, toTarget)
        dst.deleteRecursively()
        if (src.exists() && src.isDirectory) {
            dst.mkdirs()
            src.listFiles()?.forEach { f ->
                if (f.isFile) f.copyTo(File(dst, f.name), overwrite = true)
            }
        }
    }

    private fun extractScaledVideoFrame(
        mmr: android.media.MediaMetadataRetriever,
        timeUs: Long,
        maxDim: Int,
        exactFrame: Boolean
    ): Bitmap? {
        val opt = if (exactFrame) {
            android.media.MediaMetadataRetriever.OPTION_CLOSEST
        } else {
            android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC
        }
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O_MR1) {
            try {
                val bmp = mmr.getScaledFrameAtTime(timeUs, opt, maxDim, maxDim)
                if (bmp != null) return bmp
            } catch (_: Throwable) {}
            if (exactFrame) {
                try {
                    val syncBmp = mmr.getScaledFrameAtTime(
                        timeUs,
                        android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                        maxDim,
                        maxDim
                    )
                    if (syncBmp != null) return syncBmp
                } catch (_: Throwable) {}
            }
        }
        val raw = try {
            mmr.getFrameAtTime(timeUs, opt)
                ?: mmr.getFrameAtTime(timeUs, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        } catch (_: Throwable) {
            null
        } ?: return null
        val sc = min(1f, maxDim.toFloat() / max(raw.width, raw.height))
        return if (sc < 0.999f) {
            val sb = Bitmap.createScaledBitmap(
                raw,
                max(1, (raw.width * sc).toInt()),
                max(1, (raw.height * sc).toInt()),
                true
            )
            if (sb !== raw) raw.recycle()
            sb
        } else {
            raw
        }
    }

    /**
     * Fast Full-Resolution Hero Frame for Live Video (zero resolution drop!):
     * Extracts Frame 0 at full native resolution so Video Crop & Magic Mask stay 100% crisp.
     */
    suspend fun generateVideoHeroMaskFast(
        context: Context,
        videoFile: File,
        target: String = "lock"
    ): Boolean = withContext(Dispatchers.IO) {
        if (!videoFile.exists() || videoFile.length() < 1024L) return@withContext false
        val mmr = android.media.MediaMetadataRetriever()
        val heroFrame = try {
            mmr.setDataSource(videoFile.absolutePath)
            val maxDim = AppThemeConfig.getMaxPhotoDim(context)
            extractScaledVideoFrame(mmr, 150_000L, maxDim, exactFrame = false)
                ?: extractScaledVideoFrame(mmr, 0L, maxDim, exactFrame = false)
        } catch (_: Throwable) {
            null
        } finally {
            try { mmr.release() } catch (_: Throwable) {}
        } ?: return@withContext false

        val pfx = if (target == "home") "home_video_" else "lock_video_"
        val pOut = File(context.filesDir, "${pfx}photo.png")
        val dOut = File(context.filesDir, "${pfx}depth.png")

        val (heroMask, _) = generateCrispMaskSafe(context, heroFrame)
        saveBitmap(heroFrame, pOut)
        saveBitmap(heroMask, dOut)

        if (target == "lock") {
            val cfg = ClockConfig.load(context, true)
            ClockStyleRenderer.computeAndSaveAutoColor(context, heroFrame, cfg.xPos, cfg.yPos)
        }

        if (!heroFrame.isRecycled) heroFrame.recycle()
        if (!heroMask.isRecycled) heroMask.recycle()
        OnnxAiEngine.releaseSessions()
        true
    }

    /**
     * V6 Object Tracking per 0.25s (250ms = 4 keyframes/sec) across the video loop:
     * - Uses active mutually exclusive AI model: Native AI v1 (default inbuilt), Native AI v2 (Experimental),
     *   or AI Plus (RMBG-1.4 ONNX downloaded from Settings)
     * - Preserves full native hero resolution (zero resolution drop!)
     * - Packs all luminance masks into raw lossless `masks.bin` (<3ms write, <5ms load)
     */
    suspend fun generateVideoDepthMask(
        context: Context,
        videoFile: File,
        target: String = "lock",
        skipHero: Boolean = false,
        onProgress: ((Int) -> Unit)? = null
    ): Boolean = withContext(Dispatchers.IO) {
        if (!videoFile.exists() || videoFile.length() < 1024L) return@withContext false

        val mmr = android.media.MediaMetadataRetriever()
        val durationMs: Long
        try {
            mmr.setDataSource(videoFile.absolutePath)
            durationMs = (mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 3000L).coerceIn(500L, 60_000L)
        } catch (_: Throwable) {
            try { mmr.release() } catch (_: Throwable) {}
            return@withContext false
        }

        val activeModel = AppThemeConfig.getActiveAiModel(context)
        val lowRam = AppThemeConfig.isLowRamMode(context)
        // 0.25s (250ms) tracking cadence per user requirement
        val stepMs = 250L
        val maxFrames = when {
            lowRam -> 24
            activeModel == AppThemeConfig.AI_MODEL_AI_PLUS -> 36
            else -> 60
        }
        val frameCount = min(maxFrames, max(4, (durationMs / stepMs).toInt() + 1))
        val seqMaxDim = if (lowRam) 256 else 320

        val seqDir = getVideoFramesDir(context, target)
        seqDir.deleteRecursively()
        seqDir.mkdirs()

        val pfx = if (target == "home") "home_video_" else "lock_video_"
        val pOut = File(context.filesDir, "${pfx}photo.png")
        val dOut = File(context.filesDir, "${pfx}depth.png")

        ensureAiModelInstalled(context)
        val mlSegmenter = try {
            val opts = SubjectSegmenterOptions.Builder().enableForegroundConfidenceMask().build()
            SubjectSegmentation.getClient(opts)
        } catch (_: Throwable) {
            null
        }

        val sampleTimes = LongArray(frameCount) { idx ->
            if (frameCount <= 1) 0L
            else ((durationMs - 60L).coerceAtLeast(0L) * idx) / (frameCount - 1)
        }

        var savedCount = 0
        val validTimes = ArrayList<Long>(frameCount)
        val rawSeqMasks = ArrayList<ByteArray>(frameCount)
        var prevValidMask: ByteArray? = null
        var prevFgPixels = 0
        var seqMaskW = 0
        var seqMaskH = 0

        try {
            if (!skipHero || !dOut.exists()) {
                val heroDim = AppThemeConfig.getMaxPhotoDim(context)
                val heroFrame = extractScaledVideoFrame(mmr, 150_000L, heroDim, exactFrame = false)
                    ?: extractScaledVideoFrame(mmr, 0L, heroDim, exactFrame = false)
                if (heroFrame != null) {
                    val (heroMask, _) = generateCrispMaskSafe(context, heroFrame)
                    saveBitmap(heroFrame, pOut)
                    saveBitmap(heroMask, dOut)
                    if (target == "lock") {
                        val cfg = ClockConfig.load(context, true)
                        ClockStyleRenderer.computeAndSaveAutoColor(context, heroFrame, cfg.xPos, cfg.yPos)
                    }
                    if (!heroFrame.isRecycled) heroFrame.recycle()
                    if (!heroMask.isRecycled) heroMask.recycle()
                }
            }

            for (idx in 0 until frameCount) {
                val tMs = sampleTimes[idx]
                val smallFrame = extractScaledVideoFrame(mmr, tMs * 1000L, seqMaxDim, exactFrame = true)
                    ?: continue

                val rawMask = segmentVideoFrameByActiveModel(context, smallFrame, activeModel, mlSegmenter)
                if (!smallFrame.isRecycled) smallFrame.recycle()

                if (rawMask != null) {
                    val lumBytes = extractCrispLuminanceMask(rawMask)
                    val mw = rawMask.width
                    val mh = rawMask.height
                    if (!rawMask.isRecycled) rawMask.recycle()

                    // Dropout / Blink Guard
                    var fgPixels = 0
                    for (b in lumBytes) if ((b.toInt() and 0xFF) >= 128) fgPixels++
                    val finalBytes = if (prevValidMask != null && prevFgPixels > (mw * mh / 80) && fgPixels < (prevFgPixels * 0.25f)) {
                        prevValidMask!!.copyOf()
                    } else {
                        prevValidMask = lumBytes
                        prevFgPixels = fgPixels
                        lumBytes
                    }

                    if (seqMaskW == 0) { seqMaskW = mw; seqMaskH = mh }
                    if (mw == seqMaskW && mh == seqMaskH) {
                        rawSeqMasks.add(finalBytes)
                        validTimes.add(tMs)
                        savedCount++
                    }
                }

                onProgress?.invoke(((idx + 1) * 100) / frameCount)
            }
        } finally {
            try { mmr.release() } catch (_: Throwable) {}
            try { mlSegmenter?.close() } catch (_: Throwable) {}
            OnnxAiEngine.releaseSessions()
        }

        // 3-Frame Temporal Median Filter + Single-File Raw Lossless `masks.bin` (<3ms!)
        if (savedCount > 0 && seqMaskW > 0 && seqMaskH > 0) {
            val nPx = seqMaskW * seqMaskH
            val outBuf = ByteArray(nPx)
            val binFile = File(seqDir, "masks.bin")
            BufferedOutputStream(FileOutputStream(binFile), 65536).use { fos ->
                for (i in 0 until savedCount) {
                    val cur = rawSeqMasks[i]
                    val prev = rawSeqMasks[if (i == 0) savedCount - 1 else i - 1]
                    val next = rawSeqMasks[if (i == savedCount - 1) 0 else i + 1]
                    for (p in 0 until nPx) {
                        val a = prev[p].toInt() and 0xFF
                        val b = cur[p].toInt() and 0xFF
                        val c = next[p].toInt() and 0xFF
                        outBuf[p] = max(min(a, b), min(max(a, b), c)).toByte()
                    }
                    fos.write(outBuf)
                }
                fos.flush()
            }
            val metaFile = File(seqDir, "meta.txt")
            val timesCsv = validTimes.joinToString(",")
            metaFile.writeText(
                "durationMs=$durationMs\ncount=$savedCount\nwidth=$seqMaskW\nheight=$seqMaskH\nformat=bin\ntimes=$timesCsv\n"
            )
        }

        savedCount > 0 || dOut.exists()
    }

    private fun extractCrispLuminanceMask(maskBmp: Bitmap): ByteArray {
        val w = maskBmp.width
        val h = maskBmp.height
        val n = w * h
        val px = IntArray(n)
        maskBmp.getPixels(px, 0, w, 0, 0, w, h)
        val out = ByteArray(n)
        for (i in 0 until n) {
            val r = (px[i] shr 16) and 0xFF
            val v = when {
                r <= 76 -> 0
                r >= 145 -> 255
                else -> ((r - 76) * 255) / 69
            }
            out[i] = v.toByte()
        }
        return out
    }

    private suspend fun segmentVideoFrameByActiveModel(
        context: Context,
        bitmap: Bitmap,
        activeModel: Int,
        reusableSegmenter: com.google.mlkit.vision.segmentation.subject.SubjectSegmenter?
    ): Bitmap? {
        if (activeModel == AppThemeConfig.AI_MODEL_AI_PLUS && OnnxAiEngine.isRmbgReady(context)) {
            val rmbg = try { OnnxAiEngine.segmentWithRmbg(context, bitmap) } catch (_: Throwable) { null }
            if (rmbg != null) return rmbg
        }
        if (reusableSegmenter != null) {
            val mlMask = if (activeModel == AppThemeConfig.AI_MODEL_NATIVE_V2) {
                runNativeV2WithClient(bitmap, reusableSegmenter)
            } else {
                runMlKitWithClient(bitmap, reusableSegmenter)
            }
            if (mlMask != null) return mlMask
        }
        return createSmartSaliencyMask(bitmap)
    }

    /**
     * Native AI v2 (Experimental — Faster & Sharper):
     * Runs fast 640px ML Kit confidence pass + edge-guided color-affinity bilateral matting
     * so subject boundaries snap tightly to real image color edges with less halo and faster runtime!
     */
    private suspend fun runNativeV2Once(bitmap: Bitmap): Bitmap? {
        val options = SubjectSegmenterOptions.Builder().enableForegroundConfidenceMask().build()
        val segmenter = try { SubjectSegmentation.getClient(options) } catch (_: Throwable) { return null }
        return try {
            runNativeV2WithClient(bitmap, segmenter)
        } finally {
            try { segmenter.close() } catch (_: Throwable) {}
        }
    }

    private suspend fun runNativeV2WithClient(
        bitmap: Bitmap,
        segmenter: com.google.mlkit.vision.segmentation.subject.SubjectSegmenter
    ): Bitmap? = suspendCancellableCoroutine { cont ->
        val w = bitmap.width
        val h = bitmap.height
        val mlScale = min(1f, 640f / max(w, h))
        val mw = max(1, (w * mlScale).toInt())
        val mh = max(1, (h * mlScale).toInt())

        // CRITICAL FIX: Ensure mlBitmap is ALWAYS a readable software ARGB_8888 bitmap
        // (getScaledFrameAtTime on Android 9+ can return HARDWARE/RGB_565 bitmaps where getPixels() crashes!)
        val scaledTmp = if (mlScale < 0.999f) Bitmap.createScaledBitmap(bitmap, mw, mh, true) else bitmap
        val mlBitmap = if (scaledTmp.config != Bitmap.Config.ARGB_8888) {
            val swCopy = scaledTmp.copy(Bitmap.Config.ARGB_8888, false)
            if (scaledTmp !== bitmap && !scaledTmp.isRecycled) scaledTmp.recycle()
            swCopy ?: bitmap
        } else {
            scaledTmp
        }

        fun cleanupMlBitmap() {
            if (mlBitmap !== bitmap && !mlBitmap.isRecycled) mlBitmap.recycle()
        }

        try {
            val image = InputImage.fromBitmap(mlBitmap, 0)
            segmenter.process(image)
                .addOnSuccessListener { result ->
                    try {
                        val mask = result.foregroundConfidenceMask
                        if (mask == null) {
                            cleanupMlBitmap()
                            if (cont.isActive) cont.resume(null)
                            return@addOnSuccessListener
                        }
                        val mn = mw * mh
                        val conf = FloatArray(mn)
                        val strong = BooleanArray(mn)
                        val weak = BooleanArray(mn)
                        mask.rewind()
                        var fgCount = 0
                        for (i in 0 until mn) {
                            val c = mask.get()
                            conf[i] = c
                            if (c >= 0.40f) {
                                strong[i] = true
                                fgCount++
                            }
                            if (c >= 0.13f) weak[i] = true
                        }
                        if (fgCount < mn / 300) {
                            cleanupMlBitmap()
                            if (cont.isActive) cont.resume(null)
                            return@addOnSuccessListener
                        }

                        // Hysteresis flood-fill: keeps dark/low-contrast parts of the subject attached to core
                        val keep = BooleanArray(mn)
                        val queue = IntArray(mn)
                        var qHead = 0
                        var qTail = 0
                        for (i in 0 until mn) {
                            if (strong[i]) {
                                keep[i] = true
                                queue[qTail++] = i
                            }
                        }
                        while (qHead < qTail) {
                            val cur = queue[qHead++]
                            val cx = cur % mw
                            val cy = cur / mw
                            if (cx > 0 && weak[cur - 1] && !keep[cur - 1]) { keep[cur - 1] = true; queue[qTail++] = cur - 1 }
                            if (cx + 1 < mw && weak[cur + 1] && !keep[cur + 1]) { keep[cur + 1] = true; queue[qTail++] = cur + 1 }
                            if (cy > 0 && weak[cur - mw] && !keep[cur - mw]) { keep[cur - mw] = true; queue[qTail++] = cur - mw }
                            if (cy + 1 < mh && weak[cur + mw] && !keep[cur + mw]) { keep[cur + mw] = true; queue[qTail++] = cur + mw }
                        }

                        // Color-affinity edge-guided bilateral refinement on boundary band only (fast & razor-sharp!)
                        val rgb = IntArray(mn)
                        mlBitmap.getPixels(rgb, 0, mw, 0, 0, mw, mh)
                        val refined = IntArray(mn)
                        val invSigmaColor = 1f / (44f * 44f)

                        for (y in 0 until mh) {
                            val row = y * mw
                            val y0 = max(0, y - 2)
                            val y1 = min(mh - 1, y + 2)
                            for (x in 0 until mw) {
                                val idx = row + x
                                if (!keep[idx]) {
                                    refined[idx] = Color.BLACK
                                    continue
                                }
                                val c0 = conf[idx]
                                if (c0 >= 0.85f) {
                                    refined[idx] = Color.WHITE
                                    continue
                                }
                                val p0 = rgb[idx]
                                val r0 = (p0 shr 16) and 0xFF
                                val g0 = (p0 shr 8) and 0xFF
                                val b0 = p0 and 0xFF

                                var wSum = 0f
                                var vSum = 0f
                                val x0 = max(0, x - 2)
                                val x1 = min(mw - 1, x + 2)
                                for (ny in y0..y1) {
                                    val nRow = ny * mw
                                    for (nx in x0..x1) {
                                        val nIdx = nRow + nx
                                        val pn = rgb[nIdx]
                                        val dr = ((pn shr 16) and 0xFF) - r0
                                        val dg = ((pn shr 8) and 0xFF) - g0
                                        val db = (pn and 0xFF) - b0
                                        val dist2 = (dr * dr + dg * dg + db * db).toFloat()
                                        val weight = 1f / (1f + dist2 * invSigmaColor)
                                        wSum += weight
                                        vSum += weight * (if (keep[nIdx]) conf[nIdx] else 0f)
                                    }
                                }
                                val avg = if (wSum > 0f) vSum / wSum else c0
                                val sharp = ((avg - 0.18f) / 0.44f).coerceIn(0f, 1f)
                                val v = (sharp * 255f).toInt().coerceIn(0, 255)
                                refined[idx] = Color.rgb(v, v, v)
                            }
                        }

                        val smallMask = Bitmap.createBitmap(mw, mh, Bitmap.Config.ARGB_8888).apply {
                            setPixels(refined, 0, mw, 0, 0, mw, mh)
                        }
                        cleanupMlBitmap()
                        val finalMask = if (mw != w || mh != h) {
                            Bitmap.createScaledBitmap(smallMask, w, h, true).also { smallMask.recycle() }
                        } else smallMask
                        if (cont.isActive) cont.resume(finalMask)
                    } catch (_: Throwable) {
                        cleanupMlBitmap()
                        if (cont.isActive) cont.resume(null)
                    }
                }
                .addOnFailureListener {
                    cleanupMlBitmap()
                    if (cont.isActive) cont.resume(null)
                }
        } catch (_: Throwable) {
            cleanupMlBitmap()
            if (cont.isActive) cont.resume(null)
        }
    }

    suspend fun loadActivePreview(context: Context, target: String = "lock"): Pair<Bitmap, Bitmap>? =
        withContext(Dispatchers.IO) {
            val pfx = prefixFor(target)
            var pFile = File(context.filesDir, "${pfx}photo.png")
            var dFile = File(context.filesDir, "${pfx}depth.png")
            if ((!pFile.exists() || !dFile.exists()) && target == "home") {
                pFile = File(context.filesDir, "photo.png")
                dFile = File(context.filesDir, "depth.png")
            }
            if (!pFile.exists() || !dFile.exists()) return@withContext null
            val p = decodePreview(pFile, 1200) ?: return@withContext null
            val d = decodePreview(dFile, 1200) ?: return@withContext null
            Pair(p, d)
        }

    fun listThemePackages(context: Context): List<ThemePackageItem> {
        val root = getRecentsRoot(context)
        if (!root.exists()) return emptyList()
        return root.listFiles()
            ?.filter { it.isDirectory }
            ?.sortedByDescending { it.name }
            ?.mapNotNull { dir ->
                val lockThumb = File(dir, "lock_thumb.jpg").takeIf { it.exists() }
                    ?: File(dir, "thumb.jpg").takeIf { it.exists() }
                val homeThumb = File(dir, "home_thumb.jpg").takeIf { it.exists() }
                val hasLock = File(dir, "lock_photo.png").exists() || File(dir, "photo.png").exists()
                val hasHome = File(dir, "home_photo.png").exists()
                if (!hasLock && !hasHome) null
                else ThemePackageItem(dir.name, lockThumb, homeThumb, hasLock && hasHome)
            } ?: emptyList()
    }

    suspend fun applyThemePackage(context: Context, id: String): Boolean =
        withContext(Dispatchers.IO) {
            val dir = File(getRecentsRoot(context), id)
            if (!dir.exists()) return@withContext false

            val lockP = File(dir, "lock_photo.png").takeIf { it.exists() } ?: File(dir, "photo.png")
            val lockD = File(dir, "lock_depth.png").takeIf { it.exists() } ?: File(dir, "depth.png")
            val lockB = File(dir, "lock_bg.png").takeIf { it.exists() } ?: File(dir, "bg.png")

            var applied = false
            if (lockP.exists() && lockD.exists()) {
                lockP.copyTo(File(context.filesDir, "photo.png"), overwrite = true)
                lockD.copyTo(File(context.filesDir, "depth.png"), overwrite = true)
                if (lockB.exists()) lockB.copyTo(File(context.filesDir, "bg.png"), overwrite = true)
                applied = true
            }

            val homeP = File(dir, "home_photo.png")
            val homeD = File(dir, "home_depth.png")
            val homeB = File(dir, "home_bg.png")
            val prefs = context.getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE).edit()
                .putString("active_theme_id", id)
                .putBoolean("use_video_bg", false)

            if (homeP.exists() && homeD.exists()) {
                homeP.copyTo(File(context.filesDir, "home_photo.png"), overwrite = true)
                homeD.copyTo(File(context.filesDir, "home_depth.png"), overwrite = true)
                if (homeB.exists()) homeB.copyTo(File(context.filesDir, "home_bg.png"), overwrite = true)
                prefs.putBoolean("use_separate_home", true)
                applied = true
            } else {
                prefs.putBoolean("use_separate_home", false)
            }
            prefs.apply()
            applied
        }


    // --- Live Video Recent Packages ---
    private const val MAX_LIVE_RECENTS = 8

    private fun getLiveRecentsRoot(context: Context): File =
        File(context.filesDir, "live_recents").apply { mkdirs() }

    private fun pruneOldLiveRecents(context: Context) {
        val dirs = getLiveRecentsRoot(context).listFiles()?.filter { it.isDirectory }?.sortedByDescending { it.name } ?: return
        if (dirs.size > MAX_LIVE_RECENTS) dirs.drop(MAX_LIVE_RECENTS).forEach { it.deleteRecursively() }
    }

    suspend fun saveCurrentLiveVideoPackage(context: Context): String? =
        withContext(Dispatchers.IO) {
            val lockVid = File(context.filesDir, "bg_video.mp4")
            val homeVid = File(context.filesDir, "home_video.mp4")
            if (!lockVid.exists() && !homeVid.exists()) return@withContext null

            val id = System.currentTimeMillis().toString()
            val dir = File(getLiveRecentsRoot(context), id).apply { mkdirs() }

            fun extractAndSaveThumb(video: File, thumbOut: File) {
                val mmr = android.media.MediaMetadataRetriever()
                try {
                    mmr.setDataSource(video.absolutePath)
                    val bmp = mmr.getFrameAtTime(0L, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    if (bmp != null) {
                        saveThumb(bmp, thumbOut)
                        bmp.recycle()
                    }
                } catch (_: Throwable) {
                } finally {
                    try { mmr.release() } catch (_: Throwable) {}
                }
            }

            if (lockVid.exists()) {
                lockVid.copyTo(File(dir, "lock_video.mp4"), overwrite = true)
                extractAndSaveThumb(lockVid, File(dir, "lock_thumb.jpg"))
                val lp = File(context.filesDir, "lock_video_photo.png")
                val ld = File(context.filesDir, "lock_video_depth.png")
                if (lp.exists()) lp.copyTo(File(dir, "lock_video_photo.png"), overwrite = true)
                if (ld.exists()) ld.copyTo(File(dir, "lock_video_depth.png"), overwrite = true)
                val lFrames = getVideoFramesDir(context, "lock")
                if (lFrames.exists() && lFrames.isDirectory) {
                    val dst = File(dir, "lock_video_frames").apply { mkdirs() }
                    lFrames.listFiles()?.forEach { f -> if (f.isFile) f.copyTo(File(dst, f.name), overwrite = true) }
                }
            }

            if (homeVid.exists()) {
                homeVid.copyTo(File(dir, "home_video.mp4"), overwrite = true)
                extractAndSaveThumb(homeVid, File(dir, "home_thumb.jpg"))
                val hp = File(context.filesDir, "home_video_photo.png")
                val hd = File(context.filesDir, "home_video_depth.png")
                if (hp.exists()) hp.copyTo(File(dir, "home_video_photo.png"), overwrite = true)
                if (hd.exists()) hd.copyTo(File(dir, "home_video_depth.png"), overwrite = true)
                val hFrames = getVideoFramesDir(context, "home")
                if (hFrames.exists() && hFrames.isDirectory) {
                    val dst = File(dir, "home_video_frames").apply { mkdirs() }
                    hFrames.listFiles()?.forEach { f -> if (f.isFile) f.copyTo(File(dst, f.name), overwrite = true) }
                }
            }

            val prefs = context.getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
            val lCrop = VideoCropConfig.load(context, "lock")
            val hCrop = VideoCropConfig.load(context, "home")
            val sepHome = prefs.getBoolean("use_separate_home_video", true)
            File(dir, "pkg_meta.txt").writeText(
                "sepHome=$sepHome\n" +
                    "lZoom=${lCrop.zoom}\nlPanX=${lCrop.panX}\nlPanY=${lCrop.panY}\nlRot=${lCrop.rotDeg}\nlFlip=${lCrop.flipH}\n" +
                    "hZoom=${hCrop.zoom}\nhPanX=${hCrop.panX}\nhPanY=${hCrop.panY}\nhRot=${hCrop.rotDeg}\nhFlip=${hCrop.flipH}\n"
            )

            prefs.edit().putString("active_live_pkg_id", id).apply()
            pruneOldLiveRecents(context)
            id
        }

    fun listLiveVideoPackages(context: Context): List<LiveVideoPackageItem> {
        val root = getLiveRecentsRoot(context)
        if (!root.exists()) return emptyList()
        return root.listFiles()
            ?.filter { it.isDirectory }
            ?.sortedByDescending { it.name }
            ?.mapNotNull { dir ->
                val lockThumb = File(dir, "lock_thumb.jpg").takeIf { it.exists() }
                val homeThumb = File(dir, "home_thumb.jpg").takeIf { it.exists() }
                val hasLock = File(dir, "lock_video.mp4").exists()
                val hasHome = File(dir, "home_video.mp4").exists()
                if (!hasLock && !hasHome) null
                else LiveVideoPackageItem(dir.name, lockThumb, homeThumb, hasLock && hasHome)
            } ?: emptyList()
    }

    suspend fun applyLiveVideoPackage(context: Context, id: String): Boolean =
        withContext(Dispatchers.IO) {
            val dir = File(getLiveRecentsRoot(context), id)
            if (!dir.exists()) return@withContext false

            val lockSrc = File(dir, "lock_video.mp4")
            val homeSrc = File(dir, "home_video.mp4")
            var applied = false

            val lockDst = File(context.filesDir, "bg_video.mp4")
            val homeDst = File(context.filesDir, "home_video.mp4")

            if (lockSrc.exists()) {
                lockSrc.copyTo(lockDst, overwrite = true)
                val lp = File(dir, "lock_video_photo.png")
                val ld = File(dir, "lock_video_depth.png")
                if (lp.exists()) lp.copyTo(File(context.filesDir, "lock_video_photo.png"), overwrite = true)
                if (ld.exists()) ld.copyTo(File(context.filesDir, "lock_video_depth.png"), overwrite = true)
                val lFramesSrc = File(dir, "lock_video_frames")
                val lFramesDst = getVideoFramesDir(context, "lock")
                lFramesDst.deleteRecursively()
                if (lFramesSrc.exists() && lFramesSrc.isDirectory) {
                    lFramesDst.mkdirs()
                    lFramesSrc.listFiles()?.forEach { f -> if (f.isFile) f.copyTo(File(lFramesDst, f.name), overwrite = true) }
                }
                applied = true
            } else {
                lockDst.delete()
                clearVideoDepthSequence(context, "lock")
            }

            if (homeSrc.exists()) {
                homeSrc.copyTo(homeDst, overwrite = true)
                val hp = File(dir, "home_video_photo.png")
                val hd = File(dir, "home_video_depth.png")
                if (hp.exists()) hp.copyTo(File(context.filesDir, "home_video_photo.png"), overwrite = true)
                if (hd.exists()) hd.copyTo(File(context.filesDir, "home_video_depth.png"), overwrite = true)
                val hFramesSrc = File(dir, "home_video_frames")
                val hFramesDst = getVideoFramesDir(context, "home")
                hFramesDst.deleteRecursively()
                if (hFramesSrc.exists() && hFramesSrc.isDirectory) {
                    hFramesDst.mkdirs()
                    hFramesSrc.listFiles()?.forEach { f -> if (f.isFile) f.copyTo(File(hFramesDst, f.name), overwrite = true) }
                }
                applied = true
            } else {
                homeDst.delete()
                clearVideoDepthSequence(context, "home")
            }

            val metaFile = File(dir, "pkg_meta.txt")
            var sepHome = homeSrc.exists()
            if (metaFile.exists()) {
                val props = HashMap<String, String>()
                metaFile.readLines().forEach { line ->
                    val eq = line.indexOf('=')
                    if (eq > 0) props[line.substring(0, eq).trim()] = line.substring(eq + 1).trim()
                }
                sepHome = props["sepHome"]?.toBooleanStrictOrNull() ?: homeSrc.exists()
                VideoCropConfig.save(
                    context, "lock",
                    VideoCropConfig(
                        zoom = props["lZoom"]?.toFloatOrNull() ?: 1f,
                        panX = props["lPanX"]?.toFloatOrNull() ?: 0f,
                        panY = props["lPanY"]?.toFloatOrNull() ?: 0f,
                        rotDeg = props["lRot"]?.toIntOrNull() ?: 0,
                        flipH = props["lFlip"]?.toBooleanStrictOrNull() ?: false
                    )
                )
                VideoCropConfig.save(
                    context, "home",
                    VideoCropConfig(
                        zoom = props["hZoom"]?.toFloatOrNull() ?: 1f,
                        panX = props["hPanX"]?.toFloatOrNull() ?: 0f,
                        panY = props["hPanY"]?.toFloatOrNull() ?: 0f,
                        rotDeg = props["hRot"]?.toIntOrNull() ?: 0,
                        flipH = props["hFlip"]?.toBooleanStrictOrNull() ?: false
                    )
                )
            }

            context.getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE).edit()
                .putString("active_live_pkg_id", id)
                .putBoolean("use_video_bg", true)
                .putBoolean("use_separate_home_video", sepHome)
                .apply()

            applied
        }

    fun deleteLiveVideoPackage(context: Context, id: String) {
        File(getLiveRecentsRoot(context), id).deleteRecursively()
    }

    fun deleteThemePackage(context: Context, id: String) {
        File(getRecentsRoot(context), id).deleteRecursively()
    }

    suspend fun saveEditedMask(context: Context, editedMask: Bitmap, target: String = "lock"): Pair<Bitmap, Bitmap>? =
        withContext(Dispatchers.IO) {
            if (editedMask.isRecycled || editedMask.width <= 0 || editedMask.height <= 0) return@withContext null
            val pfx = prefixFor(target)
            val photoFile = File(context.filesDir, "${pfx}photo.png")
            if (!photoFile.exists()) return@withContext null

            val isVideoTarget = target == "lock_video" || target == "home_video"
            val dOut = File(context.filesDir, "${pfx}depth.png")

            // Read native photo dimensions WITHOUT decoding 35MB into RAM first!
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(photoFile.absolutePath, bounds)
            val fullW = bounds.outWidth
            val fullH = bounds.outHeight
            if (fullW <= 0 || fullH <= 0) return@withContext null

            // Scale mask cleanly to exact full native resolution (zero resolution drop!)
            val safeMaskCopy = try {
                if (editedMask.width == fullW && editedMask.height == fullH) {
                    editedMask.copy(Bitmap.Config.ARGB_8888, false)
                } else {
                    Bitmap.createScaledBitmap(editedMask, fullW, fullH, true)
                }
            } catch (_: Throwable) {
                editedMask.copy(Bitmap.Config.ARGB_8888, false)
            } ?: return@withContext null

            try {
                saveBitmap(safeMaskCopy, dOut)

                if (isVideoTarget) {
                    val seqDir = getVideoFramesDir(context, target).apply { mkdirs() }
                    File(seqDir, "manual_override.flag").writeText("1")
                    val prevP = decodePreview(photoFile, 1200) ?: return@withContext null
                    val prevM = makePreviewCopy(safeMaskCopy)
                    return@withContext Pair(prevP, prevM)
                }

                // Static wallpaper: decode full photo for inpainted background, with OOM-safe fallback
                val opts = BitmapFactory.Options().apply {
                    inScaled = false
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                val fullPhoto = try {
                    BitmapFactory.decodeFile(photoFile.absolutePath, opts)
                } catch (_: OutOfMemoryError) {
                    System.gc()
                    decodePreview(photoFile, 1600)
                } ?: return@withContext null

                var newBg: Bitmap? = null
                try {
                    val maskForBg = if (safeMaskCopy.width != fullPhoto.width || safeMaskCopy.height != fullPhoto.height) {
                        Bitmap.createScaledBitmap(safeMaskCopy, fullPhoto.width, fullPhoto.height, true)
                    } else safeMaskCopy

                    newBg = try {
                        createInpaintedBackground(context, fullPhoto, maskForBg)
                    } catch (_: Throwable) {
                        null
                    }
                    if (maskForBg !== safeMaskCopy && !maskForBg.isRecycled) maskForBg.recycle()

                    val bOut = File(context.filesDir, "${pfx}bg.png")
                    if (newBg != null) {
                        saveBitmap(newBg, bOut)
                    } else {
                        photoFile.copyTo(bOut, overwrite = true)
                    }

                    val activeId = context.getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
                        .getString("active_theme_id", null)
                    if (activeId != null) {
                        val themeDir = File(getRecentsRoot(context), activeId)
                        if (themeDir.exists()) {
                            val tPrefix = if (target == "home") "home_" else "lock_"
                            dOut.copyTo(File(themeDir, "${tPrefix}depth.png"), overwrite = true)
                            bOut.copyTo(File(themeDir, "${tPrefix}bg.png"), overwrite = true)
                        }
                    }

                    val prevP = makePreviewCopy(fullPhoto)
                    val prevM = makePreviewCopy(safeMaskCopy)
                    Pair(prevP, prevM)
                } finally {
                    if (!fullPhoto.isRecycled) fullPhoto.recycle()
                    if (newBg != null && newBg !== fullPhoto && !newBg.isRecycled) newBg.recycle()
                    OnnxAiEngine.releaseSessions()
                }
            } finally {
                if (safeMaskCopy !== editedMask && !safeMaskCopy.isRecycled) safeMaskCopy.recycle()
            }
        }

    /**
     * Re-runs AI auto-segmentation (RMBG-1.4 -> ML Kit) & AI Magic Eraser (MI-GAN -> PatchMatch)
     * on the already-saved Lockscreen or Homescreen photo without needing to re-pick it.
     */
    suspend fun reprocessCurrentWithAi(context: Context, target: String = "lock"): Pair<Bitmap, Bitmap>? =
        withContext(Dispatchers.IO) {
            val pfx = prefixFor(target)
            val photoFile = File(context.filesDir, "${pfx}photo.png")
            if (!photoFile.exists()) return@withContext null

            val opts = BitmapFactory.Options().apply { inScaled = false; inPreferredConfig = Bitmap.Config.ARGB_8888 }
            val fullPhoto = BitmapFactory.decodeFile(photoFile.absolutePath, opts) ?: return@withContext null
            val (maskBitmap, _) = generateCrispMaskSafe(context, fullPhoto)
            val bgBitmap = createInpaintedBackground(context, fullPhoto, maskBitmap)

            val dOut = File(context.filesDir, "${pfx}depth.png")
            val bOut = File(context.filesDir, "${pfx}bg.png")
            saveBitmap(maskBitmap, dOut)
            saveBitmap(bgBitmap, bOut)

            val activeId = context.getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
                .getString("active_theme_id", null)
            if (activeId != null) {
                val themeDir = File(getRecentsRoot(context), activeId)
                if (themeDir.exists()) {
                    val tPrefix = if (target == "home") "home_" else "lock_"
                    dOut.copyTo(File(themeDir, "${tPrefix}depth.png"), overwrite = true)
                    bOut.copyTo(File(themeDir, "${tPrefix}bg.png"), overwrite = true)
                }
            }

            val prevP = makePreviewCopy(fullPhoto)
            val prevM = makePreviewCopy(maskBitmap)
            fullPhoto.recycle(); maskBitmap.recycle(); bgBitmap.recycle()
            OnnxAiEngine.releaseSessions()
            Pair(prevP, prevM)
        }

    /**
     * Runs neural AI segmentation (RMBG-1.4 -> ML Kit) on a cropped Magic Circle region
     * so circling any object snaps tightly to the real AI silhouette instead of acting like a plain lasso.
     */
    suspend fun magicCircleAiSegment(
        context: Context,
        photo: Bitmap,
        bounds: android.graphics.RectF
    ): Pair<Bitmap, android.graphics.Rect>? = withContext(Dispatchers.IO) {
        val pw = photo.width; val ph = photo.height
        val padX = max(24, (bounds.width() * 0.35f).toInt())
        val padY = max(24, (bounds.height() * 0.35f).toInt())
        val x0 = max(0, bounds.left.toInt() - padX)
        val y0 = max(0, bounds.top.toInt() - padY)
        val x1 = min(pw, bounds.right.toInt() + padX)
        val y1 = min(ph, bounds.bottom.toInt() + padY)
        val cw = x1 - x0; val ch = y1 - y0
        if (cw < 16 || ch < 16) return@withContext null

        if (photo.isRecycled) return@withContext null
        val crop = Bitmap.createBitmap(photo, x0, y0, cw, ch)
        val activeModel = AppThemeConfig.getActiveAiModel(context)
        val aiMask = try {
            when (activeModel) {
                AppThemeConfig.AI_MODEL_AI_PLUS -> OnnxAiEngine.segmentWithRmbg(context, crop) ?: runMlKitOnce(crop)
                AppThemeConfig.AI_MODEL_NATIVE_V2 -> runNativeV2Once(crop) ?: runMlKitOnce(crop)
                else -> runMlKitOnce(crop)
            }
        } catch (_: Throwable) {
            null
        } finally {
            if (crop !== photo && !crop.isRecycled) crop.recycle()
        }
        if (aiMask == null) return@withContext null
        Pair(aiMask, android.graphics.Rect(x0, y0, x1, y1))
    }


    /**
     * Rotates the saved photo, depth mask, and inpainted background 90° clockwise for Lock or Home.
     */
    suspend fun rotateWallpaper90(context: Context, target: String = "lock"): Pair<Bitmap, Bitmap>? =
        withContext(Dispatchers.IO) {
            val pfx = prefixFor(target)
            val pFile = File(context.filesDir, "${pfx}photo.png")
            val dFile = File(context.filesDir, "${pfx}depth.png")
            val bFile = File(context.filesDir, "${pfx}bg.png")
            if (!pFile.exists()) return@withContext null

            val opts = BitmapFactory.Options().apply { inScaled = false; inPreferredConfig = Bitmap.Config.ARGB_8888 }
            val mat = Matrix().apply { postRotate(90f) }

            fun rotateFile(file: File): Bitmap? {
                if (!file.exists()) return null
                val src = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
                val rot = Bitmap.createBitmap(src, 0, 0, src.width, src.height, mat, true)
                if (rot !== src) src.recycle()
                saveBitmap(rot, file)
                return rot
            }

            val rotP = rotateFile(pFile) ?: return@withContext null
            val rotD = rotateFile(dFile)
            val rotB = rotateFile(bFile)
            rotB?.recycle()

            val activeId = context.getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
                .getString("active_theme_id", null)
            if (activeId != null) {
                val themeDir = File(getRecentsRoot(context), activeId)
                if (themeDir.exists()) {
                    val tPrefix = if (target == "home") "home_" else "lock_"
                    pFile.copyTo(File(themeDir, "${tPrefix}photo.png"), overwrite = true)
                    if (dFile.exists()) dFile.copyTo(File(themeDir, "${tPrefix}depth.png"), overwrite = true)
                    if (bFile.exists()) bFile.copyTo(File(themeDir, "${tPrefix}bg.png"), overwrite = true)
                    decodePreview(pFile, 360)?.let { thumb ->
                        saveThumb(thumb, File(themeDir, "${tPrefix}thumb.jpg"))
                        thumb.recycle()
                    }
                }
            }

            val prevP = makePreviewCopy(rotP)
            val prevD = if (rotD != null) makePreviewCopy(rotD) else makePreviewCopy(rotP)
            rotP.recycle(); rotD?.recycle()
            Pair(prevP, prevD)
        }

    private fun getRecentsRoot(context: Context): File = File(context.filesDir, "recents").apply { mkdirs() }

    private fun pruneOldRecents(context: Context) {
        val dirs = getRecentsRoot(context).listFiles()?.filter { it.isDirectory }?.sortedByDescending { it.name } ?: return
        if (dirs.size > MAX_RECENTS) dirs.drop(MAX_RECENTS).forEach { it.deleteRecursively() }
    }

    private fun makePreviewCopy(src: Bitmap): Bitmap {
        val scale = min(1f, 1200f / max(src.width, src.height))
        return if (scale < 0.999f) Bitmap.createScaledBitmap(src, max(1, (src.width * scale).toInt()), max(1, (src.height * scale).toInt()), true)
        else src.copy(Bitmap.Config.ARGB_8888, false)
    }

    private fun decodePreview(file: File, maxDim: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxDim || bounds.outHeight / (sample * 2) >= maxDim) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample; inScaled = false }
        return BitmapFactory.decodeFile(file.absolutePath, opts)
    }

    private fun saveThumb(src: Bitmap, file: File) {
        val scale = min(1f, 360f / max(src.width, src.height))
        val thumb = Bitmap.createScaledBitmap(src, max(1, (src.width * scale).toInt()), max(1, (src.height * scale).toInt()), true)
        FileOutputStream(file).use { out -> thumb.compress(Bitmap.CompressFormat.JPEG, 88, out) }
        thumb.recycle()
    }

    private fun loadScaledBitmap(context: Context, uri: Uri, maxDim: Int): Bitmap {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        if (options.outWidth <= 0 || options.outHeight <= 0) {
            throw IllegalStateException("Could not read selected image")
        }
        var sampleSize = 1
        while (options.outWidth / (sampleSize * 2) >= maxDim || options.outHeight / (sampleSize * 2) >= maxDim) sampleSize *= 2
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inScaled = false
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, decodeOpts) }
            ?: throw IllegalStateException("Could not decode image")
        val bmp = if (decoded.config != Bitmap.Config.ARGB_8888) {
            val copy = decoded.copy(Bitmap.Config.ARGB_8888, false)
            decoded.recycle()
            copy
        } else decoded

        // Auto-apply EXIF orientation so camera & gallery photos never load rotated 90°
        val upright = applyExifOrientation(context, uri, bmp)

        val scale = min(1f, maxDim.toFloat() / max(upright.width, upright.height))
        return if (scale < 0.999f) {
            val scaled = Bitmap.createScaledBitmap(upright, max(1, (upright.width * scale).toInt()), max(1, (upright.height * scale).toInt()), true)
            if (scaled !== upright) upright.recycle()
            scaled
        } else upright
    }

    private fun applyExifOrientation(context: Context, uri: Uri, src: Bitmap): Bitmap {
        val orientation = try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            } ?: ExifInterface.ORIENTATION_NORMAL
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }

        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.postRotate(90f); matrix.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.postRotate(270f); matrix.postScale(-1f, 1f) }
            else -> return src
        }
        return try {
            val rotated = Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
            if (rotated !== src) src.recycle()
            rotated
        } catch (_: Exception) {
            src
        }
    }

    // Universal ML Kit Subject Segmentation:
    // 1) Requests Google Play Services dynamic module install if missing on other phones/OS
    // 2) Retries up to 3 times if model is finishing download
    // 3) If offline or non-GMS, runs on-device Border-Contrast Saliency Segmentation (never a dumb green oval!)
    private suspend fun generateCrispMaskSafe(context: Context, bitmap: Bitmap): Pair<Bitmap, Boolean> {
        val activeModel = AppThemeConfig.getActiveAiModel(context)

        // Model 3: AI Plus (RMBG-1.4 ONNX)
        if (activeModel == AppThemeConfig.AI_MODEL_AI_PLUS && OnnxAiEngine.isRmbgReady(context)) {
            val rmbgMask = try { OnnxAiEngine.segmentWithRmbg(context, bitmap) } catch (_: Throwable) { null }
            if (rmbgMask != null) return Pair(rmbgMask, false)
        }

        ensureAiModelInstalled(context)

        // Model 2: Native AI v2 (Experimental — Faster & Sharper)
        if (activeModel == AppThemeConfig.AI_MODEL_NATIVE_V2) {
            for (attempt in 0 until 2) {
                val v2Mask = runNativeV2Once(bitmap)
                if (v2Mask != null) return Pair(v2Mask, false)
                if (attempt == 0) delay(1500L)
            }
        }

        // Model 1: Native AI v1 (Classic ML Kit)
        for (attempt in 0 until 3) {
            val mlResult = runMlKitOnce(bitmap)
            if (mlResult != null) return Pair(mlResult, false)
            if (attempt < 2) delay(1800L)
        }
        return Pair(createSmartSaliencyMask(bitmap), true)
    }

    private suspend fun runMlKitOnce(bitmap: Bitmap): Bitmap? {
        val options = SubjectSegmenterOptions.Builder().enableForegroundConfidenceMask().build()
        val segmenter = try {
            SubjectSegmentation.getClient(options)
        } catch (_: Throwable) {
            return null
        }
        return try {
            runMlKitWithClient(bitmap, segmenter)
        } finally {
            try { segmenter.close() } catch (_: Throwable) {}
        }
    }

    private suspend fun runMlKitWithClient(
        bitmap: Bitmap,
        segmenter: com.google.mlkit.vision.segmentation.subject.SubjectSegmenter
    ): Bitmap? =
        suspendCancellableCoroutine { cont ->
            val w = bitmap.width; val h = bitmap.height
            val mlScale = min(1f, 1024f / max(w, h))
            val mw = max(1, (w * mlScale).toInt()); val mh = max(1, (h * mlScale).toInt())
            val mlBitmap = if (mlScale < 0.999f) Bitmap.createScaledBitmap(bitmap, mw, mh, true) else bitmap

            try {
                val image = InputImage.fromBitmap(mlBitmap, 0)
                segmenter.process(image)
                    .addOnSuccessListener { result ->
                        try {
                            val mask = result.foregroundConfidenceMask
                            if (mask == null) {
                                if (mlBitmap !== bitmap) mlBitmap.recycle()
                                if (cont.isActive) cont.resume(null)
                                return@addOnSuccessListener
                            }
                            val mn = mw * mh
                            val rawConf = FloatArray(mn); val strong = BooleanArray(mn); val weak = BooleanArray(mn)
                            mask.rewind()
                            var fgCount = 0
                            for (i in 0 until mn) {
                                val c = mask.get()
                                rawConf[i] = c
                                strong[i] = c >= 0.45f
                                weak[i] = c >= 0.14f
                                if (strong[i]) fgCount++
                            }
                            if (fgCount < mn / 200) {
                                if (mlBitmap !== bitmap) mlBitmap.recycle()
                                if (cont.isActive) cont.resume(null)
                                return@addOnSuccessListener
                            }

                            val weakBridged = dilateCircle(weak, mw, mh, 3)
                            val connected = BooleanArray(mn); val queue = IntArray(mn)
                            var head = 0; var tail = 0
                            for (i in 0 until mn) if (strong[i]) { connected[i] = true; queue[tail++] = i }
                            if (tail > 0) {
                                while (head < tail) {
                                    val cur = queue[head++]; val cx = cur % mw; val cy = cur / mw
                                    if (cx > 0 && weakBridged[cur - 1] && !connected[cur - 1]) { connected[cur - 1] = true; queue[tail++] = cur - 1 }
                                    if (cx + 1 < mw && weakBridged[cur + 1] && !connected[cur + 1]) { connected[cur + 1] = true; queue[tail++] = cur + 1 }
                                    if (cy > 0 && weakBridged[cur - mw] && !connected[cur - mw]) { connected[cur - mw] = true; queue[tail++] = cur - mw }
                                    if (cy + 1 < mh && weakBridged[cur + mw] && !connected[cur + mw]) { connected[cur + mw] = true; queue[tail++] = cur + mw }
                                }
                            } else System.arraycopy(weak, 0, connected, 0, mn)

                            val joined = BooleanArray(mn) { connected[it] && weak[it] }
                            val closed = erodeCircle(dilateCircle(joined, mw, mh, 3), mw, mh, 3)

                            val visited = BooleanArray(mn); head = 0; tail = 0
                            fun enqueueBg(idx: Int) { if (!closed[idx] && !visited[idx]) { visited[idx] = true; queue[tail++] = idx } }
                            for (x in 0 until mw) { enqueueBg(x); enqueueBg((mh - 1) * mw + x) }
                            for (y in 0 until mh) { enqueueBg(y * mw); enqueueBg(y * mw + (mw - 1)) }
                            while (head < tail) {
                                val cur = queue[head++]; val cx = cur % mw; val cy = cur / mw
                                if (cx > 0) enqueueBg(cur - 1); if (cx + 1 < mw) enqueueBg(cur + 1)
                                if (cy > 0) enqueueBg(cur - mw); if (cy + 1 < mh) enqueueBg(cur + mw)
                            }

                            val softAlpha = FloatArray(mn) { i ->
                                when {
                                    !visited[i] && !closed[i] -> 1f
                                    closed[i] -> ((rawConf[i] - 0.14f) / 0.36f).coerceIn(0.65f, 1f)
                                    else -> ((rawConf[i] - 0.30f) / 0.35f).coerceIn(0f, 1f)
                                }
                            }
                            val pixels = IntArray(mn)
                            for (y in 0 until mh) {
                                val y0 = max(0, y - 1); val y1 = min(mh - 1, y + 1)
                                for (x in 0 until mw) {
                                    val x0 = max(0, x - 1); val x1 = min(mw - 1, x + 1)
                                    var sum = 0f; var cnt = 0
                                    for (ny in y0..y1) { val nRow = ny * mw; for (nx in x0..x1) { sum += softAlpha[nRow + nx]; cnt++ } }
                                    val v = ((sum / cnt) * 255f).toInt().coerceIn(0, 255)
                                    pixels[y * mw + x] = Color.rgb(v, v, v)
                                }
                            }
                            val smallMask = Bitmap.createBitmap(mw, mh, Bitmap.Config.ARGB_8888).apply { setPixels(pixels, 0, mw, 0, 0, mw, mh) }
                            if (mlBitmap !== bitmap) mlBitmap.recycle()
                            val finalMask = if (mw != w || mh != h) {
                                Bitmap.createScaledBitmap(smallMask, w, h, true).also { smallMask.recycle() }
                            } else smallMask
                            if (cont.isActive) cont.resume(finalMask)
                        } catch (_: Throwable) {
                            if (mlBitmap !== bitmap) mlBitmap.recycle()
                            if (cont.isActive) cont.resume(null)
                        }
                    }
                    .addOnFailureListener {
                        if (mlBitmap !== bitmap) mlBitmap.recycle()
                        if (cont.isActive) cont.resume(null)
                    }
            } catch (_: Throwable) {
                if (mlBitmap !== bitmap) mlBitmap.recycle()
                if (cont.isActive) cont.resume(null)
            }
        }

    private fun createSmartSaliencyMask(bitmap: Bitmap): Bitmap {
        val w = bitmap.width; val h = bitmap.height
        val sw = min(240, w)
        val sh = max(16, (h.toFloat() / w * sw).toInt())
        val sn = sw * sh
        val small = Bitmap.createScaledBitmap(bitmap, sw, sh, true)
        val px = IntArray(sn)
        small.getPixels(px, 0, sw, 0, 0, sw, sh)
        small.recycle()

        // Sample outer border palette (top, left, right margins = likely background)
        val bgSamples = ArrayList<Int>(160)
        for (x in 0 until sw step 4) {
            bgSamples.add(px[x])
            bgSamples.add(px[min(sh - 1, 4) * sw + x])
        }
        for (y in 0 until (sh * 0.78f).toInt() step 4) {
            bgSamples.add(px[y * sw])
            bgSamples.add(px[y * sw + (sw - 1)])
        }

        // Compute per-pixel background contrast + gentle center-bottom subject prior
        val score = FloatArray(sn)
        var sumScore = 0f
        for (y in 0 until sh) {
            val row = y * sw
            val ny = (y - sh * 0.60f) / (sh * 0.55f)
            for (x in 0 until sw) {
                val i = row + x
                val c = px[i]
                val r = Color.red(c); val g = Color.green(c); val b = Color.blue(c)
                var minD = Int.MAX_VALUE
                for (s in bgSamples) {
                    val dr = r - Color.red(s); val dg = g - Color.green(s); val db = b - Color.blue(s)
                    val d = dr * dr + dg * dg + db * db
                    if (d < minD) minD = d
                }
                val nx = (x - sw * 0.50f) / (sw * 0.52f)
                val centerPrior = (1.15f - 0.45f * hypot(nx.toDouble(), ny.toDouble()).toFloat()).coerceIn(0.35f, 1.15f)
                val sc = kotlin.math.sqrt(minD.toFloat()) * centerPrior
                score[i] = sc
                sumScore += sc
            }
        }
        val thresh = max(24f, (sumScore / sn) * 1.05f)
        val rawFg = BooleanArray(sn) { score[it] >= thresh }

        // Morphological closing (seals gaps) then keep connected foreground in center/lower region
        val closed = erodeCircle(dilateCircle(rawFg, sw, sh, 4), sw, sh, 4)
        val visited = BooleanArray(sn)
        val queue = IntArray(sn)
        var head = 0; var tail = 0

        // Flood-fill background from top/left/right borders to fill all interior holes cleanly
        fun enqueueBg(idx: Int) { if (!closed[idx] && !visited[idx]) { visited[idx] = true; queue[tail++] = idx } }
        for (x in 0 until sw) enqueueBg(x)
        for (y in 0 until sh) { enqueueBg(y * sw); enqueueBg(y * sw + (sw - 1)) }
        while (head < tail) {
            val cur = queue[head++]; val cx = cur % sw; val cy = cur / sw
            if (cx > 0) enqueueBg(cur - 1); if (cx + 1 < sw) enqueueBg(cur + 1)
            if (cy > 0) enqueueBg(cur - sw); if (cy + 1 < sh) enqueueBg(cur + sw)
        }

        val solidFg = BooleanArray(sn) { !visited[it] }
        val outPx = IntArray(sn)
        for (y in 0 until sh) {
            val y0 = max(0, y - 1); val y1 = min(sh - 1, y + 1)
            for (x in 0 until sw) {
                val x0 = max(0, x - 1); val x1 = min(sw - 1, x + 1)
                var s = 0; var cnt = 0
                for (ny in y0..y1) { val nr = ny * sw; for (nx in x0..x1) { if (solidFg[nr + nx]) s++; cnt++ } }
                val v = (s * 255) / cnt
                outPx[y * sw + x] = Color.rgb(v, v, v)
            }
        }
        val smallMask = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888).apply { setPixels(outPx, 0, sw, 0, 0, sw, sh) }
        val fullMask = Bitmap.createScaledBitmap(smallMask, w, h, true)
        smallMask.recycle()
        return fullMask
    }

    private fun dilateCircle(src: BooleanArray, w: Int, h: Int, radius: Int): BooleanArray {
        val out = src.copyOf()
        val dxList = ArrayList<Int>(); val dyList = ArrayList<Int>(); val r2 = radius * radius
        for (dy in -radius..radius) for (dx in -radius..radius) if ((dx != 0 || dy != 0) && dx * dx + dy * dy <= r2) { dxList.add(dx); dyList.add(dy) }
        val dxs = dxList.toIntArray(); val dys = dyList.toIntArray(); val kCount = dxs.size
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                val i = row + x
                if (!src[i]) continue
                val isBoundary = (x == 0 || !src[i - 1]) || (x == w - 1 || !src[i + 1]) || (y == 0 || !src[i - w]) || (y == h - 1 || !src[i + w])
                if (!isBoundary) continue
                for (k in 0 until kCount) {
                    val nx = x + dxs[k]; val ny = y + dys[k]
                    if (nx in 0 until w && ny in 0 until h) out[ny * w + nx] = true
                }
            }
        }
        return out
    }

    private fun erodeCircle(src: BooleanArray, w: Int, h: Int, radius: Int): BooleanArray {
        val inv = BooleanArray(src.size) { !src[it] }
        val dilatedInv = dilateCircle(inv, w, h, radius)
        return BooleanArray(src.size) { !dilatedInv[it] }
    }

    private fun createInpaintedBackground(context: Context, rawBitmap: Bitmap, maskBitmap: Bitmap): Bitmap {
        // Priority 1: MI-GAN Generative Neural AI Magic Eraser (Picsart AI Research ONNX)
        if (OnnxAiEngine.isMiganActive(context)) {
            val aiBg = try {
                OnnxAiEngine.inpaintWithMigan(context, rawBitmap, maskBitmap)
            } catch (_: Throwable) {
                null
            }
            if (aiBg != null) return aiBg
        }

        val w = rawBitmap.width; val h = rawBitmap.height
        val scale = min(1f, 380f / max(w, h))
        val sw = max(16, (w * scale).toInt()); val sh = max(16, (h * scale).toInt()); val sn = sw * sh
        val smallPhoto = Bitmap.createScaledBitmap(rawBitmap, sw, sh, true)
        val smallMask = Bitmap.createScaledBitmap(maskBitmap, sw, sh, true)
        val srcPixels = IntArray(sn); val mPixels = IntArray(sn)
        smallPhoto.getPixels(srcPixels, 0, sw, 0, 0, sw, sh)
        smallMask.getPixels(mPixels, 0, sw, 0, 0, sw, sh)
        smallPhoto.recycle(); smallMask.recycle()

        // Valid exemplar source pool: strictly clean background (3px safety margin away from subject)
        val rawKnown = BooleanArray(sn) { Color.red(mPixels[it]) < 24 }
        val validSrc = erodeCircle(rawKnown, sw, sh, 3)

        // Collect all valid background source coordinates (interior 3px from borders for 7x7 patches)
        val srcXs = ArrayList<Int>(sn / 2)
        val srcYs = ArrayList<Int>(sn / 2)
        for (y in 3 until sh - 3) {
            val row = y * sw
            for (x in 3 until sw - 3) {
                if (validSrc[row + x]) {
                    srcXs.add(x)
                    srcYs.add(y)
                }
            }
        }
        if (srcXs.isEmpty()) {
            return rawBitmap.copy(Bitmap.Config.ARGB_8888, false)
        }

        // Step 1: Fast rough color guide inside hole so PatchMatch has structural context on pass 1
        var known = validSrc.copyOf()
        val workPixels = srcPixels.copyOf()
        val rBuf = FloatArray(sn) { Color.red(srcPixels[it]).toFloat() }
        val gBuf = FloatArray(sn) { Color.green(srcPixels[it]).toFloat() }
        val bBuf = FloatArray(sn) { Color.blue(srcPixels[it]).toFloat() }
        val nr = rBuf.copyOf(); val ng = gBuf.copyOf(); val nb = bBuf.copyOf()
        val nxOff = intArrayOf(-1, 1, 0, 0); val nyOff = intArrayOf(0, 0, -1, 1)

        repeat(140) {
            val nextKnown = known.copyOf(); var remaining = 0
            for (y in 0 until sh) {
                val row = y * sw
                for (x in 0 until sw) {
                    val i = row + x
                    if (!known[i]) {
                        var rs = 0f; var gs = 0f; var bs = 0f; var cnt = 0
                        for (k in 0 until 4) {
                            val nx = x + nxOff[k]; val ny = y + nyOff[k]
                            if (nx in 0 until sw && ny in 0 until sh) {
                                val ni = ny * sw + nx
                                if (known[ni]) { rs += rBuf[ni]; gs += gBuf[ni]; bs += bBuf[ni]; cnt++ }
                            }
                        }
                        if (cnt > 0) { nr[i] = rs / cnt; ng[i] = gs / cnt; nb[i] = bs / cnt; nextKnown[i] = true } else remaining++
                    }
                }
            }
            System.arraycopy(nr, 0, rBuf, 0, sn); System.arraycopy(ng, 0, gBuf, 0, sn); System.arraycopy(nb, 0, bBuf, 0, sn)
            known = nextKnown; if (remaining == 0) return@repeat
        }
        for (i in 0 until sn) {
            if (!validSrc[i]) {
                workPixels[i] = Color.rgb(
                    rBuf[i].toInt().coerceIn(0, 255),
                    gBuf[i].toInt().coerceIn(0, 255),
                    bBuf[i].toInt().coerceIn(0, 255)
                )
            }
        }

        // Step 2: PatchMatch Nearest-Neighbor Field (NNF) — maps every hole pixel to a real background patch
        val nnX = IntArray(sn)
        val nnY = IntArray(sn)
        val nnCost = IntArray(sn) { Int.MAX_VALUE }
        val rng = java.util.Random(42L)
        val srcCount = srcXs.size

        // Check if a 7x7 patch centered at (sx, sy) stays inside clean background
        val validPatchCenter = BooleanArray(sn)
        for (y in 3 until sh - 3) {
            val row = y * sw
            for (x in 3 until sw - 3) {
                if (validSrc[row + x] &&
                    validSrc[(y - 3) * sw + (x - 3)] && validSrc[(y - 3) * sw + (x + 3)] &&
                    validSrc[(y + 3) * sw + (x - 3)] && validSrc[(y + 3) * sw + (x + 3)]
                ) {
                    validPatchCenter[row + x] = true
                }
            }
        }

        // 9-tap strided 7x7 patch SSD (captures full 7x7 structure + vertical/horizontal lines at 5x speed)
        val tapX = intArrayOf(-3, 0, 3, -3, 0, 3, -3, 0, 3)
        val tapY = intArrayOf(-3, -3, -3, 0, 0, 0, 3, 3, 3)

        fun patchCost(tx: Int, ty: Int, sx: Int, sy: Int): Int {
            var sum = 0
            for (t in 0 until 9) {
                val p1 = workPixels[(ty + tapY[t]) * sw + (tx + tapX[t])]
                val p2 = srcPixels[(sy + tapY[t]) * sw + (sx + tapX[t])]
                val dr = Color.red(p1) - Color.red(p2)
                val dg = Color.green(p1) - Color.green(p2)
                val db = Color.blue(p1) - Color.blue(p2)
                sum += dr * dr + dg * dg + db * db
            }
            return sum
        }

        // Initialize NNF for hole pixels with random clean background coordinates
        for (y in 3 until sh - 3) {
            val row = y * sw
            for (x in 3 until sw - 3) {
                val i = row + x
                if (validSrc[i]) {
                    nnX[i] = x; nnY[i] = y; nnCost[i] = 0
                } else {
                    val pick = rng.nextInt(srcCount)
                    val sx = srcXs[pick]; val sy = srcYs[pick]
                    nnX[i] = sx; nnY[i] = sy
                    nnCost[i] = patchCost(x, y, sx, sy)
                }
            }
        }

        // Step 3: 4 PatchMatch iterations (Alternating Propagation + Multi-Scale Random Search + Pixel Synthesis)
        val maxRadius = max(sw, sh) / 2
        for (iter in 0 until 4) {
            val forward = (iter % 2 == 0)
            val yRange = if (forward) (3 until sh - 3) else (sh - 4 downTo 3)
            val xRange = if (forward) (3 until sw - 3) else (sw - 4 downTo 3)
            val step = if (forward) -1 else 1

            for (y in yRange) {
                val row = y * sw
                for (x in xRange) {
                    val i = row + x
                    if (validSrc[i]) continue

                    var bestX = nnX[i]
                    var bestY = nnY[i]
                    var bestC = nnCost[i]

                    // Propagate from horizontal neighbor
                    val nxIdx = row + (x + step)
                    if (!validSrc[nxIdx]) {
                        val candX = nnX[nxIdx] - step
                        val candY = nnY[nxIdx]
                        if (candX in 3 until sw - 3 && candY in 3 until sh - 3 && validPatchCenter[candY * sw + candX]) {
                            val c = patchCost(x, y, candX, candY)
                            if (c < bestC) { bestC = c; bestX = candX; bestY = candY }
                        }
                    }

                    // Propagate from vertical neighbor
                    val nyIdx = (y + step) * sw + x
                    if (!validSrc[nyIdx]) {
                        val candX = nnX[nyIdx]
                        val candY = nnY[nyIdx] - step
                        if (candX in 3 until sw - 3 && candY in 3 until sh - 3 && validPatchCenter[candY * sw + candX]) {
                            val c = patchCost(x, y, candX, candY)
                            if (c < bestC) { bestC = c; bestX = candX; bestY = candY }
                        }
                    }

                    // Random search across decreasing radii (local texture + global exemplars)
                    var rad = maxRadius
                    while (rad >= 2) {
                        val rx = (bestX + rng.nextInt(rad * 2 + 1) - rad).coerceIn(3, sw - 4)
                        val ry = (bestY + rng.nextInt(rad * 2 + 1) - rad).coerceIn(3, sh - 4)
                        if (validPatchCenter[ry * sw + rx]) {
                            val c = patchCost(x, y, rx, ry)
                            if (c < bestC) { bestC = c; bestX = rx; bestY = ry }
                        }
                        rad /= 2
                    }

                    nnX[i] = bestX; nnY[i] = bestY; nnCost[i] = bestC
                }
            }

            // Update workPixels with crisp synthesized pixels from matched exemplars
            for (y in 3 until sh - 3) {
                val row = y * sw
                for (x in 3 until sw - 3) {
                    val i = row + x
                    if (!validSrc[i]) {
                        workPixels[i] = srcPixels[nnY[i] * sw + nnX[i]]
                    }
                }
            }
        }

        // Fill border 3px strips of nnX/nnY by clamping to nearest inner pixel
        for (y in 0 until sh) {
            val cy = y.coerceIn(3, sh - 4)
            for (x in 0 until sw) {
                val cx = x.coerceIn(3, sw - 4)
                val i = y * sw + x
                if (x < 3 || x >= sw - 3 || y < 3 || y >= sh - 3) {
                    nnX[i] = nnX[cy * sw + cx]
                    nnY[i] = nnY[cy * sw + cx]
                }
            }
        }

        // Step 4: Full-Resolution Direct Exemplar Synthesis (ZERO upscaling blur!)
        // Copies crisp native-resolution pixels directly from rawBitmap using the PatchMatch offset field
        val n = w * h
        val origPixels = IntArray(n)
        val fullMaskPixels = IntArray(n)
        rawBitmap.getPixels(origPixels, 0, w, 0, 0, w, h)
        maskBitmap.getPixels(fullMaskPixels, 0, w, 0, 0, w, h)
        val outPixels = origPixels.copyOf()

        val sxScale = sw.toFloat() / w.toFloat()
        val syScale = sh.toFloat() / h.toFloat()
        val invX = w.toFloat() / sw.toFloat()
        val invY = h.toFloat() / sh.toFloat()

        for (y in 0 until h) {
            val row = y * w
            val syIdx = (y * syScale).toInt().coerceIn(0, sh - 1)
            val sRow = syIdx * sw
            for (x in 0 until w) {
                val i = row + x
                val m = Color.red(fullMaskPixels[i])
                if (m > 10) {
                    val sxIdx = (x * sxScale).toInt().coerceIn(0, sw - 1)
                    val sIdx = sRow + sxIdx
                    // Offset vector from small-grid PatchMatch scaled cleanly to full native resolution
                    val dx = ((nnX[sIdx] - sxIdx) * invX).toInt()
                    val dy = ((nnY[sIdx] - syIdx) * invY).toInt()
                    val fullSrcX = (x + dx).coerceIn(0, w - 1)
                    val fullSrcY = (y + dy).coerceIn(0, h - 1)
                    val synthColor = origPixels[fullSrcY * w + fullSrcX]

                    if (m >= 52) {
                        outPixels[i] = synthColor
                    } else {
                        val t = ((m - 10) / 42f).coerceIn(0f, 1f)
                        val o = origPixels[i]
                        outPixels[i] = Color.rgb(
                            (Color.red(o) * (1f - t) + Color.red(synthColor) * t).toInt(),
                            (Color.green(o) * (1f - t) + Color.green(synthColor) * t).toInt(),
                            (Color.blue(o) * (1f - t) + Color.blue(synthColor) * t).toInt()
                        )
                    }
                }
            }
        }

        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { setPixels(outPixels, 0, w, 0, 0, w, h) }
    }

    private fun saveBitmap(bitmap: Bitmap, file: File) {
        val tmp = File(file.parentFile, "${file.name}.tmp")
        BufferedOutputStream(FileOutputStream(tmp), 65536).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            out.flush()
        }
        if (!tmp.renameTo(file)) {
            tmp.copyTo(file, overwrite = true)
            tmp.delete()
        }
    }
}
