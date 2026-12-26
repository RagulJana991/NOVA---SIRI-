package com.nova.assistant.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.dp
import com.nova.assistant.ui.theme.NovaPalette
import kotlin.math.roundToInt

/**
 * Draw-phase progress meter: avoids layout/measure invalidation on value updates
 * and caches gradient brushes inside [drawWithCache].
 */
@Composable
fun UsageMeter(
    label: String,
    fractionUsed: Float?,
    modifier: Modifier = Modifier,
    isWarning: Boolean = false
) {
    UsageMeterBarWithHeader(
        label = label,
        rightText = if (fractionUsed != null) "${(fractionUsed * 100f).roundToInt()}% used" else "Unavailable",
        fractionProvider = { fractionUsed ?: 0f },
        hasValue = fractionUsed != null,
        isWarningProvider = { isWarning },
        modifier = modifier
    )
}

/**
 * Deferred draw-phase meter bar for high-frequency audio levels (10 FPS).
 * Bar updates occur purely in the draw phase without triggering layout passes.
 */
@Composable
fun DeferredLevelMeterBar(
    fractionProvider: () -> Float,
    isWarningProvider: () -> Boolean,
    modifier: Modifier = Modifier
) {
    Spacer(
        modifier = modifier
            .fillMaxWidth()
            .height(8.dp)
            .drawWithCache {
                val radius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                val normalBrush = Brush.horizontalGradient(
                    colors = listOf(NovaPalette.ElectricBlue, NovaPalette.Cyan)
                )
                val warnBrush = Brush.horizontalGradient(
                    colors = listOf(NovaPalette.StatusWarn, NovaPalette.StatusAlert)
                )
                onDrawBehind {
                    drawRoundRect(
                        color = NovaPalette.SurfaceElevated,
                        cornerRadius = radius
                    )
                    val fraction = fractionProvider().coerceIn(0f, 1f)
                    if (fraction > 0f) {
                        val barWidth = (size.width * fraction).coerceAtLeast(size.height)
                        drawRoundRect(
                            brush = if (isWarningProvider()) warnBrush else normalBrush,
                            size = Size(barWidth.coerceAtMost(size.width), size.height),
                            cornerRadius = radius
                        )
                    }
                }
            }
    )
}

@Composable
private fun UsageMeterBarWithHeader(
    label: String,
    rightText: String,
    fractionProvider: () -> Float,
    hasValue: Boolean,
    isWarningProvider: () -> Boolean,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = NovaPalette.TextMuted
            )
            Text(
                text = rightText,
                style = MaterialTheme.typography.labelSmall,
                color = if (isWarningProvider()) NovaPalette.StatusAlert else NovaPalette.Cyan
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        DeferredLevelMeterBar(
            fractionProvider = { if (hasValue) fractionProvider() else 0f },
            isWarningProvider = isWarningProvider
        )
    }
}
