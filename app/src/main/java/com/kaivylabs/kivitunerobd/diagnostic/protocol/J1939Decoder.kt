package com.kaivylabs.kivitunerobd.diagnostic.protocol

import com.kaivylabs.kivitunerobd.diagnostic.dtc.DtcRecord
import com.kaivylabs.kivitunerobd.diagnostic.dtc.DtcStatus
import com.kaivylabs.kivitunerobd.diagnostic.dtc.DtcSystem
import com.kaivylabs.kivitunerobd.diagnostic.pid.DecodedPidReading
import com.kaivylabs.kivitunerobd.diagnostic.pid.PidCatalog
import com.kaivylabs.kivitunerobd.diagnostic.pid.UnitKind

data class J1939CanId(
    val priority: Int,
    val pgn: Int,
    val sourceAddress: Int
)

data class J1939Frame(
    val header: J1939CanId,
    val data: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is J1939Frame) return false
        return header == other.header && data.contentEquals(other.data)
    }

    override fun hashCode(): Int = 31 * header.hashCode() + data.contentHashCode()
}

data class J1939DecodeResult(
    val readings: List<DecodedPidReading>,
    val dm1Dtcs: List<DtcRecord>,
    val dm2Dtcs: List<DtcRecord>,
    val milOn: Boolean?
)

/**
 * Clean-room SAE J1939-73 heavy-duty CAN decoder supporting standard engine/chassis PGNs
 * and Active/Previously Active Diagnostic Messages (`DM1` 65226, `DM2` 65227) with SPN/FMI tuples.
 */
object J1939Decoder {

    const val PGN_EEC1 = 61444
    const val PGN_ET1 = 65262
    const val PGN_EFL_P1 = 65263
    const val PGN_CCVS1 = 65265
    const val PGN_IC1 = 65270
    const val PGN_VEP1 = 65271
    const val PGN_DM1 = 65226
    const val PGN_DM2 = 65227
    const val PGN_DM11 = 65235

    val defaultTelemetryPgns: List<Int> = listOf(
        PGN_EEC1,
        PGN_ET1,
        PGN_CCVS1,
        PGN_EFL_P1,
        PGN_IC1,
        PGN_VEP1
    )

    fun parseCanId(canId29: Long): J1939CanId {
        val id = canId29 and 0x1FFFFFFFL
        val priority = ((id ushr 26) and 0x07L).toInt()
        val dp = ((id ushr 24) and 0x01L).toInt()
        val pf = ((id ushr 16) and 0xFFL).toInt()
        val ps = ((id ushr 8) and 0xFFL).toInt()
        val sa = (id and 0xFFL).toInt()
        val pgn = if (pf < 240) {
            (dp shl 16) or (pf shl 8)
        } else {
            (dp shl 16) or (pf shl 8) or ps
        }
        return J1939CanId(priority = priority, pgn = pgn, sourceAddress = sa)
    }

    fun requestPgnCommand(pgn: Int): String {
        val b0 = pgn and 0xFF
        val b1 = (pgn ushr 8) and 0xFF
        val b2 = (pgn ushr 16) and 0xFF
        return "00" + hex2(b0) + hex2(b1) + hex2(b2)
    }

    fun parseLines(lines: List<String>): List<J1939Frame> {
        val out = mutableListOf<J1939Frame>()
        for (rawLine in lines) {
            val tokens = rawLine.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (tokens.isEmpty()) continue
            val (canIdStr, dataTokens) = when {
                tokens[0].length == 8 && tokens[0].all(::isHexChar) -> tokens[0] to tokens.drop(1)
                tokens.size >= 5 && tokens.take(4).all { it.length == 2 && it.all(::isHexChar) } -> {
                    tokens.take(4).joinToString("") to tokens.drop(4)
                }
                else -> continue
            }
            val canId = canIdStr.toLongOrNull(16) ?: continue
            val dataBytes = dataTokens.flatMap { tok ->
                if (tok.length == 2) listOfNotNull(tok.toIntOrNull(16))
                else tok.chunked(2).mapNotNull { if (it.length == 2) it.toIntOrNull(16) else null }
            }.map { it.toByte() }.toByteArray()
            if (dataBytes.isEmpty()) continue
            out += J1939Frame(header = parseCanId(canId), data = dataBytes)
        }
        return out
    }

    fun decodeLines(lines: List<String>, timestampMs: Long): J1939DecodeResult {
        val frames = parseLines(lines)
        val readings = mutableListOf<DecodedPidReading>()
        val dm1 = mutableListOf<DtcRecord>()
        val dm2 = mutableListOf<DtcRecord>()
        var milOn: Boolean? = null

        for (frame in frames) {
            val ecu = "J1939-${hex2(frame.header.sourceAddress)}"
            val d = frame.data
            when (frame.header.pgn) {
                PGN_EEC1 -> {
                    if (d.size >= 3 && u8(d, 2) != 0xFF) {
                        val trq = u8(d, 2) - 125.0
                        readings += DecodedPidReading(0x62, ecu, trq, UnitKind.PERCENT, timestampMs)
                    }
                    if (d.size >= 5) {
                        val raw = u16Le(d, 3)
                        if (raw != 0xFFFF) {
                            readings += DecodedPidReading(0x0C, ecu, raw * 0.125, UnitKind.RPM, timestampMs)
                        }
                    }
                }
                PGN_ET1 -> {
                    if (d.isNotEmpty() && u8(d, 0) != 0xFF) {
                        readings += DecodedPidReading(0x05, ecu, u8(d, 0) - 40.0, UnitKind.TEMP_C, timestampMs)
                    }
                    if (d.size >= 4) {
                        val raw = u16Le(d, 2)
                        if (raw != 0xFFFF) {
                            readings += DecodedPidReading(0x5C, ecu, raw * 0.03125 - 273.0, UnitKind.TEMP_C, timestampMs)
                        }
                    }
                }
                PGN_CCVS1 -> {
                    if (d.size >= 3) {
                        val raw = u16Le(d, 1)
                        if (raw != 0xFFFF) {
                            readings += DecodedPidReading(0x0D, ecu, raw / 256.0, UnitKind.SPEED_KMH, timestampMs)
                        }
                    }
                }
                PGN_EFL_P1 -> {
                    if (d.isNotEmpty() && u8(d, 0) != 0xFF) {
                        readings += DecodedPidReading(PidCatalog.EXT_J1939_FUEL_PRESSURE, ecu, u8(d, 0) * 4.0, UnitKind.PRESSURE_KPA, timestampMs)
                    }
                    if (d.size >= 4 && u8(d, 3) != 0xFF) {
                        readings += DecodedPidReading(PidCatalog.EXT_J1939_OIL_PRESSURE, ecu, u8(d, 3) * 4.0, UnitKind.PRESSURE_KPA, timestampMs)
                    }
                }
                PGN_IC1 -> {
                    if (d.size >= 2 && u8(d, 1) != 0xFF) {
                        readings += DecodedPidReading(PidCatalog.EXT_J1939_BOOST_PRESSURE, ecu, u8(d, 1) * 2.0, UnitKind.PRESSURE_KPA, timestampMs)
                    }
                    if (d.size >= 3 && u8(d, 2) != 0xFF) {
                        readings += DecodedPidReading(0x0F, ecu, u8(d, 2) - 40.0, UnitKind.TEMP_C, timestampMs)
                    }
                }
                PGN_VEP1 -> {
                    if (d.size >= 6) {
                        val raw = u16Le(d, 4)
                        if (raw != 0xFFFF) {
                            readings += DecodedPidReading(0x42, ecu, raw * 0.05, UnitKind.VOLTAGE, timestampMs)
                        }
                    }
                }
                PGN_DM1 -> {
                    val (list, dmMil) = decodeDmPacket(d, ecu, DtcStatus.STORED, timestampMs)
                    dm1 += list
                    if (dmMil != null) milOn = (milOn == true) || dmMil
                }
                PGN_DM2 -> {
                    val (list, _) = decodeDmPacket(d, ecu, DtcStatus.PENDING, timestampMs)
                    dm2 += list
                }
            }
        }
        return J1939DecodeResult(readings = readings, dm1Dtcs = dm1, dm2Dtcs = dm2, milOn = milOn)
    }

    private fun decodeDmPacket(
        data: ByteArray,
        ecu: String,
        status: DtcStatus,
        timestampMs: Long
    ): Pair<List<DtcRecord>, Boolean?> {
        if (data.size < 6) return emptyList<DtcRecord>() to null
        val lampByte = u8(data, 0)
        val milOn = ((lampByte ushr 6) and 0x03) == 1 || ((lampByte ushr 4) and 0x03) == 1
        val out = mutableListOf<DtcRecord>()
        var idx = 2
        while (idx + 3 < data.size) {
            val b0 = u8(data, idx)
            val b1 = u8(data, idx + 1)
            val b2 = u8(data, idx + 2)
            val b3 = u8(data, idx + 3)
            idx += 4
            if (b0 == 0 && b1 == 0 && b2 == 0) continue
            if (b0 == 0xFF && b1 == 0xFF && b2 == 0xFF) continue
            val spn = b0 or (b1 shl 8) or ((b2 and 0xE0) shl 11)
            val fmi = b2 and 0x1F
            val occ = b3 and 0x7F
            val code = "SPN $spn / FMI $fmi"
            val fmiDesc = fmiDescriptions[fmi] ?: "Failure mode $fmi"
            out += DtcRecord(
                code = code,
                status = status,
                ecuAddress = ecu,
                timestampMs = timestampMs,
                system = DtcSystem.POWERTRAIN,
                isGeneric = false,
                subsystem = "SAE J1939 Commercial",
                description = "$fmiDesc (SPN $spn, OC $occ)"
            )
        }
        return out to milOn
    }

    private val fmiDescriptions = mapOf(
        0 to "Data Valid But Above Normal Operating Range (Severe)",
        1 to "Data Valid But Below Normal Operating Range (Severe)",
        2 to "Data Erratic, Intermittent or Incorrect",
        3 to "Voltage Above Normal, or Shorted to High Source",
        4 to "Voltage Below Normal, or Shorted to Low Source",
        5 to "Current Below Normal or Open Circuit",
        6 to "Current Above Normal or Grounded Circuit",
        7 to "Mechanical System Not Responding",
        8 to "Abnormal Frequency, Pulse Width, or Period",
        9 to "Abnormal Update Rate",
        10 to "Abnormal Rate of Change",
        11 to "Root Cause Not Known",
        12 to "Bad Intelligent Device or Component",
        13 to "Out of Calibration",
        14 to "Special Instructions",
        15 to "Data Valid But Above Normal Operating Range (Least Severe)",
        16 to "Data Valid But Above Normal Operating Range (Moderately Severe)",
        17 to "Data Valid But Below Normal Operating Range (Least Severe)",
        18 to "Data Valid But Below Normal Operating Range (Moderately Severe)",
        19 to "Received Network Data in Error",
        31 to "Condition Exists"
    )

    private fun u8(b: ByteArray, idx: Int): Int = b[idx].toInt() and 0xFF
    private fun u16Le(b: ByteArray, idx: Int): Int = u8(b, idx) or (u8(b, idx + 1) shl 8)
    private fun hex2(v: Int): String = (v and 0xFF).toString(16).uppercase().padStart(2, '0')
    private fun isHexChar(c: Char): Boolean = c in '0'..'9' || c in 'A'..'F' || c in 'a'..'f'
}
