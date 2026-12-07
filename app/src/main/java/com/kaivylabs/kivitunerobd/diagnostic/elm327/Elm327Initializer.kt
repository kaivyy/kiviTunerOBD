package com.kaivylabs.kivitunerobd.diagnostic.elm327

import com.kaivylabs.kivitunerobd.core.model.ConnectionState
import com.kaivylabs.kivitunerobd.diagnostic.obd.EcuMessage
import com.kaivylabs.kivitunerobd.diagnostic.obd.IsoTpReassembler
import com.kaivylabs.kivitunerobd.diagnostic.obd.SupportedPidDecoder
import com.kaivylabs.kivitunerobd.diagnostic.protocol.J1939Decoder
import com.kaivylabs.kivitunerobd.diagnostic.protocol.JobdMode21Engine
import com.kaivylabs.kivitunerobd.diagnostic.protocol.UdsAndZevEngine
import com.kaivylabs.kivitunerobd.diagnostic.protocol.VehicleProtocolProfile
import kotlinx.coroutines.delay

data class ElmInitConfig(
    val preferredProtocol: ObdProtocol = ObdProtocol.AUTO,
    val postResetDelayMs: Long = 200L,
    val resetTimeoutMs: Long = 5_000L,
    val commandTimeoutMs: Long = 3_000L,
    val vehicleProbeTimeoutMs: Long = 12_000L,
    val skipAtz: Boolean = false,
    val enableProtocolScanFallback: Boolean = false,
    val vehicleProfile: VehicleProtocolProfile = VehicleProtocolProfile.OBD2_AUTO,
    val customInitCommands: List<String> = emptyList()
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
    val steps: List<InitStepRecord>,
    val vehicleProfile: VehicleProtocolProfile = VehicleProtocolProfile.OBD2_AUTO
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

        val effectiveProtoCode = if (config.vehicleProfile != VehicleProtocolProfile.OBD2_AUTO &&
            config.preferredProtocol == ObdProtocol.AUTO
        ) {
            config.vehicleProfile.defaultAtProtocolCode
        } else {
            config.preferredProtocol.code
        }
        val protoCmd = "ATSP$effectiveProtoCode"
        val protoErr = runCheckedAt(protoCmd, steps, requiredOk = false)
        if (protoErr != null) return protoErr

        // Run optional JOBD/UDS/J1939/custom AT initialization sequence (non-fatal on limited clones).
        val extraCommands = (config.vehicleProfile.defaultElmInitCommands() + config.customInitCommands).distinct()
        for (extraCmd in extraCommands) {
            runOptionalAt(extraCmd, steps)
        }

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

        return when (config.vehicleProfile) {
            VehicleProtocolProfile.GM_ALDL_OPEL_BLAZER ->
                initializeDirectBridge(steps, firmwareId, deviceDesc, batteryVoltage, voltageWarning, onStateChange, "ALDL_POLL", "GM ALDL 8192 baud", setOf(0x0C, 0x0D, 0x05))
            VehicleProtocolProfile.RAW_KLINE_DIRECT ->
                initializeDirectBridge(steps, firmwareId, deviceDesc, batteryVoltage, voltageWarning, onStateChange, "KLINE_POLL", "Direct K-Line KWP2000", setOf(0x0C, 0x0D, 0x05))
            VehicleProtocolProfile.SAE_J1939_HEAVY_DUTY ->
                initializeJ1939(steps, firmwareId, deviceDesc, batteryVoltage, voltageWarning, onStateChange)
            VehicleProtocolProfile.UDS_EV_ZEVON_UDS, VehicleProtocolProfile.DOIP_ETHERNET_UDS ->
                initializeUdsOrStandard(steps, firmwareId, deviceDesc, batteryVoltage, voltageWarning, onStateChange)
            VehicleProtocolProfile.JOBD_TOYOTA_DAIHATSU_KLINE,
            VehicleProtocolProfile.JOBD_SUZUKI_KLINE,
            VehicleProtocolProfile.JOBD_NISSAN_KLINE,
            VehicleProtocolProfile.JOBD_HONDA_MITSUBISHI,
            VehicleProtocolProfile.CUSTOM_ELM_INIT ->
                initializeJobdOrStandard(steps, firmwareId, deviceDesc, batteryVoltage, voltageWarning, onStateChange)
            VehicleProtocolProfile.OBD2_AUTO,
            VehicleProtocolProfile.MOTORCYCLE_EURO5_CAN ->
                initializeStandardMode01(steps, firmwareId, deviceDesc, batteryVoltage, voltageWarning, onStateChange)
        }
    }

    private suspend fun initializeStandardMode01(
        steps: MutableList<InitStepRecord>,
        firmwareId: String?,
        deviceDesc: String?,
        batteryVoltage: Double?,
        voltageWarning: String?,
        onStateChange: (ConnectionState) -> Unit
    ): ObdOutcome<AdapterInitReport> {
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

        return finishReady(
            firmwareId = firmwareId,
            deviceDesc = deviceDesc,
            batteryVoltage = batteryVoltage,
            protocol = protocol,
            protocolDescription = atdpRaw?.removePrefix("AUTO, ")?.trim(),
            supportedPids = supportedBlock.supportedPids,
            ecus = ecus,
            voltageWarning = voltageWarning,
            steps = steps,
            onStateChange = onStateChange
        )
    }

    private suspend fun initializeJobdOrStandard(
        steps: MutableList<InitStepRecord>,
        firmwareId: String?,
        deviceDesc: String?,
        batteryVoltage: Double?,
        voltageWarning: String?,
        onStateChange: (ConnectionState) -> Unit
    ): ObdOutcome<AdapterInitReport> {
        val stdAttempt = initializeStandardMode01(steps, firmwareId, deviceDesc, batteryVoltage, voltageWarning, onStateChange)
        if (stdAttempt is ObdOutcome.Success) return stdAttempt
        if (stdAttempt is ObdOutcome.TransportFailure || stdAttempt is ObdOutcome.Timeout) return stdAttempt

        // Fallback to JOBD Mode 21 (2101) wake-up for K-Line ECUs that reject standard 0100.
        val probe21 = session.executeRaw("2101", timeoutMs = config.vehicleProbeTimeoutMs)
        val raw21 = when (probe21) {
            is ObdOutcome.Success -> probe21.value
            is ObdOutcome.TransportFailure, is ObdOutcome.Timeout -> return probe21
            else -> return stdAttempt
        }
        val lines21 = ElmResponseNormalizer.normalizeLines(raw21, "2101")
        val err21 = ElmResponseNormalizer.classifyAdapterError(lines21, raw21)
        if (err21 != null && config.vehicleProfile == VehicleProtocolProfile.JOBD_NISSAN_KLINE) {
            val atbdRaw = runOptionalAt("ATBD", steps)
            if (atbdRaw != null && JobdMode21Engine.decodeNissanSingleByteHeader(atbdRaw, 0x01, 0L).isNotEmpty()) {
                return finishExtendedReady(steps, firmwareId, deviceDesc, batteryVoltage, voltageWarning, onStateChange, setOf("NISSAN-KL"), ObdProtocol.ISO_14230_4_KWP_FAST)
            }
            return stdAttempt
        }
        if (err21 != null || lines21.isEmpty()) return stdAttempt
        val msgs = IsoTpReassembler.parseAndReassemble(lines21, ProtocolFamily.LEGACY)
        val ecus = msgs.map { it.ecuAddress }.ifEmpty { listOf("JOBD-ECU") }.toSet()
        val fallbackKwp = if (config.vehicleProfile.defaultAtProtocolCode == '5') {
            ObdProtocol.ISO_14230_4_KWP_FAST
        } else {
            ObdProtocol.ISO_14230_4_KWP_5BAUD
        }
        return finishExtendedReady(steps, firmwareId, deviceDesc, batteryVoltage, voltageWarning, onStateChange, ecus, fallbackKwp)
    }

    private suspend fun initializeUdsOrStandard(
        steps: MutableList<InitStepRecord>,
        firmwareId: String?,
        deviceDesc: String?,
        batteryVoltage: Double?,
        voltageWarning: String?,
        onStateChange: (ConnectionState) -> Unit
    ): ObdOutcome<AdapterInitReport> {
        runOptionalAt(UdsAndZevEngine.EXTENDED_SESSION_CMD, steps)
        for (probeCmd in listOf("22F45B", "22F190", "22F40C", "0100")) {
            val res = session.executeRaw(probeCmd, timeoutMs = config.vehicleProbeTimeoutMs)
            when (res) {
                is ObdOutcome.TransportFailure, is ObdOutcome.Timeout -> return res
                is ObdOutcome.Success -> {
                    val lines = ElmResponseNormalizer.normalizeLines(res.value, probeCmd)
                    if (ElmResponseNormalizer.classifyAdapterError(lines, res.value) == null && lines.isNotEmpty()) {
                        val msgs = IsoTpReassembler.parseAndReassemble(lines, ProtocolFamily.CAN_11BIT)
                        if (msgs.isNotEmpty()) {
                            val ecus = msgs.map { it.ecuAddress }.ifEmpty { listOf("7E8") }.toSet()
                            return finishExtendedReady(steps, firmwareId, deviceDesc, batteryVoltage, voltageWarning, onStateChange, ecus, ObdProtocol.ISO_15765_4_CAN_11BIT_500K)
                        }
                    }
                }
                else -> Unit
            }
        }
        return ObdOutcome.NoData("Vehicle ECU did not reply to UDS (0x22) or OBD-II (0100).\n${buildUnreachableHint(batteryVoltage)}")
    }

    private suspend fun initializeJ1939(
        steps: MutableList<InitStepRecord>,
        firmwareId: String?,
        deviceDesc: String?,
        batteryVoltage: Double?,
        voltageWarning: String?,
        onStateChange: (ConnectionState) -> Unit
    ): ObdOutcome<AdapterInitReport> {
        val probeCmd = J1939Decoder.requestPgnCommand(J1939Decoder.PGN_EEC1)
        val res = session.executeRaw(probeCmd, timeoutMs = config.vehicleProbeTimeoutMs)
        val raw = when (res) {
            is ObdOutcome.Success -> res.value
            is ObdOutcome.TransportFailure, is ObdOutcome.Timeout -> return res
            else -> return ObdOutcome.VehicleUnreachable(res.toString())
        }
        val lines = ElmResponseNormalizer.normalizeLines(raw, probeCmd)
        val err = ElmResponseNormalizer.classifyAdapterError(lines, raw)
        if (err != null || lines.isEmpty()) {
            return ObdOutcome.NoData("$raw\n${buildUnreachableHint(batteryVoltage)}")
        }
        val decoded = J1939Decoder.decodeLines(lines, System.currentTimeMillis())
        val ecus = decoded.readings.map { it.ecuAddress }.ifEmpty { listOf("J1939-00") }.toSet()
        return finishExtendedReady(steps, firmwareId, deviceDesc, batteryVoltage, voltageWarning, onStateChange, ecus, ObdProtocol.SAE_J1939_CAN)
    }

    private suspend fun initializeDirectBridge(
        steps: MutableList<InitStepRecord>,
        firmwareId: String?,
        deviceDesc: String?,
        batteryVoltage: Double?,
        voltageWarning: String?,
        onStateChange: (ConnectionState) -> Unit,
        probeCmd: String,
        fallbackLabel: String,
        defaultPids: Set<Int>
    ): ObdOutcome<AdapterInitReport> {
        val res = session.executeRaw(probeCmd, timeoutMs = config.vehicleProbeTimeoutMs)
        val raw = when (res) {
            is ObdOutcome.Success -> res.value
            is ObdOutcome.TransportFailure, is ObdOutcome.Timeout -> return res
            else -> return ObdOutcome.VehicleUnreachable(res.toString())
        }
        val lines = ElmResponseNormalizer.normalizeLines(raw, probeCmd)
        val err = ElmResponseNormalizer.classifyAdapterError(lines, raw)
        if (err != null || lines.isEmpty()) {
            return ObdOutcome.NoData("$raw\nEnsure direct FTDI cable is attached to the vehicle diagnostic pin with ignition ON.")
        }
        val atdpRaw = runOptionalAt("ATDP", steps) ?: fallbackLabel
        onStateChange(ConnectionState.VehicleBusDetected(atdpRaw))
        val bridgeProtocol = if (config.vehicleProfile == VehicleProtocolProfile.RAW_KLINE_DIRECT) {
            ObdProtocol.ISO_14230_4_KWP_FAST
        } else {
            ObdProtocol.AUTO
        }
        return finishReady(
            firmwareId = firmwareId,
            deviceDesc = deviceDesc,
            batteryVoltage = batteryVoltage,
            protocol = bridgeProtocol,
            protocolDescription = atdpRaw,
            supportedPids = defaultPids,
            ecus = setOf("DIRECT-ECU"),
            voltageWarning = voltageWarning,
            steps = steps,
            onStateChange = onStateChange
        )
    }

    private suspend fun finishExtendedReady(
        steps: MutableList<InitStepRecord>,
        firmwareId: String?,
        deviceDesc: String?,
        batteryVoltage: Double?,
        voltageWarning: String?,
        onStateChange: (ConnectionState) -> Unit,
        ecus: Set<String>,
        fallbackProtocol: ObdProtocol
    ): ObdOutcome<AdapterInitReport> {
        val atdpnRaw = runOptionalAt("ATDPN", steps).orEmpty()
        val atdpRaw = runOptionalAt("ATDP", steps)
        val parsedAtdpn = if (atdpnRaw.isNotBlank()) ObdProtocol.fromAtdpn(atdpnRaw) else ObdProtocol.AUTO
        val proto = if (parsedAtdpn != ObdProtocol.AUTO) parsedAtdpn else fallbackProtocol
        val desc = atdpRaw?.removePrefix("AUTO, ")?.trim() ?: config.vehicleProfile.localizedTitle(com.kaivylabs.kivitunerobd.core.model.AppLanguage.ENGLISH)
        onStateChange(ConnectionState.VehicleBusDetected(desc))
        return finishReady(
            firmwareId = firmwareId,
            deviceDesc = deviceDesc,
            batteryVoltage = batteryVoltage,
            protocol = proto,
            protocolDescription = desc,
            supportedPids = emptySet(),
            ecus = ecus,
            voltageWarning = voltageWarning,
            steps = steps,
            onStateChange = onStateChange
        )
    }

    private fun finishReady(
        firmwareId: String?,
        deviceDesc: String?,
        batteryVoltage: Double?,
        protocol: ObdProtocol,
        protocolDescription: String?,
        supportedPids: Set<Int>,
        ecus: Set<String>,
        voltageWarning: String?,
        steps: MutableList<InitStepRecord>,
        onStateChange: (ConnectionState) -> Unit
    ): ObdOutcome<AdapterInitReport> {
        val label = protocolDescription ?: protocol.displayName
        onStateChange(ConnectionState.SessionReady(protocolName = label, ecuCount = ecus.size))
        return ObdOutcome.Success(
            AdapterInitReport(
                firmwareId = firmwareId,
                deviceDescription = deviceDesc,
                batteryVoltage = batteryVoltage,
                protocol = protocol,
                protocolDescription = protocolDescription,
                initialSupportedPids = supportedPids,
                respondingEcus = ecus,
                voltageWarning = voltageWarning,
                steps = steps,
                vehicleProfile = config.vehicleProfile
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
    private val timeoutMs: Long = 2_000L,
    private val restoreProtocolCode: Char? = null,
    private val restoreExtraCommands: List<String> = emptyList()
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
        restoreProtocolCode?.let { code ->
            session.executeRaw("ATSP$code", timeoutMs)
        }
        for (extraCmd in restoreExtraCommands) {
            session.executeRaw(extraCmd, timeoutMs)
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
