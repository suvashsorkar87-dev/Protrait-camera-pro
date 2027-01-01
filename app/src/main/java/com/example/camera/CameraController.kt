package com.example.camera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.RggbChannelVector
import android.net.Uri
import android.util.Log
import android.util.Size
import android.view.Surface
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.AspectRatio
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceOrientedMeteringPointFactory
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.extensions.ExtensionMode
import androidx.camera.extensions.ExtensionsManager
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.LifecycleOwner
import com.example.camera.gl.BlurredVideoRecorder
import com.example.camera.gl.CameraGlEngine
import com.example.camera.gl.PortraitStillProcessor
import com.example.camera.gl.RenderParams
import com.example.camera.segmentation.PersonSegmenter
import com.example.data.MediaStoreRepository
import com.example.model.CameraHardwareCaps
import com.example.model.CameraMode
import com.example.model.CameraSettings
import com.example.model.FlashMode
import com.example.model.PortraitLighting
import com.example.model.WhiteBalancePreset
import com.example.model.kelvinToRgbGains
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * Coordinates CameraX, Camera2Interop manual controls, ML Kit real-time person
 * segmentation, OpenGL ES live bokeh rendering, and hardware-accelerated blurred
 * video recording.
 */
class CameraController(
    private val context: Context,
    private val mediaStoreRepository: MediaStoreRepository,
    private val scope: CoroutineScope,
    private val onHardwareCaps: (CameraHardwareCaps) -> Unit,
    private val onSubjectStatus: (detected: Boolean, confidence: Float) -> Unit,
    private val onFpsUpdate: (Int) -> Unit,
    private val onError: (String) -> Unit,
) {
    companion object {
        private const val TAG = "CameraController"
    }

    val glEngine = CameraGlEngine(onFpsUpdate = onFpsUpdate)
    private val segmenter = PersonSegmenter()
    private val videoRecorder = BlurredVideoRecorder(context, mediaStoreRepository)
    private val analysisExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val captureExecutor: ExecutorService = Executors.newSingleThreadExecutor()

    private var cameraProvider: ProcessCameraProvider? = null
    private var extensionsManager: ExtensionsManager? = null
    private var activeCamera: Camera? = null
    private var previewUseCase: Preview? = null
    private var analysisUseCase: ImageAnalysis? = null
    private var imageCapture: ImageCapture? = null
    private var cameraInputSurface: Surface? = null

    private var lifecycleOwner: LifecycleOwner? = null
    private var currentIsFront = false
    private var currentMode = CameraMode.PORTRAIT
    private var lastSubjectDetected = false

    fun attachSurfaceAndBind(
        owner: LifecycleOwner,
        surfaceTexture: android.graphics.SurfaceTexture,
        width: Int,
        height: Int,
        isFront: Boolean,
        mode: CameraMode,
    ) {
        lifecycleOwner = owner
        currentIsFront = isFront
        currentMode = mode
        glEngine.start(surfaceTexture, width, height) { camSurface ->
            cameraInputSurface = camSurface
            ContextCompat.getMainExecutor(context).execute {
                bindCamera(owner, isFront, mode)
            }
        }
    }

    fun updatePreviewSize(width: Int, height: Int) {
        glEngine.updatePreviewSize(width, height)
    }

    fun detachPreviewSurface() {
        glEngine.detachPreviewSurface()
    }

    fun bindCamera(owner: LifecycleOwner, isFront: Boolean, mode: CameraMode) {
        lifecycleOwner = owner
        currentIsFront = isFront
        currentMode = mode

        val providerFuture = ProcessCameraProvider.getInstance(context)
        providerFuture.addListener({
            try {
                val provider = providerFuture.get()
                cameraProvider = provider

                val extFuture = ExtensionsManager.getInstanceAsync(context, provider)
                extFuture.addListener({
                    extensionsManager = runCatching { extFuture.get() }.getOrNull()
                    performBind(provider, owner, isFront, mode)
                }, ContextCompat.getMainExecutor(context))
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to obtain ProcessCameraProvider", t)
                onError(t.message ?: "Unable to open camera")
            }
        }, ContextCompat.getMainExecutor(context))
    }

    private fun performBind(
        provider: ProcessCameraProvider,
        owner: LifecycleOwner,
        isFront: Boolean,
        mode: CameraMode,
    ) {
        val camSurface = cameraInputSurface ?: return
        try {
            val hasBack = runCatching { provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA) }.getOrDefault(false)
            val hasFront = runCatching { provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) }.getOrDefault(false)
            val actualFront = when {
                isFront && hasFront -> true
                !isFront && hasBack -> false
                hasFront -> true
                hasBack -> false
                else -> {
                    onError("No camera hardware available on this device.")
                    return
                }
            }
            val baseSelector = if (actualFront) {
                CameraSelector.DEFAULT_FRONT_CAMERA
            } else {
                CameraSelector.DEFAULT_BACK_CAMERA
            }

            // Pick CameraX Extension (HDR/Night) when supported and not in video/portrait GL mode
            val extMgr = extensionsManager
            val supportsHdr = extMgr?.isExtensionAvailable(baseSelector, ExtensionMode.HDR) == true
            val supportsNight = extMgr?.isExtensionAvailable(baseSelector, ExtensionMode.NIGHT) == true

            val selector = if (mode == CameraMode.NIGHT && supportsNight && extMgr != null) {
                extMgr.getExtensionEnabledCameraSelector(baseSelector, ExtensionMode.NIGHT)
            } else {
                baseSelector
            }

            val aspectStrategy = if (mode.isVideo) {
                AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY
            } else {
                AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY
            }

            val previewResSelector = ResolutionSelector.Builder()
                .setAspectRatioStrategy(aspectStrategy)
                .setResolutionStrategy(
                    ResolutionStrategy(
                        if (mode.isVideo) Size(1280, 720) else Size(1440, 1080),
                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER,
                    ),
                )
                .build()

            val preview = Preview.Builder()
                .setResolutionSelector(previewResSelector)
                .build()

            preview.setSurfaceProvider { request ->
                val res = request.resolution
                glEngine.updateCameraBufferSize(res.width, res.height)
                request.provideSurface(camSurface, ContextCompat.getMainExecutor(context)) {
                    // Surface lifecycle managed by CameraGlEngine
                }
            }

            val analysisResSelector = ResolutionSelector.Builder()
                .setAspectRatioStrategy(aspectStrategy)
                .setResolutionStrategy(
                    ResolutionStrategy(
                        Size(480, 360),
                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER,
                    ),
                )
                .build()

            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(analysisResSelector)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()

            analysis.setAnalyzer(analysisExecutor) { imageProxy ->
                if (currentMode.usesBokeh) {
                    segmenter.processFrame(imageProxy) { result ->
                        glEngine.submitSegmentationMask(result)
                        val detected = result.subjectRatio >= 0.04f && result.avgConfidence >= 0.62f
                        if (detected != lastSubjectDetected || detected) {
                            lastSubjectDetected = detected
                            onSubjectStatus(detected, result.avgConfidence)
                        }
                    }
                } else {
                    if (lastSubjectDetected) {
                        lastSubjectDetected = false
                        onSubjectStatus(false, 0f)
                    }
                    imageProxy.close()
                }
            }

            val captureResSelector = ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                .build()

            val capture = ImageCapture.Builder()
                .setCaptureMode(
                    if (mode == CameraMode.NIGHT) {
                        ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY
                    } else {
                        ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY
                    },
                )
                .setResolutionSelector(captureResSelector)
                .build()

            provider.unbindAll()
            val camera = if (mode.isVideo) {
                provider.bindToLifecycle(owner, selector, preview, analysis)
            } else {
                provider.bindToLifecycle(owner, selector, preview, analysis, capture)
            }

            activeCamera = camera
            previewUseCase = preview
            analysisUseCase = analysis
            imageCapture = capture
            glEngine.resetTemporalMask()

            val caps = queryHardwareCaps(camera, hasBack, hasFront, supportsHdr, supportsNight, actualFront)
            onHardwareCaps(caps)
        } catch (t: Throwable) {
            Log.e(TAG, "Camera bind failed", t)
            onError(t.message ?: "Camera bind failed")
        }
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun queryHardwareCaps(
        camera: Camera,
        hasBack: Boolean,
        hasFront: Boolean,
        supportsHdr: Boolean,
        supportsNight: Boolean,
        isFront: Boolean,
    ): CameraHardwareCaps {
        val info = camera.cameraInfo
        val evState = info.exposureState
        val evRange = evState.exposureCompensationRange
        val evStep = evState.exposureCompensationStep.toFloat()
        val zoomState = info.zoomState.value

        var minIso = 50
        var maxIso = 3200
        var minExpNs = 100_000L
        var maxExpNs = 250_000_000L
        var supportsManual = false
        var label = if (isFront) "Front Portrait" else "24mm f/1.8"

        runCatching {
            val c2Info = Camera2CameraInfo.from(info)
            val isoRange = c2Info.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
            if (isoRange != null) {
                minIso = isoRange.lower
                maxIso = isoRange.upper.coerceAtMost(6400)
                supportsManual = true
            }
            val expRange = c2Info.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
            if (expRange != null) {
                minExpNs = expRange.lower.coerceAtLeast(100_000L)
                maxExpNs = expRange.upper.coerceAtMost(1_000_000_000L)
            }
            val focalLengths = c2Info.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
            val apertures = c2Info.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)
            if (focalLengths != null && focalLengths.isNotEmpty()) {
                val eq = (focalLengths[0] * 5.6f).roundToInt().coerceIn(13, 120)
                val ap = apertures?.firstOrNull()?.let { "f/${"%.1f".format(it)}" } ?: "f/1.8"
                label = "${eq}mm $ap"
            }
        }

        return CameraHardwareCaps(
            hasBackCamera = hasBack,
            hasFrontCamera = hasFront,
            hasFlash = info.hasFlashUnit(),
            minIso = minIso,
            maxIso = maxIso,
            minExposureNs = minExpNs,
            maxExposureNs = maxExpNs,
            minEvIndex = evRange.lower,
            maxEvIndex = evRange.upper,
            evStep = if (evStep > 0f) evStep else 0.33f,
            minZoom = zoomState?.minZoomRatio ?: 1.0f,
            maxHardwareZoom = zoomState?.maxZoomRatio ?: 4.0f,
            supportsManualSensor = supportsManual,
            supportsHdrExtension = supportsHdr,
            supportsNightExtension = supportsNight,
            activeCameraLabel = label,
        )
    }

    fun updateRenderParams(
        mode: CameraMode,
        fStop: Float,
        lighting: PortraitLighting,
        settings: CameraSettings,
        isFront: Boolean,
        requestedZoom: Float,
        maxHardwareZoom: Float,
    ) {
        val overflowZoom = if (requestedZoom > maxHardwareZoom && maxHardwareZoom > 0f) {
            (requestedZoom / maxHardwareZoom).coerceIn(1.0f, 3.0f)
        } else {
            1.0f
        }
        glEngine.renderParams = RenderParams(
            bokehEnabled = mode.usesBokeh,
            fStop = fStop,
            lighting = lighting,
            colorGrade = settings.colorGrade,
            smartHdr = settings.smartHdrEnabled,
            preserveSkin = settings.preserveSkinTexture,
            nightMode = mode == CameraMode.NIGHT,
            mirrorHorizontal = isFront && settings.mirrorFrontCamera,
            digitalOverflowZoom = overflowZoom,
        )
    }

    fun setZoom(ratio: Float) {
        val camera = activeCamera ?: return
        val maxHw = camera.cameraInfo.zoomState.value?.maxZoomRatio ?: 4f
        val minHw = camera.cameraInfo.zoomState.value?.minZoomRatio ?: 1f
        camera.cameraControl.setZoomRatio(ratio.coerceIn(minHw, maxHw))
    }

    fun setFlashMode(flashMode: FlashMode) {
        val capture = imageCapture
        val camera = activeCamera
        when (flashMode) {
            FlashMode.OFF -> {
                capture?.flashMode = ImageCapture.FLASH_MODE_OFF
                camera?.cameraControl?.enableTorch(false)
            }
            FlashMode.AUTO -> {
                capture?.flashMode = ImageCapture.FLASH_MODE_AUTO
                camera?.cameraControl?.enableTorch(false)
            }
            FlashMode.ON -> {
                capture?.flashMode = ImageCapture.FLASH_MODE_ON
                camera?.cameraControl?.enableTorch(false)
            }
            FlashMode.TORCH -> {
                capture?.flashMode = ImageCapture.FLASH_MODE_OFF
                if (camera?.cameraInfo?.hasFlashUnit() == true) {
                    camera.cameraControl.enableTorch(true)
                }
            }
        }
    }

    fun setExposureEv(ev: Float, caps: CameraHardwareCaps) {
        val camera = activeCamera ?: return
        if (caps.evStep <= 0f) return
        val index = (ev / caps.evStep).roundToInt().coerceIn(caps.minEvIndex, caps.maxEvIndex)
        camera.cameraControl.setExposureCompensationIndex(index)
    }

    fun tapToFocus(xFraction: Float, yFraction: Float) {
        val camera = activeCamera ?: return
        val factory = SurfaceOrientedMeteringPointFactory(1f, 1f)
        val point = factory.createPoint(xFraction.coerceIn(0f, 1f), yFraction.coerceIn(0f, 1f))
        val action = FocusMeteringAction.Builder(
            point,
            FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE,
        )
            .setAutoCancelDuration(4, TimeUnit.SECONDS)
            .build()
        camera.cameraControl.startFocusAndMetering(action)
    }

    @OptIn(ExperimentalCamera2Interop::class)
    fun applyProControls(
        manualIso: Int?,
        manualShutterNs: Long?,
        wbPreset: WhiteBalancePreset,
        manualKelvin: Int,
        caps: CameraHardwareCaps,
    ) {
        val camera = activeCamera ?: return
        runCatching {
            val c2Control = Camera2CameraControl.from(camera.cameraControl)
            val builder = CaptureRequestOptions.Builder()

            if (caps.supportsManualSensor && (manualIso != null || manualShutterNs != null)) {
                builder.setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
                val iso = (manualIso ?: 200).coerceIn(caps.minIso, caps.maxIso)
                val shutter = (manualShutterNs ?: 16_666_666L).coerceIn(caps.minExposureNs, caps.maxExposureNs)
                builder.setCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY, iso)
                builder.setCaptureRequestOption(CaptureRequest.SENSOR_EXPOSURE_TIME, shutter)
            } else {
                builder.setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
            }

            when (wbPreset) {
                WhiteBalancePreset.AUTO -> {
                    builder.setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO)
                }
                WhiteBalancePreset.DAYLIGHT -> {
                    builder.setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT)
                }
                WhiteBalancePreset.CLOUDY -> {
                    builder.setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT)
                }
                WhiteBalancePreset.TUNGSTEN -> {
                    builder.setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_INCANDESCENT)
                }
                WhiteBalancePreset.FLUORESCENT -> {
                    builder.setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_FLUORESCENT)
                }
                WhiteBalancePreset.SHADE -> {
                    builder.setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_SHADE)
                }
                WhiteBalancePreset.MANUAL -> {
                    val gains = kelvinToRgbGains(manualKelvin)
                    builder.setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_OFF)
                    builder.setCaptureRequestOption(
                        CaptureRequest.COLOR_CORRECTION_MODE,
                        CaptureRequest.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX,
                    )
                    builder.setCaptureRequestOption(
                        CaptureRequest.COLOR_CORRECTION_GAINS,
                        RggbChannelVector(gains[0], gains[1], gains[2], gains[3]),
                    )
                }
            }
            c2Control.setCaptureRequestOptions(builder.build())
        }.onFailure {
            Log.w(TAG, "Camera2 manual control not supported: ${it.message}")
        }
    }

    fun capturePhoto(
        mode: CameraMode,
        fStop: Float,
        lighting: PortraitLighting,
        settings: CameraSettings,
        isFront: Boolean,
        manualIso: Int?,
        manualShutterNs: Long?,
        onSaved: (Uri?) -> Unit,
    ) {
        val capture = imageCapture
        if (capture == null) {
            // Instant GL fallback capture if ImageCapture is unavailable
            glEngine.captureCurrentFrame { bmp ->
                if (bmp == null) {
                    onSaved(null)
                    return@captureCurrentFrame
                }
                scope.launch {
                    val uri = mediaStoreRepository.saveJpeg(
                        bitmap = bmp,
                        prefix = mode.name,
                        apertureFStop = if (mode.usesBokeh) fStop else null,
                        iso = manualIso,
                        exposureTimeNs = manualShutterNs,
                        processingNote = buildProcessingNote(mode, fStop, lighting, settings),
                    )
                    bmp.recycle()
                    onSaved(uri)
                }
            }
            return
        }

        capture.takePicture(
            captureExecutor,
            object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureSuccess(image: ImageProxy) {
                    scope.launch {
                        try {
                            val rawBitmap = withContext(Dispatchers.Default) {
                                decodeUprightBitmap(image, mirrorHorizontal = isFront && settings.mirrorFrontCamera)
                            }
                            image.close()

                            if (rawBitmap == null) {
                                onSaved(null)
                                return@launch
                            }

                            // Optionally save unblurred original alongside Portrait shot
                            if (mode == CameraMode.PORTRAIT && settings.saveOriginalWithPortrait) {
                                mediaStoreRepository.saveJpeg(
                                    bitmap = rawBitmap,
                                    prefix = "ORIGINAL",
                                    iso = manualIso,
                                    exposureTimeNs = manualShutterNs,
                                    processingNote = "Original Unblurred Capture",
                                )
                            }

                            // High-accuracy ML Kit SINGLE_IMAGE_MODE mask for razor-sharp portrait hair & shoulders
                            val mask = if (mode.usesBokeh) {
                                segmenter.processBitmapHighAccuracy(rawBitmap)
                            } else {
                                null
                            }

                            val processed = PortraitStillProcessor.process(
                                source = rawBitmap,
                                mask = mask,
                                bokehEnabled = mode.usesBokeh,
                                fStop = fStop,
                                lighting = lighting,
                                colorGrade = settings.colorGrade,
                                smartHdr = settings.smartHdrEnabled,
                                preserveSkin = settings.preserveSkinTexture,
                                nightMode = mode == CameraMode.NIGHT,
                            )

                            val uri = mediaStoreRepository.saveJpeg(
                                bitmap = processed,
                                prefix = mode.name,
                                apertureFStop = if (mode.usesBokeh) fStop else null,
                                iso = manualIso,
                                exposureTimeNs = manualShutterNs,
                                processingNote = buildProcessingNote(mode, fStop, lighting, settings),
                            )

                            if (processed !== rawBitmap) processed.recycle()
                            rawBitmap.recycle()
                            onSaved(uri)
                        } catch (t: Throwable) {
                            Log.e(TAG, "Photo processing error", t)
                            runCatching { image.close() }
                            onSaved(null)
                        }
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    Log.e(TAG, "ImageCapture failed: ${exception.message}", exception)
                    onError(exception.message ?: "Capture failed")
                    onSaved(null)
                }
            },
        )
    }

    private fun decodeUprightBitmap(image: ImageProxy, mirrorHorizontal: Boolean): Bitmap? {
        val plane = image.planes.firstOrNull() ?: return null
        val buffer = plane.buffer
        buffer.rewind()
        val bytes = ByteArray(buffer.remaining())
        buffer.get(bytes)

        val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null

        val exifOrientation = runCatching {
            ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL,
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val rotation = when (exifOrientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> image.imageInfo.rotationDegrees.toFloat()
        }

        val matrix = Matrix()
        if (rotation != 0f) matrix.postRotate(rotation)
        if (mirrorHorizontal) matrix.postScale(-1f, 1f)
        if (matrix.isIdentity) return decoded

        val upright = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        if (upright !== decoded) decoded.recycle()
        return upright
    }

    private fun buildProcessingNote(
        mode: CameraMode,
        fStop: Float,
        lighting: PortraitLighting,
        settings: CameraSettings,
    ): String = buildString {
        append(mode.label)
        if (mode.usesBokeh) {
            append(" • f/").append("%.1f".format(fStop))
            append(" • ").append(lighting.label)
        }
        if (settings.smartHdrEnabled) append(" • Smart HDR")
        if (settings.preserveSkinTexture) append(" • Natural Skin")
        if (settings.colorGrade.index != 0) append(" • ").append(settings.colorGrade.label)
    }

    fun startVideoRecording(
        mode: CameraMode,
        settings: CameraSettings,
        hasAudioPermission: Boolean,
    ): Boolean {
        val targetW = settings.videoResolution.height // Portrait orientation width (1080 or 720)
        val targetH = settings.videoResolution.width // Portrait orientation height (1920 or 1280)
        val started = videoRecorder.start(
            targetWidth = targetW,
            targetHeight = targetH,
            fps = settings.videoResolution.fps,
            isCinematic = mode == CameraMode.CINEMATIC,
            enableAudio = settings.recordAudio && hasAudioPermission,
        ) ?: return false

        glEngine.attachRecorderSurface(started.inputSurface, started.width, started.height)
        return true
    }

    fun stopVideoRecording(onSaved: (Uri?) -> Unit) {
        scope.launch(Dispatchers.IO) {
            glEngine.detachRecorderSurface()
            val uri = videoRecorder.stop()
            withContext(Dispatchers.Main) {
                onSaved(uri)
            }
        }
    }

    fun release() {
        runCatching { videoRecorder.abort() }
        runCatching { cameraProvider?.unbindAll() }
        glEngine.release()
        segmenter.close()
        analysisExecutor.shutdownNow()
        captureExecutor.shutdownNow()
    }
}
