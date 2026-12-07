package com.kaivylabs.kivitunerobd.diagnostic.protocol

import com.kaivylabs.kivitunerobd.diagnostic.dtc.DtcCatalog
import com.kaivylabs.kivitunerobd.diagnostic.dtc.DtcDecoder
import com.kaivylabs.kivitunerobd.diagnostic.dtc.DtcRecord
import com.kaivylabs.kivitunerobd.diagnostic.dtc.DtcStatus
import com.kaivylabs.kivitunerobd.diagnostic.dtc.DtcSystem
import com.kaivylabs.kivitunerobd.diagnostic.obd.EcuMessage
import com.kaivylabs.kivitunerobd.diagnostic.pid.DecodedPidReading
import com.kaivylabs.kivitunerobd.diagnostic.pid.PidCatalog
import com.kaivylabs.kivitunerobd.diagnostic.pid.UnitKind

data class UdsDtcDecodeResult(
    val records: List<DtcRecord>,
    val milOn: Boolean?
)

/**
 * Clean-room ISO 14229-1 (UDS), SAE J1979-2 (OBDonUDS), and SAE J1979-3 (ZEVonUDS)
 * diagnostic encoder and decoder supporting EV traction batteries and imported OBDb signal sets.
 */
object UdsAndZevEngine {

    const val TESTER_PRESENT_CMD = "3E80"
    const val EXTENDED_SESSION_CMD = "1003"
    const val READ_DTC_BY_MASK_CMD = "19020D"
    const val CLEAR_DTC_CMD = "14FFFFFF"

    val defaultEvDids: List<Int> = listOf(
        0xF45B, // HV Battery SoC (%)
        0xF490, // HV Battery SoH (%)
        0xF491, // HV Pack Voltage (V)
        0xF492, // HV Pack Current (A)
        0xF493, // HV Pack Temperature (C)
        0xF494, // Cell Max Voltage (V)
        0xF495, // Cell Min Voltage (V)
        0xF40D, // Vehicle Speed
        0xF442  // 12V Aux Battery Voltage
    )

    val defaultDoipDids: List<Int> = listOf(
        0xF40C, // Engine RPM
        0xF405, // Coolant Temp
        0xF40D, // Vehicle Speed
        0xF442, // Aux Voltage
        0xF45B, // HV Battery SoC
        0xF490, // HV Battery SoH
        0xF491, // HV Pack Voltage
        0xF492  // HV Pack Current
    )

    fun readDidCommand(did: Int): String =
        "22" + (did and 0xFFFF).toString(16).uppercase().padStart(4, '0')

    fun decodeReadDataById(
        did: Int,
        messages: List<EcuMessage>,
        timestampMs: Long
    ): List<DecodedPidReading> {
        val didHi = (did ushr 8) and 0xFF
        val didLo = did and 0xFF
        val out = mutableListOf<DecodedPidReading>()

        for (msg in messages) {
            val p = msg.payload
            if (p.size < 4) continue
            if ((p[0].toInt() and 0xFF) != 0x62) continue
            if ((p[1].toInt() and 0xFF) != didHi || (p[2].toInt() and 0xFF) != didLo) continue
            val data = p.copyOfRange(3, p.size)
            val ecu = msg.ecuAddress

            when (did and 0xFFFF) {
                0xF45B -> if (data.isNotEmpty()) {
                    out += DecodedPidReading(PidCatalog.EXT_EV_SOC, ecu, u8(data, 0) * 100.0 / 255.0, UnitKind.PERCENT, timestampMs)
                }
                0xF490 -> if (data.isNotEmpty()) {
                    out += DecodedPidReading(PidCatalog.EXT_EV_SOH, ecu, u8(data, 0) * 100.0 / 255.0, UnitKind.PERCENT, timestampMs)
                }
                0xF491 -> if (data.size >= 2) {
                    out += DecodedPidReading(PidCatalog.EXT_EV_PACK_VOLTAGE, ecu, u16(data, 0) / 10.0, UnitKind.VOLTAGE, timestampMs)
                }
                0xF492 -> if (data.size >= 2) {
                    out += DecodedPidReading(PidCatalog.EXT_EV_PACK_CURRENT, ecu, s16(data, 0) / 10.0, UnitKind.CURRENT_A, timestampMs)
                }
                0xF493 -> if (data.isNotEmpty()) {
                    out += DecodedPidReading(PidCatalog.EXT_EV_PACK_TEMP, ecu, u8(data, 0) - 40.0, UnitKind.TEMP_C, timestampMs)
                }
                0xF494 -> if (data.size >= 2) {
                    out += DecodedPidReading(PidCatalog.EXT_EV_CELL_MAX, ecu, u16(data, 0) / 1000.0, UnitKind.VOLTAGE, timestampMs)
                }
                0xF495 -> if (data.size >= 2) {
                    out += DecodedPidReading(PidCatalog.EXT_EV_CELL_MIN, ecu, u16(data, 0) / 1000.0, UnitKind.VOLTAGE, timestampMs)
                }
                0xF40C -> if (data.size >= 2) {
                    out += DecodedPidReading(0x0C, ecu, u16(data, 0) / 4.0, UnitKind.RPM, timestampMs)
                }
                0xF40D -> if (data.isNotEmpty()) {
                    out += DecodedPidReading(0x0D, ecu, u8(data, 0).toDouble(), UnitKind.SPEED_KMH, timestampMs)
                }
                0xF405 -> if (data.isNotEmpty()) {
                    out += DecodedPidReading(0x05, ecu, u8(data, 0) - 40.0, UnitKind.TEMP_C, timestampMs)
                }
                0xF442 -> if (data.size >= 2) {
                    out += DecodedPidReading(0x42, ecu, u16(data, 0) / 1000.0, UnitKind.VOLTAGE, timestampMs)
                }
            }
        }
        return out
    }

    fun decodeCustomCommand(
        cmd: CustomSignalCommand,
        messages: List<EcuMessage>,
        timestampMs: Long
    ): List<DecodedPidReading> {
        if (cmd.commandHex.length < 2 || cmd.commandHex.length % 2 != 0) return emptyList()
        val reqService = cmd.commandHex.take(2).toIntOrNull(16) ?: return emptyList()
        val expectedSid = (reqService + 0x40) and 0xFF
        val prefixBytes = cmd.commandHex.chunked(2).mapNotNull { it.toIntOrNull(16) }
        val dataStartOffset = prefixBytes.size

        val out = mutableListOf<DecodedPidReading>()
        msgLoop@ for (msg in messages) {
            val p = msg.payload
            if (p.size <= dataStartOffset || (p[0].toInt() and 0xFF) != expectedSid) continue
            for (i in 1 until prefixBytes.size) {
                if ((p[i].toInt() and 0xFF) != prefixBytes[i]) continue@msgLoop
            }
            val data = p.copyOfRange(dataStartOffset, p.size)
            for (sig in cmd.signals) {
                val value = BitSignalExtractor.extractValue(
                    bytes = data,
                    bitOffset = sig.bitOffset,
                    bitLength = sig.bitLength,
                    littleEndian = sig.littleEndian,
                    signed = sig.signed,
                    mul = sig.mul,
                    div = sig.div,
                    add = sig.add
                ) ?: continue
                out += DecodedPidReading(
                    pid = sig.pidId,
                    ecuAddress = msg.ecuAddress,
                    value = value,
                    unitKind = sig.unitKind,
                    timestampMs = timestampMs
                )
            }
        }
        return out
    }

    /**
     * Decodes ISO 14229 UDS Service `0x59 02 <statusAvailMask> (<b0><b1><ftb><status>)...`.
     */
    fun decodeUdsDtcs(
        messages: List<EcuMessage>,
        timestampMs: Long
    ): UdsDtcDecodeResult {
        val records = mutableListOf<DtcRecord>()
        var anyMilOn: Boolean? = null
        val seen = hashSetOf<Pair<String, String>>()

        for (msg in messages) {
            val p = msg.payload
            if (p.size < 3) continue
            if ((p[0].toInt() and 0xFF) != 0x59 || (p[1].toInt() and 0xFF) != 0x02) continue

            var idx = 3
            while (idx + 3 < p.size) {
                val b0 = p[idx].toInt() and 0xFF
                val b1 = p[idx + 1].toInt() and 0xFF
                val ftb = p[idx + 2].toInt() and 0xFF
                val statusMask = p[idx + 3].toInt() and 0xFF
                idx += 4

                val baseCode = DtcDecoder.decodeTwoByteDtc(b0, b1) ?: continue
                val fullCode = if (ftb != 0) {
                    "$baseCode-${ftb.toString(16).uppercase().padStart(2, '0')}"
                } else {
                    baseCode
                }
                val isMil = (statusMask and 0x80) != 0
                if (isMil) anyMilOn = true else if (anyMilOn == null) anyMilOn = false

                val status = when {
                    (statusMask and 0x08) != 0 -> DtcStatus.STORED
                    (statusMask and 0x04) != 0 -> DtcStatus.PENDING
                    else -> DtcStatus.STORED
                }
                if (seen.add(msg.ecuAddress to fullCode)) {
                    records += DtcRecord(
                        code = fullCode,
                        status = status,
                        ecuAddress = msg.ecuAddress,
                        timestampMs = timestampMs,
                        system = DtcSystem.fromPrefix(baseCode[0]),
                        isGeneric = DtcCatalog.isGenericCode(baseCode),
                        subsystem = DtcCatalog.classifySubsystem(baseCode),
                        description = DtcCatalog.describe(baseCode) ?: "UDS DTC $fullCode (mask 0x${statusMask.toString(16).uppercase()})"
                    )
                }
            }
        }
        return UdsDtcDecodeResult(records = records, milOn = anyMilOn)
    }

    fun isPositiveClearResponse(messages: List<EcuMessage>): Boolean =
        messages.any { it.payload.isNotEmpty() && (it.payload[0].toInt() and 0xFF) == 0x54 }

    private fun u8(b: ByteArray, idx: Int): Int = b[idx].toInt() and 0xFF
    private fun u16(b: ByteArray, idx: Int): Int = (u8(b, idx) shl 8) or u8(b, idx + 1)
    private fun s16(b: ByteArray, idx: Int): Int {
        val raw = u16(b, idx)
        return if ((raw and 0x8000) != 0) raw - 0x10000 else raw
    }
}
