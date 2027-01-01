package com.example.ui

import android.app.Application
import android.graphics.SurfaceTexture
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.viewModelScope
import com.example.camera.CameraController
import com.example.camera.HorizonSensorManager
import com.example.data.MediaStoreRepository
import com.example.data.SettingsRepository
import com.example.model.ApertureStops
import com.example.model.CameraMode
import com.example.model.CameraSettings
import com.example.model.CameraUiState
import com.example.model.CapturedMediaItem
import com.example.model.ColorGrade
import com.example.model.FlashMode
import com.example.model.FocusReticle
import com.example.model.MediaExifDetails
import com.example.model.PortraitLighting
import com.example.model.ProParameter
import com.example.model.VideoResolution
import com.example.model.WhiteBalancePreset
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class CameraViewModel(application: Application) : AndroidViewModel(application) {

    private val settingsRepo = SettingsRepository(application)
    val mediaStoreRepo = MediaStoreRepository(application)

    private val _uiState = MutableStateFlow(CameraUiState())
    val uiState: StateFlow<CameraUiState> = _uiState.asStateFlow()

    private val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        application.getSystemService(VibratorManager::class.java)?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        application.getSystemService(Vibrator::class.java)
    }

    private var timerJob: Job? = null
    private var toastJob: Job? = null
    private var focusClearJob: Job? = null
    private var lifecycleOwner: LifecycleOwner? = null

    val cameraController = CameraController(
        context = application,
        mediaStoreRepository = mediaStoreRepo,
        scope = viewModelScope,
        onHardwareCaps = { caps ->
            _uiState.update { state ->
                state.copy(
                    hardwareCaps = caps,
                    zoomRatio = state.zoomRatio.coerceIn(caps.minZoom, maxOf(5.0f, caps.maxHardwareZoom)),
                )
            }
            pushRenderParams()
            pushProControls()
        },
        onSubjectStatus = { detected, confidence ->
            _uiState.update { it.copy(subjectDetected = detected, subjectConfidence = confidence) }
        },
        onFpsUpdate = { fps ->
            _uiState.update { it.copy(actualFps = fps) }
        },
        onError = { err ->
            showToast(err, isError = true)
        },
    )

    private val horizonSensor = HorizonSensorManager(application) { angle, isLevel ->
        _uiState.update { it.copy(levelAngleDeg = angle, isLevel = isLevel) }
    }

    init {
        viewModelScope.launch {
            settingsRepo.settingsFlow.collect { settings ->
                _uiState.update { state ->
                    state.copy(
                        settings = settings,
                        apertureFStop = if (state.isRecording) state.apertureFStop else settings.lastApertureFStop,
                    )
                }
                pushRenderParams()
                if (settings.showLevel) horizonSensor.start() else horizonSensor.stop()
            }
        }
        refreshGallery()
    }

    fun attachPreview(
        owner: LifecycleOwner,
        surfaceTexture: SurfaceTexture,
        width: Int,
        height: Int,
    ) {
        lifecycleOwner = owner
        val state = _uiState.value
        cameraController.attachSurfaceAndBind(
            owner = owner,
            surfaceTexture = surfaceTexture,
            width = width,
            height = height,
            isFront = state.isFrontCamera,
            mode = state.mode,
        )
        pushRenderParams()
    }

    fun onPreviewSizeChanged(width: Int, height: Int) {
        cameraController.updatePreviewSize(width, height)
    }

    fun onPreviewSurfaceDestroyed() {
        cameraController.detachPreviewSurface()
    }

    fun onResumeSensor() {
        if (_uiState.value.settings.showLevel) horizonSensor.start()
    }

    fun onPauseSensor() {
        horizonSensor.stop()
        if (_uiState.value.isRecording) {
            stopVideoRecording()
        }
    }

    fun selectMode(mode: CameraMode) {
        val prev = _uiState.value
        if (prev.mode == mode || prev.isRecording) return
        hapticTick()
        _uiState.update {
            it.copy(
                mode = mode,
                showApertureSlider = mode.usesBokeh,
                activeProParam = if (mode == CameraMode.PRO) it.activeProParam ?: ProParameter.ISO else null,
            )
        }
        pushRenderParams()
        lifecycleOwner?.let { owner ->
            cameraController.bindCamera(owner, prev.isFrontCamera, mode)
        }
    }

    fun switchCamera() {
        val prev = _uiState.value
        if (prev.isRecording) return
        hapticTick()
        val nextFront = !prev.isFrontCamera
        _uiState.update {
            it.copy(
                isFrontCamera = nextFront,
                zoomRatio = 1.0f,
                flashMode = if (nextFront) FlashMode.OFF else it.flashMode,
            )
        }
        pushRenderParams()
        lifecycleOwner?.let { owner ->
            cameraController.bindCamera(owner, nextFront, prev.mode)
        }
    }

    fun cycleFlash() {
        val state = _uiState.value
        if (state.isFrontCamera || !state.hardwareCaps.hasFlash) return
        hapticTick()
        val next = when (state.flashMode) {
            FlashMode.OFF -> FlashMode.AUTO
            FlashMode.AUTO -> FlashMode.ON
            FlashMode.ON -> FlashMode.TORCH
            FlashMode.TORCH -> FlashMode.OFF
        }
        _uiState.update { it.copy(flashMode = next) }
        cameraController.setFlashMode(next)
    }

    fun setZoom(ratio: Float) {
        val clamped = ratio.coerceIn(1.0f, 5.0f)
        if (kotlin.math.abs(clamped - _uiState.value.zoomRatio) < 0.01f) return
        _uiState.update { it.copy(zoomRatio = clamped) }
        cameraController.setZoom(clamped)
        pushRenderParams()
    }

    fun tapZoomPreset(ratio: Float) {
        hapticTick()
        setZoom(ratio)
    }

    fun toggleApertureSlider() {
        hapticTick()
        _uiState.update { it.copy(showApertureSlider = !it.showApertureSlider) }
    }

    fun setApertureFStop(fStop: Float) {
        val closest = ApertureStops.minByOrNull { kotlin.math.abs(it - fStop) } ?: fStop
        if (closest == _uiState.value.apertureFStop) return
        hapticTick(light = true)
        _uiState.update { it.copy(apertureFStop = closest) }
        pushRenderParams()
        viewModelScope.launch {
            settingsRepo.update { it.copy(lastApertureFStop = closest) }
        }
    }

    fun setPortraitLighting(lighting: PortraitLighting) {
        if (_uiState.value.portraitLighting == lighting) return
        hapticTick()
        _uiState.update { it.copy(portraitLighting = lighting) }
        pushRenderParams()
    }

    fun toggleSmartHdrQuick() {
        hapticTick()
        viewModelScope.launch {
            settingsRepo.update { it.copy(smartHdrEnabled = !it.smartHdrEnabled) }
        }
    }

    fun onTapFocus(xFraction: Float, yFraction: Float) {
        _uiState.update {
            it.copy(focusReticle = FocusReticle(xFraction, yFraction))
        }
        cameraController.tapToFocus(xFraction, yFraction)
        focusClearJob?.cancel()
        focusClearJob = viewModelScope.launch {
            delay(3200L)
            _uiState.update { it.copy(focusReticle = null) }
        }
    }

    fun setExposureEv(ev: Float) {
        val caps = _uiState.value.hardwareCaps
        val maxEv = (caps.maxEvIndex * caps.evStep).coerceAtLeast(2.0f)
        val minEv = (caps.minEvIndex * caps.evStep).coerceAtMost(-2.0f)
        val clamped = ev.coerceIn(minEv, maxEv)
        _uiState.update { it.copy(exposureEv = clamped) }
        cameraController.setExposureEv(clamped, caps)
    }

    fun selectProParameter(param: ProParameter?) {
        hapticTick()
        _uiState.update { it.copy(activeProParam = if (it.activeProParam == param) null else param) }
    }

    fun setManualIso(iso: Int?) {
        hapticTick(light = true)
        _uiState.update { it.copy(manualIso = iso) }
        pushProControls()
    }

    fun setManualShutter(ns: Long?) {
        hapticTick(light = true)
        _uiState.update { it.copy(manualShutterNs = ns) }
        pushProControls()
    }

    fun setWhiteBalance(preset: WhiteBalancePreset, kelvin: Int = _uiState.value.manualKelvin) {
        hapticTick(light = true)
        _uiState.update { it.copy(whiteBalancePreset = preset, manualKelvin = kelvin) }
        pushProControls()
    }

    fun onShutterPressed(hasAudioPermission: Boolean) {
        val state = _uiState.value
        if (state.mode.isVideo) {
            if (state.isRecording) {
                stopVideoRecording()
            } else {
                startVideoRecording(hasAudioPermission)
            }
        } else {
            capturePhoto()
        }
    }

    private fun capturePhoto() {
        val state = _uiState.value
        if (state.isCapturing) return
        hapticHeavy()
        _uiState.update { it.copy(isCapturing = true, shutterFlashTick = System.nanoTime()) }
        cameraController.capturePhoto(
            mode = state.mode,
            fStop = state.apertureFStop,
            lighting = state.portraitLighting,
            settings = state.settings,
            isFront = state.isFrontCamera,
            manualIso = state.manualIso,
            manualShutterNs = state.manualShutterNs,
        ) { savedUri ->
            _uiState.update {
                it.copy(
                    isCapturing = false,
                    latestMediaUri = savedUri ?: it.latestMediaUri,
                    latestMediaIsVideo = if (savedUri != null) false else it.latestMediaIsVideo,
                )
            }
            if (savedUri != null) {
                showToast("Saved to DCIM")
                refreshGallery()
            } else {
                showToast("Could not save photo", isError = true)
            }
        }
    }

    private fun startVideoRecording(hasAudioPermission: Boolean) {
        val state = _uiState.value
        hapticHeavy()
        val ok = cameraController.startVideoRecording(state.mode, state.settings, hasAudioPermission)
        if (!ok) {
            showToast("Unable to start video encoder", isError = true)
            return
        }
        _uiState.update { it.copy(isRecording = true, recordingElapsedSec = 0) }
        timerJob?.cancel()
        timerJob = viewModelScope.launch {
            while (true) {
                delay(1000L)
                _uiState.update { it.copy(recordingElapsedSec = it.recordingElapsedSec + 1) }
            }
        }
    }

    private fun stopVideoRecording() {
        timerJob?.cancel()
        timerJob = null
        hapticHeavy()
        _uiState.update { it.copy(isRecording = false, recordingElapsedSec = 0) }
        cameraController.stopVideoRecording { savedUri ->
            if (savedUri != null) {
                _uiState.update {
                    it.copy(
                        latestMediaUri = savedUri,
                        latestMediaIsVideo = true,
                    )
                }
                showToast("Video saved to DCIM")
                refreshGallery()
            } else {
                showToast("Video recording failed", isError = true)
            }
        }
    }

    // Settings sheet
    fun setSettingsSheetVisible(visible: Boolean) {
        _uiState.update { it.copy(showSettingsSheet = visible) }
    }

    fun updateSettings(transform: (CameraSettings) -> CameraSettings) {
        viewModelScope.launch { settingsRepo.update(transform) }
    }

    fun setColorGrade(grade: ColorGrade) = updateSettings { it.copy(colorGrade = grade) }
    fun setVideoResolution(res: VideoResolution) = updateSettings { it.copy(videoResolution = res) }

    // Gallery
    fun openGallery() {
        _uiState.update { it.copy(showGalleryScreen = true, activeGalleryIndex = if (it.galleryItems.isNotEmpty()) 0 else null) }
        refreshGallery()
    }

    fun closeGallery() {
        _uiState.update { it.copy(showGalleryScreen = false, activeGalleryIndex = null) }
    }

    fun selectGalleryItem(index: Int?) {
        _uiState.update { it.copy(activeGalleryIndex = index) }
    }

    fun refreshGallery() {
        viewModelScope.launch {
            _uiState.update { it.copy(isGalleryLoading = true) }
            val items = mediaStoreRepo.loadCaptures()
            val latest = items.firstOrNull()
            _uiState.update { state ->
                state.copy(
                    galleryItems = items,
                    isGalleryLoading = false,
                    latestMediaUri = latest?.uri,
                    latestMediaIsVideo = latest?.isVideo ?: false,
                    activeGalleryIndex = state.activeGalleryIndex?.coerceIn(0, (items.size - 1).coerceAtLeast(0))
                        ?.takeIf { items.isNotEmpty() },
                )
            }
        }
    }

    fun deleteGalleryItem(item: CapturedMediaItem) {
        viewModelScope.launch {
            val ok = mediaStoreRepo.deleteItem(item)
            if (ok) {
                showToast("Deleted")
                refreshGallery()
            }
        }
    }

    suspend fun loadExif(item: CapturedMediaItem): MediaExifDetails {
        return mediaStoreRepo.readExifDetails(item)
    }

    private fun pushRenderParams() {
        val s = _uiState.value
        cameraController.updateRenderParams(
            mode = s.mode,
            fStop = s.apertureFStop,
            lighting = s.portraitLighting,
            settings = s.settings,
            isFront = s.isFrontCamera,
            requestedZoom = s.zoomRatio,
            maxHardwareZoom = s.hardwareCaps.maxHardwareZoom,
        )
    }

    private fun pushProControls() {
        val s = _uiState.value
        cameraController.applyProControls(
            manualIso = s.manualIso,
            manualShutterNs = s.manualShutterNs,
            wbPreset = s.whiteBalancePreset,
            manualKelvin = s.manualKelvin,
            caps = s.hardwareCaps,
        )
    }

    private fun showToast(message: String, isError: Boolean = false) {
        toastJob?.cancel()
        _uiState.update {
            it.copy(
                toastMessage = if (isError) null else message,
                errorMessage = if (isError) message else null,
            )
        }
        toastJob = viewModelScope.launch {
            delay(2400L)
            _uiState.update { it.copy(toastMessage = null, errorMessage = null) }
        }
    }

    private fun hapticTick(light: Boolean = false) {
        val v = vibrator ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            v.vibrate(
                VibrationEffect.createPredefined(
                    if (light) VibrationEffect.EFFECT_TICK else VibrationEffect.EFFECT_CLICK,
                ),
            )
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            v.vibrate(VibrationEffect.createOneShot(10L, VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }

    private fun hapticHeavy() {
        val v = vibrator ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            v.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_HEAVY_CLICK))
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            v.vibrate(VibrationEffect.createOneShot(22L, VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }

    override fun onCleared() {
        horizonSensor.stop()
        timerJob?.cancel()
        cameraController.release()
        super.onCleared()
    }
}
