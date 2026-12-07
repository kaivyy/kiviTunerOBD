package com.kaivylabs.kivitunerobd.transport

data class AdapterDevice(
    val id: String,
    val name: String,
    val address: String,
    val transportType: TransportType,
    val rssi: Int? = null,
    val isPaired: Boolean = false,
    val isLikelyObd: Boolean = false
)

/** Identifies likely ELM327 / OBD-II adapters and orders them cleanly ahead of generic devices. */
object ObdDeviceRanker {

    private val obdNameTokens = listOf(
        "OBD",
        "ELM",
        "VEEPEAK",
        "VGATE",
        "ICAR",
        "OBDLINK",
        "MX+",
        "KIWI",
        "VLINK",
        "V-LINK",
        "KONNWEI",
        "CARISTA",
        "TOPDON",
        "AUTOPHIX",
        "SCAN"
    )

    fun isLikelyObdName(name: String?): Boolean {
        if (name.isNullOrBlank()) return false
        val upper = name.uppercase()
        return obdNameTokens.any { token -> upper.contains(token) }
    }

    fun rank(devices: List<AdapterDevice>): List<AdapterDevice> =
        devices.sortedWith(
            compareByDescending<AdapterDevice> { it.isLikelyObd }
                .thenByDescending { it.isPaired }
                .thenByDescending { it.rssi ?: Int.MIN_VALUE }
                .thenBy { it.name.lowercase() }
                .thenBy { it.address }
        )
}
