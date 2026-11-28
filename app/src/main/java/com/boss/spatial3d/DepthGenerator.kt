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

data class RecentItem(val id: String, val thumbFile: File)

object DepthGenerator {

    private const val MAX_RECENTS = 10

    suspend fun processAndSave(context: Context, uri: Uri): Triple<Bitmap, Bitmap, String> =
        withContext(Dispatchers.IO) {
            val rawBitmap = loadScaledBitmap(context, uri, maxDim = 2800)
            val maskBitmap = generateCrispMask(rawBitmap)
            val bgBitmap = createInpaintedBackground(rawBitmap, maskBitmap)

            saveBitmap(rawBitmap, File(context.filesDir, "photo.png"))
            saveBitmap(maskBitmap, File(context.filesDir, "depth.png"))
            saveBitmap(bgBitmap, File(context.filesDir, "bg.png"))

            val id = System.currentTimeMillis().toString()
            val recentDir = File(getRecentsRoot(context), id).apply { mkdirs() }
            File(context.filesDir, "photo.png").copyTo(File(recentDir, "photo.png"), overwrite = true)
            File(context.filesDir, "depth.png").copyTo(File(recentDir, "depth.png"), overwrite = true)
            File(context.filesDir, "bg.png").copyTo(File(recentDir, "bg.png"), overwrite = true)
            saveThumb(rawBitmap, File(recentDir, "thumb.jpg"))
            pruneOldRecents(context)

            context.getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
                .edit().putString("active_id", id).apply()

            val previewPhoto = makePreviewCopy(rawBitmap)
            val previewMask = makePreviewCopy(maskBitmap)
            rawBitmap.recycle()
            maskBitmap.recycle()
            bgBitmap.recycle()

            Triple(previewPhoto, previewMask, id)
        }

    suspend fun loadActivePreview(context: Context): Pair<Bitmap, Bitmap>? =
        withContext(Dispatchers.IO) {
            val pFile = File(context.filesDir, "photo.png")
            val dFile = File(context.filesDir, "depth.png")
            if (!pFile.exists() || !dFile.exists()) return@withContext null
            val p = decodePreview(pFile, 1200) ?: return@withContext null
            val d = decodePreview(dFile, 1200) ?: return@withContext null
            Pair(p, d)
        }

    fun listRecents(context: Context): List<RecentItem> {
        val root = getRecentsRoot(context)
        if (!root.exists()) return emptyList()
        return root.listFiles()
            ?.filter { it.isDirectory && File(it, "thumb.jpg").exists() && File(it, "photo.png").exists() }
            ?.sortedByDescending { it.name }
            ?.map { RecentItem(it.name, File(it, "thumb.jpg")) }
            ?: emptyList()
    }

    suspend fun applyRecent(context: Context, id: String): Pair<Bitmap, Bitmap>? =
        withContext(Dispatchers.IO) {
            val dir = File(getRecentsRoot(context), id)
            val p = File(dir, "photo.png")
            val d = File(dir, "depth.png")
            val b = File(dir, "bg.png")
            if (!p.exists() || !d.exists()) return@withContext null

            p.copyTo(File(context.filesDir, "photo.png"), overwrite = true)
            d.copyTo(File(context.filesDir, "depth.png"), overwrite = true)
            if (b.exists()) b.copyTo(File(context.filesDir, "bg.png"), overwrite = true)

            context.getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
                .edit().putString("active_id", id).apply()

            loadActivePreview(context)
        }

    fun deleteRecent(context: Context, id: String) {
        File(getRecentsRoot(context), id).deleteRecursively()
    }

    suspend fun saveEditedMask(context: Context, editedMask: Bitmap): Pair<Bitmap, Bitmap>? =
        withContext(Dispatchers.IO) {
            val photoFile = File(context.filesDir, "photo.png")
            if (!photoFile.exists()) return@withContext null

            val opts = BitmapFactory.Options().apply {
                inScaled = false
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val fullPhoto = BitmapFactory.decodeFile(photoFile.absolutePath, opts) ?: return@withContext null
            val fullMask = Bitmap.createScaledBitmap(editedMask, fullPhoto.width, fullPhoto.height, true)
            val newBg = createInpaintedBackground(fullPhoto, fullMask)

            saveBitmap(fullMask, File(context.filesDir, "depth.png"))
            saveBitmap(newBg, File(context.filesDir, "bg.png"))

            val activeId = context.getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
                .getString("active_id", null)
            if (activeId != null) {
                val recentDir = File(getRecentsRoot(context), activeId)
                if (recentDir.exists()) {
                    File(context.filesDir, "depth.png").copyTo(File(recentDir, "depth.png"), overwrite = true)
                    File(context.filesDir, "bg.png").copyTo(File(recentDir, "bg.png"), overwrite = true)
                }
            }

            val prevP = makePreviewCopy(fullPhoto)
            val prevM = makePreviewCopy(fullMask)
            fullPhoto.recycle()
            fullMask.recycle()
            newBg.recycle()
            Pair(prevP, prevM)
        }

    private fun getRecentsRoot(context: Context): File = File(context.filesDir, "recents")

    private fun pruneOldRecents(context: Context) {
        val dirs = getRecentsRoot(context).listFiles()
            ?.filter { it.isDirectory }
            ?.sortedByDescending { it.name }
            ?: return
        if (dirs.size > MAX_RECENTS) {
            dirs.drop(MAX_RECENTS).forEach { it.deleteRecursively() }
        }
    }

    private fun makePreviewCopy(src: Bitmap): Bitmap {
        val scale = min(1f, 1200f / max(src.width, src.height))
        return if (scale < 0.999f) {
            Bitmap.createScaledBitmap(src, max(1, (src.width * scale).toInt()), max(1, (src.height * scale).toInt()), true)
        } else src.copy(Bitmap.Config.ARGB_8888, false)
    }

    private fun decodePreview(file: File, maxDim: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxDim || bounds.outHeight / (sample * 2) >= maxDim) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample; inScaled = false }
        return BitmapFactory.decodeFile(file.absolutePath, opts)
    }

    private fun saveThumb(src: Bitmap, file: File) {
        val scale = min(1f, 320f / max(src.width, src.height))
        val thumb = Bitmap.createScaledBitmap(
            src,
            max(1, (src.width * scale).toInt()),
            max(1, (src.height * scale).toInt()),
            true
        )
        FileOutputStream(file).use { out ->
            thumb.compress(Bitmap.CompressFormat.JPEG, 85, out)
        }
        thumb.recycle()
    }

    private fun loadScaledBitmap(context: Context, uri: Uri, maxDim: Int): Bitmap {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, options)
        }
        var sampleSize = 1
        while (options.outWidth / (sampleSize * 2) >= maxDim ||
            options.outHeight / (sampleSize * 2) >= maxDim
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
        return if (scale < 0.999f) {
            val scaled = Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true)
            if (scaled !== bmp) bmp.recycle()
            scaled
        } else bmp
    }

    private suspend fun generateCrispMask(bitmap: Bitmap): Bitmap =
        suspendCancellableCoroutine { cont ->
            val w = bitmap.width
            val h = bitmap.height
            val mlScale = min(1f, 1024f / max(w, h))
            val mw = max(1, (w * mlScale).toInt())
            val mh = max(1, (h * mlScale).toInt())
            val mlBitmap = if (mlScale < 0.999f) {
                Bitmap.createScaledBitmap(bitmap, mw, mh, true)
            } else bitmap

            val options = SubjectSegmenterOptions.Builder()
                .enableForegroundConfidenceMask()
                .build()
            val segmenter = SubjectSegmentation.getClient(options)
            val image = InputImage.fromBitmap(mlBitmap, 0)

            segmenter.process(image)
                .addOnSuccessListener { result ->
                    val mask = result.foregroundConfidenceMask
                    val mn = mw * mh
                    val rawConf = FloatArray(mn)
                    val strong = BooleanArray(mn)
                    val weak = BooleanArray(mn)

                    if (mask != null) {
                        mask.rewind()
                        for (i in 0 until mn) {
                            val c = mask.get()
                            rawConf[i] = c
                            strong[i] = c >= 0.45f
                            weak[i] = c >= 0.14f
                        }
                    }

                    // Tight circular bridge catches thin struts/spoilers without grabbing ground shadows
                    val weakBridged = dilateCircle(weak, mw, mh, 3)
                    val connected = BooleanArray(mn)
                    val queue = IntArray(mn)
                    var head = 0
                    var tail = 0

                    for (i in 0 until mn) {
                        if (strong[i]) {
                            connected[i] = true
                            queue[tail++] = i
                        }
                    }

                    if (tail > 0) {
                        while (head < tail) {
                            val cur = queue[head++]
                            val cx = cur % mw
                            val cy = cur / mw
                            if (cx > 0 && weakBridged[cur - 1] && !connected[cur - 1]) {
                                connected[cur - 1] = true; queue[tail++] = cur - 1
                            }
                            if (cx + 1 < mw && weakBridged[cur + 1] && !connected[cur + 1]) {
                                connected[cur + 1] = true; queue[tail++] = cur + 1
                            }
                            if (cy > 0 && weakBridged[cur - mw] && !connected[cur - mw]) {
                                connected[cur - mw] = true; queue[tail++] = cur - mw
                            }
                            if (cy + 1 < mh && weakBridged[cur + mw] && !connected[cur + mw]) {
                                connected[cur + mw] = true; queue[tail++] = cur + mw
                            }
                        }
                    } else {
                        System.arraycopy(weak, 0, connected, 0, mn)
                    }

                    val joined = BooleanArray(mn) { connected[it] && weak[it] }

                    // Exact radius-3 circular close seals thin gaps with ZERO square staircasing
                    val closed = erodeCircle(dilateCircle(joined, mw, mh, 3), mw, mh, 3)

                    // Flood-fill background from edges to seal enclosed windows
                    val visited = BooleanArray(mn)
                    head = 0
                    tail = 0

                    fun enqueueBg(idx: Int) {
                        if (!closed[idx] && !visited[idx]) {
                            visited[idx] = true
                            queue[tail++] = idx
                        }
                    }

                    for (x in 0 until mw) {
                        enqueueBg(x)
                        enqueueBg((mh - 1) * mw + x)
                    }
                    for (y in 0 until mh) {
                        enqueueBg(y * mw)
                        enqueueBg(y * mw + (mw - 1))
                    }

                    while (head < tail) {
                        val cur = queue[head++]
                        val cx = cur % mw
                        val cy = cur / mw
                        if (cx > 0) enqueueBg(cur - 1)
                        if (cx + 1 < mw) enqueueBg(cur + 1)
                        if (cy > 0) enqueueBg(cur - mw)
                        if (cy + 1 < mh) enqueueBg(cur + mw)
                    }

                    // Keep organic anti-aliased ML Kit edges while sealing interior holes solidly
                    val softAlpha = FloatArray(mn)
                    for (i in 0 until mn) {
                        softAlpha[i] = when {
                            !visited[i] && !closed[i] -> 1f // Enclosed window hole
                            closed[i] -> ((rawConf[i] - 0.14f) / 0.36f).coerceIn(0.65f, 1f)
                            else -> ((rawConf[i] - 0.30f) / 0.35f).coerceIn(0f, 1f)
                        }
                    }

                    val pixels = IntArray(mn)
                    for (y in 0 until mh) {
                        val y0 = max(0, y - 1)
                        val y1 = min(mh - 1, y + 1)
                        for (x in 0 until mw) {
                            val x0 = max(0, x - 1)
                            val x1 = min(mw - 1, x + 1)
                            var sum = 0f
                            var cnt = 0
                            for (ny in y0..y1) {
                                val nRow = ny * mw
                                for (nx in x0..x1) {
                                    sum += softAlpha[nRow + nx]
                                    cnt++
                                }
                            }
                            val v = ((sum / cnt) * 255f).toInt().coerceIn(0, 255)
                            pixels[y * mw + x] = Color.rgb(v, v, v)
                        }
                    }

                    val smallMask = Bitmap.createBitmap(mw, mh, Bitmap.Config.ARGB_8888)
                    smallMask.setPixels(pixels, 0, mw, 0, 0, mw, mh)
                    val crispMask = if (mw != w || mh != h) {
                        val up = Bitmap.createScaledBitmap(smallMask, w, h, true)
                        smallMask.recycle()
                        up
                    } else smallMask

                    if (mlBitmap !== bitmap) mlBitmap.recycle()
                    segmenter.close()
                    cont.resume(crispMask)
                }
                .addOnFailureListener { e ->
                    if (mlBitmap !== bitmap) mlBitmap.recycle()
                    segmenter.close()
                    cont.resumeWithException(e)
                }
        }

    private fun dilateCircle(src: BooleanArray, w: Int, h: Int, radius: Int): BooleanArray {
        val out = src.copyOf()
        val dxList = ArrayList<Int>()
        val dyList = ArrayList<Int>()
        val r2 = radius * radius
        for (dy in -radius..radius) {
            for (dx in -radius..radius) {
                if ((dx != 0 || dy != 0) && dx * dx + dy * dy <= r2) {
                    dxList.add(dx)
                    dyList.add(dy)
                }
            }
        }
        val dxs = dxList.toIntArray()
        val dys = dyList.toIntArray()
        val kCount = dxs.size

        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                val i = row + x
                if (!src[i]) continue
                val isBoundary = (x == 0 || !src[i - 1]) ||
                    (x == w - 1 || !src[i + 1]) ||
                    (y == 0 || !src[i - w]) ||
                    (y == h - 1 || !src[i + w])
                if (!isBoundary) continue
                for (k in 0 until kCount) {
                    val nx = x + dxs[k]
                    val ny = y + dys[k]
                    if (nx in 0 until w && ny in 0 until h) {
                        out[ny * w + nx] = true
                    }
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

    // Half-res 8-neighbor diffusion + harmonic relaxation prevents blocky seams behind tilted subjects
    private fun createInpaintedBackground(rawBitmap: Bitmap, maskBitmap: Bitmap): Bitmap {
        val w = rawBitmap.width
        val h = rawBitmap.height
        val scale = min(1f, 720f / max(w, h))
        val sw = max(1, (w * scale).toInt())
        val sh = max(1, (h * scale).toInt())
        val sn = sw * sh

        val smallPhoto = Bitmap.createScaledBitmap(rawBitmap, sw, sh, true)
        val smallMask = Bitmap.createScaledBitmap(maskBitmap, sw, sh, true)

        val srcPixels = IntArray(sn)
        val mPixels = IntArray(sn)
        smallPhoto.getPixels(srcPixels, 0, sw, 0, 0, sw, sh)
        smallMask.getPixels(mPixels, 0, sw, 0, 0, sw, sh)
        smallPhoto.recycle()
        smallMask.recycle()

        val origKnown = erodeCircle(BooleanArray(sn) { Color.red(mPixels[it]) < 24 }, sw, sh, 2)
        var known = origKnown.copyOf()

        val rBuf = FloatArray(sn) { Color.red(srcPixels[it]).toFloat() }
        val gBuf = FloatArray(sn) { Color.green(srcPixels[it]).toFloat() }
        val bBuf = FloatArray(sn) { Color.blue(srcPixels[it]).toFloat() }
        val nr = rBuf.copyOf()
        val ng = gBuf.copyOf()
        val nb = bBuf.copyOf()

        val nxOff = intArrayOf(-1, 1, 0, 0, -1, 1, -1, 1)
        val nyOff = intArrayOf(0, 0, -1, 1, -1, -1, 1, 1)
        val nWts = floatArrayOf(1f, 1f, 1f, 1f, 0.7f, 0.7f, 0.7f, 0.7f)

        repeat(75) {
            val nextKnown = known.copyOf()
            var remaining = 0
            for (y in 0 until sh) {
                val row = y * sw
                for (x in 0 until sw) {
                    val i = row + x
                    if (!known[i]) {
                        var rs = 0f; var gs = 0f; var bs = 0f; var ws = 0f
                        for (k in 0 until 8) {
                            val nx = x + nxOff[k]
                            val ny = y + nyOff[k]
                            if (nx in 0 until sw && ny in 0 until sh) {
                                val ni = ny * sw + nx
                                if (known[ni]) {
                                    val wt = nWts[k]
                                    rs += rBuf[ni] * wt
                                    gs += gBuf[ni] * wt
                                    bs += bBuf[ni] * wt
                                    ws += wt
                                }
                            }
                        }
                        if (ws > 0f) {
                            nr[i] = rs / ws; ng[i] = gs / ws; nb[i] = bs / ws
                            nextKnown[i] = true
                        } else {
                            remaining++
                        }
                    }
                }
            }
            System.arraycopy(nr, 0, rBuf, 0, sn)
            System.arraycopy(ng, 0, gBuf, 0, sn)
            System.arraycopy(nb, 0, bBuf, 0, sn)
            known = nextKnown
            if (remaining == 0) return@repeat
        }

        // Harmonic smoothing passes erase sharp medial seams inside the filled hole
        repeat(8) {
            for (y in 1 until sh - 1) {
                val row = y * sw
                for (x in 1 until sw - 1) {
                    val i = row + x
                    if (!origKnown[i]) {
                        nr[i] = (rBuf[i - 1] + rBuf[i + 1] + rBuf[i - sw] + rBuf[i + sw]) * 0.25f
                        ng[i] = (gBuf[i - 1] + gBuf[i + 1] + gBuf[i - sw] + gBuf[i + sw]) * 0.25f
                        nb[i] = (bBuf[i - 1] + bBuf[i + 1] + bBuf[i - sw] + bBuf[i + sw]) * 0.25f
                    }
                }
            }
            System.arraycopy(nr, 0, rBuf, 0, sn)
            System.arraycopy(ng, 0, gBuf, 0, sn)
            System.arraycopy(nb, 0, bBuf, 0, sn)
        }

        val filledPixels = IntArray(sn) {
            Color.rgb(
                rBuf[it].toInt().coerceIn(0, 255),
                gBuf[it].toInt().coerceIn(0, 255),
                bBuf[it].toInt().coerceIn(0, 255)
            )
        }
        val filledSmall = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888)
        filledSmall.setPixels(filledPixels, 0, sw, 0, 0, sw, sh)
        val filledFull = Bitmap.createScaledBitmap(filledSmall, w, h, true)
        filledSmall.recycle()

        val n = w * h
        val origPixels = IntArray(n)
        val fillFullPixels = IntArray(n)
        val fullMaskPixels = IntArray(n)
        rawBitmap.getPixels(origPixels, 0, w, 0, 0, w, h)
        filledFull.getPixels(fillFullPixels, 0, w, 0, 0, w, h)
        maskBitmap.getPixels(fullMaskPixels, 0, w, 0, 0, w, h)
        filledFull.recycle()

        // Feathered blend removes any harsh edge transition between original and inpainted background
        for (i in 0 until n) {
            val m = Color.red(fullMaskPixels[i])
            if (m > 8) {
                val t = ((m - 8) / 56f).coerceIn(0f, 1f)
                val o = origPixels[i]
                val f = fillFullPixels[i]
                val rr = (Color.red(o) * (1f - t) + Color.red(f) * t).toInt()
                val gg = (Color.green(o) * (1f - t) + Color.green(f) * t).toInt()
                val bb = (Color.blue(o) * (1f - t) + Color.blue(f) * t).toInt()
                origPixels[i] = Color.rgb(rr, gg, bb)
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
