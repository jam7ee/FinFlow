package dev.jdtech.jellyfin.presentation.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color
import androidx.tv.material3.darkColorScheme as darkColorSchemeTv
import dev.jdtech.jellyfin.core.presentation.theme.ColorDark

private val FinFlowTvPrimary = Color(0xFFF2F4F8)
private val FinFlowTvOnPrimary = Color(0xFF0E1116)
private val FinFlowTvPrimaryContainer = Color(0xFF2A2F3A)
private val FinFlowTvOnPrimaryContainer = Color(0xFFF2F4F8)
private val FinFlowTvSecondary = Color(0xFFA8B3C5)
private val FinFlowTvOnSecondary = Color(0xFF141820)
private val FinFlowTvSecondaryContainer = Color(0xFF232833)
private val FinFlowTvOnSecondaryContainer = Color(0xFFE1E6F0)
private val FinFlowTvBackground = Color(0xFF0B0C0F)
private val FinFlowTvOnBackground = Color(0xFFF2F4F8)
private val FinFlowTvSurface = Color(0xFF14161B)
private val FinFlowTvOnSurface = Color(0xFFF2F4F8)
private val FinFlowTvSurfaceVariant = Color(0xFF232730)
private val FinFlowTvOnSurfaceVariant = Color(0xFFB5BCC9)

val darkScheme =
    darkColorScheme(
        primary = FinFlowTvPrimary,
        onPrimary = FinFlowTvOnPrimary,
        primaryContainer = FinFlowTvPrimaryContainer,
        onPrimaryContainer = FinFlowTvOnPrimaryContainer,
        secondary = FinFlowTvSecondary,
        onSecondary = FinFlowTvOnSecondary,
        secondaryContainer = FinFlowTvSecondaryContainer,
        onSecondaryContainer = FinFlowTvOnSecondaryContainer,
        tertiary = ColorDark.tertiaryDark,
        onTertiary = ColorDark.onTertiaryDark,
        tertiaryContainer = ColorDark.tertiaryContainerDark,
        onTertiaryContainer = ColorDark.onTertiaryContainerDark,
        error = ColorDark.errorDark,
        onError = ColorDark.onErrorDark,
        errorContainer = ColorDark.errorContainerDark,
        onErrorContainer = ColorDark.onErrorContainerDark,
        background = FinFlowTvBackground,
        onBackground = FinFlowTvOnBackground,
        surface = FinFlowTvSurface,
        onSurface = FinFlowTvOnSurface,
        surfaceVariant = FinFlowTvSurfaceVariant,
        onSurfaceVariant = FinFlowTvOnSurfaceVariant,
        outline = ColorDark.outlineDark,
        outlineVariant = ColorDark.outlineVariantDark,
        scrim = ColorDark.scrimDark,
        inverseSurface = FinFlowTvOnBackground,
        inverseOnSurface = FinFlowTvBackground,
        inversePrimary = ColorDark.inversePrimaryDark,
        surfaceDim = FinFlowTvBackground,
        surfaceBright = Color(0xFF262A34),
        surfaceContainerLowest = Color(0xFF07080A),
        surfaceContainerLow = Color(0xFF111318),
        surfaceContainer = FinFlowTvSurface,
        surfaceContainerHigh = Color(0xFF1B1E25),
        surfaceContainerHighest = FinFlowTvSurfaceVariant,
    )

val darkSchemeTv =
    darkColorSchemeTv(
        primary = FinFlowTvPrimary,
        onPrimary = FinFlowTvOnPrimary,
        primaryContainer = FinFlowTvPrimaryContainer,
        onPrimaryContainer = FinFlowTvOnPrimaryContainer,
        secondary = FinFlowTvSecondary,
        onSecondary = FinFlowTvOnSecondary,
        secondaryContainer = FinFlowTvSecondaryContainer,
        onSecondaryContainer = FinFlowTvOnSecondaryContainer,
        tertiary = ColorDark.tertiaryDark,
        onTertiary = ColorDark.onTertiaryDark,
        tertiaryContainer = ColorDark.tertiaryContainerDark,
        onTertiaryContainer = ColorDark.onTertiaryContainerDark,
        error = ColorDark.errorDark,
        onError = ColorDark.onErrorDark,
        errorContainer = ColorDark.errorContainerDark,
        onErrorContainer = ColorDark.onErrorContainerDark,
        background = FinFlowTvBackground,
        onBackground = FinFlowTvOnBackground,
        surface = FinFlowTvSurface,
        onSurface = FinFlowTvOnSurface,
        surfaceVariant = FinFlowTvSurfaceVariant,
        onSurfaceVariant = FinFlowTvOnSurfaceVariant,
        scrim = ColorDark.scrimDark,
        inverseSurface = FinFlowTvOnBackground,
        inverseOnSurface = FinFlowTvBackground,
        inversePrimary = ColorDark.inversePrimaryDark,
    )
