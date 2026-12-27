package com.maksforge.larder.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

// GENERATED — do not hand-edit individual roles.
//
// Both schemes are derived from four brand seeds by Material's tonal palette
// construction (CAM16/HCT): the seeds are the judgement, the ~36 roles are
// arithmetic. Hand-picking a role breaks the fixed tonal relationship it holds
// with the rest of its family, and the failure shows up as a contrast bug on one
// screen out of thirty rather than as a visible mistake here.
//
//   primary   #2F6B52  — brand: filled buttons, FAB, selected tab
//   secondary #6F8578  — quiet containers: chips, tonal buttons, selected segment
//   tertiary  #C98A2B  — accents and caution markers, used sparingly
//   neutral   #DDE0DC  — seeds every surface, so it decides warm or cool overall
//
// Error stays M3 baseline (hue 25, chroma 84): a safety signal, not a brand choice.
//
// To change the palette, edit the seeds in scripts/gen_scheme.py and re-run it.
// Colours come from MaterialTheme, never literals, and dynamic colour defaults
// off (ADR-0006) so this file is what a user actually sees.

private val AppLightColors =
    lightColorScheme(
        primary = Color(0xFF2D6950),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFB2F0D1),
        onPrimaryContainer = Color(0xFF032015),
        inversePrimary = Color(0xFF96D3B5),
        secondary = Color(0xFF4E6357),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFD1E8D9),
        onSecondaryContainer = Color(0xFF0B1F16),
        tertiary = Color(0xFF855400),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFFFFDDB2),
        onTertiaryContainer = Color(0xFF2A1700),
        error = Color(0xFFBA1B1B),
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFFFFDAD4),
        onErrorContainer = Color(0xFF410001),
        background = Color(0xFFF8FAF6),
        onBackground = Color(0xFF191C1A),
        surface = Color(0xFFF8FAF6),
        onSurface = Color(0xFF191C1A),
        surfaceVariant = Color(0xFFDCE5DE),
        onSurfaceVariant = Color(0xFF404944),
        surfaceDim = Color(0xFFD8DBD7),
        surfaceBright = Color(0xFFF8FAF6),
        surfaceContainerLowest = Color(0xFFFFFFFF),
        surfaceContainerLow = Color(0xFFF1F4F0),
        surfaceContainer = Color(0xFFECEFEB),
        surfaceContainerHigh = Color(0xFFE6E9E5),
        surfaceContainerHighest = Color(0xFFE0E3DF),
        inverseSurface = Color(0xFF2E312F),
        inverseOnSurface = Color(0xFFEFF2EE),
        outline = Color(0xFF6F7973),
        outlineVariant = Color(0xFFBFC9C2),
        scrim = Color(0xFF000000),
    )

private val AppDarkColors =
    darkColorScheme(
        primary = Color(0xFF96D3B5),
        onPrimary = Color(0xFF003825),
        primaryContainer = Color(0xFF10513A),
        onPrimaryContainer = Color(0xFFB2F0D1),
        inversePrimary = Color(0xFF2D6950),
        secondary = Color(0xFFB4CCBD),
        onSecondary = Color(0xFF20352A),
        secondaryContainer = Color(0xFF374B40),
        onSecondaryContainer = Color(0xFFD1E8D9),
        tertiary = Color(0xFFFFB957),
        onTertiary = Color(0xFF462A00),
        tertiaryContainer = Color(0xFF643F00),
        onTertiaryContainer = Color(0xFFFFDDB2),
        error = Color(0xFFFFB4A9),
        onError = Color(0xFF680003),
        errorContainer = Color(0xFF930006),
        onErrorContainer = Color(0xFFFFDAD4),
        background = Color(0xFF101412),
        onBackground = Color(0xFFE0E3DF),
        surface = Color(0xFF101412),
        onSurface = Color(0xFFE0E3DF),
        surfaceVariant = Color(0xFF404944),
        onSurfaceVariant = Color(0xFFBFC9C2),
        surfaceDim = Color(0xFF101412),
        surfaceBright = Color(0xFF373A38),
        surfaceContainerLowest = Color(0xFF0B0F0D),
        surfaceContainerLow = Color(0xFF191C1A),
        surfaceContainer = Color(0xFF1D201E),
        surfaceContainerHigh = Color(0xFF272B28),
        surfaceContainerHighest = Color(0xFF323533),
        inverseSurface = Color(0xFFE0E3DF),
        inverseOnSurface = Color(0xFF2E312F),
        outline = Color(0xFF8A938D),
        outlineVariant = Color(0xFF404944),
        scrim = Color(0xFF000000),
    )

internal val LightColors = AppLightColors
internal val DarkColors = AppDarkColors
