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
     * Decodes legacy JOBD DTC replies from Mode 13 (`53 ...`) or KWP2000 Mode 18 (`58 <count> ...`).
     */
    fun decodeJobdDtcs(
        mode: Int,
        messages: List<EcuMessage>,
        timestampMs: Long
    ): List<DtcRecord> {
        val expectedSid = (mode + 0x40) and 0xFF
        val out = mutableListOf<DtcRecord>()
        val seen = hashSetOf<Pair<String, String>>()

        for (msg in messages) {
            val p = msg.payload
            if (p.size < 2 || (p[0].toInt() and 0xFF) != expectedSid) continue
            when (mode and 0xFF) {
                0x13 -> {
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
                        if (seen.add(msg.ecuAddress to code)) {
                            out += DtcRecord(
                                code = code,
                                status = DtcStatus.STORED,
                                ecuAddress = msg.ecuAddress,
                                timestampMs = timestampMs,
                                system = DtcSystem.fromPrefix(code[0]),
                                isGeneric = DtcCatalog.isGenericCode(code),
                                subsystem = DtcCatalog.classifySubsystem(code),
                                description = DtcCatalog.describe(code) ?: "JOBD K-Line fault code $code"
                            )
                        }
                    }
                }
                0x18 -> {
                    val count = p[1].toInt() and 0xFF
                    var idx = 2
                    var read = 0
                    while (idx + 2 < p.size && read < count) {
                        val hi = p[idx].toInt() and 0xFF
                        val lo = p[idx + 1].toInt() and 0xFF
                        val statusByte = p[idx + 2].toInt() and 0xFF
                        idx += 3
                        read++
                        val code = DtcDecoder.decodeTwoByteDtc(hi, lo) ?: continue
                        val status = if ((statusByte and 0x20) == 0) DtcStatus.STORED else DtcStatus.PENDING
                        if (seen.add(msg.ecuAddress to code)) {
                            out += DtcRecord(
                                code = code,
                                status = status,
                                ecuAddress = msg.ecuAddress,
                                timestampMs = timestampMs,
                                system = DtcSystem.fromPrefix(code[0]),
                                isGeneric = DtcCatalog.isGenericCode(code),
                                subsystem = DtcCatalog.classifySubsystem(code),
                                description = DtcCatalog.describe(code) ?: "KWP2000 fault code $code"
                            )
                        }
                    }
                }
            }
        }
        return out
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
