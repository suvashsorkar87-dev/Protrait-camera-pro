package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Contrast
import androidx.compose.material.icons.rounded.FilterBAndW
import androidx.compose.material.icons.rounded.Flare
import androidx.compose.material.icons.rounded.Highlight
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material.icons.rounded.WbTwilight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.ApertureStops
import com.example.model.CameraHardwareCaps
import com.example.model.CameraMode
import com.example.model.PortraitLighting
import com.example.model.ProParameter
import com.example.model.WhiteBalancePreset
import com.example.model.formatFStop
import com.example.model.formatShutterSpeed
import com.example.ui.theme.HairlineWhite
import com.example.ui.theme.MutedLabel
import com.example.ui.theme.ObsidianBlack
import com.example.ui.theme.PillSurface
import com.example.ui.theme.PillSurfaceActive
import com.example.ui.theme.ProAmber
import com.example.ui.theme.PureWhite
import com.example.ui.theme.RecordCrimson
import com.example.ui.theme.SoftWhite
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Optical depth-of-field f-stop slider (f/1.4 to f/16) with precision ruler ticks.
 * Works smoothly during live portrait preview AND while recording blurred video!
 */
@Composable
fun ApertureControlBar(
    fStop: Float,
    onFStopChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentIndex = ApertureStops.indexOfFirst { abs(it - fStop) < 0.05f }.coerceAtLeast(0)
    val latestOnChange by rememberUpdatedState(onFStopChange)
    val latestIdx by rememberUpdatedState(currentIndex)

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(ObsidianBlack.copy(alpha = 0.62f))
            .border(0.5.dp, HairlineWhite, RoundedCornerShape(18.dp))
            .padding(top = 8.dp, bottom = 10.dp, start = 16.dp, end = 16.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "DEPTH",
                style = MaterialTheme.typography.labelSmall,
                color = MutedLabel,
            )
            Text(
                text = formatFStop(fStop),
                style = MaterialTheme.typography.labelMedium.copy(
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                ),
                color = ProAmber,
                modifier = Modifier.testTag("aperture_value_text"),
            )
            Text(
                text = when {
                    fStop <= 2.0f -> "MAX BOKEH"
                    fStop <= 4.5f -> "DSLR"
                    fStop <= 9.0f -> "BALANCED"
                    else -> "SHARP BG"
                },
                style = MaterialTheme.typography.labelSmall,
                color = SoftWhite.copy(alpha = 0.7f),
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
                .testTag("aperture_slider")
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        val frac = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                        val idx = (frac * (ApertureStops.size - 1)).roundToInt()
                        latestOnChange(ApertureStops[idx])
                    }
                }
                .pointerInput(Unit) {
                    var accumPx = 0f
                    detectHorizontalDragGestures(
                        onDragStart = { accumPx = 0f },
                        onHorizontalDrag = { _, dragAmount ->
                            accumPx += dragAmount
                            val stepPx = (size.width / ApertureStops.size.toFloat()).coerceAtLeast(10f)
                            if (abs(accumPx) >= stepPx * 0.65f) {
                                val steps = (accumPx / stepPx).toInt()
                                if (steps != 0) {
                                    accumPx -= steps * stepPx
                                    // Swipe left increases f-stop, swipe right opens aperture (more blur)
                                    val nextIdx = (latestIdx + steps).coerceIn(0, ApertureStops.size - 1)
                                    latestOnChange(ApertureStops[nextIdx])
                                }
                            }
                        },
                    )
                },
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val count = ApertureStops.size
                val yBase = size.height * 0.78f
                val step = size.width / (count - 1).coerceAtLeast(1)

                for (i in 0 until count) {
                    val x = i * step
                    val isMajor = i == 0 || i == 6 || i == 12 || i == 15 || i == count - 1
                    val isSelected = i == currentIndex
                    val tickH = when {
                        isSelected -> size.height * 0.76f
                        isMajor -> size.height * 0.50f
                        else -> size.height * 0.30f
                    }
                    val color = when {
                        isSelected -> ProAmber
                        isMajor -> Color.White.copy(alpha = 0.85f)
                        else -> Color.White.copy(alpha = 0.35f)
                    }
                    drawLine(
                        color = color,
                        start = Offset(x, yBase),
                        end = Offset(x, yBase - tickH),
                        strokeWidth = if (isSelected) 2.5.dp.toPx() else 1.2.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            listOf("f/1.4", "f/2.8", "f/5.6", "f/8", "f/16").forEach { stop ->
                Text(
                    text = stop,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                    color = MutedLabel.copy(alpha = 0.7f),
                )
            }
        }
    }
}

@Composable
fun ZoomSelectorRow(
    zoomRatio: Float,
    onSelectPreset: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val presets = listOf(1.0f, 2.0f, 3.0f, 5.0f)
    val closestPreset = presets.minByOrNull { abs(it - zoomRatio) } ?: 1.0f

    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(ObsidianBlack.copy(alpha = 0.52f))
            .border(0.5.dp, HairlineWhite, CircleShape)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        presets.forEach { preset ->
            val isActive = abs(preset - closestPreset) < 0.05f
            val bgColor by animateColorAsState(
                targetValue = if (isActive) PillSurfaceActive else Color.Transparent,
                label = "zoom_bg",
            )
            val txtColor by animateColorAsState(
                targetValue = if (isActive) ProAmber else PureWhite,
                label = "zoom_txt",
            )
            val displayText = if (isActive) {
                val r = zoomRatio
                if (abs(r - r.roundToInt()) < 0.08f) "${r.roundToInt()}×" else "${"%.1f".format(r)}×"
            } else {
                "${preset.toInt()}"
            }

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .size(48.dp)
                    .clickable { onSelectPreset(preset) }
                    .testTag("zoom_${preset.toInt()}x_button"),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(if (isActive) 34.dp else 30.dp)
                        .clip(CircleShape)
                        .background(bgColor)
                        .then(
                            if (isActive) Modifier.border(0.8.dp, ProAmber.copy(alpha = 0.65f), CircleShape)
                            else Modifier,
                        ),
                ) {
                    Text(
                        text = displayText,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = if (isActive) 11.sp else 10.sp,
                            fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                        ),
                        color = txtColor,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
fun PortraitLightingStrip(
    selected: PortraitLighting,
    onSelect: (PortraitLighting) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PortraitLighting.entries.forEach { preset ->
            val active = preset == selected
            val icon = when (preset) {
                PortraitLighting.NATURAL -> Icons.Rounded.WbSunny
                PortraitLighting.STUDIO -> Icons.Rounded.Flare
                PortraitLighting.CONTOUR -> Icons.Rounded.Contrast
                PortraitLighting.STAGE -> Icons.Rounded.Highlight
                PortraitLighting.STAGE_MONO -> Icons.Rounded.FilterBAndW
                PortraitLighting.HIGH_KEY_MONO -> Icons.Rounded.WbTwilight
            }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onSelect(preset) }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
                    .testTag("lighting_${preset.name.lowercase()}"),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(if (active) ProAmber else PillSurface)
                        .border(0.6.dp, if (active) ProAmber else HairlineWhite, CircleShape),
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = preset.label,
                        tint = if (active) ObsidianBlack else SoftWhite,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = preset.shortLabel,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp),
                    color = if (active) ProAmber else MutedLabel,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
fun ProControlsPanel(
    activeParam: ProParameter?,
    manualIso: Int?,
    manualShutterNs: Long?,
    wbPreset: WhiteBalancePreset,
    manualKelvin: Int,
    exposureEv: Float,
    caps: CameraHardwareCaps,
    onSelectParam: (ProParameter?) -> Unit,
    onIsoChange: (Int?) -> Unit,
    onShutterChange: (Long?) -> Unit,
    onWbChange: (WhiteBalancePreset, Int) -> Unit,
    onEvChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(ObsidianBlack.copy(alpha = 0.72f))
            .border(0.5.dp, HairlineWhite, RoundedCornerShape(18.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        // Active parameter selector pills
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            ProParamChip(
                label = "ISO",
                value = manualIso?.toString() ?: "AUTO",
                active = activeParam == ProParameter.ISO,
                isManual = manualIso != null,
                onClick = { onSelectParam(ProParameter.ISO) },
                tag = "pro_param_iso",
            )
            ProParamChip(
                label = "SS",
                value = formatShutterSpeed(manualShutterNs),
                active = activeParam == ProParameter.SHUTTER,
                isManual = manualShutterNs != null,
                onClick = { onSelectParam(ProParameter.SHUTTER) },
                tag = "pro_param_shutter",
            )
            ProParamChip(
                label = "WB",
                value = if (wbPreset == WhiteBalancePreset.MANUAL) "${manualKelvin}K" else wbPreset.label,
                active = activeParam == ProParameter.WB,
                isManual = wbPreset != WhiteBalancePreset.AUTO,
                onClick = { onSelectParam(ProParameter.WB) },
                tag = "pro_param_wb",
            )
            ProParamChip(
                label = "EV",
                value = "%+.1f".format(exposureEv),
                active = activeParam == ProParameter.EV,
                isManual = abs(exposureEv) > 0.05f,
                onClick = { onSelectParam(ProParameter.EV) },
                tag = "pro_param_ev",
            )
        }

        when (activeParam) {
            ProParameter.ISO -> {
                val isoStops = listOf(null, 50, 100, 160, 200, 320, 400, 640, 800, 1250, 1600, 2500, 3200)
                    .filter { it == null || it in caps.minIso..caps.maxIso }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(top = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    isoStops.forEach { stop ->
                        val selected = stop == manualIso
                        ValuePill(
                            text = stop?.toString() ?: "AUTO",
                            selected = selected,
                            onClick = { onIsoChange(stop) },
                        )
                    }
                }
            }
            ProParameter.SHUTTER -> {
                val shutterStops = listOf(
                    null,
                    250_000L,    // 1/4000
                    500_000L,    // 1/2000
                    1_000_000L,  // 1/1000
                    2_000_000L,  // 1/500
                    4_000_000L,  // 1/250
                    8_000_000L,  // 1/125
                    16_666_666L, // 1/60
                    33_333_333L, // 1/30
                    66_666_666L, // 1/15
                    125_000_000L,// 1/8
                    250_000_000L,// 1/4
                ).filter { it == null || it in caps.minExposureNs..caps.maxExposureNs }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(top = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    shutterStops.forEach { ns ->
                        ValuePill(
                            text = formatShutterSpeed(ns),
                            selected = ns == manualShutterNs,
                            onClick = { onShutterChange(ns) },
                        )
                    }
                }
            }
            ProParameter.WB -> {
                Column(modifier = Modifier.padding(top = 6.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        WhiteBalancePreset.entries.forEach { preset ->
                            ValuePill(
                                text = if (preset == WhiteBalancePreset.MANUAL) "TEMP" else preset.label,
                                selected = preset == wbPreset,
                                onClick = {
                                    val k = if (preset.kelvin > 0) preset.kelvin else manualKelvin
                                    onWbChange(preset, k)
                                },
                            )
                        }
                    }
                    if (wbPreset == WhiteBalancePreset.MANUAL) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp),
                        ) {
                            Text("2800K", style = MaterialTheme.typography.labelSmall, color = MutedLabel)
                            Slider(
                                value = manualKelvin.toFloat(),
                                onValueChange = { onWbChange(WhiteBalancePreset.MANUAL, it.roundToInt()) },
                                valueRange = 2800f..8500f,
                                colors = SliderDefaults.colors(
                                    thumbColor = ProAmber,
                                    activeTrackColor = ProAmber,
                                    inactiveTrackColor = HairlineWhite,
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = 8.dp),
                            )
                            Text("8500K", style = MaterialTheme.typography.labelSmall, color = MutedLabel)
                        }
                    }
                }
            }
            ProParameter.EV -> {
                val maxEv = (caps.maxEvIndex * caps.evStep).coerceAtLeast(2.0f)
                val minEv = (caps.minEvIndex * caps.evStep).coerceAtMost(-2.0f)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp, start = 4.dp, end = 4.dp),
                ) {
                    Text("%+.0f".format(minEv), style = MaterialTheme.typography.labelSmall, color = MutedLabel)
                    Slider(
                        value = exposureEv,
                        onValueChange = onEvChange,
                        valueRange = minEv..maxEv,
                        colors = SliderDefaults.colors(
                            thumbColor = ProAmber,
                            activeTrackColor = ProAmber,
                            inactiveTrackColor = HairlineWhite,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 8.dp),
                    )
                    Text("%+.0f".format(maxEv), style = MaterialTheme.typography.labelSmall, color = MutedLabel)
                }
            }
            null -> Unit
        }
    }
}

@Composable
private fun ProParamChip(
    label: String,
    value: String,
    active: Boolean,
    isManual: Boolean,
    onClick: () -> Unit,
    tag: String,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(10.dp))
            .background(if (active) ProAmber.copy(alpha = 0.18f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .testTag(tag),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
            color = if (active || isManual) ProAmber else MutedLabel,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium.copy(
                fontSize = 12.sp,
                fontWeight = if (isManual || active) FontWeight.Bold else FontWeight.Medium,
            ),
            color = if (active || isManual) PureWhite else SoftWhite,
        )
    }
}

@Composable
private fun ValuePill(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) ProAmber else PillSurface)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
            color = if (selected) ObsidianBlack else PureWhite,
            maxLines = 1,
        )
    }
}

@Composable
fun ModeSelectorStrip(
    selectedMode: CameraMode,
    enabled: Boolean,
    onSelectMode: (CameraMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CameraMode.entries.forEach { mode ->
            val active = mode == selectedMode
            val txtColor by animateColorAsState(
                targetValue = if (active) ProAmber else SoftWhite.copy(alpha = 0.72f),
                label = "mode_txt",
            )
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .clickable(enabled = enabled) { onSelectMode(mode) }
                    .padding(horizontal = 10.dp, vertical = 6.dp)
                    .testTag("mode_${mode.name.lowercase()}"),
            ) {
                Text(
                    text = mode.label,
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontSize = 12.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        letterSpacing = 1.2.sp,
                    ),
                    color = txtColor,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                )
                Spacer(modifier = Modifier.height(3.dp))
                Box(
                    modifier = Modifier
                        .size(4.dp)
                        .clip(CircleShape)
                        .background(if (active) ProAmber else Color.Transparent),
                )
            }
        }
    }
}

/**
 * Iconic iPhone Pro Shutter Button with smooth morph between Photo white disc
 * and Video/Cinematic crimson circle -> rounded square while recording.
 */
@Composable
fun ProShutterButton(
    isVideoMode: Boolean,
    isRecording: Boolean,
    isCapturing: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scale by animateFloatAsState(
        targetValue = if (isCapturing) 0.88f else 1.0f,
        animationSpec = spring(stiffness = Spring.StiffnessHigh),
        label = "shutter_scale",
    )
    val innerSize by animateDpAsState(
        targetValue = when {
            isRecording -> 30.dp
            else -> 60.dp
        },
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "shutter_inner_size",
    )
    val innerCorner by animateDpAsState(
        targetValue = if (isRecording) 8.dp else 30.dp,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "shutter_inner_corner",
    )
    val innerColor by animateColorAsState(
        targetValue = when {
            isRecording || isVideoMode -> RecordCrimson
            else -> PureWhite
        },
        label = "shutter_color",
    )

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(76.dp)
            .scale(scale)
            .clip(CircleShape)
            .border(3.5.dp, PureWhite, CircleShape)
            .clickable(onClick = onClick)
            .testTag("shutter_button"),
    ) {
        Box(
            modifier = Modifier
                .size(innerSize)
                .clip(RoundedCornerShape(innerCorner))
                .background(innerColor),
        )
    }
}
