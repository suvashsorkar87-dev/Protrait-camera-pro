package com.example.model

import android.net.Uri
import androidx.compose.runtime.Immutable

enum class CameraMode(val label: String, val isVideo: Boolean, val usesBokeh: Boolean) {
    CINEMATIC("CINEMATIC", isVideo = true, usesBokeh = true),
    VIDEO("VIDEO", isVideo = true, usesBokeh = false),
    PHOTO("PHOTO", isVideo = false, usesBokeh = false),
    PORTRAIT("PORTRAIT", isVideo = false, usesBokeh = true),
    NIGHT("NIGHT", isVideo = false, usesBokeh = false),
    PRO("PRO", isVideo = false, usesBokeh = false),
}

enum class FlashMode(val label: String) {
    OFF("Off"),
    AUTO("Auto"),
    ON("On"),
    TORCH("Torch"),
}

enum class PortraitLighting(val index: Int, val label: String, val shortLabel: String) {
    NATURAL(0, "Natural Light", "NATURAL"),
    STUDIO(1, "Studio Light", "STUDIO"),
    CONTOUR(2, "Contour Light", "CONTOUR"),
    STAGE(3, "Stage Light", "STAGE"),
    STAGE_MONO(4, "Stage Mono", "MONO"),
    HIGH_KEY_MONO(5, "High-Key Mono", "HI-KEY"),
}

enum class ColorGrade(val index: Int, val label: String) {
    STANDARD(0, "Standard"),
    RICH_CONTRAST(1, "Rich Contrast"),
    VIBRANT(2, "Vibrant"),
    WARM(3, "Warm"),
    COOL(4, "Cool"),
    CINEMATIC_TEAL(5, "Cinematic"),
    MONO(6, "Monochrome"),
}

enum class WhiteBalancePreset(val label: String, val kelvin: Int) {
    AUTO("AWB", 0),
    DAYLIGHT("5500K", 5500),
    CLOUDY("6500K", 6500),
    TUNGSTEN("3200K", 3200),
    FLUORESCENT("4200K", 4200),
    SHADE("7500K", 7500),
    MANUAL("K", 5200),
}

enum class VideoResolution(val width: Int, val height: Int, val label: String, val fps: Int) {
    FHD_1080P(1920, 1080, "1080p • 30 fps", 30),
    HD_720P(1280, 720, "720p • 30 fps", 30),
}

enum class ProParameter(val label: String) {
    ISO("ISO"),
    SHUTTER("SS"),
    WB("WB"),
    EV("EV"),
}

@Immutable
data class CameraHardwareCaps(
    val hasBackCamera: Boolean = true,
    val hasFrontCamera: Boolean = true,
    val hasFlash: Boolean = true,
    val minIso: Int = 50,
    val maxIso: Int = 3200,
    val minExposureNs: Long = 100_000L, // 1/10000s
    val maxExposureNs: Long = 500_000_000L, // 1/2s
    val minEvIndex: Int = -6,
    val maxEvIndex: Int = 6,
    val evStep: Float = 0.33f,
    val minZoom: Float = 1.0f,
    val maxHardwareZoom: Float = 8.0f,
    val supportsManualSensor: Boolean = false,
    val supportsHdrExtension: Boolean = false,
    val supportsNightExtension: Boolean = false,
    val activeCameraLabel: String = "24mm f/1.8",
)

@Immutable
data class CameraSettings(
    val showGrid: Boolean = true,
    val showLevel: Boolean = true,
    val mirrorFrontCamera: Boolean = true,
    val smartHdrEnabled: Boolean = true,
    val preserveSkinTexture: Boolean = true,
    val saveOriginalWithPortrait: Boolean = false,
    val recordAudio: Boolean = true,
    val colorGrade: ColorGrade = ColorGrade.STANDARD,
    val videoResolution: VideoResolution = VideoResolution.FHD_1080P,
    val lastApertureFStop: Float = 2.8f,
)

@Immutable
data class FocusReticle(
    val xFraction: Float,
    val yFraction: Float,
    val id: Long = System.nanoTime(),
)

@Immutable
data class CapturedMediaItem(
    val id: Long,
    val uri: Uri,
    val displayName: String,
    val mimeType: String,
    val isVideo: Boolean,
    val dateAddedSec: Long,
    val width: Int,
    val height: Int,
    val durationMs: Long,
    val sizeBytes: Long,
)

@Immutable
data class MediaExifDetails(
    val aperture: String?,
    val iso: String?,
    val shutterSpeed: String?,
    val focalLength: String?,
    val resolution: String,
    val fileSize: String,
    val dateFormatted: String,
    val cameraModel: String?,
    val processingNote: String?,
)

@Immutable
data class CameraUiState(
    val mode: CameraMode = CameraMode.PORTRAIT,
    val isFrontCamera: Boolean = false,
    val flashMode: FlashMode = FlashMode.OFF,
    val apertureFStop: Float = 2.8f,
    val showApertureSlider: Boolean = true,
    val portraitLighting: PortraitLighting = PortraitLighting.NATURAL,
    val zoomRatio: Float = 1.0f,
    val exposureEv: Float = 0.0f,
    val manualIso: Int? = null,
    val manualShutterNs: Long? = null,
    val whiteBalancePreset: WhiteBalancePreset = WhiteBalancePreset.AUTO,
    val manualKelvin: Int = 5500,
    val activeProParam: ProParameter? = null,
    val isRecording: Boolean = false,
    val recordingElapsedSec: Int = 0,
    val isCapturing: Boolean = false,
    val shutterFlashTick: Long = 0L,
    val subjectDetected: Boolean = false,
    val subjectConfidence: Float = 0f,
    val levelAngleDeg: Float = 0f,
    val isLevel: Boolean = false,
    val focusReticle: FocusReticle? = null,
    val settings: CameraSettings = CameraSettings(),
    val hardwareCaps: CameraHardwareCaps = CameraHardwareCaps(),
    val latestMediaUri: Uri? = null,
    val latestMediaIsVideo: Boolean = false,
    val toastMessage: String? = null,
    val errorMessage: String? = null,
    val actualFps: Int = 30,
    val showSettingsSheet: Boolean = false,
    val showGalleryScreen: Boolean = false,
    val galleryItems: List<CapturedMediaItem> = emptyList(),
    val activeGalleryIndex: Int? = null,
    val isGalleryLoading: Boolean = false,
)

/**
 * Standard photographic aperture stops from f/1.4 to f/16.
 */
val ApertureStops: List<Float> = listOf(
    1.4f, 1.6f, 1.8f, 2.0f, 2.2f, 2.5f, 2.8f,
    3.2f, 3.5f, 4.0f, 4.5f, 5.0f, 5.6f, 6.3f,
    7.1f, 8.0f, 9.0f, 10.0f, 11.0f, 13.0f, 14.0f, 16.0f,
)

/**
 * Converts photographic f-stop (f/1.4 .. f/16) into normalized GPU blur strength (0..1).
 * Uses inverse-aperture optics curve so wide apertures give rich creamy blur
 * and stopped-down apertures (f/11-f/16) stay naturally crisp.
 */
fun fStopToBlurStrength(fStop: Float): Float {
    val clamped = fStop.coerceIn(1.4f, 16.0f)
    val invMin = 1.0f / 16.0f
    val invMax = 1.0f / 1.4f
    val normalized = ((1.0f / clamped) - invMin) / (invMax - invMin)
    return normalized.coerceIn(0f, 1f)
}

fun formatFStop(fStop: Float): String {
    return if (fStop >= 10f && fStop % 1f == 0f) {
        "f/${fStop.toInt()}"
    } else {
        "f/${"%.1f".format(fStop)}"
    }
}

fun formatShutterSpeed(ns: Long?): String {
    if (ns == null || ns <= 0L) return "AUTO"
    val seconds = ns / 1_000_000_000.0
    return if (seconds >= 0.8) {
        "${"%.1f".format(seconds)}s"
    } else {
        val denom = (1.0 / seconds).toInt().coerceAtLeast(1)
        "1/$denom"
    }
}

fun formatDuration(seconds: Int): String {
    val m = seconds / 60
    val s = seconds % 60
    return "%02d:%02d".format(m, s)
}

fun formatDurationMs(ms: Long): String {
    val totalSec = (ms / 1000L).toInt().coerceAtLeast(0)
    return formatDuration(totalSec)
}

/**
 * Approximates white balance RGB gain multipliers for a color temperature in Kelvin (2500K-9000K).
 */
fun kelvinToRgbGains(kelvin: Int): FloatArray {
    val k = kelvin.coerceIn(2500, 9000) / 100.0
    val r: Double
    val g: Double
    val b: Double
    if (k <= 66.0) {
        r = 255.0
        g = (99.4708025861 * kotlin.math.ln(k) - 161.1195681661).coerceIn(0.0, 255.0)
        b = if (k <= 19.0) 0.0
        else (138.5177312231 * kotlin.math.ln(k - 10.0) - 305.0447927307).coerceIn(0.0, 255.0)
    } else {
        r = (329.698727446 * Math.pow(k - 60.0, -0.1332047592)).coerceIn(0.0, 255.0)
        g = (288.1221695283 * Math.pow(k - 60.0, -0.0755148492)).coerceIn(0.0, 255.0)
        b = 255.0
    }
    // Invert tint lightly so 3200K cools tungsten and 7500K warms shade.
    val rGain = (255.0 / r.coerceAtLeast(60.0)).toFloat().coerceIn(0.75f, 2.2f)
    val gGain = (255.0 / g.coerceAtLeast(60.0)).toFloat().coerceIn(0.85f, 1.35f)
    val bGain = (255.0 / b.coerceAtLeast(60.0)).toFloat().coerceIn(0.75f, 2.4f)
    return floatArrayOf(rGain, gGain, gGain, bGain)
}
