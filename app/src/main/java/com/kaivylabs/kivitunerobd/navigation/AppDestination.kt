package com.kaivylabs.kivitunerobd.navigation

/**
 * Five primary navigation destinations ordered symmetrically with Dashboard centered at index 2.
 */
enum class AppDestination(val route: String, val label: String) {
    DIAGNOSTICS("diagnostics", "Diagnostics"),
    LIVE_DATA("live_data", "Live Data"),
    DASHBOARD("dashboard", "Dashboard"),
    VEHICLE("vehicle", "Vehicle"),
    SETTINGS("settings", "Settings");

    companion object {
        fun fromRoute(route: String?): AppDestination = when {
            route == null -> DASHBOARD
            entries.any { it.route == route } -> entries.first { it.route == route }
            route.startsWith("diagnostics") || route.startsWith("history") -> DIAGNOSTICS
            route.startsWith("live_data") -> LIVE_DATA
            route.startsWith("vehicle") -> VEHICLE
            route.startsWith("settings") -> SETTINGS
            else -> DASHBOARD
        }
    }
}

/** Dedicated full-screen secondary routes replacing nested popups. */
object AppRoutes {
    const val DIAGNOSTICS_DTC = "diagnostics/dtc"
    const val DIAGNOSTICS_TCM = "diagnostics/tcm"
    const val DIAGNOSTICS_FREEZE_FRAME = "diagnostics/freeze_frame"
    const val DIAGNOSTICS_READINESS = "diagnostics/readiness"
    const val DIAGNOSTICS_MODE06 = "diagnostics/mode06"
    const val DIAGNOSTICS_MODE05 = "diagnostics/mode05"
    const val DIAGNOSTICS_HISTORY = "diagnostics/history"
    const val HISTORY_PLAYBACK_PATTERN = "history/playback/{sessionId}"

    const val VEHICLE_EDITOR_NEW = "vehicle/editor"
    const val VEHICLE_EDITOR_PATTERN = "vehicle/editor/{vehicleId}"

    const val SETTINGS_BLUETOOTH = "settings/bluetooth"
    const val SETTINGS_BLE = "settings/ble"
    const val SETTINGS_USB = "settings/usb"
    const val SETTINGS_WIFI = "settings/wifi"
    const val SETTINGS_PROTOCOL = "settings/protocol"
    const val SETTINGS_DIAGNOSTICS = "settings/diagnostics"
    const val SETTINGS_POLLING = "settings/polling"
    const val SETTINGS_STORAGE = "settings/storage"
    const val SETTINGS_HOW_TO_USE = "settings/how_to_use"
    const val SETTINGS_UPDATE = "settings/update"
    const val SETTINGS_INFO_PATTERN = "settings/info/{section}"

    fun historyPlayback(sessionId: String): String = "history/playback/$sessionId"
    fun vehicleEditor(vehicleId: String?): String =
        if (vehicleId == null) VEHICLE_EDITOR_NEW else "vehicle/editor/$vehicleId"
    fun settingsInfo(section: String): String = "settings/info/$section"

    private val topLevelRoutes = AppDestination.entries.map { it.route }.toSet()

    fun isTopLevelRoute(route: String?): Boolean = route == null || route in topLevelRoutes
}
