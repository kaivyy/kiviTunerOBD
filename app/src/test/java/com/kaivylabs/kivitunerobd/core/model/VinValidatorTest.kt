package com.kaivylabs.kivitunerobd.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VinValidatorTest {
    @Test
    fun valid_17_char_vin_passes_and_normalizes() {
        assertTrue(VinValidator.isValid("  jtdkn3du5a0123456 "))
        assertEquals("JTDKN3DU5A0123456", VinValidator.normalize(" jtdkn3du5a0123456 "))
    }

    @Test
    fun invalid_length_or_forbidden_letters_fail() {
        assertFalse(VinValidator.isValid("SHORT123"))
        assertFalse(VinValidator.isValid("JTDKN3DU5I0123456")) // contains I
        assertFalse(VinValidator.isValid("JTDKN3DU5O0123456")) // contains O
        assertFalse(VinValidator.isValid("JTDKN3DU5Q0123456")) // contains Q
        assertFalse(VinValidator.isValid("JTDKN3DU5A012345-")) // invalid symbol
    }

    @Test
    fun offline_vin_decoder_resolves_manufacturer_region_year_and_check_digit() {
        val prius = VinValidator.decode("JTDKN3DU5A0123456")!!
        assertEquals("Asia", prius.region)
        assertEquals("Toyota", prius.manufacturer)
        assertEquals(2010, prius.modelYear)

        assertTrue(VinValidator.hasValidCheckDigit("1M8GDM9AXKP042788"))
        assertFalse(VinValidator.hasValidCheckDigit("1M8GDM9A5KP042788"))
    }
}
