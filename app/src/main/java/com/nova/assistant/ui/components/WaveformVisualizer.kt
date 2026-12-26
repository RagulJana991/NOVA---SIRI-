package com.nova.assistant.ui.components

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.nova.assistant.speech.audio.WaveformState
import com.nova.assistant.ui.theme.NovaPalette

/**
 * Draw-phase-optimized waveform visualizer driven strictly by real bounded PCM samples.
 *
 * - Reads [waveformProvider] inside the draw phase to avoid recomposition at 15 FPS.
 * - Caches vertical gradients and geometry inside [drawWithCache].
 * - Draws rounded vertical strokes via drawLine (cheaper than 64 drawRoundRect calls).
 * - Renders a flat zero baseline when idle or frozen (never fabricates fake motion).
 */
@Composable
fun WaveformVisualizer(
    waveformProvider: () -> WaveformState,
    modifier: Modifier = Modifier
) {
    Spacer(
        modifier = modifier
            .fillMaxWidth()
            .height(128.dp)
            .drawWithCache {
                val cornerRadius = CornerRadius(14.dp.toPx(), 14.dp.toPx())
                val borderStroke = Stroke(width = 1.dp.toPx())
                val baselineStrokeWidth = 1.dp.toPx()
                val centerY = size.height / 2f
                val horizontalPadding = 12.dp.toPx()
                val usableWidth = (size.width - horizontalPadding * 2f).coerceAtLeast(1f)
                val minHalfHeight = 1.5.dp.toPx()
                val maxHalfHeight = (size.height * 0.42f).coerceAtLeast(minHalfHeight)

                val activeBrush = Brush.verticalGradient(
                    colors = listOf(NovaPalette.Cyan, NovaPalette.ElectricBlue)
                )
                val clippingBrush = Brush.verticalGradient(
                    colors = listOf(NovaPalette.StatusAlert, NovaPalette.StatusWarn)
                )
                val idleBrush = Brush.verticalGradient(
                    colors = listOf(NovaPalette.SurfaceBorder, NovaPalette.SurfaceBorder)
                )
                val activeBorderColor = NovaPalette.Cyan.copy(alpha = 0.45f)

                onDrawBehind {
                    val state = waveformProvider()
                    val isActive = state.isActive
                    val isClipping = state.isClipping

                    // Background & border (no clip() modifier pass needed).
                    drawRoundRect(
                        color = NovaPalette.Background,
                        cornerRadius = cornerRadius
                    )
                    drawRoundRect(
                        color = if (isActive) activeBorderColor else NovaPalette.SurfaceBorder,
                        cornerRadius = cornerRadius,
                        style = borderStroke
                    )

                    // Center baseline.
                    drawLine(
                        color = NovaPalette.SurfaceBorder,
                        start = Offset(0f, centerY),
                        end = Offset(size.width, centerY),
                        strokeWidth = baselineStrokeWidth
                    )

                    val samples = state.samples
                    val count = samples.size
                    if (count == 0) return@onDrawBehind

                    val slotWidth = usableWidth / count.toFloat()
                    val barWidth = (slotWidth * 0.58f).coerceAtLeast(2f)
                    val brush = when {
                        isClipping -> clippingBrush
                        isActive -> activeBrush
                        else -> idleBrush
                    }

                    for (i in 0 until count) {
                        val amp = if (isActive) samples[i].coerceIn(0f, 1f) else 0f
                        val halfHeight = minHalfHeight + amp * (maxHalfHeight - minHalfHeight)
                        val x = horizontalPadding + i * slotWidth + slotWidth / 2f
                        drawLine(
                            brush = brush,
                            start = Offset(x, centerY - halfHeight),
                            end = Offset(x, centerY + halfHeight),
                            strokeWidth = barWidth,
                            cap = StrokeCap.Round
                        )
                    }
                }
            }
    )
}
