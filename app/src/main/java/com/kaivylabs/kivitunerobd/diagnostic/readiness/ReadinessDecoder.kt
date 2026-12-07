package com.kaivylabs.kivitunerobd.diagnostic.readiness

import com.kaivylabs.kivitunerobd.diagnostic.obd.EcuMessage

enum class IgnitionType {
    SPARK,
    COMPRESSION
}

enum class MonitorState {
    READY,
    INCOMPLETE,
    UNSUPPORTED
}

data class ReadinessMonitorItem(
    val name: String,
    val isContinuous: Boolean,
    val state: MonitorState
)

data class ReadinessReport(
    val ecuAddress: String,
    val milOn: Boolean,
    val confirmedDtcCount: Int,
    val ignitionType: IgnitionType,
    val monitors: List<ReadinessMonitorItem>,
    val isThisDriveCycle: Boolean
) {
    val supportedMonitors: List<ReadinessMonitorItem>
        get() = monitors.filter { it.state != MonitorState.UNSUPPORTED }

    val readyCount: Int
        get() = supportedMonitors.count { it.state == MonitorState.READY }

    val totalSupportedCount: Int
        get() = supportedMonitors.size
}

/**
 * Decodes SAE J1979 Mode 01 PID 01 (Since Codes Cleared) and PID 41 (This Drive Cycle)
 * from a single response, handling both spark-ignition and compression-ignition (diesel) bitmaps.
 */
object ReadinessDecoder {

    private val continuousMonitors = listOf(
        0 to "Misfire",
        1 to "Fuel System",
        2 to "Comprehensive Component"
    )

    private val sparkMonitors = listOf(
        0 to "Catalyst",
        1 to "Heated Catalyst",
        2 to "Evaporative System",
        3 to "Secondary Air System",
        4 to "A/C Refrigerant / GPF",
        5 to "Oxygen Sensor",
        6 to "Oxygen Sensor Heater",
        7 to "EGR / VVT System"
    )

    private val compressionMonitors = listOf(
        0 to "NMHC Catalyst",
        1 to "NOx / SCR Monitor",
        3 to "Boost Pressure",
        5 to "Exhaust Gas Sensor",
        6 to "PM Filter Monitor",
        7 to "EGR / VVT System"
    )

    fun decode(messages: List<EcuMessage>, expectedPid: Int = 0x01): ReadinessReport? {
        for (msg in messages) {
            val p = msg.payload
            if (p.size < 6) continue
            val mode = p[0].toInt() and 0xFF
            val pid = p[1].toInt() and 0xFF
            if (mode != 0x41 || pid != expectedPid) continue

            val a = p[2].toInt() and 0xFF
            val b = p[3].toInt() and 0xFF
            val c = p[4].toInt() and 0xFF
            val d = p[5].toInt() and 0xFF

            val milOn = (a and 0x80) != 0
            val dtcCount = a and 0x7F
            // Byte B bit 3 selects Spark (0) vs Compression Ignition (1).
            val ignitionType = if ((b and 0x08) != 0) IgnitionType.COMPRESSION else IgnitionType.SPARK

            val items = mutableListOf<ReadinessMonitorItem>()

            // Continuous monitors: bits 0..2 = supported, bits 4..6 = incomplete (0=ready, 1=incomplete).
            for ((bit, name) in continuousMonitors) {
                val supported = (b and (1 shl bit)) != 0
                val incomplete = (b and (1 shl (bit + 4))) != 0
                val state = when {
                    !supported -> MonitorState.UNSUPPORTED
                    incomplete -> MonitorState.INCOMPLETE
                    else -> MonitorState.READY
                }
                items += ReadinessMonitorItem(name = name, isContinuous = true, state = state)
            }

            // Non-continuous monitors: Byte C = supported, Byte D = incomplete (0=ready, 1=incomplete).
            val table = if (ignitionType == IgnitionType.COMPRESSION) compressionMonitors else sparkMonitors
            for ((bit, name) in table) {
                val mask = 1 shl bit
                val supported = (c and mask) != 0
                val incomplete = (d and mask) != 0
                val state = when {
                    !supported -> MonitorState.UNSUPPORTED
                    incomplete -> MonitorState.INCOMPLETE
                    else -> MonitorState.READY
                }
                items += ReadinessMonitorItem(name = name, isContinuous = false, state = state)
            }

            return ReadinessReport(
                ecuAddress = msg.ecuAddress,
                milOn = milOn,
                confirmedDtcCount = dtcCount,
                ignitionType = ignitionType,
                monitors = items,
                isThisDriveCycle = expectedPid == 0x41
            )
        }
        return null
    }
}
