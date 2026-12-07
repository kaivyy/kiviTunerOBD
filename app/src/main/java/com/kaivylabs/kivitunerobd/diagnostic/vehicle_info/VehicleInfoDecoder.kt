package com.kaivylabs.kivitunerobd.diagnostic.vehicle_info

import com.kaivylabs.kivitunerobd.core.model.VinValidator
import com.kaivylabs.kivitunerobd.diagnostic.obd.EcuMessage

data class EcuInfoRecord(
    val ecuAddress: String,
    val values: List<String>
)

data class IptCounter(
    val label: String,
    val count: Int
)

/**
 * Decodes SAE J1979 vehicle information & compliance identity:
 * - `0902` VIN (17-char ASCII)
 * - `0904` Calibration ID (16-byte ASCII chunks)
 * - `0906` Calibration Verification Number (4-byte hex chunks)
 * - `0908` / `090B` In-Use Performance Tracking (Spark & Compression counters)
 * - `090A` ECU Name (20-byte ASCII)
 * - `011C` OBD Standards & `0151` Fuel Type
 */
object VehicleInfoDecoder {

    private val sparkIptLabels = listOf(
        "OBDCOND", "IGNCNTR", "CATCOMP1", "CATCOND1",
        "CATCOMP2", "CATCOND2", "O2SCOMP1", "O2SCOND1",
        "O2SCOMP2", "O2SCOND2", "EGRCOMP", "EGRCOND",
        "AIRCOMP", "AIRCOND", "EVAPCOMP", "EVAPCOND",
        "SO2SCOMP1", "SO2SCOND1", "SO2SCOMP2", "SO2SCOND2"
    )

    private val compressionIptLabels = listOf(
        "OBDCOND", "IGNCNTR", "HCCATCOMP", "HCCATCOND",
        "NCATCOMP", "NCATCOND", "NADSCOMP", "NADSCOND",
        "PMCOMP", "PMCOND", "EGSCOMP", "EGSCOND",
        "EGRCOMP", "EGRCOND", "BPCOMP", "BPCOND",
        "FUELCOMP", "FUELCOND"
    )

    fun decodeVin(messages: List<EcuMessage>): Pair<String, String>? {
        for ((ecu, body) in extractBodiesPerEcu(messages, infoType = 0x02)) {
            val ascii = body
                .filter { it in 0x20..0x7E }
                .map { it.toChar() }
                .joinToString("")
                .trim()

            if (ascii.length == 17) {
                val normalized = VinValidator.normalize(ascii)
                if (VinValidator.isValid(normalized)) {
                    return ecu to normalized
                }
            } else if (ascii.length > 17) {
                var fallbackMatch: String? = null
                for (start in 0..(ascii.length - 17)) {
                    val candidate = VinValidator.normalize(ascii.substring(start, start + 17))
                    if (VinValidator.hasValidCheckDigit(candidate)) {
                        return ecu to candidate
                    }
                    if (fallbackMatch == null && VinValidator.isValid(candidate)) {
                        fallbackMatch = candidate
                    }
                }
                if (fallbackMatch != null) {
                    return ecu to fallbackMatch
                }
            }
        }
        return null
    }

    fun decodeCalibrationIds(messages: List<EcuMessage>): List<EcuInfoRecord> =
        decodeFixedAsciiRecords(messages, infoType = 0x04, chunkSize = 16)

    fun decodeCvns(messages: List<EcuMessage>): List<EcuInfoRecord> {
        val out = mutableListOf<EcuInfoRecord>()
        for ((ecu, body) in extractBodiesPerEcu(messages, infoType = 0x06)) {
            val chunks = body.chunked(4)
                .filter { it.size == 4 }
                .map { four ->
                    four.joinToString("") { b ->
                        (b and 0xFF).toString(16).uppercase().padStart(2, '0')
                    }
                }
            if (chunks.isNotEmpty()) {
                out += EcuInfoRecord(ecuAddress = ecu, values = chunks)
            }
        }
        return out
    }

    fun decodeEcuNames(messages: List<EcuMessage>): List<EcuInfoRecord> =
        decodeFixedAsciiRecords(messages, infoType = 0x0A, chunkSize = 20)

    fun decodeInUsePerformanceTracking(
        messages: List<EcuMessage>,
        infoType: Int
    ): List<IptCounter> {
        val labels = when (infoType) {
            0x08 -> sparkIptLabels
            0x0B -> compressionIptLabels
            else -> return emptyList()
        }
        val body = extractBodiesPerEcu(messages, infoType = infoType).firstOrNull()?.second ?: return emptyList()
        val counters = mutableListOf<IptCounter>()
        var idx = 0
        var labelIdx = 0
        while (idx + 1 < body.size && labelIdx < labels.size) {
            val value = ((body[idx] and 0xFF) shl 8) or (body[idx + 1] and 0xFF)
            counters += IptCounter(label = labels[labelIdx], count = value)
            idx += 2
            labelIdx++
        }
        return counters
    }

    fun decodeObdStandard(messages: List<EcuMessage>): String? {
        for (msg in messages) {
            val p = msg.payload
            if (p.size >= 3 && (p[0].toInt() and 0xFF) == 0x41 && (p[1].toInt() and 0xFF) == 0x1C) {
                val code = p[2].toInt() and 0xFF
                return describeObdStandard(code)
            }
        }
        return null
    }

    fun decodeFuelType(messages: List<EcuMessage>): String? {
        for (msg in messages) {
            val p = msg.payload
            if (p.size >= 3 && (p[0].toInt() and 0xFF) == 0x41 && (p[1].toInt() and 0xFF) == 0x51) {
                val code = p[2].toInt() and 0xFF
                return describeFuelType(code)
            }
        }
        return null
    }

    private fun describeObdStandard(code: Int): String = when (code) {
        1 -> "OBD-II (CARB)"
        2 -> "OBD (EPA)"
        3 -> "OBD and OBD-II"
        4 -> "OBD-I"
        5 -> "Not OBD compliant"
        6 -> "EOBD (Europe)"
        7 -> "EOBD and OBD-II"
        8 -> "EOBD and OBD"
        9 -> "EOBD, OBD and OBD-II"
        10 -> "JOBD (Japan)"
        11 -> "JOBD and OBD-II"
        12 -> "JOBD and EOBD"
        13 -> "JOBD, EOBD and OBD-II"
        17 -> "EMD (Engine Manufacturer Diagnostics)"
        18 -> "EMD+"
        19 -> "HD OBD-C"
        20 -> "HD OBD"
        21 -> "WWH OBD"
        23 -> "HD EOBD-I"
        24 -> "HD EOBD-I N"
        25 -> "HD EOBD-II"
        26 -> "HD EOBD-II N"
        28 -> "OBDBr-1 (Brazil)"
        29 -> "OBDBr-2 (Brazil)"
        30 -> "KOBD (Korea)"
        31 -> "IOBD I (India)"
        32 -> "IOBD II (India)"
        33 -> "HD EOBD-IV"
        else -> "OBD Standard 0x${code.toString(16).uppercase().padStart(2, '0')}"
    }

    private fun describeFuelType(code: Int): String = when (code) {
        1 -> "Gasoline / Petrol"
        2 -> "Methanol"
        3 -> "Ethanol"
        4 -> "Diesel"
        5 -> "LPG"
        6 -> "CNG"
        7 -> "Propane"
        8 -> "Electric"
        9 -> "Bifuel (Gasoline)"
        10 -> "Bifuel (Methanol)"
        11 -> "Bifuel (Ethanol)"
        12 -> "Bifuel (LPG)"
        13 -> "Bifuel (CNG)"
        14 -> "Bifuel (Propane)"
        15 -> "Bifuel (Electric)"
        16 -> "Bifuel (Electric / Combustion)"
        17 -> "Hybrid Gasoline"
        18 -> "Hybrid Ethanol"
        19 -> "Hybrid Diesel"
        20 -> "Hybrid Electric"
        21 -> "Hybrid (Electric / Combustion)"
        22 -> "Hybrid Regenerative"
        23 -> "Bifuel (Diesel)"
        else -> "Fuel Type 0x${code.toString(16).uppercase().padStart(2, '0')}"
    }

    private fun decodeFixedAsciiRecords(
        messages: List<EcuMessage>,
        infoType: Int,
        chunkSize: Int
    ): List<EcuInfoRecord> {
        val out = mutableListOf<EcuInfoRecord>()
        for ((ecu, body) in extractBodiesPerEcu(messages, infoType = infoType)) {
            val records = body.chunked(chunkSize)
                .map { chunk ->
                    chunk.filter { it in 0x20..0x7E }
                        .map { it.toChar() }
                        .joinToString("")
                        .trim()
                }
                .filter { it.isNotEmpty() }
            if (records.isNotEmpty()) {
                out += EcuInfoRecord(ecuAddress = ecu, values = records)
            }
        }
        return out
    }

    private fun extractBodiesPerEcu(
        messages: List<EcuMessage>,
        infoType: Int
    ): List<Pair<String, List<Int>>> {
        val grouped = linkedMapOf<String, MutableList<List<Int>>>()
        for (msg in messages) {
            val p = msg.payload
            if (p.size < 3) continue
            val mode = p[0].toInt() and 0xFF
            val type = p[1].toInt() and 0xFF
            if (mode != 0x49 || type != infoType) continue
            grouped.getOrPut(msg.ecuAddress) { mutableListOf() }
                .add(p.map { it.toInt() and 0xFF })
        }

        val out = ArrayList<Pair<String, List<Int>>>(grouped.size)
        for ((ecu, payloads) in grouped) {
            if (payloads.size == 1) {
                val ints = payloads[0]
                val firstDataIdx = if (ints.size >= 4 && ints[2] <= 0x10) 3 else 2
                out += ecu to ints.subList(firstDataIdx, ints.size)
            } else {
                // Legacy ISO 9141 / KWP2000 sends multiple `49 <infoType> <frameIndex> <4 bytes>` frames.
                val sorted = payloads.sortedBy { it[2] }
                val combined = mutableListOf<Int>()
                for (frame in sorted) {
                    if (frame.size > 3) {
                        combined.addAll(frame.subList(3, frame.size))
                    }
                }
                if (combined.isNotEmpty()) {
                    out += ecu to combined
                }
            }
        }
        return out
    }
}
