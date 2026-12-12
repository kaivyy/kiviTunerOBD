package com.kaivylabs.kivitunerobd.diagnostic.dtc

import com.kaivylabs.kivitunerobd.diagnostic.elm327.ProtocolFamily
import com.kaivylabs.kivitunerobd.diagnostic.obd.EcuMessage
import com.kaivylabs.kivitunerobd.diagnostic.obd.WireFraming

data class DtcRecord(
    val code: String,
    val status: DtcStatus,
    val ecuAddress: String,
    val timestampMs: Long,
    val system: DtcSystem,
    val isGeneric: Boolean,
    val subsystem: String,
    val description: String?
)

/**
 * Decodes SAE J2012 2-byte diagnostic trouble codes across Modes 03, 07, and 0A.
 * Preserves ECU address provenance and handles CAN NODI count bytes vs legacy count-less frames.
 */
object DtcDecoder {

    private val systemChars = charArrayOf('P', 'C', 'B', 'U')
    private val hexChars = charArrayOf(
        '0', '1', '2', '3', '4', '5', '6', '7',
        '8', '9', 'A', 'B', 'C', 'D', 'E', 'F'
    )

    fun decodeTwoByteDtc(highByte: Int, lowByte: Int): String? {
        val hi = highByte and 0xFF
        val lo = lowByte and 0xFF
        if (hi == 0 && lo == 0) return null

        val system = systemChars[(hi ushr 6) and 0x03]
        val d1 = hexChars[(hi ushr 4) and 0x03]
        val d2 = hexChars[hi and 0x0F]
        val d3 = hexChars[(lo ushr 4) and 0x0F]
        val d4 = hexChars[lo and 0x0F]
        return "$system$d1$d2$d3$d4"
    }

    fun decodeModeResponse(
        messages: List<EcuMessage>,
        status: DtcStatus,
        protocolFamily: ProtocolFamily,
        timestampMs: Long
    ): List<DtcRecord> {
        val expectedSid = when (status) {
            DtcStatus.STORED -> 0x43
            DtcStatus.PENDING -> 0x47
            DtcStatus.PERMANENT -> 0x4A
        }

        val results = mutableListOf<DtcRecord>()
        val seenPerEcu = hashSetOf<Pair<String, String>>()

        for (msg in messages) {
            val p = msg.payload
            if (p.isEmpty() || (p[0].toInt() and 0xFF) != expectedSid) continue

            val startOffset = dtcStartOffset(msg, protocolFamily)
            val declaredCount = if (startOffset == 2 && p.size >= 2) (p[1].toInt() and 0xFF) else null
            if (declaredCount == 0) continue

            var idx = startOffset
            var decodedPairs = 0
            while (idx + 1 < p.size && (declaredCount == null || decodedPairs < declaredCount)) {
                val hi = p[idx].toInt() and 0xFF
                val lo = p[idx + 1].toInt() and 0xFF
                idx += 2

                val code = decodeTwoByteDtc(hi, lo) ?: continue
                decodedPairs++
                if (seenPerEcu.add(msg.ecuAddress to code)) {
                    results += DtcRecord(
                        code = code,
                        status = status,
                        ecuAddress = msg.ecuAddress,
                        timestampMs = timestampMs,
                        system = DtcSystem.fromPrefix(code[0]),
                        isGeneric = DtcCatalog.isGenericCode(code),
                        subsystem = DtcCatalog.classifySubsystem(code),
                        description = DtcCatalog.describe(code)
                    )
                }
            }
        }
        return results
    }

    internal fun hasCompleteCodeList(message: EcuMessage, protocolFamily: ProtocolFamily): Boolean {
        val payload = message.payload
        val carriesCount = message.framing == WireFraming.ISO_TP_CAN11 ||
            message.framing == WireFraming.ISO_TP_CAN29 || message.framing == WireFraming.HEADERLESS_MULTIFRAME ||
            protocolFamily == ProtocolFamily.CAN_11BIT || protocolFamily == ProtocolFamily.CAN_29BIT ||
            dtcStartOffset(message, protocolFamily) == 2
        if (!carriesCount) return payload.isNotEmpty() && (payload.size - 1) % 2 == 0
        if (payload.size < 2) return false
        return (payload[1].toInt() and 0xFF) <= (payload.size - 2) / 2
    }

    private fun dtcStartOffset(msg: EcuMessage, protocolFamily: ProtocolFamily): Int {
        val p = msg.payload
        if (p.size < 2) return 1

        // ISO 15765-4 CAN includes a 1-byte NODI DTC count at index 1 (`43 <count> <hi> <lo>...`).
        if (msg.framing == WireFraming.ISO_TP_CAN11 ||
            msg.framing == WireFraming.ISO_TP_CAN29 ||
            msg.framing == WireFraming.HEADERLESS_MULTIFRAME ||
            protocolFamily == ProtocolFamily.CAN_11BIT ||
            protocolFamily == ProtocolFamily.CAN_29BIT
        ) {
            return 2
        }

        if (msg.framing == WireFraming.LEGACY_HEADER || protocolFamily == ProtocolFamily.LEGACY) {
            return 1
        }

        // Bare headerless heuristic when protocol family is unknown:
        // Since each DTC is 2 bytes, an odd payload count after the SID proves byte 1 is a NODI count,
        // including multi-frame bare responses where the total count spans more than one line.
        val countByte = p[1].toInt() and 0xFF
        return if ((p.size - 1) % 2 == 1 && countByte <= 0x40) 2 else 1
    }
}
