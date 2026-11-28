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
            val depthBitmap = generateDepthMap(rawBitmap)

            saveBitmap(rawBitmap, File(context.filesDir, "photo.png"))
            saveBitmap(depthBitmap, File(context.filesDir, "depth.png"))

            Pair(rawBitmap, depthBitmap)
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

    private suspend fun generateDepthMap(bitmap: Bitmap): Bitmap =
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
                    val pixels = IntArray(w * h)

                    if (mask != null) {
                        mask.rewind()
                        for (y in 0 until h) {
                            val bgGrad = (y.toFloat() / h.toFloat()) * 0.25f
                            for (x in 0 until w) {
                                val conf = mask.get()
                                val depth = (bgGrad * (1f - conf) + (0.75f + 0.25f * conf) * conf)
                                    .coerceIn(0f, 1f)
                                val v = (depth * 255).toInt()
                                pixels[y * w + x] = Color.rgb(v, v, v)
                            }
                        }
                    }

                    val rawDepth = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    rawDepth.setPixels(pixels, 0, w, 0, 0, w, h)

                    val smoothSmall = Bitmap.createScaledBitmap(rawDepth, max(1, w / 8), max(1, h / 8), true)
                    val smoothDepth = Bitmap.createScaledBitmap(smoothSmall, w, h, true)
                    rawDepth.recycle()
                    smoothSmall.recycle()
                    segmenter.close()
                    cont.resume(smoothDepth)
                }
                .addOnFailureListener { e ->
                    segmenter.close()
                    cont.resumeWithException(e)
                }
        }

    private fun saveBitmap(bitmap: Bitmap, file: File) {
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
    }
}
