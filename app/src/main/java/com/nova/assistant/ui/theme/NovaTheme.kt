package com.nova.assistant.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val NovaDarkColorScheme = darkColorScheme(
    primary = NovaPalette.ElectricBlue,
    onPrimary = NovaPalette.TextPrimary,
    primaryContainer = NovaPalette.ElectricBlueSoft,
    onPrimaryContainer = NovaPalette.TextPrimary,
    secondary = NovaPalette.Cyan,
    onSecondary = NovaPalette.Background,
    secondaryContainer = NovaPalette.CyanSoft,
    onSecondaryContainer = NovaPalette.Cyan,
    background = NovaPalette.Background,
    onBackground = NovaPalette.TextPrimary,
    surface = NovaPalette.Surface,
    onSurface = NovaPalette.TextPrimary,
    surfaceVariant = NovaPalette.SurfaceElevated,
    onSurfaceVariant = NovaPalette.TextSecondary,
    outline = NovaPalette.SurfaceBorder,
    error = NovaPalette.StatusAlert,
    onError = NovaPalette.TextPrimary,
    errorContainer = NovaPalette.StatusAlertBg,
    onErrorContainer = NovaPalette.StatusAlert
)

@Composable
fun NovaTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = NovaDarkColorScheme,
        typography = NovaTypography,
        content = content
    )
}
