package com.example.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

enum class AppThemeMode {
    DARK_ESPRESSO,
    LIGHT_PARCHMENT,
    SYSTEM
}

val EspressoDarkColorScheme = darkColorScheme(
    primary = EspressoPrimary,
    onPrimary = EspressoOnPrimary,
    primaryContainer = EspressoPrimaryContainer,
    onPrimaryContainer = EspressoOnPrimaryContainer,
    secondary = EspressoSecondary,
    onSecondary = EspressoOnSecondary,
    secondaryContainer = EspressoSecondaryContainer,
    onSecondaryContainer = EspressoOnSecondaryContainer,
    tertiary = EspressoTertiary,
    onTertiary = EspressoOnTertiary,
    tertiaryContainer = EspressoTertiaryContainer,
    onTertiaryContainer = EspressoOnTertiaryContainer,
    background = EspressoBackground,
    onBackground = EspressoOnBackground,
    surface = EspressoSurface,
    onSurface = EspressoOnSurface,
    surfaceVariant = EspressoSurfaceVariant,
    onSurfaceVariant = EspressoOnSurfaceVariant,
    surfaceContainerLowest = EspressoSurfaceContainerLowest,
    surfaceContainerLow = EspressoSurfaceContainerLow,
    surfaceContainer = EspressoSurfaceContainer,
    surfaceContainerHigh = EspressoSurfaceContainerHigh,
    surfaceContainerHighest = EspressoSurfaceContainerHighest,
    outline = EspressoOutline,
    outlineVariant = EspressoOutlineVariant,
    error = EspressoError,
    onError = EspressoOnError,
    errorContainer = EspressoErrorContainer,
    onErrorContainer = EspressoOnErrorContainer
)

val ParchmentLightColorScheme = lightColorScheme(
    primary = ParchmentPrimary,
    onPrimary = ParchmentOnPrimary,
    primaryContainer = ParchmentPrimaryContainer,
    onPrimaryContainer = ParchmentOnPrimaryContainer,
    secondary = ParchmentSecondary,
    onSecondary = ParchmentOnSecondary,
    secondaryContainer = ParchmentSecondaryContainer,
    onSecondaryContainer = ParchmentOnSecondaryContainer,
    tertiary = ParchmentTertiary,
    onTertiary = ParchmentOnTertiary,
    tertiaryContainer = ParchmentTertiaryContainer,
    onTertiaryContainer = ParchmentOnTertiaryContainer,
    background = ParchmentBackground,
    onBackground = ParchmentOnBackground,
    surface = ParchmentSurface,
    onSurface = ParchmentOnSurface,
    surfaceVariant = ParchmentSurfaceVariant,
    onSurfaceVariant = ParchmentOnSurfaceVariant,
    surfaceContainerLowest = ParchmentSurfaceContainerLowest,
    surfaceContainerLow = ParchmentSurfaceContainerLow,
    surfaceContainer = ParchmentSurfaceContainer,
    surfaceContainerHigh = ParchmentSurfaceContainerHigh,
    surfaceContainerHighest = ParchmentSurfaceContainerHighest,
    outline = ParchmentOutline,
    outlineVariant = ParchmentOutlineVariant,
    error = ParchmentError,
    onError = ParchmentOnError,
    errorContainer = ParchmentErrorContainer,
    onErrorContainer = ParchmentOnErrorContainer
)

val TomoBirdShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun TomoBirdTheme(
    themeMode: AppThemeMode = AppThemeMode.DARK_ESPRESSO,
    content: @Composable () -> Unit
) {
    val isDark = when (themeMode) {
        AppThemeMode.DARK_ESPRESSO -> true
        AppThemeMode.LIGHT_PARCHMENT -> false
        AppThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val colorScheme = if (isDark) EspressoDarkColorScheme else ParchmentLightColorScheme

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                val insetsController = WindowCompat.getInsetsController(window, view)
                insetsController.isAppearanceLightStatusBars = !isDark
                insetsController.isAppearanceLightNavigationBars = !isDark
            }
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = TomoBirdTypography,
        shapes = TomoBirdShapes,
        content = content
    )
}
