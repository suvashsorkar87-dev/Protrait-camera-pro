package com.example.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.model.FocusReticle
import com.example.ui.theme.FocusYellow
import com.example.ui.theme.LevelGreen
import com.example.ui.theme.ObsidianBlack
import com.example.ui.theme.ProAmber
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
fun RuleOfThirdsGrid(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.fillMaxSize()) {
        val lineColor = Color.White.copy(alpha = 0.24f)
        val stroke = 0.75.dp.toPx()
        val thirdW = size.width / 3f
        val thirdH = size.height / 3f

        drawLine(lineColor, Offset(thirdW, 0f), Offset(thirdW, size.height), stroke)
        drawLine(lineColor, Offset(thirdW * 2f, 0f), Offset(thirdW * 2f, size.height), stroke)
        drawLine(lineColor, Offset(0f, thirdH), Offset(size.width, thirdH), stroke)
        drawLine(lineColor, Offset(0f, thirdH * 2f), Offset(size.width, thirdH * 2f), stroke)
    }
}

@Composable
fun HorizonLevelIndicator(
    angleDeg: Float,
    isLevel: Boolean,
    modifier: Modifier = Modifier,
) {
    // Only appear softly when user is holding phone near horizontal/vertical alignment
    val showAlpha = if (kotlin.math.abs(angleDeg) < 18f) 1f else 0f
    if (showAlpha == 0f) return

    Canvas(modifier = modifier.fillMaxSize()) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val activeColor = if (isLevel) ProAmber else Color.White.copy(alpha = 0.72f)
        val centerTickColor = if (isLevel) LevelGreen else Color.White.copy(alpha = 0.48f)

        val outerLen = 58.dp.toPx()
        val gapLen = 14.dp.toPx()
        val stroke = if (isLevel) 2.dp.toPx() else 1.25.dp.toPx()

        // Fixed reference side ticks
        drawLine(
            color = centerTickColor,
            start = Offset(cx - outerLen - 16.dp.toPx(), cy),
            end = Offset(cx - outerLen - 4.dp.toPx(), cy),
            strokeWidth = 1.5.dp.toPx(),
            cap = StrokeCap.Round,
        )
        drawLine(
            color = centerTickColor,
            start = Offset(cx + outerLen + 4.dp.toPx(), cy),
            end = Offset(cx + outerLen + 16.dp.toPx(), cy),
            strokeWidth = 1.5.dp.toPx(),
            cap = StrokeCap.Round,
        )

        // Tilting horizon line
        val rad = Math.toRadians(angleDeg.toDouble())
        val dx = cos(rad).toFloat()
        val dy = sin(rad).toFloat()

        if (isLevel) {
            drawLine(
                color = activeColor,
                start = Offset(cx - outerLen, cy),
                end = Offset(cx + outerLen, cy),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
        } else {
            drawLine(
                color = activeColor,
                start = Offset(cx - dx * outerLen, cy - dy * outerLen),
                end = Offset(cx - dx * gapLen, cy - dy * gapLen),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
            drawLine(
                color = activeColor,
                start = Offset(cx + dx * gapLen, cy + dy * gapLen),
                end = Offset(cx + dx * outerLen, cy + dy * outerLen),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
        }
    }
}

@Composable
fun FocusReticleOverlay(
    reticle: FocusReticle,
    exposureEv: Float,
    minEv: Float,
    maxEv: Float,
    onExposureEvChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scale = remember(reticle.id) { Animatable(1.38f) }
    LaunchedEffect(reticle.id) {
        scale.animateTo(
            targetValue = 1.0f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMedium,
            ),
        )
    }

    val density = LocalDensity.current
    val boxSizeDp = 76.dp
    val boxPx = with(density) { boxSizeDp.toPx() }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val wPx = with(density) { maxWidth.toPx() }
        val hPx = with(density) { maxHeight.toPx() }
        val cx = (reticle.xFraction * wPx).coerceIn(boxPx / 2f, wPx - boxPx / 2f)
        val cy = (reticle.yFraction * hPx).coerceIn(boxPx / 2f, hPx - boxPx / 2f)

        val evNorm = if (maxEv > minEv) {
            ((exposureEv - minEv) / (maxEv - minEv)).coerceIn(0f, 1f)
        } else {
            0.5f
        }
        val sunOffsetY = (0.5f - evNorm) * 90f // pixels up/down relative to reticle center
        val showSliderOnLeft = cx > wPx * 0.72f

        Box(
            modifier = Modifier
                .offset {
                    IntOffset(
                        x = (cx - boxPx / 2f).roundToInt(),
                        y = (cy - boxPx / 2f).roundToInt(),
                    )
                }
                .size(boxSizeDp)
                .pointerInput(reticle.id) {
                    detectVerticalDragGestures { _, dragAmount ->
                        val deltaEv = -dragAmount / 120f * (maxEv - minEv)
                        onExposureEvChange((exposureEv + deltaEv).coerceIn(minEv, maxEv))
                    }
                },
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val s = scale.value
                val half = (size.minDimension / 2f) * s
                val left = size.width / 2f - half
                val top = size.height / 2f - half
                val dim = half * 2f

                // Outer focus reticle square
                drawRect(
                    color = FocusYellow,
                    topLeft = Offset(left, top),
                    size = androidx.compose.ui.geometry.Size(dim, dim),
                    style = Stroke(width = 1.4.dp.toPx()),
                )

                // Classic iPhone inner center ticks
                val tick = 5.dp.toPx()
                drawLine(FocusYellow, Offset(size.width / 2f, top), Offset(size.width / 2f, top + tick), 1.4.dp.toPx())
                drawLine(FocusYellow, Offset(size.width / 2f, top + dim), Offset(size.width / 2f, top + dim - tick), 1.4.dp.toPx())
                drawLine(FocusYellow, Offset(left, size.height / 2f), Offset(left + tick, size.height / 2f), 1.4.dp.toPx())
                drawLine(FocusYellow, Offset(left + dim, size.height / 2f), Offset(left + dim - tick, size.height / 2f), 1.4.dp.toPx())

                // Exposure track line
                val sliderX = if (showSliderOnLeft) left - 18.dp.toPx() else left + dim + 18.dp.toPx()
                val trackTop = size.height / 2f - 50.dp.toPx()
                val trackBot = size.height / 2f + 50.dp.toPx()
                drawLine(
                    color = FocusYellow.copy(alpha = 0.55f),
                    start = Offset(sliderX, trackTop),
                    end = Offset(sliderX, trackBot),
                    strokeWidth = 1.dp.toPx(),
                )
            }

            Icon(
                imageVector = Icons.Rounded.WbSunny,
                contentDescription = null,
                tint = FocusYellow,
                modifier = Modifier
                    .align(Alignment.Center)
                    .offset(
                        x = if (showSliderOnLeft) (-56).dp else 56.dp,
                        y = (sunOffsetY / density.density).dp,
                    )
                    .size(18.dp),
            )
        }
    }
}

@Composable
fun ShutterFlashOverlay(flashTick: Long, modifier: Modifier = Modifier) {
    val alpha = remember { Animatable(0f) }
    LaunchedEffect(flashTick) {
        if (flashTick > 0L) {
            alpha.snapTo(0.85f)
            alpha.animateTo(0f, tween(durationMillis = 150))
        }
    }
    if (alpha.value > 0.01f) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(ObsidianBlack.copy(alpha = alpha.value)),
        )
    }
}
