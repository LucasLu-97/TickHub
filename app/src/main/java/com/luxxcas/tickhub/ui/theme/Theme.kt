package com.luxxcas.tickhub.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.TextStyle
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

private val AppTextStyles = defaultTextStyles().let { s ->
    s.copy(
        main = s.main.withTabularNumbers(),
        paragraph = s.paragraph.withTabularNumbers(),
        body1 = s.body1.withTabularNumbers(),
        body2 = s.body2.withTabularNumbers(),
        button = s.button.withTabularNumbers(),
        footnote1 = s.footnote1.withTabularNumbers(),
        footnote2 = s.footnote2.withTabularNumbers(),
        headline1 = s.headline1.withTabularNumbers(),
        headline2 = s.headline2.withTabularNumbers(),
        subtitle = s.subtitle.withTabularNumbers(),
        title1 = s.title1.withTabularNumbers(),
        title2 = s.title2.withTabularNumbers(),
        title3 = s.title3.withTabularNumbers(),
        title4 = s.title4.withTabularNumbers(),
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
