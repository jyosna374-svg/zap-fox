package com.example.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

val BeamBridgeShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(6.dp),
    medium = RoundedCornerShape(8.dp),
    large = RoundedCornerShape(12.dp),
    extraLarge = RoundedCornerShape(14.dp)
)

enum class ThemeMode {
    SYSTEM, LIGHT, DARK
}

val LocalShonenCompanion = compositionLocalOf { ShonenCompanion.SHINOBI }
val LocalIsDarkTheme = compositionLocalOf { false }

@Composable
fun BeamBridgeTheme(
    themeMode: ThemeMode = ThemeMode.LIGHT,
    companion: ShonenCompanion = ShonenCompanion.SHINOBI,
    content: @Composable () -> Unit
) {
    val darkTheme = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    val spec = tween<Color>(durationMillis = 250)
    val primary by animateColorAsState(
        targetValue = if (darkTheme) companion.darkPrimary else companion.lightPrimary,
        animationSpec = spec,
        label = "accent_primary"
    )
    val onPrimary by animateColorAsState(
        targetValue = if (darkTheme) companion.darkOnPrimary else companion.lightOnPrimary,
        animationSpec = spec,
        label = "accent_on_primary"
    )
    val primaryContainer by animateColorAsState(
        targetValue = if (darkTheme) companion.darkPrimaryContainer else companion.lightPrimaryContainer,
        animationSpec = spec,
        label = "accent_primary_container"
    )
    val onPrimaryContainer by animateColorAsState(
        targetValue = if (darkTheme) companion.darkOnPrimaryContainer else companion.lightOnPrimaryContainer,
        animationSpec = spec,
        label = "accent_on_primary_container"
    )
    val secondary by animateColorAsState(
        targetValue = if (darkTheme) companion.darkSecondary else companion.lightSecondary,
        animationSpec = spec,
        label = "accent_secondary"
    )
    val tertiary by animateColorAsState(
        targetValue = if (darkTheme) companion.darkTertiary else companion.lightTertiary,
        animationSpec = spec,
        label = "accent_tertiary"
    )

    val colorScheme = if (darkTheme) {
        darkColorScheme(
            primary = primary,
            onPrimary = onPrimary,
            primaryContainer = primaryContainer,
            onPrimaryContainer = onPrimaryContainer,
            secondary = secondary,
            onSecondary = DarkOnSecondary,
            secondaryContainer = DarkSecondaryContainer,
            onSecondaryContainer = DarkOnSecondaryContainer,
            tertiary = tertiary,
            onTertiary = DarkOnTertiary,
            tertiaryContainer = DarkTertiaryContainer,
            onTertiaryContainer = DarkOnTertiaryContainer,
            error = DarkError,
            onError = DarkOnError,
            errorContainer = DarkErrorContainer,
            onErrorContainer = DarkOnErrorContainer,
            background = DarkBackground,
            onBackground = DarkOnBackground,
            surface = DarkSurface,
            onSurface = DarkOnSurface,
            surfaceVariant = DarkSurfaceVariant,
            onSurfaceVariant = DarkOnSurfaceVariant,
            surfaceContainerLow = DarkSurfaceContainerLow,
            surfaceContainer = DarkSurfaceContainer,
            surfaceContainerHigh = DarkSurfaceContainerHigh,
            outline = DarkOutline,
            outlineVariant = DarkOutlineVariant
        )
    } else {
        lightColorScheme(
            primary = primary,
            onPrimary = onPrimary,
            primaryContainer = primaryContainer,
            onPrimaryContainer = onPrimaryContainer,
            secondary = secondary,
            onSecondary = LightOnSecondary,
            secondaryContainer = LightSecondaryContainer,
            onSecondaryContainer = LightOnSecondaryContainer,
            tertiary = tertiary,
            onTertiary = LightOnTertiary,
            tertiaryContainer = LightTertiaryContainer,
            onTertiaryContainer = LightOnTertiaryContainer,
            error = LightError,
            onError = LightOnError,
            errorContainer = LightErrorContainer,
            onErrorContainer = LightOnErrorContainer,
            background = LightBackground,
            onBackground = LightOnBackground,
            surface = LightSurface,
            onSurface = LightOnSurface,
            surfaceVariant = LightSurfaceVariant,
            onSurfaceVariant = LightOnSurfaceVariant,
            surfaceContainerLow = LightSurfaceContainerLow,
            surfaceContainer = LightSurfaceContainer,
            surfaceContainerHigh = LightSurfaceContainerHigh,
            outline = LightOutline,
            outlineVariant = LightOutlineVariant
        )
    }

    CompositionLocalProvider(
        LocalShonenCompanion provides companion,
        LocalIsDarkTheme provides darkTheme
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = BeamBridgeTypography,
            shapes = BeamBridgeShapes,
            content = content
        )
    }
}
