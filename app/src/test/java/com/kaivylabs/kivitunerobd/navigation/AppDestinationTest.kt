package com.kaivylabs.kivitunerobd.navigation

import org.junit.Assert.assertEquals
import org.junit.Test

class AppDestinationTest {
    @Test
    fun destinations_have_exact_five_items_with_dashboard_centered() {
        val entries = AppDestination.entries
        assertEquals(5, entries.size)
        assertEquals(AppDestination.DIAGNOSTICS, entries[0])
        assertEquals(AppDestination.LIVE_DATA, entries[1])
        assertEquals(AppDestination.DASHBOARD, entries[2])
        assertEquals(AppDestination.VEHICLE, entries[3])
        assertEquals(AppDestination.SETTINGS, entries[4])
    }

    @Test
    fun fromRoute_resolves_known_routes_and_defaults_to_dashboard() {
        assertEquals(AppDestination.LIVE_DATA, AppDestination.fromRoute("live_data"))
        assertEquals(AppDestination.SETTINGS, AppDestination.fromRoute("settings"))
        assertEquals(AppDestination.SETTINGS, AppDestination.fromRoute(AppRoutes.SETTINGS_BLUETOOTH))
        assertEquals(AppDestination.SETTINGS, AppDestination.fromRoute(AppRoutes.SETTINGS_UPDATE))
        assertEquals(AppDestination.DIAGNOSTICS, AppDestination.fromRoute(AppRoutes.DIAGNOSTICS_DTC))
        assertEquals(AppDestination.DIAGNOSTICS, AppDestination.fromRoute(AppRoutes.DIAGNOSTICS_TCM))
        assertEquals(AppDestination.DASHBOARD, AppDestination.fromRoute(null))
        assertEquals(AppDestination.DASHBOARD, AppDestination.fromRoute("unknown"))
        org.junit.Assert.assertTrue(AppRoutes.isTopLevelRoute("dashboard"))
        org.junit.Assert.assertFalse(AppRoutes.isTopLevelRoute(AppRoutes.SETTINGS_BLUETOOTH))
        org.junit.Assert.assertFalse(AppRoutes.isTopLevelRoute(AppRoutes.SETTINGS_UPDATE))
        org.junit.Assert.assertFalse(AppRoutes.isTopLevelRoute(AppRoutes.DIAGNOSTICS_TCM))
    }
}
