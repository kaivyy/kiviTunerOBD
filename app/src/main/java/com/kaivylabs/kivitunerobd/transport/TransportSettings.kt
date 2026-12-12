package com.kaivylabs.kivitunerobd.transport

import com.kaivylabs.kivitunerobd.diagnostic.protocol.ProtocolTransportMode
import com.kaivylabs.kivitunerobd.diagnostic.protocol.VehicleProtocolProfile

/**
 * Persistent UI/transport preferences for USB OTG Serial so mode, raw protocol,
 * and baud rate survive back navigation and app restarts even before connecting.
 */
data class UsbOtgSettings(
    val rawMode: Boolean = false,
    val rawProfile: VehicleProtocolProfile = VehicleProtocolProfile.GM_ALDL_OPEL_BLAZER,
    val preferredBaud: Int? = null
) {
    fun encode(): String {
        val flag = if (rawMode) "1" else "0"
        val sanitizedRaw = sanitizeRawProfile(rawProfile).id
        val baudToken = preferredBaud?.takeIf { it in MIN_BAUD..MAX_BAUD }?.toString() ?: AUTO_TOKEN
        return "$flag|$sanitizedRaw|$baudToken"
    }

    fun syncedWithProfile(profile: VehicleProtocolProfile): UsbOtgSettings = when (profile.transportMode) {
        ProtocolTransportMode.RAW_USB_ALDL,
        ProtocolTransportMode.RAW_USB_KLINE -> {
            val sanitizedRaw = sanitizeRawProfile(profile)
            copy(
                rawMode = true,
                rawProfile = sanitizedRaw,
                preferredBaud = sanitizedRaw.defaultBaud
            )
        }
        ProtocolTransportMode.ELM327 -> {
            if (rawMode) {
                copy(rawMode = false, preferredBaud = null)
            } else {
                this
            }
        }
        ProtocolTransportMode.DOIP_ETHERNET -> this
    }

    companion object {
        private const val AUTO_TOKEN = "auto"
        private const val MIN_BAUD = 300
        private const val MAX_BAUD = 3_000_000

        fun sanitizeRawProfile(profile: VehicleProtocolProfile): VehicleProtocolProfile =
            if (profile == VehicleProtocolProfile.RAW_KLINE_DIRECT) {
                VehicleProtocolProfile.RAW_KLINE_DIRECT
            } else {
                VehicleProtocolProfile.GM_ALDL_OPEL_BLAZER
            }

        fun defaultForProfile(profile: VehicleProtocolProfile): UsbOtgSettings {
            val isRaw = profile.transportMode == ProtocolTransportMode.RAW_USB_ALDL ||
                profile.transportMode == ProtocolTransportMode.RAW_USB_KLINE
            val sanitizedRaw = sanitizeRawProfile(profile)
            return UsbOtgSettings(
                rawMode = isRaw,
                rawProfile = sanitizedRaw,
                preferredBaud = if (isRaw) sanitizedRaw.defaultBaud else null
            )
        }

        fun decode(
            raw: String?,
            fallbackProfile: VehicleProtocolProfile = VehicleProtocolProfile.OBD2_AUTO
        ): UsbOtgSettings {
            if (raw.isNullOrBlank()) return defaultForProfile(fallbackProfile)
            val parts = raw.split('|')
            if (parts.size < 3) return defaultForProfile(fallbackProfile)
            val rawMode = when (parts[0].trim()) {
                "1" -> true
                "0" -> false
                else -> return defaultForProfile(fallbackProfile)
            }
            val rawProf = sanitizeRawProfile(VehicleProtocolProfile.fromId(parts[1]))
            val baudPart = parts[2].trim()
            val baud = if (baudPart.isEmpty() || baudPart.equals(AUTO_TOKEN, ignoreCase = true)) {
                null
            } else {
                baudPart.toIntOrNull()?.takeIf { it in MIN_BAUD..MAX_BAUD }
            }
            return UsbOtgSettings(
                rawMode = rawMode,
                rawProfile = rawProf,
                preferredBaud = baud
            )
        }
    }
}

/**
 * Persistent UI/transport preferences for Wi-Fi TCP and DoIP Ethernet adapters so endpoint
 * edits and mode choices survive back navigation and app restarts even before connecting.
 */
data class WifiEndpointSettings(
    val useDoipMode: Boolean = false,
    val host: String = DEFAULT_HOST,
    val port: String = DEFAULT_ELM_PORT,
    val ecuLogicalHex: String = DEFAULT_ECU_HEX
) {
    fun encode(): String {
        val flag = if (useDoipMode) "1" else "0"
        val cleanHost = host.trim().replace("|", "")
        val cleanPort = port.filter { it.isDigit() }
        val cleanEcu = sanitizeEcuHex(ecuLogicalHex)
        return "$flag|$cleanHost|$cleanPort|$cleanEcu"
    }

    fun syncedWithProfile(profile: VehicleProtocolProfile): WifiEndpointSettings = when (profile.transportMode) {
        ProtocolTransportMode.DOIP_ETHERNET -> {
            if (useDoipMode) this else copy(useDoipMode = true, port = DEFAULT_DOIP_PORT)
        }
        ProtocolTransportMode.ELM327 -> {
            if (useDoipMode) copy(useDoipMode = false, port = DEFAULT_ELM_PORT) else this
        }
        ProtocolTransportMode.RAW_USB_ALDL,
        ProtocolTransportMode.RAW_USB_KLINE -> this
    }

    companion object {
        const val DEFAULT_HOST = "192.168.0.10"
        const val DEFAULT_ELM_PORT = "35000"
        const val DEFAULT_DOIP_PORT = "13400"
        const val DEFAULT_ECU_HEX = "0000"

        fun sanitizeEcuHex(raw: String): String =
            raw.trim().uppercase().removePrefix("0X").filter { it in '0'..'9' || it in 'A'..'F' }.take(4)

        fun defaultForProfile(profile: VehicleProtocolProfile): WifiEndpointSettings {
            val isDoip = profile == VehicleProtocolProfile.DOIP_ETHERNET_UDS
            return WifiEndpointSettings(
                useDoipMode = isDoip,
                host = DEFAULT_HOST,
                port = if (isDoip) DEFAULT_DOIP_PORT else DEFAULT_ELM_PORT,
                ecuLogicalHex = DEFAULT_ECU_HEX
            )
        }

        fun decode(
            raw: String?,
            fallbackProfile: VehicleProtocolProfile = VehicleProtocolProfile.OBD2_AUTO
        ): WifiEndpointSettings {
            if (raw.isNullOrBlank()) return defaultForProfile(fallbackProfile)
            val parts = raw.split('|')
            if (parts.size < 4) return defaultForProfile(fallbackProfile)
            val useDoip = when (parts[0].trim()) {
                "1" -> true
                "0" -> false
                else -> return defaultForProfile(fallbackProfile)
            }
            val host = parts[1].trim().ifEmpty { DEFAULT_HOST }
            val defaultPort = if (useDoip) DEFAULT_DOIP_PORT else DEFAULT_ELM_PORT
            val port = parts[2].filter { it.isDigit() }.ifEmpty { defaultPort }
            val ecuHex = sanitizeEcuHex(parts[3]).ifEmpty { DEFAULT_ECU_HEX }
            return WifiEndpointSettings(
                useDoipMode = useDoip,
                host = host,
                port = port,
                ecuLogicalHex = ecuHex
            )
        }
    }
}
