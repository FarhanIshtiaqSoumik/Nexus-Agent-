package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.data.local.prefs.AccentFamily
import com.example.data.local.prefs.ThemeMode

@Immutable
data class CairnSemanticColors(
    val success: Color,
    val caution: Color,
    val error: Color,
    val neutral: Color,
    val surfaceElevated: Color,
    val reducedMotion: Boolean,
)

val LocalCairnSemantics = staticCompositionLocalOf {
    CairnSemanticColors(
        success = SemanticSuccessDark,
        caution = SemanticCautionDark,
        error = SemanticErrorDark,
        neutral = SemanticNeutralDark,
        surfaceElevated = DarkSurfaceElevated,
        reducedMotion = false,
    )
}

val CairnShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

@Composable
fun CairnTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    accentFamily: AccentFamily = AccentFamily.TEAL,
    textScale: Float = 1.0f,
    reducedMotion: Boolean = false,
    content: @Composable () -> Unit,
) {
    val isDark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
    }

    val colorScheme: ColorScheme = if (isDark) {
        val (primary, container, onContainer) = when (accentFamily) {
            AccentFamily.TEAL -> Triple(TealAccentDark, TealAccentContainerDark, TealOnContainerDark)
            AccentFamily.BLUE -> Triple(BlueAccentDark, BlueAccentContainerDark, BlueOnContainerDark)
            AccentFamily.VIOLET -> Triple(VioletAccentDark, VioletAccentContainerDark, VioletOnContainerDark)
        }
        darkColorScheme(
            primary = primary,
            onPrimary = Color(0xFF0A0F14),
            primaryContainer = container,
            onPrimaryContainer = onContainer,
            secondary = primary,
            onSecondary = Color(0xFF0A0F14),
            secondaryContainer = DarkSurfaceElevated,
            onSecondaryContainer = DarkTextPrimary,
            background = DarkBackground,
            onBackground = DarkTextPrimary,
            surface = DarkSurface,
            onSurface = DarkTextPrimary,
            surfaceVariant = DarkSurfaceVariant,
            onSurfaceVariant = DarkTextSecondary,
            outline = DarkOutline,
            outlineVariant = DarkOutline.copy(alpha = 0.6f),
            error = SemanticErrorDark,
            onError = Color(0xFF1A0808),
            errorContainer = Color(0xFF3F1515),
            onErrorContainer = Color(0xFFFEE2E2)
        )
    } else {
        val (primary, container, onContainer) = when (accentFamily) {
            AccentFamily.TEAL -> Triple(TealAccentLight, TealAccentContainerLight, TealOnContainerLight)
            AccentFamily.BLUE -> Triple(BlueAccentLight, BlueAccentContainerLight, BlueOnContainerLight)
            AccentFamily.VIOLET -> Triple(VioletAccentLight, VioletAccentContainerLight, VioletOnContainerLight)
        }
        lightColorScheme(
            primary = primary,
            onPrimary = Color.White,
            primaryContainer = container,
            onPrimaryContainer = onContainer,
            secondary = primary,
            onSecondary = Color.White,
            secondaryContainer = LightSurfaceElevated,
            onSecondaryContainer = LightTextPrimary,
            background = LightBackground,
            onBackground = LightTextPrimary,
            surface = LightSurface,
            onSurface = LightTextPrimary,
            surfaceVariant = LightSurfaceVariant,
            onSurfaceVariant = LightTextSecondary,
            outline = LightOutline,
            outlineVariant = LightOutline.copy(alpha = 0.65f),
            error = SemanticErrorLight,
            onError = Color.White,
            errorContainer = Color(0xFFFEE2E2),
            onErrorContainer = Color(0xFF7F1D1D)
        )
    }

    val semantics = if (isDark) {
        CairnSemanticColors(
            success = SemanticSuccessDark,
            caution = SemanticCautionDark,
            error = SemanticErrorDark,
            neutral = SemanticNeutralDark,
            surfaceElevated = DarkSurfaceElevated,
            reducedMotion = reducedMotion
        )
    } else {
        CairnSemanticColors(
            success = SemanticSuccessLight,
            caution = SemanticCautionLight,
            error = SemanticErrorLight,
            neutral = SemanticNeutralLight,
            surfaceElevated = LightSurfaceElevated,
            reducedMotion = reducedMotion
        )
    }

    CompositionLocalProvider(LocalCairnSemantics provides semantics) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = buildCairnTypography(textScale),
            shapes = CairnShapes,
            content = content
        )
    }
}
