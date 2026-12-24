package com.kaivylabs.kivitunerobd.diagnostic.protocol

import com.kaivylabs.kivitunerobd.diagnostic.dtc.DtcCatalog
import com.kaivylabs.kivitunerobd.diagnostic.dtc.DtcDecoder
import com.kaivylabs.kivitunerobd.diagnostic.dtc.DtcRecord
import com.kaivylabs.kivitunerobd.diagnostic.dtc.DtcStatus
import com.kaivylabs.kivitunerobd.diagnostic.dtc.DtcSystem
import com.kaivylabs.kivitunerobd.diagnostic.obd.EcuMessage
import com.kaivylabs.kivitunerobd.diagnostic.pid.DecodedPidReading
import com.kaivylabs.kivitunerobd.diagnostic.pid.UnitKind

/**
 * Clean-room JOBD (Japanese Domestic Market K-Line / KWP2000) Mode 21, ATBD 1-byte header,
 * and Mode 13 / Mode 18 DTC decoder for Toyota/Daihatsu, Suzuki, Nissan, and Honda/Mitsubishi.
 */
object JobdMode21Engine {

    val defaultLocalPids = listOf(0x01, 0x03, 0x04)
    val block00LocalPids = listOf(0x00)

    fun decodeMode21(
        localPid: Int,
        messages: List<EcuMessage>,
        timestampMs: Long
    ): List<DecodedPidReading> {
        val out = mutableListOf<DecodedPidReading>()
        for (msg in messages) {
            val p = msg.payload
            if (msg.sequenceError || p.size < 3) continue
            if ((p[0].toInt() and 0xFF) != 0x61 || (p[1].toInt() and 0xFF) != (localPid and 0xFF)) {
                continue
            }
            val data = p.copyOfRange(2, p.size)
            val ecu = msg.ecuAddress
            when (localPid and 0xFF) {
                // Require the complete RPM field as well as coolant, even if optional trailing sensors are absent.
                0x00 -> if (data.size >= 22) decodeKwpBlock00(data, ecu, timestampMs, out)
                0x01 -> decodeConsolidatedBlock01(data, ecu, timestampMs, out)
                0x03 -> decodeBlock03(data, ecu, timestampMs, out)
                0x04 -> decodeBlock04(data, ecu, timestampMs, out)
            }
        }
        return out
    }

    /**
     * Parses raw `ATBD` debug buffer dump emitted by ELM327 on Nissan 1-byte KWP2000 K-Line ECUs.
     * Locates `61 <localPid>` frames and extracts byte payloads.
     */
    fun decodeNissanSingleByteHeader(
        atbdRaw: String,
        localPid: Int,
        timestampMs: Long
    ): List<DecodedPidReading> {
        val hexBytes = atbdRaw
            .split(Regex("\\s+"))
            .mapNotNull { token ->
                val clean = token.trim()
                if (clean.length == 2 && clean.all { it in '0'..'9' || it in 'A'..'F' || it in 'a'..'f' }) {
                    clean.toInt(16)
                } else {
                    null
                }
            }
        val markerIdx = hexBytes.indices.firstOrNull { i ->
            i + 2 < hexBytes.size && hexBytes[i] == 0x61 && hexBytes[i + 1] == (localPid and 0xFF)
        } ?: return emptyList()

        val slice = hexBytes.subList(markerIdx, hexBytes.size).map { it.toByte() }.toByteArray()
        return decodeMode21(
            localPid = localPid,
            messages = listOf(
                EcuMessage(
                    ecuAddress = "NISSAN-KL",
                    payload = slice,
                    framing = com.kaivylabs.kivitunerobd.diagnostic.obd.WireFraming.BARE
                )
            ),
            timestampMs = timestampMs
        )
    }

    /**
     * Filters JOBD Mode 13 (`53 ...`) or KWP2000 Mode 18 (`58 ...`) ECU messages,
     * preserving complete single-frame, 2-byte status-less Denso, and multi-line K-Line groups.
     */
    internal fun filterValidJobdDtcMessages(
        mode: Int,
        messages: List<EcuMessage>
    ): List<EcuMessage> {
        val expectedSid = (mode + 0x40) and 0xFF
        val matching = messages.filter { (it.payload.firstOrNull()?.toInt()?.and(0xFF)) == expectedSid }
        if (matching.isEmpty()) return emptyList()

        val valid = mutableListOf<EcuMessage>()
        for (ecuMsgs in matching.groupBy { it.ecuAddress }.values) {
            when (mode and 0xFF) {
                0x13 -> {
                    if (ecuMsgs.all { isSingleMode13Complete(it.payload) }) {
                        valid += ecuMsgs
                    } else if (ecuMsgs.size > 1 && isMultiLineMode13Complete(ecuMsgs)) {
                        valid += ecuMsgs
                    } else {
                        valid += ecuMsgs.filter { isSingleMode13Complete(it.payload) }
                    }
                }
                0x17, 0x18 -> {
                    if (ecuMsgs.all { isSingleMode18Complete(it.payload) }) {
                        valid += ecuMsgs
                    } else if (ecuMsgs.size > 1 && isMultiLineMode18Complete(ecuMsgs)) {
                        valid += ecuMsgs
                    } else {
                        valid += ecuMsgs.filter { isSingleMode18Complete(it.payload) }
                    }
                }
            }
        }
        return valid
    }

    /**
     * Decodes legacy JOBD DTC replies from Mode 13 (`53 ...`) or KWP2000 Mode 18 (`58 <count> ...`),
     * supporting single-frame, older 2-byte status-less Mode 18, and multi-line K-Line splits.
     */
    fun decodeJobdDtcs(
        mode: Int,
        messages: List<EcuMessage>,
        timestampMs: Long
    ): List<DtcRecord> {
        val expectedSid = (mode + 0x40) and 0xFF
        val out = mutableListOf<DtcRecord>()
        val seen = hashSetOf<Pair<String, String>>()

        fun appendRecord(ecuAddress: String, code: String, status: DtcStatus, fallbackPrefix: String) {
            if (seen.add(ecuAddress to code)) {
                out += DtcRecord(
                    code = code,
                    status = status,
                    ecuAddress = ecuAddress,
                    timestampMs = timestampMs,
                    system = DtcSystem.fromPrefix(code[0]),
                    isGeneric = DtcCatalog.isGenericCode(code),
                    subsystem = DtcCatalog.classifySubsystem(code),
                    description = DtcCatalog.describe(code) ?: "$fallbackPrefix $code"
                )
            }
        }

        val matching = messages.filter { (it.payload.firstOrNull()?.toInt()?.and(0xFF)) == expectedSid }
        for ((ecuAddress, ecuMsgs) in matching.groupBy { it.ecuAddress }) {
            when (mode and 0xFF) {
                0x13 -> {
                    if (ecuMsgs.size > 1 && !ecuMsgs.all { isSingleMode13Complete(it.payload) } &&
                        isMultiLineMode13Complete(ecuMsgs)
                    ) {
                        val first = ecuMsgs.first().payload
                        val declaredCount = first[1].toInt() and 0xFF
                        val combined = combineMode13MultiLineBytes(ecuMsgs)
                        var idx = 0
                        var remaining = declaredCount
                        while (idx + 1 < combined.size && remaining > 0) {
                            val hi = combined[idx]
                            val lo = combined[idx + 1]
                            idx += 2
                            remaining--
                            val code = DtcDecoder.decodeTwoByteDtc(hi, lo) ?: continue
                            appendRecord(ecuAddress, code, DtcStatus.STORED, "JOBD K-Line fault code")
                        }
                    } else {
                        for (msg in ecuMsgs) {
                            val p = msg.payload
                            if (p.size < 2) continue
                            val bodyLen = p.size - 1
                            val possibleCount = p[1].toInt() and 0xFF
                            val hasCountByte = bodyLen % 2 == 1 && possibleCount <= (p.size - 2) / 2
                            if (hasCountByte && possibleCount == 0) continue
                            var idx = if (hasCountByte) 2 else 1
                            var remaining = if (hasCountByte) possibleCount else Int.MAX_VALUE
                            while (idx + 1 < p.size && remaining > 0) {
                                val hi = p[idx].toInt() and 0xFF
                                val lo = p[idx + 1].toInt() and 0xFF
                                idx += 2
                                remaining--
                                val code = DtcDecoder.decodeTwoByteDtc(hi, lo) ?: continue
                                appendRecord(ecuAddress, code, DtcStatus.STORED, "JOBD K-Line fault code")
                            }
                        }
                    }
                }
                0x17, 0x18 -> {
                    if (ecuMsgs.size > 1 && !ecuMsgs.all { isSingleMode18Complete(it.payload) } &&
                        isMultiLineMode18Complete(ecuMsgs)
                    ) {
                        val first = ecuMsgs.first().payload
                        val count = first[1].toInt() and 0xFF
                        val combined = combineMode18MultiLineBytes(ecuMsgs)
                        decodeMode18Bytes(ecuAddress, count, combined, ::appendRecord)
                    } else {
                        for (msg in ecuMsgs) {
                            val p = msg.payload
                            if (p.size < 2) continue
                            val count = p[1].toInt() and 0xFF
                            if (count == 0) continue
                            val body = IntArray(p.size - 2) { i -> p[i + 2].toInt() and 0xFF }
                            decodeMode18Bytes(ecuAddress, count, body, ::appendRecord)
                        }
                    }
                }
            }
        }
        return out
    }

    private fun decodeMode18Bytes(
        ecuAddress: String,
        count: Int,
        body: IntArray,
        appendRecord: (String, String, DtcStatus, String) -> Unit
    ) {
        if (count <= 0) return
        if (body.size >= 3 * count) {
            var idx = 0
            var read = 0
            while (idx + 2 < body.size && read < count) {
                val hi = body[idx]
                val lo = body[idx + 1]
                val statusByte = body[idx + 2]
                idx += 3
                read++
                val code = DtcDecoder.decodeTwoByteDtc(hi, lo) ?: continue
                val status = if ((statusByte and 0x20) == 0) DtcStatus.STORED else DtcStatus.PENDING
                appendRecord(ecuAddress, code, status, "KWP2000 fault code")
            }
        } else if (body.size == 2 * count) {
            // Older Toyota/Daihatsu/Denso K-Line ECUs omit the 3rd KWP status byte on Service 0x18.
            var idx = 0
            var read = 0
            while (idx + 1 < body.size && read < count) {
                val hi = body[idx]
                val lo = body[idx + 1]
                idx += 2
                read++
                val code = DtcDecoder.decodeTwoByteDtc(hi, lo) ?: continue
                appendRecord(ecuAddress, code, DtcStatus.STORED, "KWP2000 fault code")
            }
        }
    }

    private fun isSingleMode13Complete(p: ByteArray): Boolean {
        if (p.isEmpty()) return false
        val bodyLen = p.size - 1
        return bodyLen % 2 == 0 ||
            (p.size >= 2 && bodyLen % 2 == 1 && (p[1].toInt() and 0xFF) <= (p.size - 2) / 2)
    }

    private fun isMultiLineMode13Complete(ecuMsgs: List<EcuMessage>): Boolean {
        val first = ecuMsgs.first().payload
        if (first.size < 2 || (first.size - 1) % 2 != 1) return false
        val declaredCount = first[1].toInt() and 0xFF
        val combinedSize = (first.size - 2) + ecuMsgs.drop(1).sumOf { maxOf(0, it.payload.size - 1) }
        return declaredCount > 0 && combinedSize >= 2 * declaredCount && combinedSize % 2 == 0
    }

    private fun combineMode13MultiLineBytes(ecuMsgs: List<EcuMessage>): IntArray {
        val first = ecuMsgs.first().payload
        val total = (first.size - 2) + ecuMsgs.drop(1).sumOf { maxOf(0, it.payload.size - 1) }
        val combined = IntArray(total)
        var pos = 0
        for (i in 2 until first.size) combined[pos++] = first[i].toInt() and 0xFF
        for (msg in ecuMsgs.drop(1)) {
            val p = msg.payload
            for (i in 1 until p.size) combined[pos++] = p[i].toInt() and 0xFF
        }
        return combined
    }

    private fun isSingleMode18Complete(p: ByteArray): Boolean {
        if (p.isEmpty()) return false
        if (p.size == 1) return true
        val count = p[1].toInt() and 0xFF
        return count == 0 || p.size >= 2 + 3 * count || p.size == 2 + 2 * count
    }

    private fun isMultiLineMode18Complete(ecuMsgs: List<EcuMessage>): Boolean {
        val first = ecuMsgs.first().payload
        if (first.size < 2) return false
        val count = first[1].toInt() and 0xFF
        if (count <= 0) return false
        val combinedSize = (first.size - 2) + ecuMsgs.drop(1).sumOf { maxOf(0, it.payload.size - 1) }
        return combinedSize >= 3 * count || combinedSize == 2 * count
    }

    private fun combineMode18MultiLineBytes(ecuMsgs: List<EcuMessage>): IntArray {
        val first = ecuMsgs.first().payload
        val total = (first.size - 2) + ecuMsgs.drop(1).sumOf { maxOf(0, it.payload.size - 1) }
        val combined = IntArray(total)
        var pos = 0
        for (i in 2 until first.size) combined[pos++] = first[i].toInt() and 0xFF
        for (msg in ecuMsgs.drop(1)) {
            val p = msg.payload
            for (i in 1 until p.size) combined[pos++] = p[i].toInt() and 0xFF
        }
        return combined
    }

    private fun decodeKwpBlock00(
        d: ByteArray,
        ecu: String,
        ts: Long,
        out: MutableList<DecodedPidReading>
    ) {
        // Unified Suzuki / KWP2000 local data block (response 61 00 + payload).
        if (d.size > 13) out += DecodedPidReading(0x04, ecu, u8(d, 13) * 100.0 / 255.0, UnitKind.PERCENT, ts)
        if (d.size > 14) out += DecodedPidReading(0x05, ecu, u8(d, 14) - 40.0, UnitKind.TEMP_C, ts)
        if (d.size > 15) out += DecodedPidReading(0x06, ecu, (u8(d, 15) - 128.0) * 100.0 / 128.0, UnitKind.PERCENT, ts)
        if (d.size > 16) out += DecodedPidReading(0x07, ecu, (u8(d, 16) - 128.0) * 100.0 / 128.0, UnitKind.PERCENT, ts)
        if (d.size > 19) out += DecodedPidReading(0x0B, ecu, u8(d, 19).toDouble(), UnitKind.PRESSURE_KPA, ts)
        if (d.size > 21) {
            val rpmRaw = (u8(d, 20) shl 8) or u8(d, 21)
            out += DecodedPidReading(0x0C, ecu, rpmRaw / 4.0, UnitKind.RPM, ts)
        }
        if (d.size > 22) out += DecodedPidReading(0x0D, ecu, u8(d, 22).toDouble(), UnitKind.SPEED_KMH, ts)
        if (d.size > 23) out += DecodedPidReading(0x0E, ecu, u8(d, 23).toDouble() - 64.0, UnitKind.TIMING_DEG, ts)
        if (d.size > 24) out += DecodedPidReading(0x0F, ecu, u8(d, 24) - 40.0, UnitKind.TEMP_C, ts)
        if (d.size > 26) {
            val mafRaw = (u8(d, 25) shl 8) or u8(d, 26)
            out += DecodedPidReading(0x10, ecu, mafRaw / 100.0, UnitKind.MAF_GS, ts)
        }
        if (d.size > 27) out += DecodedPidReading(0x11, ecu, u8(d, 27) * 100.0 / 255.0, UnitKind.PERCENT, ts)
        if (d.size > 29) out += DecodedPidReading(0x14, ecu, u8(d, 29) * 0.005, UnitKind.VOLTAGE, ts)
        if (d.size > 41) out += DecodedPidReading(0x33, ecu, u8(d, 41) * 0.5, UnitKind.PRESSURE_KPA, ts)
        if (d.size > 49) out += DecodedPidReading(0x42, ecu, u8(d, 49) * 0.0784, UnitKind.VOLTAGE, ts)
    }

    private fun decodeConsolidatedBlock01(
        d: ByteArray,
        ecu: String,
        ts: Long,
        out: MutableList<DecodedPidReading>
    ) {
        // Layout: [0]=Load%, [1]=ECT+40, [2..3]=RPM*4, [4]=Speed km/h, [5]=MAP kPa, [6]=TPS%, [7]=Batt*10V
        if (d.size >= 4) {
            out += DecodedPidReading(0x04, ecu, u8(d, 0) * 100.0 / 255.0, UnitKind.PERCENT, ts)
            out += DecodedPidReading(0x05, ecu, u8(d, 1) - 40.0, UnitKind.TEMP_C, ts)
            val rpmRaw = (u8(d, 2) shl 8) or u8(d, 3)
            out += DecodedPidReading(0x0C, ecu, rpmRaw / 4.0, UnitKind.RPM, ts)
        }
        if (d.size >= 5) {
            out += DecodedPidReading(0x0D, ecu, u8(d, 4).toDouble(), UnitKind.SPEED_KMH, ts)
        }
        if (d.size >= 6) {
            out += DecodedPidReading(0x0B, ecu, u8(d, 5).toDouble(), UnitKind.PRESSURE_KPA, ts)
        }
        if (d.size >= 7) {
            out += DecodedPidReading(0x11, ecu, u8(d, 6) * 100.0 / 255.0, UnitKind.PERCENT, ts)
        }
        if (d.size >= 8) {
            out += DecodedPidReading(0x42, ecu, u8(d, 7) / 10.0, UnitKind.VOLTAGE, ts)
        }
    }

    private fun decodeBlock03(
        d: ByteArray,
        ecu: String,
        ts: Long,
        out: MutableList<DecodedPidReading>
    ) {
        // Layout: [0]=IAT+40, [1]=(Timing+64)*2, [2]=STFT
        if (d.isNotEmpty()) {
            out += DecodedPidReading(0x0F, ecu, u8(d, 0) - 40.0, UnitKind.TEMP_C, ts)
        }
        if (d.size >= 2) {
            out += DecodedPidReading(0x0E, ecu, u8(d, 1) / 2.0 - 64.0, UnitKind.TIMING_DEG, ts)
        }
        if (d.size >= 3) {
            out += DecodedPidReading(0x06, ecu, (u8(d, 2) - 128.0) * 100.0 / 128.0, UnitKind.PERCENT, ts)
        }
    }

    private fun decodeBlock04(
        d: ByteArray,
        ecu: String,
        ts: Long,
        out: MutableList<DecodedPidReading>
    ) {
        // Layout: [0]=LTFT, [1..2]=MAF*100
        if (d.isNotEmpty()) {
            out += DecodedPidReading(0x07, ecu, (u8(d, 0) - 128.0) * 100.0 / 128.0, UnitKind.PERCENT, ts)
        }
        if (d.size >= 3) {
            val mafRaw = (u8(d, 1) shl 8) or u8(d, 2)
            out += DecodedPidReading(0x10, ecu, mafRaw / 100.0, UnitKind.MAF_GS, ts)
        }
    }

    private fun u8(b: ByteArray, idx: Int): Int = b[idx].toInt() and 0xFF
}
