package com.kaivylabs.kivitunerobd.design.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.kaivylabs.kivitunerobd.core.model.AccentPreset
import com.kaivylabs.kivitunerobd.core.model.AppLanguage
import com.kaivylabs.kivitunerobd.design.i18n.LocalAppLanguage

@Immutable
data class KiviColors(
    val background: Color,
    val surface: Color,
    val surfaceSecondary: Color,
    val navSurface: Color,
    val border: Color,
    val navBorder: Color,
    val controlBorder: Color,
    val trackInactive: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val navInactive: Color,
    val navActiveText: Color,
    val accent: Color,
    val accentHighlight: Color,
    val activeCapsule: Color,
    val onAccent: Color,
    val success: Color,
    val warning: Color,
    val danger: Color,
    val redlineArc: Color
)

fun kiviColorsFor(preset: AccentPreset): KiviColors = KiviColors(
    background = KiviPalette.Background,
    surface = KiviPalette.Surface,
    surfaceSecondary = KiviPalette.SurfaceSecondary,
    navSurface = KiviPalette.NavSurface,
    border = KiviPalette.Border,
    navBorder = KiviPalette.NavBorder,
    controlBorder = KiviPalette.ControlBorder,
    trackInactive = KiviPalette.TrackInactive,
    textPrimary = KiviPalette.TextPrimary,
    textSecondary = KiviPalette.TextSecondary,
    navInactive = KiviPalette.NavInactive,
    navActiveText = KiviPalette.NavActiveText,
    accent = Color(preset.accentHex),
    accentHighlight = Color(preset.highlightHex),
    activeCapsule = Color(preset.activeCapsuleHex),
    onAccent = KiviPalette.OnAccent,
    success = KiviPalette.Success,
    warning = KiviPalette.Warning,
    danger = KiviPalette.Danger,
    redlineArc = KiviPalette.RedlineArc
)

val LocalKiviColors = staticCompositionLocalOf { kiviColorsFor(AccentPreset.PURPLE) }

object KiviTheme {
    val colors: KiviColors
        @Composable get() = LocalKiviColors.current
}

@Composable
fun KiviTunerObdTheme(
    accentPreset: AccentPreset = AccentPreset.PURPLE,
    language: AppLanguage = AppLanguage.ENGLISH,
    content: @Composable () -> Unit
) {
    val tokens = kiviColorsFor(accentPreset)
    val colorScheme = darkColorScheme(
        primary = tokens.accent,
        onPrimary = tokens.onAccent,
        secondary = tokens.accentHighlight,
        onSecondary = tokens.onAccent,
        background = tokens.background,
        onBackground = tokens.textPrimary,
        surface = tokens.surface,
        onSurface = tokens.textPrimary,
        surfaceVariant = tokens.surfaceSecondary,
        onSurfaceVariant = tokens.textSecondary,
        outline = tokens.controlBorder,
        outlineVariant = tokens.border,
        error = tokens.danger,
        onError = tokens.onAccent
    )

    CompositionLocalProvider(
        LocalKiviColors provides tokens,
        LocalAppLanguage provides language
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = KiviTypography.materialTypography,
            content = content
        )
    }
}
