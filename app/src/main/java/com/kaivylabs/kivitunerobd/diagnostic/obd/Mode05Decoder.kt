package com.kaivylabs.kivitunerobd.diagnostic.obd

data class O2MonitorResult(
    val ecuAddress: String,
    val testId: Int,
    val sensorId: Int,
    val label: String,
    val value: Double,
    val minLimit: Double?,
    val maxLimit: Double?,
    val unit: String,
    val passed: Boolean?
)

/**
 * Decodes SAE J1979 Mode 05 (non-CAN legacy oxygen sensor monitoring test results).
 * CAN vehicles return Mode 05 tests inside Mode 06 MIDs 0x01..0x0C.
 */
object Mode05Decoder {

    private data class TidSpec(
        val label: String,
        val scale: Double,
        val unit: String
    )

    private val tidSpecs = mapOf(
        0x01 to TidSpec("Rich to lean sensor threshold voltage", 0.005, "V"),
        0x02 to TidSpec("Lean to rich sensor threshold voltage", 0.005, "V"),
        0x03 to TidSpec("Low sensor voltage for switch time", 0.005, "V"),
        0x04 to TidSpec("High sensor voltage for switch time", 0.005, "V"),
        0x05 to TidSpec("Rich to lean sensor switch time", 0.004, "s"),
        0x06 to TidSpec("Lean to rich sensor switch time", 0.004, "s"),
        0x07 to TidSpec("Minimum sensor voltage for test cycle", 0.005, "V"),
        0x08 to TidSpec("Maximum sensor voltage for test cycle", 0.005, "V"),
        0x09 to TidSpec("Time between sensor transitions", 0.004, "s"),
        0x0A to TidSpec("Sensor period", 0.004, "s")
    )

    fun decode(messages: List<EcuMessage>): List<O2MonitorResult> {
        val results = mutableListOf<O2MonitorResult>()
        for (msg in messages) {
            val p = msg.payload
            if (p.size < 4 || (p[0].toInt() and 0xFF) != 0x45) continue
            val tid = p[1].toInt() and 0xFF
            if (tid == 0x00) continue
            val sensorId = p[2].toInt() and 0xFF
            val spec = tidSpecs[tid] ?: TidSpec("O2 Test ID 0x${tid.toString(16).uppercase()}", 1.0, "raw")
            val rawVal = p[3].toInt() and 0xFF
            val scaledVal = rawVal * spec.scale

            val minScaled = if (p.size >= 5) (p[4].toInt() and 0xFF) * spec.scale else null
            val maxScaled = if (p.size >= 6) (p[5].toInt() and 0xFF) * spec.scale else null
            val passed = if (minScaled != null && maxScaled != null) {
                scaledVal in minScaled..maxScaled
            } else {
                null
            }

            results += O2MonitorResult(
                ecuAddress = msg.ecuAddress,
                testId = tid,
                sensorId = sensorId,
                label = spec.label,
                value = scaledVal,
                minLimit = minScaled,
                maxLimit = maxScaled,
                unit = spec.unit,
                passed = passed
            )
        }
        return results
    }
}
