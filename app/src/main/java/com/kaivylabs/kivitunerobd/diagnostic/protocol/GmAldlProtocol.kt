package com.kaivylabs.kivitunerobd.diagnostic.protocol

import com.kaivylabs.kivitunerobd.diagnostic.dtc.DtcRecord
import com.kaivylabs.kivitunerobd.diagnostic.dtc.DtcStatus
import com.kaivylabs.kivitunerobd.diagnostic.dtc.DtcSystem
import com.kaivylabs.kivitunerobd.diagnostic.pid.DecodedPidReading
import com.kaivylabs.kivitunerobd.diagnostic.pid.PidCatalog
import com.kaivylabs.kivitunerobd.diagnostic.pid.UnitKind

data class GmAldlDecodeResult(
    val readings: List<DecodedPidReading>,
    val dtcs: List<DtcRecord>,
    val milOn: Boolean
)

/**
 * Clean-room GM OBD-I ALDL 8192 baud protocol codec for Opel Blazer (SOHC/DOHC GM Delco/Multec)
 * and user-imported TunerPro `.adx` definition files over USB FTDI ALDL interfaces.
 */
object GmAldlProtocol {

    const val BAUD_RATE = 8192
    const val DEFAULT_ECM_ID = 0xF4

    /** Two's complement 8-bit checksum (`256 - (sum mod 256)` mod 256). */
    fun checksum(bytes: ByteArray, length: Int = bytes.size): Int {
        var sum = 0
        for (i in 0 until minOf(length, bytes.size)) {
            sum = (sum + (bytes[i].toInt() and 0xFF)) and 0xFF
        }
        return (256 - sum) and 0xFF
    }

    fun verifyChecksum(frame: ByteArray): Boolean {
        if (frame.size < 4) return false
        var total = 0
        for (b in frame) {
            total = (total + (b.toInt() and 0xFF)) and 0xFF
        }
        return total == 0
    }

    /** Mode 1 ALDL request: `[ecmId, 0x57, 0x01, modeParam, checksum]` (`0x57` = 2 bytes + 0x55 offset). */
    fun buildMode1Request(ecmId: Int = DEFAULT_ECM_ID, modeParam: Int = 0x00): ByteArray {
        val body = byteArrayOf(ecmId.toByte(), 0x57, 0x01, modeParam.toByte())
        return body + byteArrayOf(checksum(body).toByte())
    }

    /** ALDL Mode 0x0A Clear Malfunction Codes request: `[ecmId, 0x56, 0x0A, checksum]`. */
    fun buildClearDtcRequest(ecmId: Int = DEFAULT_ECM_ID): ByteArray {
        val body = byteArrayOf(ecmId.toByte(), 0x56, 0x0A)
        return body + byteArrayOf(checksum(body).toByte())
    }

    /**
     * Strips half-duplex TX echo from single-wire ALDL RX stream and extracts the valid ECM reply frame.
     */
    fun stripEchoAndExtractFrame(
        rawBytes: ByteArray,
        sentRequest: ByteArray?,
        acceptFrame: (ByteArray) -> Boolean = { true }
    ): ByteArray? {
        if (rawBytes.isEmpty()) return null
        val start = if (sentRequest != null &&
            rawBytes.size >= sentRequest.size &&
            rawBytes.copyOfRange(0, sentRequest.size).contentEquals(sentRequest)
        ) {
            sentRequest.size
        } else {
            0
        }
        val remaining = rawBytes.copyOfRange(start, rawBytes.size)
        for (i in 0..(remaining.size - 4)) {
            val lenByte = remaining[i + 1].toInt() and 0xFF
            if (lenByte < 0x56) continue
            val payloadLen = lenByte - 0x55
            val totalLen = payloadLen + 3 // ecmId + lenByte + (mode + data = payloadLen) + checksum
            if (totalLen in 4..remaining.size - i) {
                val candidate = remaining.copyOfRange(i, i + totalLen)
                if (verifyChecksum(candidate) &&
                    (sentRequest == null || !candidate.contentEquals(sentRequest)) &&
                    acceptFrame(candidate)
                ) {
                    return candidate
                }
            }
        }
        return null
    }

    /**
     * Decodes a Mode 1 GM Delco / Opel Blazer 8192 baud frame (or custom `.adx` byte layout).
     * Canonical payload offsets follow GM 1227xxx / Delco Multec stream order when full frame is passed
     * (`[0]=ID, [1]=Len, [2]=Mode 0x01, [3..]=payload, [last]=Checksum`).
     */
    fun decodeOpelBlazerFrame(
        frame: ByteArray,
        timestampMs: Long,
        customAdx: AdxProfile? = null
    ): GmAldlDecodeResult {
        val ecu = "GM-ALDL-${hex2(frame.getOrNull(0)?.toInt() ?: DEFAULT_ECM_ID)}"
        val readings = mutableListOf<DecodedPidReading>()

        if (customAdx != null && customAdx.signals.isNotEmpty()) {
            for (sig in customAdx.signals) {
                val idx = customAdx.payloadOffset + sig.byteOffset
                if (idx < 0 || idx > frame.size - sig.byteSize - 1) continue
                val raw = if (sig.byteSize == 2) {
                    val v = (u8(frame, idx) shl 8) or u8(frame, idx + 1)
                    if (sig.signed && (v and 0x8000) != 0) (v - 0x10000).toDouble() else v.toDouble()
                } else {
                    val v = u8(frame, idx)
                    if (sig.signed && (v and 0x80) != 0) (v - 0x100).toDouble() else v.toDouble()
                }
                val scaled = raw * sig.scale + sig.offset
                readings += DecodedPidReading(sig.pidId, ecu, scaled, sig.unitKind, timestampMs)
            }
            return GmAldlDecodeResult(readings = readings, dtcs = emptyList(), milOn = false)
        }

        // Standard GM Delco / Opel Blazer 2.2L ALDL payload indices starting after 3-byte frame header (`offset = 3`).
        val p = 3
        if (frame.size >= p + 20) {
            val rpm = u8(frame, p + 4) * 25.0
            val speedKmh = u8(frame, p + 5).toDouble()
            val ectC = u8(frame, p + 6) * 0.75 - 40.0
            val iatC = u8(frame, p + 7) * 0.75 - 40.0
            val tpsPct = u8(frame, p + 8) * 100.0 / 255.0
            val mapKpa = u8(frame, p + 9) * 0.4 + 10.0
            val batteryV = u8(frame, p + 10) * 0.1
            val o2Volts = u8(frame, p + 11) * 0.00442
            val iacSteps = u8(frame, p + 12).toDouble()
            val timingDeg = (u8(frame, p + 13) - 64.0) * 0.35
            val injPwMs = if (frame.size >= p + 16) {
                (((u8(frame, p + 14) shl 8) or u8(frame, p + 15)) * 0.01526)
            } else {
                0.0
            }
            val knockDeg = u8(frame, p + 16) * 0.25

            readings += DecodedPidReading(0x0C, ecu, rpm, UnitKind.RPM, timestampMs)
            readings += DecodedPidReading(0x0D, ecu, speedKmh, UnitKind.SPEED_KMH, timestampMs)
            readings += DecodedPidReading(0x05, ecu, ectC, UnitKind.TEMP_C, timestampMs)
            readings += DecodedPidReading(0x0F, ecu, iatC, UnitKind.TEMP_C, timestampMs)
            readings += DecodedPidReading(0x11, ecu, tpsPct, UnitKind.PERCENT, timestampMs)
            readings += DecodedPidReading(0x0B, ecu, mapKpa, UnitKind.PRESSURE_KPA, timestampMs)
            readings += DecodedPidReading(0x42, ecu, batteryV, UnitKind.VOLTAGE, timestampMs)
            readings += DecodedPidReading(0x0E, ecu, timingDeg, UnitKind.TIMING_DEG, timestampMs)
            readings += DecodedPidReading(PidCatalog.EXT_ALDL_IAC_STEPS, ecu, iacSteps, UnitKind.STEPS, timestampMs)
            readings += DecodedPidReading(PidCatalog.EXT_ALDL_O2_VOLTAGE, ecu, o2Volts, UnitKind.VOLTAGE, timestampMs)
            readings += DecodedPidReading(PidCatalog.EXT_ALDL_INJ_PW_MS, ecu, injPwMs, UnitKind.MILLISECONDS, timestampMs)
            readings += DecodedPidReading(PidCatalog.EXT_ALDL_KNOCK_RETARD, ecu, knockDeg, UnitKind.TIMING_DEG, timestampMs)
        }

        val dtcs = mutableListOf<DtcRecord>()
        if (frame.size >= p + 22) {
            val malByte1 = u8(frame, p + 18)
            val malByte2 = u8(frame, p + 19)
            decodeMalfunctionByte(malByte1, mal1Table, ecu, timestampMs, dtcs)
            decodeMalfunctionByte(malByte2, mal2Table, ecu, timestampMs, dtcs)
        }
        return GmAldlDecodeResult(readings = readings, dtcs = dtcs, milOn = dtcs.isNotEmpty())
    }

    private fun decodeMalfunctionByte(
        mask: Int,
        table: Map<Int, Pair<String, String>>,
        ecu: String,
        ts: Long,
        out: MutableList<DtcRecord>
    ) {
        for ((bit, info) in table) {
            if ((mask and (1 shl bit)) != 0) {
                val (code, desc) = info
                out += DtcRecord(
                    code = code,
                    status = DtcStatus.STORED,
                    ecuAddress = ecu,
                    timestampMs = ts,
                    system = DtcSystem.POWERTRAIN,
                    isGeneric = false,
                    subsystem = "GM ALDL OBD-I",
                    description = desc
                )
            }
        }
    }

    private val mal1Table = mapOf(
        0 to ("GM-13" to "Oxygen Sensor (O2) circuit open / no cross-counts"),
        1 to ("GM-14" to "Engine Coolant Temp (ECT) sensor signal high / shorted low"),
        2 to ("GM-15" to "Engine Coolant Temp (ECT) sensor signal low / open circuit"),
        3 to ("GM-21" to "Throttle Position Sensor (TPS) voltage high"),
        4 to ("GM-22" to "Throttle Position Sensor (TPS) voltage low"),
        5 to ("GM-24" to "Vehicle Speed Sensor (VSS) signal missing")
    )

    private val mal2Table = mapOf(
        0 to ("GM-33" to "MAP Sensor voltage high (vacuum low / open hose)"),
        1 to ("GM-34" to "MAP Sensor voltage low"),
        2 to ("GM-35" to "Idle Air Control (IAC) idle speed error"),
        3 to ("GM-42" to "Electronic Spark Timing (EST) bypass fault"),
        4 to ("GM-44" to "Oxygen Sensor lean exhaust"),
        5 to ("GM-45" to "Oxygen Sensor rich exhaust")
    )

    private fun u8(b: ByteArray, idx: Int): Int = b[idx].toInt() and 0xFF
    private fun hex2(v: Int): String = (v and 0xFF).toString(16).uppercase().padStart(2, '0')
}
