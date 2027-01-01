package com.example.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
import android.net.Uri
import android.provider.Settings
import android.view.TextureView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.FlashAuto
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.FlashlightOn
import androidx.compose.material.icons.rounded.NightlightRound
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.example.R
import com.example.model.CameraMode
import com.example.model.CameraUiState
import com.example.model.FlashMode
import com.example.model.formatDuration
import com.example.model.formatFStop
import com.example.ui.components.ApertureControlBar
import com.example.ui.components.FocusReticleOverlay
import com.example.ui.components.HorizonLevelIndicator
import com.example.ui.components.ModeSelectorStrip
import com.example.ui.components.PortraitLightingStrip
import com.example.ui.components.ProControlsPanel
import com.example.ui.components.ProShutterButton
import com.example.ui.components.RuleOfThirdsGrid
import com.example.ui.components.ShutterFlashOverlay
import com.example.ui.components.ZoomSelectorRow
import com.example.ui.theme.HairlineWhite
import com.example.ui.theme.MutedLabel
import com.example.ui.theme.ObsidianBlack
import com.example.ui.theme.PanelDark
import com.example.ui.theme.PillSurface
import com.example.ui.theme.ProAmber
import com.example.ui.theme.PureWhite
import com.example.ui.theme.RecordCrimson

@Composable
fun CameraScreen(viewModel: CameraViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    var hasAudioPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }

    val permissionsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        hasCameraPermission = grants[Manifest.permission.CAMERA] == true
        hasAudioPermission = grants[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    hasCameraPermission = ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.CAMERA,
                    ) == PackageManager.PERMISSION_GRANTED
                    hasAudioPermission = ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.RECORD_AUDIO,
                    ) == PackageManager.PERMISSION_GRANTED
                    viewModel.onResumeSensor()
                }
                Lifecycle.Event.ON_PAUSE -> viewModel.onPauseSensor()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    if (state.showGalleryScreen) {
        GalleryScreen(
            items = state.galleryItems,
            activeIndex = state.activeGalleryIndex,
            onSelectIndex = viewModel::selectGalleryItem,
            onDeleteItem = viewModel::deleteGalleryItem,
            onLoadExif = viewModel::loadExif,
            onClose = viewModel::closeGallery,
        )
        return
    }

    if (!hasCameraPermission) {
        CameraPermissionScreen(
            onRequestPermission = {
                permissionsLauncher.launch(
                    arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO),
                )
            },
            onOpenSettings = {
                val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.fromParts("package", context.packageName, null)
                }
                runCatching { context.startActivity(intent) }
            },
        )
        return
    }

    CameraWorkspace(
        state = state,
        hasAudioPermission = hasAudioPermission,
        viewModel = viewModel,
        onRequestAudio = {
            permissionsLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
        },
    )

    if (state.showSettingsSheet) {
        SettingsBottomSheet(
            settings = state.settings,
            onDismiss = { viewModel.setSettingsSheetVisible(false) },
            onUpdate = viewModel::updateSettings,
            onColorGrade = viewModel::setColorGrade,
            onVideoResolution = viewModel::setVideoResolution,
        )
    }
}

@Composable
private fun CameraWorkspace(
    state: CameraUiState,
    hasAudioPermission: Boolean,
    viewModel: CameraViewModel,
    onRequestAudio: () -> Unit,
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    var cameraFlipAngle by remember { mutableFloatStateOf(0f) }
    val animatedFlip by animateFloatAsState(
        targetValue = cameraFlipAngle,
        animationSpec = spring(stiffness = 280f, dampingRatio = 0.72f),
        label = "camera_flip_rotation",
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBlack)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        // ── Top Telemetry Bar ──
        TopControlBar(
            state = state,
            onCycleFlash = viewModel::cycleFlash,
            onToggleAperture = viewModel::toggleApertureSlider,
            onToggleHdr = viewModel::toggleSmartHdrQuick,
            onOpenSettings = { viewModel.setSettingsSheetVisible(true) },
        )

        // ── Live Viewfinder Area ──
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentAlignment = Alignment.Center,
        ) {
            val aspectModifier = if (state.mode.isVideo) {
                Modifier.fillMaxSize()
            } else {
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(3f / 4f)
            }

            Box(
                modifier = aspectModifier
                    .clip(RoundedCornerShape(if (state.mode.isVideo) 0.dp else 14.dp))
                    .background(ObsidianBlack)
                    .pointerInput(state.hardwareCaps.maxHardwareZoom) {
                        detectTransformGestures { _, _, zoom, _ ->
                            if (kotlin.math.abs(zoom - 1f) > 0.008f) {
                                viewModel.setZoom(state.zoomRatio * zoom)
                            }
                        }
                    }
                    .pointerInput(Unit) {
                        detectTapGestures { offset ->
                            val x = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                            val y = (offset.y / size.height.toFloat()).coerceIn(0f, 1f)
                            viewModel.onTapFocus(x, y)
                        }
                    },
            ) {
                // Live OpenGL ES Blurred Preview TextureView
                AndroidView(
                    factory = { ctx ->
                        TextureView(ctx).apply {
                            isOpaque = true
                            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                override fun onSurfaceTextureAvailable(
                                    surface: SurfaceTexture,
                                    width: Int,
                                    height: Int,
                                ) {
                                    viewModel.attachPreview(lifecycleOwner, surface, width, height)
                                }

                                override fun onSurfaceTextureSizeChanged(
                                    surface: SurfaceTexture,
                                    width: Int,
                                    height: Int,
                                ) {
                                    viewModel.onPreviewSizeChanged(width, height)
                                }

                                override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                                    viewModel.onPreviewSurfaceDestroyed()
                                    return true
                                }

                                override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
                            }
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )

                // Grid Overlay
                if (state.settings.showGrid) {
                    RuleOfThirdsGrid()
                }

                // Gyro Horizon Level Overlay
                if (state.settings.showLevel) {
                    HorizonLevelIndicator(
                        angleDeg = state.levelAngleDeg,
                        isLevel = state.isLevel,
                    )
                }

                // Tap-to-Focus Reticle + Exposure Sun Slider
                state.focusReticle?.let { reticle ->
                    val minEv = (state.hardwareCaps.minEvIndex * state.hardwareCaps.evStep).coerceAtMost(-2.0f)
                    val maxEv = (state.hardwareCaps.maxEvIndex * state.hardwareCaps.evStep).coerceAtLeast(2.0f)
                    FocusReticleOverlay(
                        reticle = reticle,
                        exposureEv = state.exposureEv,
                        minEv = minEv,
                        maxEv = maxEv,
                        onExposureEvChange = viewModel::setExposureEv,
                    )
                }

                // Instant Shutter Pulse
                ShutterFlashOverlay(flashTick = state.shutterFlashTick)

                // Live Subject Detection / Mode Status Badge
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 12.dp),
                ) {
                    if (state.mode.usesBokeh && state.subjectDetected) {
                        StatusBadge(
                            text = stringResource(R.string.subject_detected),
                            tint = ProAmber,
                            darkText = true,
                        )
                    }
                    if (state.mode == CameraMode.NIGHT) {
                        StatusBadge(
                            text = stringResource(R.string.night_label),
                            tint = ProAmber,
                            darkText = true,
                        )
                    }
                    if (state.mode == CameraMode.CINEMATIC) {
                        StatusBadge(
                            text = "BOKEH ${formatFStop(state.apertureFStop)}",
                            tint = ObsidianBlack.copy(alpha = 0.7f),
                            textColor = ProAmber,
                        )
                    }
                }

                // Floating Toast / Error Banner
                androidx.compose.animation.AnimatedVisibility(
                    visible = state.toastMessage != null || state.errorMessage != null,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 48.dp),
                ) {
                    val isErr = state.errorMessage != null
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (isErr) RecordCrimson.copy(alpha = 0.9f) else ObsidianBlack.copy(alpha = 0.82f))
                            .border(0.5.dp, HairlineWhite, RoundedCornerShape(14.dp))
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                    ) {
                        Text(
                            text = state.errorMessage ?: state.toastMessage.orEmpty(),
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                            color = PureWhite,
                        )
                    }
                }

                // Capturing Processing Indicator
                if (state.isCapturing) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 12.dp)
                            .clip(CircleShape)
                            .background(ObsidianBlack.copy(alpha = 0.72f))
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CircularProgressIndicator(
                                color = ProAmber,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = "Processing...",
                                style = MaterialTheme.typography.labelSmall,
                                color = PureWhite,
                            )
                        }
                    }
                }

                // Floating Bottom Controls inside Viewfinder
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(bottom = 12.dp),
                ) {
                    // Live Portrait Lighting Carousel
                    AnimatedVisibility(
                        visible = state.mode == CameraMode.PORTRAIT && !state.isRecording,
                    ) {
                        PortraitLightingStrip(
                            selected = state.portraitLighting,
                            onSelect = viewModel::setPortraitLighting,
                        )
                    }

                    // Live Aperture f-stop Slider (works in preview AND during Cinematic video recording!)
                    AnimatedVisibility(
                        visible = state.mode.usesBokeh && state.showApertureSlider,
                    ) {
                        ApertureControlBar(
                            fStop = state.apertureFStop,
                            onFStopChange = viewModel::setApertureFStop,
                        )
                    }

                    // Pro Mode Manual ISO / Shutter / WB / EV Controls
                    AnimatedVisibility(
                        visible = state.mode == CameraMode.PRO,
                    ) {
                        ProControlsPanel(
                            activeParam = state.activeProParam,
                            manualIso = state.manualIso,
                            manualShutterNs = state.manualShutterNs,
                            wbPreset = state.whiteBalancePreset,
                            manualKelvin = state.manualKelvin,
                            exposureEv = state.exposureEv,
                            caps = state.hardwareCaps,
                            onSelectParam = viewModel::selectProParameter,
                            onIsoChange = viewModel::setManualIso,
                            onShutterChange = viewModel::setManualShutter,
                            onWbChange = viewModel::setWhiteBalance,
                            onEvChange = viewModel::setExposureEv,
                        )
                    }

                    // Optical/Digital Zoom Pills (1x, 2x, 3x, 5x)
                    ZoomSelectorRow(
                        zoomRatio = state.zoomRatio,
                        onSelectPreset = viewModel::tapZoomPreset,
                    )
                }
            }
        }

        // ── Mode Selector Wheel ──
        Spacer(modifier = Modifier.height(6.dp))
        ModeSelectorStrip(
            selectedMode = state.mode,
            enabled = !state.isRecording,
            onSelectMode = viewModel::selectMode,
        )

        // ── Bottom Shutter Dock ──
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 32.dp, vertical = 14.dp),
        ) {
            // Left: Live Gallery Preview Thumbnail
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(54.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(PanelDark)
                    .border(1.dp, HairlineWhite, RoundedCornerShape(12.dp))
                    .clickable(enabled = !state.isRecording) { viewModel.openGallery() }
                    .testTag("gallery_thumbnail_button"),
            ) {
                if (state.latestMediaUri != null) {
                    AsyncImage(
                        model = state.latestMediaUri,
                        contentDescription = stringResource(R.string.cd_gallery_preview),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    if (state.latestMediaIsVideo) {
                        Icon(
                            imageVector = Icons.Rounded.Videocam,
                            contentDescription = null,
                            tint = PureWhite,
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(3.dp)
                                .size(14.dp),
                        )
                    }
                } else {
                    Icon(
                        imageVector = Icons.Rounded.PhotoLibrary,
                        contentDescription = stringResource(R.string.cd_gallery_preview),
                        tint = MutedLabel,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }

            // Center: Large Iconic iPhone Pro Shutter Button
            ProShutterButton(
                isVideoMode = state.mode.isVideo,
                isRecording = state.isRecording,
                isCapturing = state.isCapturing,
                onClick = {
                    if (state.mode.isVideo && !state.isRecording && !hasAudioPermission && state.settings.recordAudio) {
                        onRequestAudio()
                    }
                    viewModel.onShutterPressed(hasAudioPermission)
                },
            )

            // Right: Front/Rear Camera Switch
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(54.dp)
                    .clip(CircleShape)
                    .background(PillSurface)
                    .border(0.6.dp, HairlineWhite, CircleShape)
                    .clickable(enabled = !state.isRecording) {
                        cameraFlipAngle += 180f
                        viewModel.switchCamera()
                    }
                    .testTag("switch_camera_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Cameraswitch,
                    contentDescription = stringResource(R.string.cd_switch_camera),
                    tint = PureWhite,
                    modifier = Modifier
                        .size(26.dp)
                        .rotate(animatedFlip),
                )
            }
        }
    }
}

@Composable
private fun TopControlBar(
    state: CameraUiState,
    onCycleFlash: () -> Unit,
    onToggleAperture: () -> Unit,
    onToggleHdr: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier
            .fillMaxWidth()
            .height(54.dp)
            .padding(horizontal = 12.dp),
    ) {
        // Flash Control
        val flashIcon = when (state.flashMode) {
            FlashMode.OFF -> Icons.Rounded.FlashOff
            FlashMode.AUTO -> Icons.Rounded.FlashAuto
            FlashMode.ON -> Icons.Rounded.FlashOn
            FlashMode.TORCH -> Icons.Rounded.FlashlightOn
        }
        val flashTint = if (state.flashMode == FlashMode.OFF) PureWhite else ProAmber
        IconButton(
            onClick = onCycleFlash,
            enabled = !state.isFrontCamera && state.hardwareCaps.hasFlash,
            modifier = Modifier.testTag("flash_button"),
        ) {
            Icon(
                imageVector = flashIcon,
                contentDescription = stringResource(R.string.cd_flash_control),
                tint = if (!state.isFrontCamera && state.hardwareCaps.hasFlash) flashTint else MutedLabel.copy(alpha = 0.35f),
                modifier = Modifier.size(22.dp),
            )
        }

        // Center Status: Live Red Recording Timer OR Compact Telemetry Chips
        if (state.isRecording) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(RecordCrimson)
                    .padding(horizontal = 12.dp, vertical = 5.dp)
                    .testTag("recording_timer_badge"),
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(PureWhite),
                )
                Text(
                    text = formatDuration(state.recordingElapsedSec),
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    color = PureWhite,
                )
            }
        } else {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                // HDR Toggle Chip
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (state.settings.smartHdrEnabled) ProAmber.copy(alpha = 0.18f) else PillSurface)
                        .border(
                            0.6.dp,
                            if (state.settings.smartHdrEnabled) ProAmber else HairlineWhite,
                            RoundedCornerShape(8.dp),
                        )
                        .clickable(onClick = onToggleHdr)
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                        .testTag("hdr_toggle_chip"),
                ) {
                    Text(
                        text = "HDR",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = if (state.settings.smartHdrEnabled) ProAmber else MutedLabel,
                    )
                }

                // Live FPS Chip
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(PillSurface)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = if (state.mode.isVideo) "${state.settings.videoResolution.height}P • ${state.actualFps}" else "${state.actualFps} FPS",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = PureWhite,
                    )
                }
            }
        }

        // Right Controls: Aperture toggle (in Portrait/Cinematic) + Settings Gear
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (state.mode.usesBokeh) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clickable(onClick = onToggleAperture)
                        .testTag("aperture_toggle_button"),
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(if (state.showApertureSlider) ProAmber else PillSurface)
                            .border(0.6.dp, if (state.showApertureSlider) ProAmber else HairlineWhite, CircleShape)
                            .padding(horizontal = 8.dp, vertical = 5.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.BlurOn,
                                contentDescription = stringResource(R.string.cd_aperture_toggle),
                                tint = if (state.showApertureSlider) ObsidianBlack else PureWhite,
                                modifier = Modifier.size(13.dp),
                            )
                            Text(
                                text = formatFStop(state.apertureFStop),
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                ),
                                color = if (state.showApertureSlider) ObsidianBlack else PureWhite,
                            )
                        }
                    }
                }
            } else if (state.mode == CameraMode.NIGHT) {
                Icon(
                    imageVector = Icons.Rounded.NightlightRound,
                    contentDescription = null,
                    tint = ProAmber,
                    modifier = Modifier
                        .padding(horizontal = 8.dp)
                        .size(20.dp),
                )
            }

            IconButton(
                onClick = onOpenSettings,
                enabled = !state.isRecording,
                modifier = Modifier.testTag("settings_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Settings,
                    contentDescription = stringResource(R.string.cd_settings),
                    tint = PureWhite,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}

@Composable
private fun StatusBadge(
    text: String,
    tint: Color,
    darkText: Boolean = false,
    textColor: Color? = null,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(tint)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp,
            ),
            color = textColor ?: if (darkText) ObsidianBlack else PureWhite,
        )
    }
}

@Composable
private fun CameraPermissionScreen(
    onRequestPermission: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBlack)
            .padding(32.dp),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(88.dp)
                    .clip(CircleShape)
                    .background(PanelDark)
                    .border(1.dp, ProAmber.copy(alpha = 0.55f), CircleShape),
            ) {
                Icon(
                    imageVector = Icons.Rounded.PhotoCamera,
                    contentDescription = null,
                    tint = ProAmber,
                    modifier = Modifier.size(40.dp),
                )
            }
            Text(
                text = stringResource(R.string.permission_camera_title),
                style = MaterialTheme.typography.displaySmall,
                color = PureWhite,
                textAlign = TextAlign.Center,
            )
            Text(
                text = stringResource(R.string.permission_camera_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MutedLabel,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(6.dp))
            Button(
                onClick = onRequestPermission,
                colors = ButtonDefaults.buttonColors(containerColor = ProAmber, contentColor = ObsidianBlack),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("grant_camera_permission_button"),
            ) {
                Text(
                    text = stringResource(R.string.permission_allow),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                )
            }
            OutlinedButton(
                onClick = onOpenSettings,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
            ) {
                Text(
                    text = stringResource(R.string.permission_settings),
                    color = PureWhite,
                )
            }
        }
    }
}
