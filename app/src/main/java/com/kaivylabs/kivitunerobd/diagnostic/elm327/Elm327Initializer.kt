package com.kaivylabs.kivitunerobd.diagnostic.elm327

import com.kaivylabs.kivitunerobd.core.model.ConnectionState
import com.kaivylabs.kivitunerobd.diagnostic.obd.IsoTpReassembler
import com.kaivylabs.kivitunerobd.diagnostic.obd.SupportedPidDecoder
import kotlinx.coroutines.delay

data class ElmInitConfig(
    val preferredProtocol: ObdProtocol = ObdProtocol.AUTO,
    val postResetDelayMs: Long = 200L,
    val resetTimeoutMs: Long = 5_000L,
    val commandTimeoutMs: Long = 3_000L,
    val vehicleProbeTimeoutMs: Long = 12_000L,
    val skipAtz: Boolean = false,
    val enableProtocolScanFallback: Boolean = false
)

data class InitStepRecord(
    val command: String,
    val succeeded: Boolean,
    val rawSummary: String
)

data class AdapterInitReport(
    val firmwareId: String?,
    val deviceDescription: String?,
    val batteryVoltage: Double?,
    val protocol: ObdProtocol,
    val protocolDescription: String?,
    val initialSupportedPids: Set<Int>,
    val respondingEcus: Set<String>,
    val voltageWarning: String?,
    val steps: List<InitStepRecord>
)

data class AdapterCapabilityReport(
    val atiResponse: String?,
    val flagsFakeOkClone: Boolean,
    val supportedCommands: List<String>,
    val unsupportedCommands: List<String>
)

/**
 * Executes deterministic ELM327 initialization, keeping spaces and headers enabled (`ATS1`, `ATH1`)
 * and querying `ATDPN`/`ATDP` only after `0100` wakes the vehicle bus.
 */
class Elm327Initializer(
    private val session: Elm327Session,
    private val config: ElmInitConfig = ElmInitConfig()
) {
    suspend fun initialize(
        adapterName: String,
        onStateChange: (ConnectionState) -> Unit = {}
    ): ObdOutcome<AdapterInitReport> {
        val steps = mutableListOf<InitStepRecord>()
        onStateChange(ConnectionState.AdapterConnected(adapterName))

        val resetCmd = if (config.skipAtz) "ATWS" else "ATZ"
        val resetRes = session.executeRaw(resetCmd, timeoutMs = config.resetTimeoutMs)
        when (resetRes) {
            is ObdOutcome.TransportFailure -> return resetRes
            is ObdOutcome.Timeout -> {
                if (!resetRes.resynced) {
                    return resetRes
                }
                steps += InitStepRecord(resetCmd, succeeded = false, rawSummary = "Timeout recovered")
            }
            is ObdOutcome.Success -> {
                steps += InitStepRecord(
                    resetCmd,
                    succeeded = true,
                    rawSummary = ElmResponseNormalizer.normalizeLines(resetRes.value, resetCmd).joinToString(" ")
                )
            }
            else -> steps += InitStepRecord(resetCmd, succeeded = false, rawSummary = resetRes.toString())
        }

        if (config.postResetDelayMs > 0L) {
            delay(config.postResetDelayMs)
        }

        // Core framing setup: disable echo/linefeeds, enable spaces and headers for multi-ECU ISO-TP.
        val criticalSetup = listOf("ATE0", "ATL0", "ATS1", "ATH1")
        for (cmd in criticalSetup) {
            val outcome = runCheckedAt(cmd, steps, requiredOk = true)
            if (outcome != null) return outcome
        }

        // ATAT1, ATCAF1, and ATAL can return '?' on low-end clones; treat as non-fatal.
        runOptionalAt("ATAT1", steps)
        runOptionalAt("ATCAF1", steps)
        runOptionalAt("ATAL", steps)

        val protoCmd = "ATSP${config.preferredProtocol.code}"
        val protoErr = runCheckedAt(protoCmd, steps, requiredOk = false)
        if (protoErr != null) return protoErr

        val firmwareId = runOptionalAt("ATI", steps)
        val deviceDesc = runOptionalAt("AT@1", steps)
        val voltageRaw = runOptionalAt("ATRV", steps)
        val batteryVoltage = voltageRaw?.let { ElmResponseNormalizer.parseVoltage(it) }
        val voltageWarning = if (batteryVoltage != null && batteryVoltage < 9.0) {
            "Low adapter supply voltage (${batteryVoltage}V). Check OBD port seating or vehicle 12V fuse."
        } else {
            null
        }

        onStateChange(ConnectionState.AdapterInitialized(adapterName, firmwareId))

        // Wake vehicle ECU bus before querying ATDPN/ATDP so negotiated protocol is known.
        var probeOutcome = session.executeRaw("0100", timeoutMs = config.vehicleProbeTimeoutMs)
        var probeRaw = when (probeOutcome) {
            is ObdOutcome.Success -> probeOutcome.value
            is ObdOutcome.TransportFailure,
            is ObdOutcome.Timeout -> return probeOutcome
            else -> return ObdOutcome.VehicleUnreachable(probeOutcome.toString())
        }

        var probeLines = ElmResponseNormalizer.normalizeLines(probeRaw, "0100")
        var probeErr = ElmResponseNormalizer.classifyAdapterError(probeLines, probeRaw)
        if (probeErr != null &&
            config.preferredProtocol == ObdProtocol.AUTO &&
            config.enableProtocolScanFallback &&
            (batteryVoltage == null || batteryVoltage >= 9.0) &&
            (probeErr is ObdOutcome.NoData || probeErr is ObdOutcome.VehicleUnreachable)
        ) {
            for (protoCode in listOf('6', '7', '8', '9', '5', '4', '3')) {
                runOptionalAt("ATTP$protoCode", steps)
                val retryOutcome = session.executeRaw("0100", timeoutMs = config.vehicleProbeTimeoutMs)
                if (retryOutcome is ObdOutcome.TransportFailure || retryOutcome is ObdOutcome.Timeout) {
                    return retryOutcome
                }
                if (retryOutcome is ObdOutcome.Success) {
                    val retryLines = ElmResponseNormalizer.normalizeLines(retryOutcome.value, "0100")
                    val retryErr = ElmResponseNormalizer.classifyAdapterError(retryLines, retryOutcome.value)
                    if (retryErr == null && retryLines.isNotEmpty()) {
                        probeRaw = retryOutcome.value
                        probeLines = retryLines
                        probeErr = null
                        break
                    }
                }
            }
        }
        if (probeErr != null) {
            val hint = buildUnreachableHint(batteryVoltage)
            return when (probeErr) {
                is ObdOutcome.NoData -> ObdOutcome.NoData("$probeRaw\n$hint")
                is ObdOutcome.VehicleUnreachable -> ObdOutcome.VehicleUnreachable("$probeRaw\n$hint")
                else -> probeErr
            }
        }

        val atdpnRaw = runOptionalAt("ATDPN", steps).orEmpty()
        val atdpRaw = runOptionalAt("ATDP", steps)
        val protocol = if (atdpnRaw.isNotBlank()) {
            ObdProtocol.fromAtdpn(atdpnRaw)
        } else {
            config.preferredProtocol
        }

        onStateChange(ConnectionState.VehicleBusDetected(atdpRaw ?: protocol.displayName))

        val messages = IsoTpReassembler.parseAndReassemble(probeLines, protocol.family)
        if (messages.isEmpty()) {
            return ObdOutcome.ParseFailure("Vehicle 0100 reply contained no decodable ECU frames", probeRaw)
        }

        val supportedBlock = SupportedPidDecoder.decodeBitmap(
            messages = messages,
            expectedResponseMode = 0x41,
            blockBasePid = 0x00
        )
        val ecus = messages.map { it.ecuAddress }.toSet()

        onStateChange(
            ConnectionState.SessionReady(
                protocolName = atdpRaw ?: protocol.displayName,
                ecuCount = ecus.size
            )
        )

        return ObdOutcome.Success(
            AdapterInitReport(
                firmwareId = firmwareId,
                deviceDescription = deviceDesc,
                batteryVoltage = batteryVoltage,
                protocol = protocol,
                protocolDescription = atdpRaw?.removePrefix("AUTO, ")?.trim(),
                initialSupportedPids = supportedBlock.supportedPids,
                respondingEcus = ecus,
                voltageWarning = voltageWarning,
                steps = steps
            )
        )
    }

    private suspend fun runCheckedAt(
        cmd: String,
        steps: MutableList<InitStepRecord>,
        requiredOk: Boolean
    ): ObdOutcome<Nothing>? {
        return when (val res = session.executeRaw(cmd, timeoutMs = config.commandTimeoutMs)) {
            is ObdOutcome.TransportFailure -> res
            is ObdOutcome.Timeout -> res
            is ObdOutcome.Success -> {
                val lines = ElmResponseNormalizer.normalizeLines(res.value, cmd)
                val err = ElmResponseNormalizer.classifyAdapterError(lines, res.value)
                if (err != null) {
                    steps += InitStepRecord(cmd, succeeded = false, rawSummary = lines.joinToString(" "))
                    if (requiredOk) err else null
                } else {
                    steps += InitStepRecord(cmd, succeeded = true, rawSummary = lines.joinToString(" "))
                    null
                }
            }
            else -> null
        }
    }

    private suspend fun runOptionalAt(
        cmd: String,
        steps: MutableList<InitStepRecord>
    ): String? {
        return when (val res = session.executeRaw(cmd, timeoutMs = config.commandTimeoutMs)) {
            is ObdOutcome.Success -> {
                val lines = ElmResponseNormalizer.normalizeLines(res.value, cmd)
                val err = ElmResponseNormalizer.classifyAdapterError(lines, res.value)
                val text = lines.joinToString(" ").ifBlank { null }
                steps += InitStepRecord(cmd, succeeded = err == null && text != null, rawSummary = text.orEmpty())
                if (err == null) text else null
            }
            else -> {
                steps += InitStepRecord(cmd, succeeded = false, rawSummary = res.toString())
                null
            }
        }
    }

    private fun buildUnreachableHint(batteryVoltage: Double?): String =
        if (batteryVoltage != null && batteryVoltage < 9.0) {
            "Battery voltage is ${batteryVoltage}V (<9.0V). Reseat adapter or verify OBD port power."
        } else {
            "Turn ignition ON (key on, engine off or running) or select explicit protocol."
        }
}

/** Probes non-destructive AT commands plus bogus `ATQQ` to flag fake-OK ELM327 clones. */
class AdapterCapabilityVerifier(
    private val session: Elm327Session,
    private val timeoutMs: Long = 2_000L
) {
    private val probeCommands = listOf(
        "ATI", "AT@1", "ATRV", "ATDP", "ATDPN", "ATE0", "ATL0", "ATS1", "ATH1", "ATAT1", "ATSP0"
    )

    suspend fun verify(): ObdOutcome<AdapterCapabilityReport> {
        var ati: String? = null
        val supported = mutableListOf<String>()
        val unsupported = mutableListOf<String>()

        for (cmd in probeCommands) {
            when (val res = session.executeRaw(cmd, timeoutMs)) {
                is ObdOutcome.TransportFailure -> return res
                is ObdOutcome.Timeout -> if (!res.resynced) return res else unsupported += cmd
                is ObdOutcome.Success -> {
                    val lines = ElmResponseNormalizer.normalizeLines(res.value, cmd)
                    val err = ElmResponseNormalizer.classifyAdapterError(lines, res.value)
                    if (err == null && lines.isNotEmpty()) {
                        supported += cmd
                        if (cmd == "ATI") ati = lines.joinToString(" ")
                    } else {
                        unsupported += cmd
                    }
                }
                else -> unsupported += cmd
            }
        }

        // Genuine ELM327 returns '?' for invalid ATQQ; clones returning OK fail validation.
        val fakeOk = when (val res = session.executeRaw("ATQQ", timeoutMs)) {
            is ObdOutcome.Success -> {
                val lines = ElmResponseNormalizer.normalizeLines(res.value, "ATQQ")
                lines.any { it.equals("OK", ignoreCase = true) }
            }
            else -> false
        }

        // Restore active session framing defaults so capability probing never leaves adapter state dirty.
        for (restoreCmd in listOf("ATE0", "ATL0", "ATS1", "ATH1", "ATCAF1", "ATAL")) {
            session.executeRaw(restoreCmd, timeoutMs)
        }

        return ObdOutcome.Success(
            AdapterCapabilityReport(
                atiResponse = ati,
                flagsFakeOkClone = fakeOk,
                supportedCommands = supported,
                unsupportedCommands = unsupported
            )
        )
    }
}
