package com.nova.assistant.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.dp
import com.nova.assistant.ui.theme.NovaPalette

/**
 * Real-time waveform canvas driven strictly by normalized audio frame levels.
 * Renders a flat zero baseline when idle or silent (never fabricates fake motion).
 */
@Composable
fun WaveformVisualizer(
    samples: List<Float>,
    isActive: Boolean,
    isClipping: Boolean,
    modifier: Modifier = Modifier
) {
    val barBrush = if (isClipping) {
        Brush.verticalGradient(listOf(NovaPalette.StatusAlert, NovaPalette.StatusWarn))
    } else if (isActive) {
        Brush.verticalGradient(listOf(NovaPalette.Cyan, NovaPalette.ElectricBlue))
    } else {
        Brush.verticalGradient(listOf(NovaPalette.SurfaceBorder, NovaPalette.SurfaceBorder))
    }

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(128.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(NovaPalette.Background)
            .border(
                width = 1.dp,
                color = if (isActive) NovaPalette.Cyan.copy(alpha = 0.45f) else NovaPalette.SurfaceBorder,
                shape = RoundedCornerShape(14.dp)
            )
    ) {
        val centerY = size.height / 2f
        // Subtle center baseline.
        drawLine(
            color = NovaPalette.SurfaceBorder,
            start = Offset(0f, centerY),
            end = Offset(size.width, centerY),
            strokeWidth = 1.dp.toPx()
        )

        if (samples.isEmpty()) return@Canvas

        val count = samples.size
        val horizontalPadding = 12.dp.toPx()
        val usableWidth = (size.width - horizontalPadding * 2f).coerceAtLeast(1f)
        val slotWidth = usableWidth / count.toFloat()
        val barWidth = (slotWidth * 0.58f).coerceAtLeast(2f)
        val minHalfHeight = 1.5.dp.toPx()
        val maxHalfHeight = (size.height * 0.42f).coerceAtLeast(minHalfHeight)

        for (i in 0 until count) {
            val amplitude = samples[i].coerceIn(0f, 1f)
            val halfHeight = if (isActive) {
                (minHalfHeight + amplitude * (maxHalfHeight - minHalfHeight))
            } else {
                minHalfHeight
            }
            val left = horizontalPadding + i * slotWidth + (slotWidth - barWidth) / 2f
            drawRoundRect(
                brush = barBrush,
                topLeft = Offset(left, centerY - halfHeight),
                size = Size(barWidth, halfHeight * 2f),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
            )
        }
    }
}
