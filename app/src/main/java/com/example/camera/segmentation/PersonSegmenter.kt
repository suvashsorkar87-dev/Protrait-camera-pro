package com.example.camera.segmentation

import android.graphics.Bitmap
import android.util.Log
import androidx.annotation.OptIn
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageProxy
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.Segmenter
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

data class SegmentationResult(
    val maskBytes: ByteArray,
    val width: Int,
    val height: Int,
    val subjectRatio: Float,
    val avgConfidence: Float,
)

/**
 * On-device AI person segmentation powered by ML Kit Selfie Segmentation.
 * Runs 100% offline with zero API keys, optimized for ARM64 / Exynos 9611.
 *
 * Uses STREAM_MODE for smooth low-latency preview & video tracking, and
 * SINGLE_IMAGE_MODE for high-accuracy hair & body separation on still portraits.
 */
class PersonSegmenter {

    companion object {
        private const val TAG = "PersonSegmenter"
    }

    private val streamSegmenter: Segmenter by lazy {
        val options = SelfieSegmenterOptions.Builder()
            .setDetectorMode(SelfieSegmenterOptions.STREAM_MODE)
            .enableRawSizeMask()
            .build()
        Segmentation.getClient(options)
    }

    private val singleImageSegmenter: Segmenter by lazy {
        val options = SelfieSegmenterOptions.Builder()
            .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
            .enableRawSizeMask()
            .build()
        Segmentation.getClient(options)
    }

    private val isProcessing = AtomicBoolean(false)
    @Volatile
    private var closed = false

    @OptIn(ExperimentalGetImage::class)
    fun processFrame(
        imageProxy: ImageProxy,
        onResult: (SegmentationResult) -> Unit,
    ) {
        if (closed || !isProcessing.compareAndSet(false, true)) {
            imageProxy.close()
            return
        }
        val mediaImage = imageProxy.image
        if (mediaImage == null) {
            isProcessing.set(false)
            imageProxy.close()
            return
        }
        val inputImage = try {
            InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)
        } catch (t: Throwable) {
            Log.w(TAG, "InputImage creation failed", t)
            isProcessing.set(false)
            imageProxy.close()
            return
        }

        streamSegmenter.process(inputImage)
            .addOnSuccessListener { mask ->
                if (!closed) {
                    val result = extractMaskBytes(mask.buffer, mask.width, mask.height)
                    onResult(result)
                }
            }
            .addOnFailureListener { e ->
                Log.w(TAG, "Stream segmentation failed: ${e.message}")
            }
            .addOnCompleteListener {
                isProcessing.set(false)
                imageProxy.close()
            }
    }

    suspend fun processBitmapHighAccuracy(bitmap: Bitmap): SegmentationResult? =
        suspendCancellableCoroutine { cont ->
            if (closed) {
                cont.resume(null)
                return@suspendCancellableCoroutine
            }
            val input = InputImage.fromBitmap(bitmap, 0)
            singleImageSegmenter.process(input)
                .addOnSuccessListener { mask ->
                    if (cont.isActive) {
                        val res = extractMaskBytes(mask.buffer, mask.width, mask.height)
                        cont.resume(res)
                    }
                }
                .addOnFailureListener { e ->
                    Log.w(TAG, "High-accuracy segmentation failed: ${e.message}")
                    if (cont.isActive) cont.resume(null)
                }
        }

    private fun extractMaskBytes(buffer: ByteBuffer, width: Int, height: Int): SegmentationResult {
        buffer.rewind()
        val count = width * height
        val bytes = ByteArray(count)
        var foregroundCount = 0
        var confSum = 0f

        for (i in 0 until count) {
            val conf = buffer.float.coerceIn(0f, 1f)
            bytes[i] = (conf * 255f).toInt().toByte()
            if (conf > 0.55f) {
                foregroundCount++
                confSum += conf
            }
        }

        val ratio = if (count > 0) foregroundCount.toFloat() / count.toFloat() else 0f
        val avgConf = if (foregroundCount > 0) confSum / foregroundCount else 0f
        return SegmentationResult(
            maskBytes = bytes,
            width = width,
            height = height,
            subjectRatio = ratio,
            avgConfidence = avgConf,
        )
    }

    fun close() {
        closed = true
        runCatching { streamSegmenter.close() }
        runCatching { singleImageSegmenter.close() }
    }
}
