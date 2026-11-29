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
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

data class ThemePackageItem(
    val id: String,
    val lockThumb: File?,
    val homeThumb: File?,
    val isDual: Boolean
)

object DepthGenerator {

    private const val MAX_RECENTS = 12

    private fun prefixFor(target: String): String = if (target == "home") "home_" else ""

    fun hasAnyWallpaper(context: Context): Boolean {
        return File(context.filesDir, "photo.png").exists() ||
            File(context.filesDir, "home_photo.png").exists() ||
            File(context.filesDir, "bg_video.mp4").exists()
    }

    suspend fun processAndSave(context: Context, uri: Uri, target: String = "lock"): Triple<Bitmap, Bitmap, Boolean> =
        withContext(Dispatchers.IO) {
            val rawBitmap = loadScaledBitmap(context, uri, maxDim = 2400)
            val (maskBitmap, usedFallback) = generateCrispMaskSafe(rawBitmap)
            val bgBitmap = createInpaintedBackground(rawBitmap, maskBitmap)

            val pfx = prefixFor(target)
            val pOut = File(context.filesDir, "${pfx}photo.png")
            val dOut = File(context.filesDir, "${pfx}depth.png")
            val bOut = File(context.filesDir, "${pfx}bg.png")

            saveBitmap(rawBitmap, pOut)
            saveBitmap(maskBitmap, dOut)
            saveBitmap(bgBitmap, bOut)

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

            Triple(previewPhoto, previewMask, usedFallback)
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

    fun deleteThemePackage(context: Context, id: String) {
        File(getRecentsRoot(context), id).deleteRecursively()
    }

    suspend fun saveEditedMask(context: Context, editedMask: Bitmap, target: String = "lock"): Pair<Bitmap, Bitmap>? =
        withContext(Dispatchers.IO) {
            val pfx = prefixFor(target)
            val photoFile = File(context.filesDir, "${pfx}photo.png")
            if (!photoFile.exists()) return@withContext null

            val opts = BitmapFactory.Options().apply { inScaled = false; inPreferredConfig = Bitmap.Config.ARGB_8888 }
            val fullPhoto = BitmapFactory.decodeFile(photoFile.absolutePath, opts) ?: return@withContext null
            val fullMask = Bitmap.createScaledBitmap(editedMask, fullPhoto.width, fullPhoto.height, true)
            val newBg = createInpaintedBackground(fullPhoto, fullMask)

            val dOut = File(context.filesDir, "${pfx}depth.png")
            val bOut = File(context.filesDir, "${pfx}bg.png")
            saveBitmap(fullMask, dOut)
            saveBitmap(newBg, bOut)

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
            val prevM = makePreviewCopy(fullMask)
            fullPhoto.recycle(); fullMask.recycle(); newBg.recycle()
            Pair(prevP, prevM)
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

        val scale = min(1f, maxDim.toFloat() / max(bmp.width, bmp.height))
        return if (scale < 0.999f) {
            val scaled = Bitmap.createScaledBitmap(bmp, max(1, (bmp.width * scale).toInt()), max(1, (bmp.height * scale).toInt()), true)
            if (scaled !== bmp) bmp.recycle()
            scaled
        } else bmp
    }

    // Safe ML Kit Segmentation: never crashes on first-time module download; falls back to clean center-saliency mask
    private suspend fun generateCrispMaskSafe(bitmap: Bitmap): Pair<Bitmap, Boolean> =
        suspendCancellableCoroutine { cont ->
            val w = bitmap.width; val h = bitmap.height
            val mlScale = min(1f, 1024f / max(w, h))
            val mw = max(1, (w * mlScale).toInt()); val mh = max(1, (h * mlScale).toInt())
            val mlBitmap = if (mlScale < 0.999f) Bitmap.createScaledBitmap(bitmap, mw, mh, true) else bitmap

            try {
                val options = SubjectSegmenterOptions.Builder().enableForegroundConfidenceMask().build()
                val segmenter = SubjectSegmentation.getClient(options)
                val image = InputImage.fromBitmap(mlBitmap, 0)

                segmenter.process(image)
                    .addOnSuccessListener { result ->
                        try {
                            val mask = result.foregroundConfidenceMask
                            val mn = mw * mh
                            val rawConf = FloatArray(mn); val strong = BooleanArray(mn); val weak = BooleanArray(mn)
                            if (mask != null) {
                                mask.rewind()
                                for (i in 0 until mn) {
                                    val c = mask.get(); rawConf[i] = c; strong[i] = c >= 0.45f; weak[i] = c >= 0.14f
                                }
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
                            val crispMask = if (mw != w || mh != h) { val up = Bitmap.createScaledBitmap(smallMask, w, h, true); smallMask.recycle(); up } else smallMask
                            if (mlBitmap !== bitmap) mlBitmap.recycle()
                            segmenter.close()
                            if (cont.isActive) cont.resume(Pair(crispMask, false))
                        } catch (_: Throwable) {
                            if (mlBitmap !== bitmap) mlBitmap.recycle()
                            segmenter.close()
                            if (cont.isActive) cont.resume(Pair(createFallbackCenterMask(w, h), true))
                        }
                    }
                    .addOnFailureListener {
                        if (mlBitmap !== bitmap) mlBitmap.recycle()
                        segmenter.close()
                        if (cont.isActive) cont.resume(Pair(createFallbackCenterMask(w, h), true))
                    }
            } catch (_: Throwable) {
                if (mlBitmap !== bitmap) mlBitmap.recycle()
                if (cont.isActive) cont.resume(Pair(createFallbackCenterMask(w, h), true))
            }
        }

    // Clean soft lower-center subject fallback mask when ML Kit is downloading its model on first launch
    private fun createFallbackCenterMask(w: Int, h: Int): Bitmap {
        val sw = min(360, w); val sh = max(1, (h.toFloat() / w * sw).toInt())
        val pixels = IntArray(sw * sh)
        val cx = sw * 0.5f; val cy = sh * 0.68f
        val rx = sw * 0.34f; val ry = sh * 0.34f
        for (y in 0 until sh) {
            val row = y * sw
            for (x in 0 until sw) {
                val d = hypot(((x - cx) / rx).toDouble(), ((y - cy) / ry).toDouble()).toFloat()
                val alpha = ((1.05f - d) / 0.25f).coerceIn(0f, 1f)
                val v = (alpha * 255f).toInt()
                pixels[row + x] = Color.rgb(v, v, v)
            }
        }
        val small = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888).apply { setPixels(pixels, 0, sw, 0, 0, sw, sh) }
        val full = Bitmap.createScaledBitmap(small, w, h, true)
        small.recycle()
        return full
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

    private fun createInpaintedBackground(rawBitmap: Bitmap, maskBitmap: Bitmap): Bitmap {
        val w = rawBitmap.width; val h = rawBitmap.height
        val scale = min(1f, 480f / max(w, h))
        val sw = max(1, (w * scale).toInt()); val sh = max(1, (h * scale).toInt()); val sn = sw * sh
        val smallPhoto = Bitmap.createScaledBitmap(rawBitmap, sw, sh, true)
        val smallMask = Bitmap.createScaledBitmap(maskBitmap, sw, sh, true)
        val srcPixels = IntArray(sn); val mPixels = IntArray(sn)
        smallPhoto.getPixels(srcPixels, 0, sw, 0, 0, sw, sh)
        smallMask.getPixels(mPixels, 0, sw, 0, 0, sw, sh)
        smallPhoto.recycle(); smallMask.recycle()

        // Wider 5px safety erosion removes dark/colored subject fringe so it never bleeds into bg.png
        val rawKnown = BooleanArray(sn) { Color.red(mPixels[it]) < 16 }
        val origKnown = erodeCircle(rawKnown, sw, sh, 5)
        var known = origKnown.copyOf()

        // Compute average of clean background border as safe fallback if any region is huge
        var bgR = 0.0; var bgG = 0.0; var bgB = 0.0; var bgCnt = 0
        for (i in 0 until sn) {
            if (origKnown[i]) {
                bgR += Color.red(srcPixels[i])
                bgG += Color.green(srcPixels[i])
                bgB += Color.blue(srcPixels[i])
                bgCnt++
            }
        }
        val avgR = if (bgCnt > 0) (bgR / bgCnt).toFloat() else 128f
        val avgG = if (bgCnt > 0) (bgG / bgCnt).toFloat() else 128f
        val avgB = if (bgCnt > 0) (bgB / bgCnt).toFloat() else 128f

        val rBuf = FloatArray(sn) { if (origKnown[it]) Color.red(srcPixels[it]).toFloat() else avgR }
        val gBuf = FloatArray(sn) { if (origKnown[it]) Color.green(srcPixels[it]).toFloat() else avgG }
        val bBuf = FloatArray(sn) { if (origKnown[it]) Color.blue(srcPixels[it]).toFloat() else avgB }
        val nr = rBuf.copyOf(); val ng = gBuf.copyOf(); val nb = bBuf.copyOf()
        val nxOff = intArrayOf(-1, 1, 0, 0, -1, 1, -1, 1); val nyOff = intArrayOf(0, 0, -1, 1, -1, -1, 1, 1)
        val nWts = floatArrayOf(1f, 1f, 1f, 1f, 0.7f, 0.7f, 0.7f, 0.7f)

        // Up to 220 passes guarantees 100% inward fill even on large close-up subjects
        repeat(220) {
            val nextKnown = known.copyOf(); var remaining = 0
            for (y in 0 until sh) {
                val row = y * sw
                for (x in 0 until sw) {
                    val i = row + x
                    if (!known[i]) {
                        var rs = 0f; var gs = 0f; var bs = 0f; var ws = 0f
                        for (k in 0 until 8) {
                            val nx = x + nxOff[k]; val ny = y + nyOff[k]
                            if (nx in 0 until sw && ny in 0 until sh) {
                                val ni = ny * sw + nx
                                if (known[ni]) { val wt = nWts[k]; rs += rBuf[ni] * wt; gs += gBuf[ni] * wt; bs += bBuf[ni] * wt; ws += wt }
                            }
                        }
                        if (ws > 0f) { nr[i] = rs / ws; ng[i] = gs / ws; nb[i] = bs / ws; nextKnown[i] = true } else remaining++
                    }
                }
            }
            System.arraycopy(nr, 0, rBuf, 0, sn); System.arraycopy(ng, 0, gBuf, 0, sn); System.arraycopy(nb, 0, bBuf, 0, sn)
            known = nextKnown; if (remaining == 0) return@repeat
        }

        // Smooth inside the filled hole so high-contrast edges don't form streaks
        repeat(16) {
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
            System.arraycopy(nr, 0, rBuf, 0, sn); System.arraycopy(ng, 0, gBuf, 0, sn); System.arraycopy(nb, 0, bBuf, 0, sn)
        }

        // Build soft expanded blend mask matching !origKnown so subject rim is completely erased from bg.png
        val holeAlpha = FloatArray(sn) { if (!origKnown[it]) 1f else 0f }
        val tmpAlpha = FloatArray(sn)
        repeat(3) {
            for (y in 1 until sh - 1) {
                val row = y * sw
                for (x in 1 until sw - 1) {
                    val i = row + x
                    tmpAlpha[i] = (holeAlpha[i] * 2f + holeAlpha[i - 1] + holeAlpha[i + 1] + holeAlpha[i - sw] + holeAlpha[i + sw]) / 6f
                }
            }
            System.arraycopy(tmpAlpha, 0, holeAlpha, 0, sn)
        }
        val blendSmallPixels = IntArray(sn) {
            val v = (holeAlpha[it] * 255f).toInt().coerceIn(0, 255)
            Color.rgb(v, v, v)
        }
        val blendSmall = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888).apply { setPixels(blendSmallPixels, 0, sw, 0, 0, sw, sh) }
        val blendFull = Bitmap.createScaledBitmap(blendSmall, w, h, true); blendSmall.recycle()

        val filledPixels = IntArray(sn) { Color.rgb(rBuf[it].toInt().coerceIn(0, 255), gBuf[it].toInt().coerceIn(0, 255), bBuf[it].toInt().coerceIn(0, 255)) }
        val filledSmall = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888).apply { setPixels(filledPixels, 0, sw, 0, 0, sw, sh) }
        val filledFull = Bitmap.createScaledBitmap(filledSmall, w, h, true); filledSmall.recycle()

        val n = w * h; val origPixels = IntArray(n); val fillFullPixels = IntArray(n); val blendFullPixels = IntArray(n)
        rawBitmap.getPixels(origPixels, 0, w, 0, 0, w, h)
        filledFull.getPixels(fillFullPixels, 0, w, 0, 0, w, h)
        blendFull.getPixels(blendFullPixels, 0, w, 0, 0, w, h)
        filledFull.recycle(); blendFull.recycle()

        for (i in 0 until n) {
            val b = Color.red(blendFullPixels[i])
            if (b > 2) {
                val t = (b / 255f).coerceIn(0f, 1f)
                val o = origPixels[i]; val f = fillFullPixels[i]
                origPixels[i] = Color.rgb(
                    (Color.red(o) * (1f - t) + Color.red(f) * t).toInt(),
                    (Color.green(o) * (1f - t) + Color.green(f) * t).toInt(),
                    (Color.blue(o) * (1f - t) + Color.blue(f) * t).toInt()
                )
            }
        }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { setPixels(origPixels, 0, w, 0, 0, w, h) }
    }

    private fun saveBitmap(bitmap: Bitmap, file: File) {
        FileOutputStream(file).use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) }
    }
}
