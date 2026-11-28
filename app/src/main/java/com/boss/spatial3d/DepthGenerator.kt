package com.boss.spatial3d

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.max
import kotlin.math.min

object DepthGenerator {

    suspend fun processAndSave(context: Context, uri: Uri): Pair<Bitmap, Bitmap> =
        withContext(Dispatchers.IO) {
            // Keep native resolution up to 2800px (no more downscaling on 1080x2340+ screens)
            val rawBitmap = loadScaledBitmap(context, uri, maxDim = 2800)
            val maskBitmap = generateCrispMask(rawBitmap)
            val bgBitmap = createInpaintedBackground(rawBitmap, maskBitmap)

            saveBitmap(rawBitmap, File(context.filesDir, "photo.png"))
            saveBitmap(maskBitmap, File(context.filesDir, "depth.png"))
            saveBitmap(bgBitmap, File(context.filesDir, "bg.png"))

            bgBitmap.recycle()
            Pair(rawBitmap, maskBitmap)
        }

    private fun loadScaledBitmap(context: Context, uri: Uri, maxDim: Int): Bitmap {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, options)
        }
        var sampleSize = 1
        while ((options.outWidth / (sampleSize * 2)) >= maxDim ||
            (options.outHeight / (sampleSize * 2)) >= maxDim
        ) {
            sampleSize *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inScaled = false
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bmp = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, decodeOpts)
        } ?: throw IllegalStateException("Could not decode image")

        val scale = min(1f, maxDim.toFloat() / max(bmp.width, bmp.height))
        return if (scale < 1f) {
            val scaled = Bitmap.createScaledBitmap(
                bmp,
                (bmp.width * scale).toInt(),
                (bmp.height * scale).toInt(),
                true
            )
            bmp.recycle()
            scaled
        } else {
            bmp
        }
    }

    private suspend fun generateCrispMask(rawBitmap: Bitmap): Bitmap =
        suspendCancellableCoroutine { cont ->
            val fullW = rawBitmap.width
            val fullH = rawBitmap.height

            // Run ML Kit on a fast 1024px working copy, then upscale the clean mask to full res
            val mlScale = min(1f, 1024f / max(fullW, fullH))
            val mlBitmap = if (mlScale < 1f) {
                Bitmap.createScaledBitmap(
                    rawBitmap,
                    max(1, (fullW * mlScale).toInt()),
                    max(1, (fullH * mlScale).toInt()),
                    true
                )
            } else {
                rawBitmap
            }

            val options = SubjectSegmenterOptions.Builder()
                .enableForegroundConfidenceMask()
                .build()
            val segmenter = SubjectSegmentation.getClient(options)
            val image = InputImage.fromBitmap(mlBitmap, 0)

            segmenter.process(image)
                .addOnSuccessListener { result ->
                    val mask = result.foregroundConfidenceMask
                    val w = mlBitmap.width
                    val h = mlBitmap.height
                    val n = w * h
                    val rawConf = FloatArray(n)
                    var isFg = BooleanArray(n)

                    val queue = IntArray(n)
                    var head = 0
                    var tail = 0

                    if (mask != null) {
                        mask.rewind()
                        for (i in 0 until n) {
                            val c = mask.get()
                            rawConf[i] = c
                            if (c >= 0.45f) {
                                isFg[i] = true
                                queue[tail++] = i
                            }
                        }
                    }

                    // Hysteresis grow: keep thin connected details (spoilers, mirrors, struts) down to 0.10 confidence
                    while (head < tail) {
                        val cur = queue[head++]
                        val cx = cur % w
                        val cy = cur / w

                        fun tryGrow(nb: Int) {
                            if (!isFg[nb] && rawConf[nb] >= 0.10f) {
                                isFg[nb] = true
                                queue[tail++] = nb
                            }
                        }

                        if (cx > 0) tryGrow(cur - 1)
                        if (cx + 1 < w) tryGrow(cur + 1)
                        if (cy > 0) tryGrow(cur - w)
                        if (cy + 1 < h) tryGrow(cur + w)
                    }

                    // Morphological closing (dilate 3, erode 2): bridges thin spoiler gaps with +1px safety edge
                    isFg = dilate(isFg, w, h, passes = 3)
                    isFg = erode(isFg, w, h, passes = 2)

                    // Flood-fill background from edges to seal enclosed holes (windows, glass)
                    val visited = BooleanArray(n)
                    head = 0
                    tail = 0

                    fun enqueueBg(idx: Int) {
                        if (!isFg[idx] && !visited[idx]) {
                            visited[idx] = true
                            queue[tail++] = idx
                        }
                    }

                    for (x in 0 until w) {
                        enqueueBg(x)
                        enqueueBg((h - 1) * w + x)
                    }
                    for (y in 0 until h) {
                        enqueueBg(y * w)
                        enqueueBg(y * w + (w - 1))
                    }

                    while (head < tail) {
                        val cur = queue[head++]
                        val cx = cur % w
                        val cy = cur / w
                        if (cx > 0) enqueueBg(cur - 1)
                        if (cx + 1 < w) enqueueBg(cur + 1)
                        if (cy > 0) enqueueBg(cur - w)
                        if (cy + 1 < h) enqueueBg(cur + w)
                    }

                    val pixels = IntArray(n)
                    for (i in 0 until n) {
                        val v = if (!visited[i]) 255 else 0
                        pixels[i] = Color.rgb(v, v, v)
                    }

                    val smallMask = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    smallMask.setPixels(pixels, 0, w, 0, 0, w, h)

                    // Smoothly upscale mask to full native resolution (gives crisp ~2px anti-aliased edge)
                    val fullMask = Bitmap.createScaledBitmap(smallMask, fullW, fullH, true)

                    smallMask.recycle()
                    if (mlBitmap !== rawBitmap) mlBitmap.recycle()
                    segmenter.close()
                    cont.resume(fullMask)
                }
                .addOnFailureListener { e ->
                    if (mlBitmap !== rawBitmap) mlBitmap.recycle()
                    segmenter.close()
                    cont.resumeWithException(e)
                }
        }

    private fun dilate(src: BooleanArray, w: Int, h: Int, passes: Int): BooleanArray {
        var cur = src
        repeat(passes) {
            val next = cur.copyOf()
            for (y in 1 until h - 1) {
                val row = y * w
                for (x in 1 until w - 1) {
                    val i = row + x
                    if (cur[i] || cur[i - 1] || cur[i + 1] || cur[i - w] || cur[i + w]) {
                        next[i] = true
                    }
                }
            }
            cur = next
        }
        return cur
    }

    private fun erode(src: BooleanArray, w: Int, h: Int, passes: Int): BooleanArray {
        var cur = src
        repeat(passes) {
            val next = cur.copyOf()
            for (y in 1 until h - 1) {
                val row = y * w
                for (x in 1 until w - 1) {
                    val i = row + x
                    if (!cur[i] || !cur[i - 1] || !cur[i + 1] || !cur[i - w] || !cur[i + w]) {
                        next[i] = false
                    }
                }
            }
            cur = next
        }
        return cur
    }

    private fun createInpaintedBackground(rawBitmap: Bitmap, maskBitmap: Bitmap): Bitmap {
        val w = rawBitmap.width
        val h = rawBitmap.height
        val sw = max(1, w / 4)
        val sh = max(1, h / 4)
        val sn = sw * sh

        val smallPhoto = Bitmap.createScaledBitmap(rawBitmap, sw, sh, true)
        val smallMask = Bitmap.createScaledBitmap(maskBitmap, sw, sh, true)

        val bgPixels = IntArray(sn)
        val mPixels = IntArray(sn)
        smallPhoto.getPixels(bgPixels, 0, sw, 0, 0, sw, sh)
        smallMask.getPixels(mPixels, 0, sw, 0, 0, sw, sh)
        smallPhoto.recycle()
        smallMask.recycle()

        var known = BooleanArray(sn) { Color.red(mPixels[it]) < 25 }

        // Erode known background by 3px so zero dark spoiler fringe leaks into the background
        repeat(3) {
            val nextKnown = known.copyOf()
            for (y in 1 until sh - 1) {
                val row = y * sw
                for (x in 1 until sw - 1) {
                    val i = row + x
                    if (known[i] && (!known[i - 1] || !known[i + 1] || !known[i - sw] || !known[i + sw])) {
                        nextKnown[i] = false
                    }
                }
            }
            known = nextKnown
        }

        val nextPixels = bgPixels.copyOf()
        repeat(36) {
            val nextKnown = known.copyOf()
            var remaining = 0
            for (y in 0 until sh) {
                val row = y * sw
                for (x in 0 until sw) {
                    val i = row + x
                    if (!known[i]) {
                        var r = 0
                        var g = 0
                        var b = 0
                        var count = 0
                        if (x > 0 && known[i - 1]) {
                            val c = bgPixels[i - 1]; r += Color.red(c); g += Color.green(c); b += Color.blue(c); count++
                        }
                        if (x + 1 < sw && known[i + 1]) {
                            val c = bgPixels[i + 1]; r += Color.red(c); g += Color.green(c); b += Color.blue(c); count++
                        }
                        if (y > 0 && known[i - sw]) {
                            val c = bgPixels[i - sw]; r += Color.red(c); g += Color.green(c); b += Color.blue(c); count++
                        }
                        if (y + 1 < sh && known[i + sw]) {
                            val c = bgPixels[i + sw]; r += Color.red(c); g += Color.green(c); b += Color.blue(c); count++
                        }
                        if (count > 0) {
                            nextPixels[i] = Color.rgb(r / count, g / count, b / count)
                            nextKnown[i] = true
                        } else {
                            remaining++
                        }
                    }
                }
            }
            System.arraycopy(nextPixels, 0, bgPixels, 0, sn)
            known = nextKnown
            if (remaining == 0) return@repeat
        }

        val filledSmall = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888)
        filledSmall.setPixels(bgPixels, 0, sw, 0, 0, sw, sh)
        val filledFull = Bitmap.createScaledBitmap(filledSmall, w, h, true)
        filledSmall.recycle()

        val n = w * h
        val origPixels = IntArray(n)
        val fillPixels = IntArray(n)
        val fullMaskPixels = IntArray(n)
        rawBitmap.getPixels(origPixels, 0, w, 0, 0, w, h)
        filledFull.getPixels(fillPixels, 0, w, 0, 0, w, h)
        maskBitmap.getPixels(fullMaskPixels, 0, w, 0, 0, w, h)
        filledFull.recycle()

        for (i in 0 until n) {
            if (Color.red(fullMaskPixels[i]) > 15) {
                origPixels[i] = fillPixels[i]
            }
        }

        val outBg = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        outBg.setPixels(origPixels, 0, w, 0, 0, w, h)
        return outBg
    }

    private fun saveBitmap(bitmap: Bitmap, file: File) {
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
    }
}
