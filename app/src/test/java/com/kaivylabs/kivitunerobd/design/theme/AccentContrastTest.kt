package com.kaivylabs.kivitunerobd.design.theme

import com.kaivylabs.kivitunerobd.core.model.AccentPreset
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import org.junit.Assert.assertTrue
import org.junit.Test

class AccentContrastTest {

    @Test
    fun core_text_pairs_meet_wcag_aa_normal_text_4_5() {
        assertContrastAtLeast(KiviPalette.TextPrimary.value, KiviPalette.Background.value, 4.5, "TextPrimary/Bg")
        assertContrastAtLeast(KiviPalette.TextPrimary.value, KiviPalette.Surface.value, 4.5, "TextPrimary/Surface")
        assertContrastAtLeast(KiviPalette.TextSecondary.value, KiviPalette.Surface.value, 4.5, "TextSecondary/Surface")
        assertContrastAtLeast(KiviPalette.NavInactive.value, KiviPalette.NavSurface.value, 4.5, "NavInactive/NavSurface")
        assertContrastAtLeast(KiviPalette.Success.value, KiviPalette.Surface.value, 4.5, "Success/Surface")
        assertContrastAtLeast(KiviPalette.Warning.value, KiviPalette.Surface.value, 4.5, "Warning/Surface")
        assertContrastAtLeast(KiviPalette.Danger.value, KiviPalette.Surface.value, 4.5, "Danger/Surface")
    }

    @Test
    fun all_six_accent_presets_meet_wcag_aa_contrast() {
        AccentPreset.entries.forEach { preset ->
            val tokens = kiviColorsFor(preset)
            assertContrastAtLeast(
                tokens.onAccent.value,
                tokens.accent.value,
                4.5,
                "${preset.displayName} OnAccent/Accent"
            )
            assertContrastAtLeast(
                tokens.accent.value,
                tokens.surface.value,
                4.5,
                "${preset.displayName} Accent/Surface"
            )
            assertContrastAtLeast(
                tokens.navActiveText.value,
                tokens.activeCapsule.value,
                4.5,
                "${preset.displayName} NavActiveText/ActiveCapsule"
            )
            assertContrastAtLeast(
                tokens.accentHighlight.value,
                tokens.activeCapsule.value,
                4.5,
                "${preset.displayName} AccentHighlight/ActiveCapsule"
            )
        }
    }

    private fun assertContrastAtLeast(fg: ULong, bg: ULong, minimum: Double, label: String) {
        val ratio = contrastRatio(fg, bg)
        assertTrue("$label contrast $ratio < $minimum", ratio >= minimum)
    }

    private fun contrastRatio(fgColorValue: ULong, bgColorValue: ULong): Double {
        val l1 = relativeLuminance(fgColorValue)
        val l2 = relativeLuminance(bgColorValue)
        val lighter = max(l1, l2)
        val darker = min(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    private fun relativeLuminance(colorValue: ULong): Double {
        // Compose Color.value stores ARGB in the upper 32 bits of the ULong.
        val argb = (colorValue shr 32).toInt()
        val r = linearize(((argb ushr 16) and 0xFF) / 255.0)
        val g = linearize(((argb ushr 8) and 0xFF) / 255.0)
        val b = linearize((argb and 0xFF) / 255.0)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    private fun linearize(channel: Double): Double =
        if (channel <= 0.03928) channel / 12.92 else ((channel + 0.055) / 1.055).pow(2.4)
}
