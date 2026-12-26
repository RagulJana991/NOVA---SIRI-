package com.nova.assistant.ui.components

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.nova.assistant.speech.audio.WaveformState
import com.nova.assistant.ui.theme.NovaPalette

/**
 * Hardware-isolated, draw-phase waveform visualizer driven strictly by real PCM samples.
 *
 * Phase 1B.2 optimizations:
 * - Isolated in a dedicated [graphicsLayer] RenderNode so 10 FPS redraws avoid
 *   invalidating parent cards, borders, or screen background.
 * - Reads [waveformProvider] strictly inside the draw phase (zero recomposition).
 * - Uses flat solid colors and axis-aligned [drawRect] primitives inside [drawWithCache]
 *   instead of gradient shaders and 64 StrokeCap.Round line tessellations on Skia Vulkan.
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
            .graphicsLayer { }
            .drawWithCache {
                val borderStroke = Stroke(width = 1.dp.toPx())
                val baselineStrokeWidth = 1.dp.toPx()
                val centerY = size.height / 2f
                val horizontalPadding = 12.dp.toPx()
                val usableWidth = (size.width - horizontalPadding * 2f).coerceAtLeast(1f)
                val minHalfHeight = 1.5.dp.toPx()
                val maxHalfHeight = (size.height * 0.42f).coerceAtLeast(minHalfHeight)
                val activeBorderColor = NovaPalette.Cyan.copy(alpha = 0.45f)

                onDrawBehind {
                    val state = waveformProvider()
                    val isActive = state.isActive
                    val isClipping = state.isClipping

                    // Flat background & border (no clip/rounded-layer allocation).
                    drawRect(color = NovaPalette.Background)
                    drawRect(
                        color = if (isActive) activeBorderColor else NovaPalette.SurfaceBorder,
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
                    val barWidth = (slotWidth * 0.60f).coerceAtLeast(2f)
                    val barOffset = (slotWidth - barWidth) / 2f
                    val barColor = when {
                        isClipping -> NovaPalette.StatusAlert
                        isActive -> NovaPalette.Cyan
                        else -> NovaPalette.SurfaceBorder
                    }

                    for (i in 0 until count) {
                        val amp = if (isActive) samples[i].coerceIn(0f, 1f) else 0f
                        val halfHeight = minHalfHeight + amp * (maxHalfHeight - minHalfHeight)
                        val left = horizontalPadding + i * slotWidth + barOffset
                        drawRect(
                            color = barColor,
                            topLeft = Offset(left, centerY - halfHeight),
                            size = Size(barWidth, halfHeight * 2f)
                        )
                    }
                }
            }
    )
}
