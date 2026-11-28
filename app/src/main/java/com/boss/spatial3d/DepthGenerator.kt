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
            val rawBitmap = loadScaledBitmap(context, uri, maxDim = 1600)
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
        while (options.outWidth / sampleSize > maxDim || options.outHeight / sampleSize > maxDim) {
            sampleSize *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val bmp = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, decodeOpts)
        } ?: throw IllegalStateException("Could not decode image")

        val scale = min(1f, maxDim.toFloat() / max(bmp.width, bmp.height))
        return if (scale < 1f) {
            Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true)
        } else bmp
    }

    private suspend fun generateCrispMask(bitmap: Bitmap): Bitmap =
        suspendCancellableCoroutine { cont ->
            val options = SubjectSegmenterOptions.Builder()
                .enableForegroundConfidenceMask()
                .build()
            val segmenter = SubjectSegmentation.getClient(options)
            val image = InputImage.fromBitmap(bitmap, 0)

            segmenter.process(image)
                .addOnSuccessListener { result ->
                    val mask = result.foregroundConfidenceMask
                    val w = bitmap.width
                    val h = bitmap.height
                    val n = w * h
                    val rawConf = FloatArray(n)
                    val isFg = BooleanArray(n)

                    if (mask != null) {
                        mask.rewind()
                        for (i in 0 until n) {
                            val c = mask.get()
                            rawConf[i] = c
                            isFg[i] = c >= 0.45f
                        }
                    }

                    // Flood-fill background from image edges to seal enclosed holes (windows, glass)
                    val visited = BooleanArray(n)
                    val queue = IntArray(n)
                    var head = 0
                    var tail = 0

                    fun enqueue(idx: Int) {
                        if (!isFg[idx] && !visited[idx]) {
                            visited[idx] = true
                            queue[tail++] = idx
                        }
                    }

                    for (x in 0 until w) {
                        enqueue(x)
                        enqueue((h - 1) * w + x)
                    }
                    for (y in 0 until h) {
                        enqueue(y * w)
                        enqueue(y * w + (w - 1))
                    }

                    while (head < tail) {
                        val cur = queue[head++]
                        val cx = cur % w
                        val cy = cur / w
                        if (cx > 0) enqueue(cur - 1)
                        if (cx + 1 < w) enqueue(cur + 1)
                        if (cy > 0) enqueue(cur - w)
                        if (cy + 1 < h) enqueue(cur + w)
                    }

                    val pixels = IntArray(n)
                    for (i in 0 until n) {
                        val alpha = if (!visited[i]) {
                            if (rawConf[i] < 0.45f) 1f
                            else ((rawConf[i] - 0.35f) / 0.35f).coerceIn(0f, 1f)
                        } else {
                            ((rawConf[i] - 0.35f) / 0.35f).coerceIn(0f, 1f)
                        }
                        val v = (alpha * 255f).toInt()
                        pixels[i] = Color.rgb(v, v, v)
                    }

                    val fullMask = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    fullMask.setPixels(pixels, 0, w, 0, 0, w, h)

                    // Subtle 1-2px edge anti-aliasing (no wide blur)
                    val half = Bitmap.createScaledBitmap(fullMask, max(1, w / 2), max(1, h / 2), true)
                    val crispMask = Bitmap.createScaledBitmap(half, w, h, true)
                    fullMask.recycle()
                    half.recycle()
                    segmenter.close()
                    cont.resume(crispMask)
                }
                .addOnFailureListener { e ->
                    segmenter.close()
                    cont.resumeWithException(e)
                }
        }

    // Fills the area behind the subject with surrounding background colors to prevent double-edge ghosting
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

        var known = BooleanArray(sn) { Color.red(mPixels[it]) < 35 }

        // Erode known background slightly by 2px so subject fringe colors don't bleed inward
        repeat(2) {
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

        // Iteratively diffuse background colors behind the subject
        val nextPixels = bgPixels.copyOf()
        repeat(28) {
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

        // Composite: keep sharp original pixels outside the subject, use filled pixels behind it
        val n = w * h
        val origPixels = IntArray(n)
        val fillPixels = IntArray(n)
        val fullMaskPixels = IntArray(n)
        rawBitmap.getPixels(origPixels, 0, w, 0, 0, w, h)
        filledFull.getPixels(fillPixels, 0, w, 0, 0, w, h)
        maskBitmap.getPixels(fullMaskPixels, 0, w, 0, 0, w, h)
        filledFull.recycle()

        for (i in 0 until n) {
            if (Color.red(fullMaskPixels[i]) > 20) {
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
