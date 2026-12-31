package com.tapprentice.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

val LocalAppColors = staticCompositionLocalOf { MidnightColors }

private fun darkScheme(c: AppColors) = darkColorScheme(
    primary              = c.accent,
    onPrimary            = Color(0xFF001820),
    primaryContainer     = c.surf2,
    onPrimaryContainer   = c.txt0,
    secondary            = c.txt1,
    onSecondary          = c.txt0,
    secondaryContainer   = c.surf3,
    onSecondaryContainer = c.txt0,
    background           = c.bg,
    onBackground         = c.txt0,
    surface              = c.surf1,
    onSurface            = c.txt0,
    surfaceVariant       = c.surf2,
    onSurfaceVariant     = c.txt1,
    surfaceContainer     = c.surf2,
    surfaceContainerHigh = c.surf3,
    outline              = c.border2,
    outlineVariant       = c.border,
    error                = ErrorRed,
    onError              = Color.White,
)

private fun lightScheme(c: AppColors) = lightColorScheme(
    primary              = c.accent,
    onPrimary            = Color.White,
    primaryContainer     = c.surf3,
    onPrimaryContainer   = c.txt0,
    secondary            = c.txt1,
    onSecondary          = Color.White,
    secondaryContainer   = c.surf2,
    onSecondaryContainer = c.txt0,
    background           = c.bg,
    onBackground         = c.txt0,
    surface              = c.surf0,
    onSurface            = c.txt0,
    surfaceVariant       = c.surf2,
    onSurfaceVariant     = c.txt1,
    surfaceContainer     = c.surf1,
    surfaceContainerHigh = c.surf2,
    outline              = c.border2,
    outlineVariant       = c.border,
    error                = ErrorRed,
    onError              = Color.White,
)

/** Follows the phone's light or dark setting. */
@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val colors = if (dark) MidnightColors else DawnColors
    CompositionLocalProvider(LocalAppColors provides colors) {
        MaterialTheme(colorScheme = if (dark) darkScheme(colors) else lightScheme(colors), content = content)
    }
}
