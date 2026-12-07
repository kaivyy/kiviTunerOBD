package com.kaivylabs.kivitunerobd.navigation

import org.junit.Assert.assertEquals
import org.junit.Test

class WindowWidthTierTest {
    @Test
    fun breakpoints_match_spec_boundaries() {
        assertEquals(WindowWidthTier.COMPACT, windowWidthTierFor(393))
        assertEquals(WindowWidthTier.COMPACT, windowWidthTierFor(599))
        assertEquals(WindowWidthTier.MEDIUM, windowWidthTierFor(600))
        assertEquals(WindowWidthTier.MEDIUM, windowWidthTierFor(839))
        assertEquals(WindowWidthTier.EXPANDED, windowWidthTierFor(840))
        assertEquals(WindowWidthTier.EXPANDED, windowWidthTierFor(1600))
    }
}
