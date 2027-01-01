package com.tapprentice.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.tapprentice.resources.Res
import com.tapprentice.resources.bricolage_grotesque
import com.tapprentice.resources.figtree
import org.jetbrains.compose.resources.Font

val LocalAppColors = staticCompositionLocalOf { LightColors }
val LocalAppType = staticCompositionLocalOf { appType(FontFamily.Default, FontFamily.Default) }

/** The only text sizes in the app. */
data class AppType(val welcome: TextStyle, val title: TextStyle, val cardTitle: TextStyle, val body: TextStyle, val button: TextStyle, val small: TextStyle)

private fun appType(heading: FontFamily, text: FontFamily) = AppType(
    welcome = TextStyle(fontFamily = heading, fontWeight = FontWeight.Bold, fontSize = 32.sp, lineHeight = 36.sp, letterSpacing = (-0.02).em),
    title = TextStyle(fontFamily = heading, fontWeight = FontWeight.Bold, fontSize = 24.sp, lineHeight = 28.sp, letterSpacing = (-0.01).em),
    cardTitle = TextStyle(fontFamily = text, fontWeight = FontWeight.SemiBold, fontSize = 18.sp, lineHeight = 24.sp),
    body = TextStyle(fontFamily = text, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 24.sp),
    button = TextStyle(fontFamily = text, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 20.sp),
    small = TextStyle(fontFamily = text, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp),
)

/** Light or dark, as the user chose in Settings. */
enum class Look { PHONE, LIGHT, DARK }

@Composable
fun Look.isDark(): Boolean = when (this) { Look.PHONE -> isSystemInDarkTheme(); Look.LIGHT -> false; Look.DARK -> true }

@Composable
fun AppTheme(look: Look = Look.PHONE, content: @Composable () -> Unit) {
    val dark = look.isDark()
    val c = if (dark) DarkColors else LightColors
    val heading = FontFamily(
        Font(Res.font.bricolage_grotesque, FontWeight.Bold, variationSettings = FontVariation.Settings(FontVariation.weight(700), FontVariation.Setting("opsz", 32f))),
    )
    val text = FontFamily(
        Font(Res.font.figtree, FontWeight.Normal),
        Font(Res.font.figtree, FontWeight.SemiBold),
        Font(Res.font.figtree, FontWeight.Bold),
    )
    val type = remember(heading, text) { appType(heading, text) }
    CompositionLocalProvider(LocalAppColors provides c, LocalAppType provides type) {
        MaterialTheme(colorScheme = scheme(c), typography = material(type), content = content)
    }
}

/** For the few Material parts in use: dialogs, text fields and the drawer. */
private fun scheme(c: AppColors) = (if (c.isDark) darkColorScheme() else lightColorScheme()).copy(
    primary = c.action, onPrimary = c.onAction, primaryContainer = c.tint, onPrimaryContainer = c.ink,
    secondary = c.inkSoft, secondaryContainer = c.sunken, onSecondaryContainer = c.ink,
    background = c.page, onBackground = c.ink, surface = c.card, onSurface = c.ink,
    surfaceVariant = c.sunken, onSurfaceVariant = c.inkSoft, surfaceContainer = c.card, surfaceContainerHigh = c.card, surfaceContainerLow = c.card, surfaceContainerHighest = c.sunken, tertiaryContainer = c.tint, onTertiaryContainer = c.ink,
    surfaceTint = c.card, outline = c.inkSoft, outlineVariant = c.line, error = c.stop, onError = c.onAction,
)

private fun material(t: AppType) = Typography(
    headlineSmall = t.title, titleLarge = t.title, titleMedium = t.cardTitle, bodyLarge = t.body, bodyMedium = t.body, bodySmall = t.small,
    labelLarge = t.button, labelMedium = t.small, labelSmall = t.small,
)
