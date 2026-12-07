package com.kaivylabs.kivitunerobd.design.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TachometerTypographyTest {

    @Test
    fun `five digit rpm scales down below four digit rpm and bounds horizontal advance`() {
        val fourDigit = computeRpmReadoutTypography(rpmText = "9999", diameterDp = 296f)
        val tenThousand = computeRpmReadoutTypography(rpmText = "10000", diameterDp = 296f)
        val maxObdRpm = computeRpmReadoutTypography(rpmText = "16384", diameterDp = 296f)

        assertTrue(tenThousand.fontSizeSp < fourDigit.fontSizeSp)
        assertTrue(maxObdRpm.fontSizeSp == tenThousand.fontSizeSp)
        assertTrue(5 * tenThousand.fontSizeSp <= 4 * fourDigit.fontSizeSp)
        assertTrue(tenThousand.letterSpacingSp < fourDigit.letterSpacingSp)
    }

    @Test
    fun `six digit strings scale down further than five digit rpm`() {
        val fiveDigit = computeRpmReadoutTypography(rpmText = "12500", diameterDp = 296f)
        val sixDigit = computeRpmReadoutTypography(rpmText = "100000", diameterDp = 296f)

        assertTrue(sixDigit.fontSizeSp < fiveDigit.fontSizeSp)
        assertTrue(6 * sixDigit.fontSizeSp <= 5 * fiveDigit.fontSizeSp + 2f)
    }

    @Test
    fun `compact diameter and larger system font scale proportionally reduce font size`() {
        val standard = computeRpmReadoutTypography(rpmText = "12000", diameterDp = 296f, fontScale = 1.0f)
        val compact = computeRpmReadoutTypography(rpmText = "12000", diameterDp = 240f, fontScale = 1.0f)
        val accessible = computeRpmReadoutTypography(rpmText = "12000", diameterDp = 296f, fontScale = 1.3f)

        assertTrue(compact.fontSizeSp < standard.fontSizeSp)
        assertTrue(accessible.fontSizeSp < standard.fontSizeSp)
        assertTrue(accessible.fontSizeSp >= 25f)
    }

    @Test
    fun `tachometer scale numerals produce 0 through 8 for 8000 rpm and clamp gracefully`() {
        assertEquals(listOf(0, 1, 2, 3, 4, 5, 6, 7, 8), tachometerScaleValues(8000))
        assertEquals(listOf(0, 1, 2, 3, 4), tachometerScaleValues(2000))
        assertEquals((0..12).toList(), tachometerScaleValues(16000))
    }
}
