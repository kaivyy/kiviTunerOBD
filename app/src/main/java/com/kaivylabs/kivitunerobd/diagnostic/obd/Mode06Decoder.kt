package com.kaivylabs.kivitunerobd.diagnostic.obd

data class OnBoardMonitorTest(
    val ecuAddress: String,
    val mid: Int,
    val midName: String,
    val tid: Int,
    val uasId: Int,
    val value: Double,
    val minLimit: Double,
    val maxLimit: Double,
    val unit: String,
    val passed: Boolean,
    val tidName: String = ""
)

/**
 * Decodes Mode 06 (On-Board Monitoring Test Results): CAN ISO 15765-4 9-byte records
 * with SAE J1979-DA UAS unsigned/signed conversions, plus legacy non-CAN 6-byte records.
 */
object Mode06Decoder {

    private data class UasSpec(
        val scale: Double,
        val offset: Double = 0.0,
        val unit: String,
        val signed: Boolean = false
    )

    private val uasTable = mapOf(
        0x01 to UasSpec(1.0, 0.0, "counts"),
        0x02 to UasSpec(0.1, 0.0, "counts"),
        0x03 to UasSpec(0.01, 0.0, "counts"),
        0x04 to UasSpec(0.001, 0.0, "counts"),
        0x05 to UasSpec(0.0000305, 0.0, "counts"),
        0x06 to UasSpec(0.000305, 0.0, "counts"),
        0x07 to UasSpec(0.25, 0.0, "RPM"),
        0x08 to UasSpec(0.01, 0.0, "km/h"),
        0x09 to UasSpec(1.0, 0.0, "km/h"),
        0x0A to UasSpec(0.122, 0.0, "mV"),
        0x0B to UasSpec(0.001, 0.0, "V"),
        0x0C to UasSpec(0.01, 0.0, "V"),
        0x0D to UasSpec(0.00390625, 0.0, "mA"),
        0x0E to UasSpec(0.001, 0.0, "A"),
        0x0F to UasSpec(0.01, 0.0, "A"),
        0x10 to UasSpec(1.0, 0.0, "ms"),
        0x11 to UasSpec(100.0, 0.0, "ms"),
        0x12 to UasSpec(1.0, 0.0, "s"),
        0x13 to UasSpec(0.001, 0.0, "ohm"),
        0x14 to UasSpec(1.0, 0.0, "ohm"),
        0x15 to UasSpec(1.0, 0.0, "kohm"),
        0x16 to UasSpec(0.1, -40.0, "°C"),
        0x17 to UasSpec(0.01, 0.0, "kPa"),
        0x18 to UasSpec(0.0117, 0.0, "kPa"),
        0x19 to UasSpec(0.079, 0.0, "kPa"),
        0x1A to UasSpec(1.0, 0.0, "kPa"),
        0x1B to UasSpec(10.0, 0.0, "kPa"),
        0x1C to UasSpec(0.01, 0.0, "deg"),
        0x1D to UasSpec(0.5, 0.0, "deg"),
        0x1E to UasSpec(0.0000305, 0.0, "lambda"),
        0x1F to UasSpec(0.05, 0.0, "A/F"),
        0x20 to UasSpec(0.00390625, 0.0, "%"),
        0x21 to UasSpec(1.0, 0.0, "mHz"),
        0x22 to UasSpec(1.0, 0.0, "Hz"),
        0x23 to UasSpec(1.0, 0.0, "kHz"),
        0x24 to UasSpec(1.0, 0.0, "counts"),
        0x25 to UasSpec(1.0, 0.0, "km"),
        0x27 to UasSpec(0.01, 0.0, "g/s"),
        0x28 to UasSpec(1.0, 0.0, "g/s"),
        0x29 to UasSpec(0.25, 0.0, "Pa/s"),
        0x2A to UasSpec(0.001, 0.0, "kg/h"),
        0x2B to UasSpec(1.0, 0.0, "switches"),
        0x2F to UasSpec(0.01, 0.0, "%"),
        0x30 to UasSpec(0.001526, 0.0, "%"),
        0x31 to UasSpec(0.001, 0.0, "L"),
        0x34 to UasSpec(1.0, 0.0, "min"),
        0x35 to UasSpec(10.0, 0.0, "ms"),
        // Signed two's-complement UAS IDs (>= 0x80)
        0x81 to UasSpec(1.0, 0.0, "counts", signed = true),
        0x82 to UasSpec(0.1, 0.0, "counts", signed = true),
        0x83 to UasSpec(0.01, 0.0, "counts", signed = true),
        0x84 to UasSpec(0.001, 0.0, "counts", signed = true),
        0x85 to UasSpec(0.0000305, 0.0, "counts", signed = true),
        0x86 to UasSpec(0.000305, 0.0, "counts", signed = true),
        0x8A to UasSpec(0.122, 0.0, "mV", signed = true),
        0x8B to UasSpec(0.001, 0.0, "V", signed = true),
        0x8C to UasSpec(0.01, 0.0, "V", signed = true),
        0x8D to UasSpec(0.00390625, 0.0, "mA", signed = true),
        0x8E to UasSpec(0.001, 0.0, "A", signed = true),
        0x90 to UasSpec(1.0, 0.0, "ms", signed = true),
        0x96 to UasSpec(0.1, 0.0, "°C", signed = true),
        0x99 to UasSpec(0.079, 0.0, "kPa", signed = true),
        0x9C to UasSpec(0.01, 0.0, "deg", signed = true),
        0x9D to UasSpec(0.5, 0.0, "deg", signed = true),
        0xA0 to UasSpec(0.00390625, 0.0, "%", signed = true),
        0xA2 to UasSpec(0.001526, 0.0, "%", signed = true),
        0xA8 to UasSpec(1.0, 0.0, "g/s", signed = true),
        0xA9 to UasSpec(0.25, 0.0, "Pa/s", signed = true),
        0xAA to UasSpec(0.001, 0.0, "kg/h", signed = true),
        0xAF to UasSpec(0.01, 0.0, "%", signed = true),
        0xB0 to UasSpec(0.001526, 0.0, "%", signed = true),
        0xB1 to UasSpec(0.001, 0.0, "L", signed = true),
        0xFC to UasSpec(0.01, 0.0, "kPa", signed = true),
        0xFD to UasSpec(0.001, 0.0, "kPa", signed = true),
        0xFE to UasSpec(0.25, 0.0, "Pa", signed = true)
    )

    private fun midNameFor(mid: Int): String = when (mid) {
        in 0x01..0x10 -> "O2 Sensor Monitor Bank ${(mid - 1) / 4 + 1} Sensor ${(mid - 1) % 4 + 1}"
        in 0x21..0x24 -> "Catalyst Monitor Bank ${mid - 0x20}"
        in 0x31..0x34 -> "EGR Monitor Bank ${mid - 0x30}"
        in 0x35..0x38 -> "VVT Monitor Bank ${mid - 0x34}"
        0x39 -> "EVAP Monitor (Cap Off / Gross Leak)"
        0x3A -> "EVAP Monitor (0.090 in. Leak)"
        0x3B -> "EVAP Monitor (0.040 in. Leak)"
        0x3C -> "EVAP Monitor (0.020 in. Leak)"
        0x3D -> "Purge Flow Monitor"
        in 0x41..0x50 -> "O2 Sensor Heater Bank ${(mid - 0x41) / 4 + 1} Sensor ${(mid - 0x41) % 4 + 1}"
        in 0x61..0x64 -> "Heated Catalyst Monitor Bank ${mid - 0x60}"
        in 0x71..0x74 -> "Secondary Air Monitor Bank ${mid - 0x70}"
        in 0x81..0x86 -> "Fuel System Monitor Bank ${mid - 0x80}"
        0x90, 0x91 -> "Boost Pressure Control Monitor Bank ${mid - 0x8F}"
        0x98, 0x99 -> "NOx Adsorber / Catalyst Monitor Bank ${mid - 0x97}"
        0xA1 -> "Misfire Monitor General Data"
        in 0xA2..0xAD -> "Misfire Cylinder ${mid - 0xA1} Data"
        0xB0, 0xB1 -> "PM Filter Monitor Bank ${mid - 0xAF}"
        else -> "Monitor ID 0x${mid.toString(16).uppercase().padStart(2, '0')}"
    }

    private fun tidNameFor(tid: Int): String = when (tid) {
        0x01 -> "Rich to lean sensor threshold voltage"
        0x02 -> "Lean to rich sensor threshold voltage"
        0x03 -> "Low sensor voltage for switch time"
        0x04 -> "High sensor voltage for switch time"
        0x05 -> "Rich to lean sensor switch time"
        0x06 -> "Lean to rich sensor switch time"
        0x07 -> "Minimum sensor voltage for test cycle"
        0x08 -> "Maximum sensor voltage for test cycle"
        0x09 -> "Time between sensor transitions"
        0x0A -> "Sensor period"
        0x0B -> "Average misfire counts (last 10 cycles)"
        0x0C -> "Misfire counts for last/current cycle"
        else -> if (tid >= 0x80) {
            "Manufacturer Test 0x${tid.toString(16).uppercase().padStart(2, '0')}"
        } else {
            "Test ID 0x${tid.toString(16).uppercase().padStart(2, '0')}"
        }
    }

    fun decode(messages: List<EcuMessage>): List<OnBoardMonitorTest> {
        val out = mutableListOf<OnBoardMonitorTest>()
        for (msg in messages) {
            val p = msg.payload
            if (p.size < 10 || (p[0].toInt() and 0xFF) != 0x46) continue
            var offset = 1
            while (offset + 9 <= p.size) {
                val mid = p[offset].toInt() and 0xFF
                val tid = p[offset + 1].toInt() and 0xFF
                val uas = p[offset + 2].toInt() and 0xFF
                val rawVal = ((p[offset + 3].toInt() and 0xFF) shl 8) or (p[offset + 4].toInt() and 0xFF)
                val rawMin = ((p[offset + 5].toInt() and 0xFF) shl 8) or (p[offset + 6].toInt() and 0xFF)
                val rawMax = ((p[offset + 7].toInt() and 0xFF) shl 8) or (p[offset + 8].toInt() and 0xFF)

                val spec = uasTable[uas] ?: UasSpec(
                    scale = 1.0,
                    unit = "raw",
                    signed = uas >= 0x80
                )

                val value = scaleWord(rawVal, spec)
                val minLimit = scaleWord(rawMin, spec)
                val maxLimit = scaleWord(rawMax, spec)

                out += OnBoardMonitorTest(
                    ecuAddress = msg.ecuAddress,
                    mid = mid,
                    midName = midNameFor(mid),
                    tid = tid,
                    uasId = uas,
                    value = value,
                    minLimit = minLimit,
                    maxLimit = maxLimit,
                    unit = spec.unit,
                    passed = value in minLimit..maxLimit,
                    tidName = tidNameFor(tid)
                )
                offset += 9
            }
        }
        return out
    }

    /** Decodes non-CAN ISO 9141 / KWP2000 Mode 06 records (`46 <TID> <CID> <valHi> <valLo> <limHi> <limLo>`). */
    fun decodeLegacy(messages: List<EcuMessage>): List<OnBoardMonitorTest> {
        val out = mutableListOf<OnBoardMonitorTest>()
        for (msg in messages) {
            val p = msg.payload
            if (p.size < 7 || (p[0].toInt() and 0xFF) != 0x46) continue
            var offset = 1
            while (offset + 6 <= p.size) {
                val tid = p[offset].toInt() and 0xFF
                val cidByte = p[offset + 1].toInt() and 0xFF
                val isMaxLimit = (cidByte and 0x80) != 0
                val componentId = cidByte and 0x7F
                val value = (((p[offset + 2].toInt() and 0xFF) shl 8) or (p[offset + 3].toInt() and 0xFF)).toDouble()
                val limit = (((p[offset + 4].toInt() and 0xFF) shl 8) or (p[offset + 5].toInt() and 0xFF)).toDouble()
                val passed = if (isMaxLimit) value <= limit else value >= limit

                out += OnBoardMonitorTest(
                    ecuAddress = msg.ecuAddress,
                    mid = tid,
                    midName = "Legacy Test 0x${tid.toString(16).uppercase().padStart(2, '0')} Comp $componentId",
                    tid = componentId,
                    uasId = 0x01,
                    value = value,
                    minLimit = if (isMaxLimit) 0.0 else limit,
                    maxLimit = if (isMaxLimit) limit else value.coerceAtLeast(limit),
                    unit = "raw",
                    passed = passed,
                    tidName = if (isMaxLimit) "Max limit check" else "Min limit check"
                )
                offset += 6
            }
        }
        return out
    }

    private fun scaleWord(rawWord: Int, spec: UasSpec): Double {
        val numeric = if (spec.signed && (rawWord and 0x8000) != 0) {
            (rawWord - 0x10000).toDouble()
        } else {
            rawWord.toDouble()
        }
        return numeric * spec.scale + spec.offset
    }
}
