package com.kaivylabs.kivitunerobd.diagnostic.elm327

enum class ProtocolFamily {
    CAN_11BIT,
    CAN_29BIT,
    LEGACY,
    UNKNOWN
}

enum class ObdProtocol(
    val code: Char,
    val displayName: String,
    val family: ProtocolFamily
) {
    AUTO('0', "Automatic", ProtocolFamily.UNKNOWN),
    SAE_J1850_PWM('1', "SAE J1850 PWM (41.6 kbaud)", ProtocolFamily.LEGACY),
    SAE_J1850_VPW('2', "SAE J1850 VPW (10.4 kbaud)", ProtocolFamily.LEGACY),
    ISO_9141_2('3', "ISO 9141-2 (5 baud init)", ProtocolFamily.LEGACY),
    ISO_14230_4_KWP_5BAUD('4', "ISO 14230-4 KWP (5 baud init)", ProtocolFamily.LEGACY),
    ISO_14230_4_KWP_FAST('5', "ISO 14230-4 KWP (fast init)", ProtocolFamily.LEGACY),
    ISO_15765_4_CAN_11BIT_500K('6', "ISO 15765-4 CAN (11-bit ID, 500 kbaud)", ProtocolFamily.CAN_11BIT),
    ISO_15765_4_CAN_29BIT_500K('7', "ISO 15765-4 CAN (29-bit ID, 500 kbaud)", ProtocolFamily.CAN_29BIT),
    ISO_15765_4_CAN_11BIT_250K('8', "ISO 15765-4 CAN (11-bit ID, 250 kbaud)", ProtocolFamily.CAN_11BIT),
    ISO_15765_4_CAN_29BIT_250K('9', "ISO 15765-4 CAN (29-bit ID, 250 kbaud)", ProtocolFamily.CAN_29BIT),
    SAE_J1939_CAN('A', "SAE J1939 CAN (29-bit ID, 250 kbaud)", ProtocolFamily.CAN_29BIT),
    USER1_CAN('B', "User1 CAN (11-bit ID, 125 kbaud)", ProtocolFamily.CAN_11BIT),
    USER2_CAN('C', "User2 CAN (11-bit ID, 50 kbaud)", ProtocolFamily.CAN_11BIT);

    val isKwp: Boolean
        get() = this == ISO_14230_4_KWP_5BAUD || this == ISO_14230_4_KWP_FAST

    companion object {
        private val atdpnRegex = Regex("^A?\\s*([0-9A-C])$")

        internal fun matchesAtdpn(raw: String, expectedCode: Char): Boolean {
            val value = raw.trim().uppercase()
            val reported = atdpnRegex.matchEntire(value)?.groupValues?.get(1)?.single() ?: return false
            if (expectedCode == '0') return reported == '0' || value.length > 1 && value.startsWith('A')
            return value.length == 1 && reported == expectedCode
        }

        fun fromAtdpn(raw: String): ObdProtocol {
            // ATDPN prefixes 'A' when auto-search selected the protocol (e.g., "A6", "A5", "AA", "5").
            val cleaned = raw.trim().uppercase()
            val match = atdpnRegex.matchEntire(cleaned) ?: return AUTO
            val token = match.groupValues[1][0]
            return entries.firstOrNull { it.code == token } ?: AUTO
        }

        fun fromAtdpDescription(raw: String?): ObdProtocol {
            val upper = raw?.trim()?.uppercase()?.takeIf { it.isNotEmpty() } ?: return AUTO
            return when {
                upper.contains("J1939") -> SAE_J1939_CAN
                upper.contains("CAN") -> {
                    val is29Bit = upper.contains("29/500") ||
                        upper.contains("29/250") ||
                        upper.contains("29-BIT") ||
                        upper.contains("29 BIT")
                    val is250K = upper.contains("/250") || Regex("(?<!\\d)250\\s*K").containsMatchIn(upper)
                    val is125K = Regex("(?<!\\d)125\\s*K").containsMatchIn(upper)
                    val is50K = Regex("(?<!\\d)50\\s*K").containsMatchIn(upper)
                    when {
                        is29Bit && is250K -> ISO_15765_4_CAN_29BIT_250K
                        is29Bit -> ISO_15765_4_CAN_29BIT_500K
                        is250K -> ISO_15765_4_CAN_11BIT_250K
                        is125K -> USER1_CAN
                        is50K -> USER2_CAN
                        else -> ISO_15765_4_CAN_11BIT_500K
                    }
                }
                upper.contains("14230") || upper.contains("KWP") -> {
                    if (upper.contains("5 BAUD") || upper.contains("5-BAUD") || upper.contains("5BAUD")) {
                        ISO_14230_4_KWP_5BAUD
                    } else {
                        ISO_14230_4_KWP_FAST
                    }
                }
                upper.contains("9141") -> ISO_9141_2
                upper.contains("PWM") -> SAE_J1850_PWM
                upper.contains("VPW") -> SAE_J1850_VPW
                else -> AUTO
            }
        }
    }
}
