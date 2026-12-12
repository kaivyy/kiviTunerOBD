package com.kaivylabs.kivitunerobd.diagnostic.protocol

import com.kaivylabs.kivitunerobd.core.model.AppLanguage
import com.kaivylabs.kivitunerobd.design.i18n.localizedText

enum class ProtocolTransportMode {
    ELM327,
    RAW_USB_ALDL,
    RAW_USB_KLINE,
    DOIP_ETHERNET
}

enum class ProtocolGroup {
    STANDARD_MODERN,
    JOBD_JAPAN,
    LEGACY_OBD1_DIRECT,
    COMMERCIAL_MOTO_DOIP;

    fun localizedLabel(language: AppLanguage): String = when (this) {
        STANDARD_MODERN -> localizedText(language, "OBD-II & Modern UDS / EV", "OBD-II & UDS / EV Modern")
        JOBD_JAPAN -> localizedText(language, "JOBD (Japanese K-Line & CAN)", "JOBD (Mobil Jepang K-Line & CAN)")
        LEGACY_OBD1_DIRECT -> localizedText(language, "OBD-I & Direct USB K-Line", "OBD-I & USB K-Line Langsung")
        COMMERCIAL_MOTO_DOIP -> localizedText(language, "Trucks, Motorcycles & DoIP", "Truk, Motor & DoIP Ethernet")
    }
}

/**
 * Unified clean-room profile directory spanning OBD-II, JOBD, UDS/EV (J1979-2/3), OBDb,
 * GM ALDL 8192 baud (Opel Blazer), Direct USB K-Line, SAE J1939, ISO 19689 Motorcycles, and DoIP.
 */
enum class VehicleProtocolProfile(
    val id: String,
    val group: ProtocolGroup,
    val transportMode: ProtocolTransportMode,
    val defaultAtProtocolCode: Char,
    val defaultBaud: Int? = null,
    val supportsMode01Fallback: Boolean = true
) {
    OBD2_AUTO(
        id = "OBD2_AUTO",
        group = ProtocolGroup.STANDARD_MODERN,
        transportMode = ProtocolTransportMode.ELM327,
        defaultAtProtocolCode = '0'
    ),
    JOBD_TOYOTA_DAIHATSU_KLINE(
        id = "JOBD_TOYOTA_DAIHATSU_KLINE",
        group = ProtocolGroup.JOBD_JAPAN,
        transportMode = ProtocolTransportMode.ELM327,
        defaultAtProtocolCode = '4'
    ),
    JOBD_SUZUKI_KLINE(
        id = "JOBD_SUZUKI_KLINE",
        group = ProtocolGroup.JOBD_JAPAN,
        transportMode = ProtocolTransportMode.ELM327,
        defaultAtProtocolCode = '5'
    ),
    JOBD_NISSAN_KLINE(
        id = "JOBD_NISSAN_KLINE",
        group = ProtocolGroup.JOBD_JAPAN,
        transportMode = ProtocolTransportMode.ELM327,
        defaultAtProtocolCode = '5'
    ),
    JOBD_HONDA_MITSUBISHI(
        id = "JOBD_HONDA_MITSUBISHI",
        group = ProtocolGroup.JOBD_JAPAN,
        transportMode = ProtocolTransportMode.ELM327,
        defaultAtProtocolCode = '0'
    ),
    UDS_EV_ZEVON_UDS(
        id = "UDS_EV_ZEVON_UDS",
        group = ProtocolGroup.STANDARD_MODERN,
        transportMode = ProtocolTransportMode.ELM327,
        defaultAtProtocolCode = '6'
    ),
    SAE_J1939_HEAVY_DUTY(
        id = "SAE_J1939_HEAVY_DUTY",
        group = ProtocolGroup.COMMERCIAL_MOTO_DOIP,
        transportMode = ProtocolTransportMode.ELM327,
        defaultAtProtocolCode = 'A',
        supportsMode01Fallback = false
    ),
    MOTORCYCLE_EURO5_CAN(
        id = "MOTORCYCLE_EURO5_CAN",
        group = ProtocolGroup.COMMERCIAL_MOTO_DOIP,
        transportMode = ProtocolTransportMode.ELM327,
        defaultAtProtocolCode = '0'
    ),
    GM_ALDL_OPEL_BLAZER(
        id = "GM_ALDL_OPEL_BLAZER",
        group = ProtocolGroup.LEGACY_OBD1_DIRECT,
        transportMode = ProtocolTransportMode.RAW_USB_ALDL,
        defaultAtProtocolCode = '0',
        defaultBaud = 8192,
        supportsMode01Fallback = false
    ),
    RAW_KLINE_DIRECT(
        id = "RAW_KLINE_DIRECT",
        group = ProtocolGroup.LEGACY_OBD1_DIRECT,
        transportMode = ProtocolTransportMode.RAW_USB_KLINE,
        defaultAtProtocolCode = '5',
        defaultBaud = 10400,
        supportsMode01Fallback = false
    ),
    DOIP_ETHERNET_UDS(
        id = "DOIP_ETHERNET_UDS",
        group = ProtocolGroup.COMMERCIAL_MOTO_DOIP,
        transportMode = ProtocolTransportMode.DOIP_ETHERNET,
        defaultAtProtocolCode = '6',
        supportsMode01Fallback = false
    ),
    CUSTOM_ELM_INIT(
        id = "CUSTOM_ELM_INIT",
        group = ProtocolGroup.JOBD_JAPAN,
        transportMode = ProtocolTransportMode.ELM327,
        defaultAtProtocolCode = '0'
    );

    fun localizedTitle(language: AppLanguage): String = when (this) {
        OBD2_AUTO -> localizedText(language, "Standard OBD-II / EOBD Auto", "Standar OBD-II / EOBD Otomatis")
        JOBD_TOYOTA_DAIHATSU_KLINE -> localizedText(
            language,
            "JOBD Toyota / Daihatsu K-Line",
            "JOBD Toyota / Daihatsu K-Line"
        )
        JOBD_SUZUKI_KLINE -> localizedText(language, "JOBD Suzuki K-Line (Mode 21)", "JOBD Suzuki K-Line (Mode 21)")
        JOBD_NISSAN_KLINE -> localizedText(language, "JOBD Nissan K-Line / Consult-II", "JOBD Nissan K-Line / Consult-II")
        JOBD_HONDA_MITSUBISHI -> localizedText(language, "JOBD Honda / Mitsubishi", "JOBD Honda / Mitsubishi")
        UDS_EV_ZEVON_UDS -> localizedText(
            language,
            "Modern UDS / EV (J1979-2/3)",
            "UDS / EV Modern (J1979-2/3 & OBDb)"
        )
        SAE_J1939_HEAVY_DUTY -> localizedText(
            language,
            "Heavy-Duty Truck & Diesel (J1939)",
            "Truk, Bus & Diesel Berat (J1939)"
        )
        MOTORCYCLE_EURO5_CAN -> localizedText(
            language,
            "Motorcycle Euro 5+ (ISO 19689)",
            "Sepeda Motor Euro 5+ (ISO 19689)"
        )
        GM_ALDL_OPEL_BLAZER -> localizedText(
            language,
            "Opel Blazer / GM ALDL 8192",
            "Opel Blazer / GM ALDL 8192 baud"
        )
        RAW_KLINE_DIRECT -> localizedText(
            language,
            "Direct USB K-Line (KKL / Moto)",
            "USB K-Line Langsung (KKL / Motor)"
        )
        DOIP_ETHERNET_UDS -> localizedText(
            language,
            "DoIP Ethernet / Wi-Fi (ISO 13400)",
            "DoIP Ethernet / Wi-Fi (ISO 13400)"
        )
        CUSTOM_ELM_INIT -> localizedText(
            language,
            "Custom Init String & OBDb JSON",
            "Custom AT Init & Profil OBDb JSON"
        )
    }

    fun localizedSummary(language: AppLanguage): String = when (this) {
        OBD2_AUTO -> localizedText(
            language,
            "Universal CAN, ISO 9141, KWP2000 & J1850 using ELM327 Modes 01-0A.",
            "CAN, ISO 9141, KWP2000 & J1850 standar memakai adaptor ELM327 Mode 01-0A."
        )
        JOBD_TOYOTA_DAIHATSU_KLINE -> localizedText(
            language,
            "Uses ATIB96, ATIIA13, ATSH8113F1, ATWM keep-alive & Mode 21 for older Avanza/Xenia/Innova/Vios.",
            "Memakai ATIB96, ATIIA13, ATSH8113F1, keep-alive ATWM & Mode 21 untuk Toyota/Daihatsu K-Line."
        )
        JOBD_SUZUKI_KLINE -> localizedText(
            language,
            "KWP2000 Fast & 5-Baud (ATSP5/4/3) auto-probing Suzuki/ISUZU headers (8112F1 / 8111F1 / 8110F1 / C133F1), Mode 01 & Mode 21 (2100/2101).",
            "KWP2000 Fast & 5-Baud (ATSP5/4/3) dengan auto-probe header Suzuki/ISUZU (8112F1 / 8111F1 / 8110F1 / C133F1), Mode 01 & Mode 21 (2100/2101)."
        )
        JOBD_NISSAN_KLINE -> localizedText(
            language,
            "KWP2000 Fast-Init with ATBD 1-byte header fallback for pre-CAN Nissan K-Line ECUs.",
            "Fast-init KWP2000 dengan fallback buffer ATBD 1-byte untuk ECU Nissan K-Line lama."
        )
        JOBD_HONDA_MITSUBISHI -> localizedText(
            language,
            "Auto K-Line/CAN switching supporting Mode 01, Mode 21, and Honda 29-bit CAN headers.",
            "Peralihan otomatis K-Line/CAN untuk Mode 01, Mode 21, dan header CAN 29-bit Honda/Mitsubishi."
        )
        UDS_EV_ZEVON_UDS -> localizedText(
            language,
            "ISO 14229 UDS (0x22/0x19/0x14), EV HV Battery SoC/SoH/Voltage/Temp & imported OBDb JSON.",
            "UDS ISO 14229 (0x22/0x19/0x14), baterai EV HV SoC/SoH/Tegangan/Suhu & impor JSON OBDb."
        )
        SAE_J1939_HEAVY_DUTY -> localizedText(
            language,
            "29-bit CAN 250k (ATSPA): decodes PGN engine/oil/boost telemetry and DM1/DM2 SPN/FMI faults.",
            "CAN 29-bit (ATSPA): membaca PGN mesin/oli/turbo serta kode gangguan DM1/DM2 SPN/FMI."
        )
        MOTORCYCLE_EURO5_CAN -> localizedText(
            language,
            "ELM327 via 6-pin ISO 19689 adapter cable for modern Honda, Yamaha, Suzuki, Kawasaki & KTM.",
            "ELM327 lewat kabel adaptor 6-pin ISO 19689 untuk motor modern Honda, Yamaha, Suzuki, Kawasaki & KTM."
        )
        GM_ALDL_OPEL_BLAZER -> localizedText(
            language,
            "Direct USB FTDI ALDL cable at 8192 baud (no ELM327). Supports Opel Blazer SOHC/DOHC & TunerPro .adx import.",
            "Kabel USB FTDI ALDL langsung 8192 baud (tanpa ELM327). Mendukung Opel Blazer & impor file .adx."
        )
        RAW_KLINE_DIRECT -> localizedText(
            language,
            "Direct ISO-14230 KWP2000 & Honda PGM-FI Keihin (Beat/Vario/CB) K-Line over USB FTDI/KKL at 10400 baud.",
            "KWP2000 ISO-14230 & Honda PGM-FI Keihin (Beat FI/Vario/CB) langsung lewat kabel USB FTDI KKL 10400 baud."
        )
        DOIP_ETHERNET_UDS -> localizedText(
            language,
            "ISO 13400-2 UDS over TCP/UDP port 13400 via USB Ethernet / ENET / Vehicle Wi-Fi LAN.",
            "UDS ISO 13400-2 lewat TCP/UDP port 13400 via kabel USB Ethernet / ENET / Wi-Fi LAN."
        )
        CUSTOM_ELM_INIT -> localizedText(
            language,
            "Define custom ELM327 AT initialization commands and pair with imported OBDb signalsets.",
            "Atur sendiri perintah AT init ELM327 beserta profil JSON OBDb yang diimpor."
        )
    }

    fun requiredAdapterBadge(language: AppLanguage): String = when (transportMode) {
        ProtocolTransportMode.ELM327 -> "ELM327 v1.5 / CAN"
        ProtocolTransportMode.RAW_USB_ALDL -> localizedText(language, "USB FTDI ALDL Cable", "Kabel USB FTDI ALDL")
        ProtocolTransportMode.RAW_USB_KLINE -> localizedText(language, "USB FTDI KKL Cable", "Kabel USB FTDI KKL")
        ProtocolTransportMode.DOIP_ETHERNET -> localizedText(language, "LAN / USB Ethernet", "LAN / USB Ethernet")
    }

    fun dtcModeLabel(): String = when (this) {
        OBD2_AUTO, MOTORCYCLE_EURO5_CAN -> "Mode 03 / 07 / 0A"
        JOBD_TOYOTA_DAIHATSU_KLINE,
        JOBD_SUZUKI_KLINE,
        JOBD_NISSAN_KLINE,
        JOBD_HONDA_MITSUBISHI,
        CUSTOM_ELM_INIT -> "JOBD 03 / 13 / 18"
        UDS_EV_ZEVON_UDS, DOIP_ETHERNET_UDS -> "UDS 0x19 (3-byte)"
        SAE_J1939_HEAVY_DUTY -> "J1939 DM1 / DM2"
        GM_ALDL_OPEL_BLAZER -> "GM ALDL Flags"
        RAW_KLINE_DIRECT -> "K-Line Direct DTC"
    }

    fun clearDtcModeLabel(): String = when (this) {
        UDS_EV_ZEVON_UDS, DOIP_ETHERNET_UDS -> "UDS 0x14"
        SAE_J1939_HEAVY_DUTY -> "J1939 DM11"
        GM_ALDL_OPEL_BLAZER -> "GM ALDL Clear"
        else -> "Mode 04"
    }

    fun defaultElmInitCommands(): List<String> = when (this) {
        OBD2_AUTO, MOTORCYCLE_EURO5_CAN -> emptyList()
        JOBD_TOYOTA_DAIHATSU_KLINE -> listOf(
            "ATIB96",
            "ATIIA13",
            "ATSH8113F1",
            "ATWM8113F13E",
            "ATST62"
        )
        JOBD_SUZUKI_KLINE -> listOf(
            "ATAL",
            "ATIB10",
            "ATKW0",
            "ATSW00",
            "ATSH8112F1",
            "ATST62"
        )
        JOBD_NISSAN_KLINE -> listOf(
            "ATSH8110F1",
            "ATKW0",
            "ATST62"
        )
        JOBD_HONDA_MITSUBISHI -> listOf("ATST62")
        UDS_EV_ZEVON_UDS -> listOf("ATCAF1", "ATAL")
        SAE_J1939_HEAVY_DUTY -> listOf("ATCAF0", "ATCP18", "ATSHEAFFF9")
        GM_ALDL_OPEL_BLAZER -> listOf("ATALDL8192")
        RAW_KLINE_DIRECT -> listOf("ATKLINE10400")
        DOIP_ETHERNET_UDS -> listOf("ATDOIP")
        CUSTOM_ELM_INIT -> emptyList()
    }

    companion object {
        private val allowedAtCommandRegex = Regex(
            "AT(?:AL|NL|AT[0-2]|CAF[01]|CFC[01]|KW[01]|IB(?:10|48|96)|(?:ST|SW|IIA|CP|TA|RA)[0-9A-F]{2}|" +
                "(?:SP|TP)A?[0-9A-C]|(?:SH|CRA|CF|CM)(?:[0-9A-F]{3}|[0-9A-F]{6}|[0-9A-F]{8})|WM[0-9A-F]{6}3E)"
        )

        internal fun isSafeCustomInitCommand(command: String): Boolean = allowedAtCommandRegex.matches(command)

        fun fromId(raw: String?): VehicleProtocolProfile =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: OBD2_AUTO

        fun parseAndSanitizeCustomAtCommands(raw: String): List<String> {
            if (raw.isBlank()) return emptyList()
            return raw.split(',', ';', '\n', '\r')
                .map { it.substringBefore('#').trim().uppercase().replace(Regex("\\s+"), "") }
                .filter(::isSafeCustomInitCommand)
                .distinct()
                .take(16)
        }
    }
}
