package com.pongbot.controller.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** The app's colors: a night-blue arena, a blue table and an orange ball. */
object Pong {
    val Background = Color(0xFF0A1020)
    val Card = Color(0xFF131C33)
    val CardHigh = Color(0xFF1A2542)
    val CardHighest = Color(0xFF223052)
    val Outline = Color(0xFF34436A)
    val Text = Color(0xFFE6EBF5)
    val TextMuted = Color(0xFF9AA7C4)

    val Orange = Color(0xFFFF8A1F)
    val OrangeSoft = Color(0xFFFFB673)
    val Blue = Color(0xFF5B9BFF)
    val Green = Color(0xFF4FD18B)
    val Red = Color(0xFFFF6464)
    val Amber = Color(0xFFFFC94D)

    val Table = Color(0xFF1E5BBF)
    val TableShade = Color(0xFF184C9E)
    val TableLine = Color(0xFFF2F6FF)
    val Topspin = Color(0xFFFF8A1F)
    val Backspin = Color(0xFF5B9BFF)
    val NoSpin = Color(0xFFC3CCE0)
}

private val PongColors = darkColorScheme(
    primary = Pong.Orange,
    onPrimary = Color(0xFF2B1300),
    primaryContainer = Color(0xFF5C2D00),
    onPrimaryContainer = Color(0xFFFFDCC2),
    secondary = Pong.Blue,
    onSecondary = Color(0xFF00214F),
    secondaryContainer = Color(0xFF1C3B73),
    onSecondaryContainer = Color(0xFFD7E3FF),
    tertiary = Pong.Green,
    onTertiary = Color(0xFF00391D),
    tertiaryContainer = Color(0xFF0E4F2E),
    onTertiaryContainer = Color(0xFFB2F3CB),
    error = Pong.Red,
    onError = Color(0xFF3B0000),
    errorContainer = Color(0xFF5E1616),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Pong.Background,
    onBackground = Pong.Text,
    surface = Pong.Background,
    onSurface = Pong.Text,
    surfaceVariant = Color(0xFF1D2948), // Not CardHigh: Material would then pick the muted text color for raised cards
    onSurfaceVariant = Pong.TextMuted,
    surfaceContainerLowest = Color(0xFF070C18),
    surfaceContainerLow = Color(0xFF0F1729),
    surfaceContainer = Pong.Card,
    surfaceContainerHigh = Pong.CardHigh,
    surfaceContainerHighest = Pong.CardHighest,
    outline = Pong.Outline,
    outlineVariant = Color(0xFF243152),
    inverseSurface = Pong.Text,
    inverseOnSurface = Pong.Background,
)

private val PongTypography = Typography().run {
    copy(
        displaySmall = displaySmall.copy(fontWeight = FontWeight.Bold),
        headlineMedium = headlineMedium.copy(fontWeight = FontWeight.Bold),
        headlineSmall = headlineSmall.copy(fontWeight = FontWeight.Bold),
        titleLarge = titleLarge.copy(fontWeight = FontWeight.Bold),
        titleMedium = titleMedium.copy(fontWeight = FontWeight.SemiBold),
        labelLarge = labelLarge.copy(fontWeight = FontWeight.SemiBold),
    )
}

/** Small caps-style label above a group of controls. */
val SectionLabelStyle = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.2.sp)

@Composable
fun PongbotTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = PongColors, typography = PongTypography, content = content)
}
