package com.kaivylabs.kivitunerobd.diagnostic.obd

import com.kaivylabs.kivitunerobd.diagnostic.elm327.Elm327Session
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ElmResponseNormalizer
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ObdOutcome
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ProtocolFamily
import com.kaivylabs.kivitunerobd.diagnostic.pid.PidCatalog

data class DiscoveredPidSet(
    val supportedPids: Set<Int>,
    val perEcu: Map<String, Set<Int>>,
    val linkLostReason: String? = null
) {
    /** Pollable sensor PIDs excluding SAE J1979 bitmap indicator PIDs (`00, 20, ..., C0`). */
    val pollableSensorPids: Set<Int>
        get() = supportedPids.filterNotTo(linkedSetOf()) { it in bitmapMarkerPids }

    companion object {
        val bitmapMarkerPids = setOf(0x00, 0x20, 0x40, 0x60, 0x80, 0xA0, 0xC0, 0xE0)
    }
}

/**
 * Queries Mode 01 supported PID bitmaps (`0100`, `0120`, ..., `01C0`) across all responding ECUs.
 * Never infers support for unadvertised PIDs.
 */
object PidDiscoveryService {

    private val blockBases = listOf(0x00, 0x20, 0x40, 0x60, 0x80, 0xA0, 0xC0)
    private val coreProbePids = listOf(0x0C, 0x0D, 0x05, 0x0F, 0x11, 0x42)

    suspend fun discoverMode01(
        session: Elm327Session,
        protocolFamily: ProtocolFamily,
        initialBlock00: Set<Int>? = null,
        timeoutMs: Long = 4_000L
    ): DiscoveredPidSet {
        val merged = linkedSetOf<Int>()
        val perEcu = linkedMapOf<String, MutableSet<Int>>()

        if (!initialBlock00.isNullOrEmpty()) {
            merged.addAll(initialBlock00)
        }

        for ((index, base) in blockBases.withIndex()) {
            if (index == 0 && !initialBlock00.isNullOrEmpty()) {
                val hasNext = (base + 0x20) in initialBlock00
                if (!hasNext) break
                continue
            }

            val pidHex = base.toString(16).uppercase().padStart(2, '0')
            val command = "01$pidHex"
            val raw = when (val outcome = session.executeRaw(command, timeoutMs = timeoutMs)) {
                is ObdOutcome.Success -> outcome.value
                is ObdOutcome.TransportFailure -> return DiscoveredPidSet(
                    supportedPids = merged,
                    perEcu = perEcu,
                    linkLostReason = outcome.reason
                )
                is ObdOutcome.Timeout -> if (!outcome.resynced) {
                    return DiscoveredPidSet(
                        supportedPids = merged,
                        perEcu = perEcu,
                        linkLostReason = "Adapter stopped responding during PID discovery ($command)."
                    )
                } else {
                    break
                }
                else -> break
            }

            val lines = ElmResponseNormalizer.normalizeLines(raw, command)
            if (ElmResponseNormalizer.classifyAdapterError(lines, raw) != null) {
                break
            }
            val messages = IsoTpReassembler.parseCompleteMessages(lines, protocolFamily)
            val block = SupportedPidDecoder.decodeBitmap(
                messages = messages,
                expectedResponseMode = 0x41,
                blockBasePid = base
            )
            if (block.supportedPids.isEmpty()) {
                break
            }
            merged.addAll(block.supportedPids)
            for ((ecu, pids) in block.perEcu) {
                perEcu.getOrPut(ecu) { linkedSetOf() }.addAll(pids)
            }
            if (!block.hasNextBlock) {
                break
            }
        }

        return DiscoveredPidSet(
            supportedPids = merged,
            perEcu = perEcu
        )
    }

    /** Probes standard Mode 01 sensor PIDs individually when bitmap discovery yielded zero pollable sensors. */
    suspend fun probeCorePids(
        session: Elm327Session,
        protocolFamily: ProtocolFamily,
        timeoutMs: Long = 3_000L
    ): DiscoveredPidSet {
        val merged = linkedSetOf<Int>()
        val perEcu = linkedMapOf<String, MutableSet<Int>>()
        for (pid in coreProbePids) {
            val command = "01" + pid.toString(16).uppercase().padStart(2, '0')
            val raw = when (val outcome = session.executeRaw(command, timeoutMs = timeoutMs)) {
                is ObdOutcome.Success -> outcome.value
                is ObdOutcome.TransportFailure -> return DiscoveredPidSet(
                    supportedPids = merged,
                    perEcu = perEcu,
                    linkLostReason = outcome.reason
                )
                is ObdOutcome.Timeout -> if (!outcome.resynced) {
                    return DiscoveredPidSet(
                        supportedPids = merged,
                        perEcu = perEcu,
                        linkLostReason = "Adapter stopped responding while probing core PIDs ($command)."
                    )
                } else {
                    continue
                }
                else -> continue
            }
            val lines = ElmResponseNormalizer.normalizeLines(raw, command)
            if (ElmResponseNormalizer.classifyAdapterError(lines, raw) != null) continue
            val messages = IsoTpReassembler.parseCompleteMessages(lines, protocolFamily)
            val decoded = PidCatalog.decodeMode01(pid, messages, 0L)
            if (decoded.isNotEmpty()) {
                merged += pid
                decoded.forEach { reading ->
                    perEcu.getOrPut(reading.ecuAddress) { linkedSetOf() } += pid
                }
            }
        }
        return DiscoveredPidSet(
            supportedPids = merged,
            perEcu = perEcu
        )
    }
}
