package com.nova.assistant.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.nova.assistant.ui.theme.NovaPalette

enum class BadgeTone {
    CYAN,
    BLUE,
    OK,
    WARN,
    ALERT,
    NEUTRAL
}

@Composable
fun DiagnosticBadge(
    text: String,
    tone: BadgeTone,
    modifier: Modifier = Modifier
) {
    val (container, content, border) = when (tone) {
        BadgeTone.CYAN -> Triple(
            NovaPalette.CyanSoft,
            NovaPalette.Cyan,
            NovaPalette.Cyan.copy(alpha = 0.45f)
        )
        BadgeTone.BLUE -> Triple(
            NovaPalette.ElectricBlueSoft,
            NovaPalette.TextPrimary,
            NovaPalette.ElectricBlue.copy(alpha = 0.6f)
        )
        BadgeTone.OK -> Triple(
            NovaPalette.StatusOkBg,
            NovaPalette.StatusOk,
            NovaPalette.StatusOk.copy(alpha = 0.45f)
        )
        BadgeTone.WARN -> Triple(
            NovaPalette.StatusWarnBg,
            NovaPalette.StatusWarn,
            NovaPalette.StatusWarn.copy(alpha = 0.5f)
        )
        BadgeTone.ALERT -> Triple(
            NovaPalette.StatusAlertBg,
            NovaPalette.StatusAlert,
            NovaPalette.StatusAlert.copy(alpha = 0.55f)
        )
        BadgeTone.NEUTRAL -> Triple(
            NovaPalette.StatusNeutralBg,
            NovaPalette.TextSecondary,
            NovaPalette.SurfaceBorder
        )
    }

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(999.dp),
        color = container,
        border = BorderStroke(1.dp, border)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = content,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}
