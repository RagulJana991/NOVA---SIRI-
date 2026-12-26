package com.nova.assistant.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.dp
import com.nova.assistant.ui.theme.NovaPalette
import kotlin.math.roundToInt

@Composable
fun UsageMeter(
    label: String,
    fractionUsed: Float?,
    modifier: Modifier = Modifier,
    isWarning: Boolean = false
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
            val pctText = if (fractionUsed != null) {
                "${(fractionUsed * 100f).roundToInt()}% used"
            } else {
                "Unavailable"
            }
            Text(
                text = pctText,
                style = MaterialTheme.typography.labelSmall,
                color = if (isWarning) NovaPalette.StatusAlert else NovaPalette.Cyan
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(NovaPalette.SurfaceElevated)
        ) {
            if (fractionUsed != null) {
                val fillBrush = if (isWarning) {
                    Brush.horizontalGradient(
                        colors = listOf(NovaPalette.StatusWarn, NovaPalette.StatusAlert)
                    )
                } else {
                    Brush.horizontalGradient(
                        colors = listOf(NovaPalette.ElectricBlue, NovaPalette.Cyan)
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(fractionUsed.coerceIn(0.02f, 1f))
                        .clip(RoundedCornerShape(4.dp))
                        .background(fillBrush)
                )
            }
        }
    }
}
