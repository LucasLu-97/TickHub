package com.luxxcas.tickhub.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.defaultTextStyles
import top.yukonga.miuix.kmp.theme.lightColorScheme

/**
 * TickHub's palette expressed with Miuix colors. The app uses Miuix components
 * exclusively, so the theme is a Miuix Colors instance rather than Material3.
 */
private val LightColors = lightColorScheme(
    primary = androidx.compose.ui.graphics.Color(0xFF3B7CFF),
    onPrimary = androidx.compose.ui.graphics.Color.White,
    primaryVariant = androidx.compose.ui.graphics.Color(0xFF3B7CFF),
    secondary = androidx.compose.ui.graphics.Color(0xFF3B7CFF),
    onSecondary = androidx.compose.ui.graphics.Color.White,
    // Miuix's default secondaryVariant (0xFFF0F0F0) is nearly invisible on
    // TickHub's light background; use a clearly perceptible neutral gray.
    secondaryVariant = androidx.compose.ui.graphics.Color(0xFFE2E5EA),
    onSecondaryVariant = androidx.compose.ui.graphics.Color(0xFF22262C),
    background = androidx.compose.ui.graphics.Color(0xFFF2F3F5),
    onBackground = androidx.compose.ui.graphics.Color(0xFF1A1A1A),
    surface = androidx.compose.ui.graphics.Color(0xFFFFFFFF),
    onSurface = androidx.compose.ui.graphics.Color(0xFF1A1A1A),
    surfaceVariant = androidx.compose.ui.graphics.Color(0xFFEDEEF0),
    onSurfaceVariantSummary = androidx.compose.ui.graphics.Color(0xFF61666D),
    surfaceContainer = androidx.compose.ui.graphics.Color(0xFFFFFFFF),
    onSurfaceContainer = androidx.compose.ui.graphics.Color(0xFF1A1A1A),
    surfaceContainerHigh = androidx.compose.ui.graphics.Color(0xFFF2F3F5),
    surfaceContainerHighest = androidx.compose.ui.graphics.Color(0xFFEDEEF0),
    dividerLine = androidx.compose.ui.graphics.Color(0xFFE3E5E8),
    outline = androidx.compose.ui.graphics.Color(0xFFD9D9D9),
)

private val DarkColors = darkColorScheme(
    primary = androidx.compose.ui.graphics.Color(0xFF8AB4FF),
    onPrimary = androidx.compose.ui.graphics.Color(0xFF101418),
    primaryVariant = androidx.compose.ui.graphics.Color(0xFF8AB4FF),
    secondary = androidx.compose.ui.graphics.Color(0xFF8AB4FF),
    onSecondary = androidx.compose.ui.graphics.Color(0xFF101418),
    secondaryVariant = androidx.compose.ui.graphics.Color(0xFF3A3E45),
    onSecondaryVariant = androidx.compose.ui.graphics.Color(0xFFECEFF1),
    background = androidx.compose.ui.graphics.Color(0xFF17181A),
    onBackground = androidx.compose.ui.graphics.Color(0xFFECEFF1),
    surface = androidx.compose.ui.graphics.Color(0xFF232427),
    onSurface = androidx.compose.ui.graphics.Color(0xFFECEFF1),
    surfaceVariant = androidx.compose.ui.graphics.Color(0xFF2C2D30),
    onSurfaceVariantSummary = androidx.compose.ui.graphics.Color(0xFFAEB4BD),
    surfaceContainer = androidx.compose.ui.graphics.Color(0xFF232427),
    onSurfaceContainer = androidx.compose.ui.graphics.Color(0xFFECEFF1),
    surfaceContainerHigh = androidx.compose.ui.graphics.Color(0xFF2A2B2E),
    surfaceContainerHighest = androidx.compose.ui.graphics.Color(0xFF323337),
    dividerLine = androidx.compose.ui.graphics.Color(0xFF3B3D42),
    outline = androidx.compose.ui.graphics.Color(0xFF44464B),
)

/** tabular numbers keep times/counts aligned without forcing CJK into monospace. */
private fun TextStyle.withTabularNumbers(): TextStyle = copy(fontFeatureSettings = "tnum")

/**
 * Miuix's stock display sizes are intentionally large; TickHub is a compact
 * utility UI, so we keep Miuix's hierarchy but size it to match the app's
 * original typography: card titles 16sp, body 14-16sp, captions 11-12sp,
 * buttons 14sp. Only the branded title and device code stay large.
 */
private val AppTextStyles = defaultTextStyles().let { s ->
    s.copy(
        main = s.main.copy(fontSize = 16.sp).withTabularNumbers(),
        paragraph = s.paragraph.copy(fontSize = 16.sp).withTabularNumbers(),
        body1 = s.body1.withTabularNumbers(),
        body2 = s.body2.withTabularNumbers(),
        button = s.button.copy(fontSize = 14.sp).withTabularNumbers(),
        footnote1 = s.footnote1.copy(fontSize = 12.sp).withTabularNumbers(),
        footnote2 = s.footnote2.withTabularNumbers(),
        headline1 = s.headline1.copy(fontSize = 16.sp).withTabularNumbers(),
        headline2 = s.headline2.copy(fontSize = 14.sp).withTabularNumbers(),
        subtitle = s.subtitle.withTabularNumbers(),
        title1 = s.title1.withTabularNumbers(),
        title2 = s.title2.withTabularNumbers(),
        title3 = s.title3.withTabularNumbers(),
        title4 = s.title4.copy(fontSize = 16.sp, fontWeight = FontWeight.Medium).withTabularNumbers(),
    )
}

@Composable
fun TickHubTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MiuixTheme(
        colors = if (darkTheme) DarkColors else LightColors,
        textStyles = AppTextStyles,
        content = content,
    )
}
