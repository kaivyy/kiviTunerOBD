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
        if (payload.isEmpty()) return false
        val startOffset = dtcStartOffset(message, protocolFamily)
        return if (startOffset == 2) {
            payload.size >= 2 && (payload[1].toInt() and 0xFF) <= (payload.size - 2) / 2
        } else {
            (payload.size - 1) % 2 == 0
        }
    }

    internal fun hasCompleteBareGroup(
        messages: List<EcuMessage>,
        expectedSid: Int,
        protocolFamily: ProtocolFamily
    ): Boolean = hasCompleteMultiFrameGroup(messages, expectedSid, protocolFamily)

    internal fun hasCompleteMultiFrameGroup(
        messages: List<EcuMessage>,
        expectedSid: Int,
        protocolFamily: ProtocolFamily
    ): Boolean {
        val matching = messages.filter {
            (it.payload.firstOrNull()?.toInt()?.and(0xFF)) == (expectedSid and 0xFF)
        }
        if (matching.isEmpty()) return false
        val allowMultiLine = matching.all {
            it.framing == WireFraming.BARE || it.framing == WireFraming.LEGACY_HEADER
        }
        if (matching.size == 1 || !allowMultiLine) {
            return matching.any { hasCompleteCodeList(it, protocolFamily) }
        }
        return matching.groupBy { it.ecuAddress }.values.any { ecuMsgs ->
            if (ecuMsgs.size == 1) {
                hasCompleteCodeList(ecuMsgs.single(), protocolFamily)
            } else {
                val first = ecuMsgs.first()
                if (dtcStartOffset(first, protocolFamily) == 2 && first.payload.size >= 2) {
                    val countByte = first.payload[1].toInt() and 0xFF
                    val totalPairs = (first.payload.size - 2) / 2 +
                        ecuMsgs.drop(1).sumOf { maxOf(0, it.payload.size - 1) / 2 }
                    countByte > 0 && countByte <= totalPairs
                } else {
                    ecuMsgs.all { it.payload.isNotEmpty() && (it.payload.size - 1) % 2 == 0 }
                }
            }
        }
    }

    private fun dtcStartOffset(msg: EcuMessage, protocolFamily: ProtocolFamily): Int {
        val p = msg.payload
        if (p.size < 2) return 1

        val bodyLen = p.size - 1
        val countByte = p[1].toInt() and 0xFF
        val maxPairsAfterCount = (p.size - 2) / 2

        // ISO 15765-4 CAN normally carries a 1-byte NODI DTC count (`43 <count> <hi> <lo>...`),
        // except non-standard CAN adapters/ECUs that omit the count byte cleanly.
        if (msg.framing == WireFraming.ISO_TP_CAN11 ||
            msg.framing == WireFraming.ISO_TP_CAN29 ||
            msg.framing == WireFraming.HEADERLESS_MULTIFRAME ||
            protocolFamily == ProtocolFamily.CAN_11BIT ||
            protocolFamily == ProtocolFamily.CAN_29BIT
        ) {
            return if (bodyLen >= 2 && bodyLen % 2 == 0 && countByte > maxPairsAfterCount) 1 else 2
        }

        if (msg.framing == WireFraming.LEGACY_HEADER || protocolFamily == ProtocolFamily.LEGACY) {
            return if (bodyLen % 2 == 1 && countByte <= 0x40) 2 else 1
        }

        // Bare headerless heuristic when protocol family is unknown:
        // Since each DTC is 2 bytes, an odd payload count after the SID proves byte 1 is a NODI count,
        // including multi-frame bare responses where the total count spans more than one line.
        return if (bodyLen % 2 == 1 && countByte <= 0x40) 2 else 1
    }
}
