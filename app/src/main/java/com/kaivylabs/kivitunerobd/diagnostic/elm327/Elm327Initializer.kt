package com.kaivylabs.kivitunerobd.diagnostic.elm327

import com.kaivylabs.kivitunerobd.core.model.ConnectionState
import com.kaivylabs.kivitunerobd.diagnostic.obd.DiscoveredPidSet
import com.kaivylabs.kivitunerobd.diagnostic.obd.EcuMessage
import com.kaivylabs.kivitunerobd.diagnostic.obd.IsoTpReassembler
import com.kaivylabs.kivitunerobd.diagnostic.obd.SupportedPidDecoder
import com.kaivylabs.kivitunerobd.diagnostic.pid.PidCatalog
import com.kaivylabs.kivitunerobd.diagnostic.protocol.GmAldlProtocol
import com.kaivylabs.kivitunerobd.diagnostic.protocol.J1939Decoder
import com.kaivylabs.kivitunerobd.diagnostic.protocol.JobdMode21Engine
import com.kaivylabs.kivitunerobd.diagnostic.protocol.ProtocolTransportMode
import com.kaivylabs.kivitunerobd.diagnostic.protocol.UdsAndZevEngine
import com.kaivylabs.kivitunerobd.diagnostic.protocol.VehicleProtocolProfile
import kotlinx.coroutines.delay

data class ElmInitConfig(
    val preferredProtocol: ObdProtocol = ObdProtocol.AUTO,
    val postResetDelayMs: Long = 600L,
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
    val vehicleProfile: VehicleProtocolProfile = VehicleProtocolProfile.OBD2_AUTO,
    val negotiatedInitCommands: List<String> = emptyList(),
    val jobdLocalPids: List<Int> = emptyList(),
    val jobdSupportedPids: Set<Int> = emptySet()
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
        var resetRes = session.executeRaw(resetCmd, timeoutMs = config.resetTimeoutMs)
        if (!config.skipAtz) {
            val interrupted = when (val result = resetRes) {
                is ObdOutcome.Success -> ElmResponseNormalizer.normalizeLines(result.value, resetCmd)
                    .all { it.equals("STOPPED", ignoreCase = true) }
                is ObdOutcome.Timeout -> result.resynced
                else -> false
            }
            if (interrupted) {
                if (config.postResetDelayMs > 0L) {
                    delay(minOf(config.postResetDelayMs, 300L))
                }
                resetRes = session.executeRaw(resetCmd, timeoutMs = config.resetTimeoutMs)
            }
        }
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
            val outcome = runCheckedAt(cmd, steps)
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
        val protoErr = selectProtocol(effectiveProtoCode, steps)
        if (protoErr != null) return protoErr

        // Filter out KWP-specific headers when the user explicitly forced CAN, ISO 9141-2, or J1850 via ATSPx.
        val rawDefaultExtras = config.vehicleProfile.defaultElmInitCommands()
        val effectiveDefaultExtras = if (
            config.preferredProtocol != ObdProtocol.AUTO &&
            effectiveProtoCode !in listOf('4', '5')
        ) {
            rawDefaultExtras.filterNot(::isKwpSpecificInitCommand)
        } else {
            rawDefaultExtras
        }
        val safeCustomCommands = config.customInitCommands.filter { VehicleProtocolProfile.isSafeCustomInitCommand(it) }
        val compatibleCustomCommands = if (config.preferredProtocol != ObdProtocol.AUTO) {
            safeCustomCommands.filterNot { it.startsWith("ATSP") || it.startsWith("ATTP") ||
                (effectiveProtoCode !in listOf('4', '5') && isKwpSpecificInitCommand(it)) }
        } else {
            safeCustomCommands
        }
        val extraCommands = (effectiveDefaultExtras + compatibleCustomCommands).distinct()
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

        val effectiveProtocolHint = ObdProtocol.fromAtdpn(effectiveProtoCode.toString())
            .takeIf { it != ObdProtocol.AUTO }

        return when (config.vehicleProfile) {
            VehicleProtocolProfile.GM_ALDL_OPEL_BLAZER ->
                initializeDirectBridge(steps, firmwareId, deviceDesc, batteryVoltage, voltageWarning, onStateChange, "ALDL_POLL", "GM ALDL 8192 baud", setOf(0x0C, 0x0D, 0x05), extraCommands)
            VehicleProtocolProfile.RAW_KLINE_DIRECT ->
                initializeDirectBridge(steps, firmwareId, deviceDesc, batteryVoltage, voltageWarning, onStateChange, "KLINE_POLL", "Direct K-Line KWP2000", setOf(0x0C, 0x0D, 0x05), extraCommands)
            VehicleProtocolProfile.SAE_J1939_HEAVY_DUTY ->
                initializeJ1939(steps, firmwareId, deviceDesc, batteryVoltage, voltageWarning, onStateChange, extraCommands)
            VehicleProtocolProfile.UDS_EV_ZEVON_UDS, VehicleProtocolProfile.DOIP_ETHERNET_UDS ->
                initializeUdsOrStandard(steps, firmwareId, deviceDesc, batteryVoltage, voltageWarning, onStateChange, extraCommands)
            VehicleProtocolProfile.JOBD_TOYOTA_DAIHATSU_KLINE,
            VehicleProtocolProfile.JOBD_SUZUKI_KLINE,
            VehicleProtocolProfile.JOBD_NISSAN_KLINE,
            VehicleProtocolProfile.JOBD_HONDA_MITSUBISHI,
            VehicleProtocolProfile.CUSTOM_ELM_INIT ->
                initializeJobdOrStandard(
                    steps = steps,
                    firmwareId = firmwareId,
                    deviceDesc = deviceDesc,
                    batteryVoltage = batteryVoltage,
                    voltageWarning = voltageWarning,
                    onStateChange = onStateChange,
                    activeExtraCommands = extraCommands,
                    initialProtoCode = effectiveProtoCode,
                    forcedProtocolHint = effectiveProtocolHint
                )
            VehicleProtocolProfile.OBD2_AUTO,
            VehicleProtocolProfile.MOTORCYCLE_EURO5_CAN ->
                initializeStandardMode01(
                    steps = steps,
                    firmwareId = firmwareId,
                    deviceDesc = deviceDesc,
                    batteryVoltage = batteryVoltage,
                    voltageWarning = voltageWarning,
                    onStateChange = onStateChange,
                    activeExtraCommands = extraCommands,
                    forcedProtocolHint = effectiveProtocolHint
                )
        }
    }

    private sealed class CorePidProbeResult {
        data class Success(val pids: Set<Int>, val ecus: Set<String>) : CorePidProbeResult()
        data object Empty : CorePidProbeResult()
        data class Fatal(val outcome: ObdOutcome<Nothing>) : CorePidProbeResult()
    }

    private sealed class Mode21ProbeResult {
        data class Terminal(val outcome: ObdOutcome<AdapterInitReport>) : Mode21ProbeResult()
        data object BusInitFailed : Mode21ProbeResult()
        data class NoMatch(val negativeResponse: ObdOutcome.NegativeResponse? = null) : Mode21ProbeResult()
    }

    private data class SuzukiProbeCandidate(
        val protoCode: Char,
        val baseCommands: List<String>,
        val tryMode21: Boolean,
        val tryMode01: Boolean,
        val runFastInit: Boolean = false
    )

    private suspend fun resolveStandardProtocol(
        steps: MutableList<InitStepRecord>,
        matchedScanProto: ObdProtocol?,
        forcedProtocolHint: ObdProtocol?
    ): Pair<ObdProtocol, String?> {
        val atdpnRaw = runOptionalAt("ATDPN", steps).orEmpty()
        val atdpRaw = runOptionalAt("ATDP", steps)
        val parsedAtdpn = if (atdpnRaw.isNotBlank()) ObdProtocol.fromAtdpn(atdpnRaw) else ObdProtocol.AUTO
        val parsedAtdp = if (parsedAtdpn == ObdProtocol.AUTO) {
            ObdProtocol.fromAtdpDescription(atdpRaw)
        } else {
            ObdProtocol.AUTO
        }
        val protocol = when {
            matchedScanProto != null -> matchedScanProto
            parsedAtdpn != ObdProtocol.AUTO -> parsedAtdpn
            parsedAtdp != ObdProtocol.AUTO -> parsedAtdp
            forcedProtocolHint != null && forcedProtocolHint != ObdProtocol.AUTO -> forcedProtocolHint
            else -> config.preferredProtocol
        }
        return protocol to atdpRaw
    }

    private suspend fun initializeStandardMode01(
        steps: MutableList<InitStepRecord>,
        firmwareId: String?,
        deviceDesc: String?,
        batteryVoltage: Double?,
        voltageWarning: String?,
        onStateChange: (ConnectionState) -> Unit,
        activeExtraCommands: List<String> = emptyList(),
        forcedProtocolHint: ObdProtocol? = null,
        probeTimeoutMs: Long = config.vehicleProbeTimeoutMs
    ): ObdOutcome<AdapterInitReport> {
        // Wake vehicle ECU bus before querying ATDPN/ATDP so negotiated protocol is known.
        val probeOutcome = session.executeRaw("0100", timeoutMs = probeTimeoutMs)
        var probeRaw = when (probeOutcome) {
            is ObdOutcome.Success -> probeOutcome.value
            is ObdOutcome.TransportFailure -> return probeOutcome
            is ObdOutcome.Timeout -> {
                if (!probeOutcome.resynced || !config.enableProtocolScanFallback || config.preferredProtocol != ObdProtocol.AUTO) {
                    return probeOutcome
                }
                "Initial 0100 probe timed out and the adapter prompt was recovered."
            }
            else -> return ObdOutcome.VehicleUnreachable(probeOutcome.toString())
        }

        var probeLines = ElmResponseNormalizer.normalizeLines(probeRaw, "0100")
        var probeErr = if (probeOutcome is ObdOutcome.Timeout) {
            ObdOutcome.VehicleUnreachable(probeRaw)
        } else {
            ElmResponseNormalizer.classifyAdapterError(probeLines, probeRaw)
                ?: ObdOutcome.NoData(probeRaw).takeIf { probeLines.isEmpty() }
        }
        var matchedScanProto: ObdProtocol? = null

        if (probeErr != null &&
            config.preferredProtocol == ObdProtocol.AUTO &&
            config.enableProtocolScanFallback &&
            (batteryVoltage == null || batteryVoltage >= 9.0) &&
            (probeErr is ObdOutcome.NoData || probeErr is ObdOutcome.VehicleUnreachable ||
                (probeErr as? ObdOutcome.AdapterError)?.token == "BUS INIT ERROR")
        ) {
            for (protoCode in listOf('6', '7', '5', '4', '3', '8', '9', '1', '2')) {
                val isKline = protoCode in listOf('3', '4', '5')
                val scanTimeoutMs = if (isKline) {
                    config.vehicleProbeTimeoutMs
                } else {
                    minOf(config.vehicleProbeTimeoutMs, 6_000L)
                }
                if (isKline) {
                    runOptionalAt("ATPC", steps)
                    runOptionalAt("ATKW0", steps)
                    runOptionalAt("ATST62", steps)
                }
                val switch = selectProtocol(protoCode, steps, tryFirst = true)
                if (switch is ObdOutcome.TransportFailure || switch is ObdOutcome.Timeout && !switch.resynced) return switch
                if (switch != null) continue
                val retryOutcome = session.executeRaw("0100", timeoutMs = scanTimeoutMs)
                if (retryOutcome is ObdOutcome.TransportFailure) {
                    return retryOutcome
                }
                if (retryOutcome is ObdOutcome.Timeout) {
                    if (!retryOutcome.resynced) {
                        return retryOutcome
                    }
                    runOptionalAt("ATPC", steps)
                    continue
                }
                if (retryOutcome is ObdOutcome.Success) {
                    val retryLines = ElmResponseNormalizer.normalizeLines(retryOutcome.value, "0100")
                    val retryErr = ElmResponseNormalizer.classifyAdapterError(retryLines, retryOutcome.value)
                    val candidateProto = ObdProtocol.fromAtdpn(protoCode.toString())
                    var validEmptyBitmap = false
                    if (retryErr == null && retryLines.isNotEmpty()) {
                        val retryMsgs = IsoTpReassembler.parseCompleteMessages(retryLines, candidateProto.family)
                        val retryBitmap = SupportedPidDecoder.decodeBitmap(retryMsgs, 0x41, 0x00)
                        if (retryBitmap.supportedPids.isNotEmpty()) {
                            probeRaw = retryOutcome.value
                            probeLines = retryLines
                            probeErr = null
                            matchedScanProto = candidateProto
                            break
                        }
                        validEmptyBitmap = retryMsgs.any { msg ->
                            msg.payload.size >= 6 && msg.payload[0] == 0x41.toByte() && msg.payload[1] == 0.toByte()
                        }
                    }
                    if (validEmptyBitmap || isKline && retryErr is ObdOutcome.NoData) {
                        when (val core = probeCoreMode01Pids(candidateProto.family, steps)) {
                            is CorePidProbeResult.Fatal -> return core.outcome
                            is CorePidProbeResult.Success -> {
                                val (protocol, description) = resolveStandardProtocol(steps, candidateProto, forcedProtocolHint)
                                onStateChange(ConnectionState.VehicleBusDetected(description ?: protocol.displayName))
                                return finishReady(
                                    firmwareId, deviceDesc, batteryVoltage, protocol, description,
                                    core.pids, core.ecus, voltageWarning, steps, onStateChange, activeExtraCommands
                                )
                            }
                            CorePidProbeResult.Empty -> Unit
                        }
                    }
                }
            }
            if (probeErr != null) {
                val restoreCode = forcedProtocolHint?.code ?: config.preferredProtocol.code
                val restore = selectProtocol(restoreCode, steps)
                if (restore != null) return restore
            }
        }

        if (probeErr != null) {
            if (probeErr is ObdOutcome.NoData && (batteryVoltage == null || batteryVoltage >= 9.0)) {
                val hintFamily = matchedScanProto?.family
                    ?: forcedProtocolHint?.family
                    ?: config.preferredProtocol.family
                when (val coreRes = probeCoreMode01Pids(hintFamily, steps)) {
                    is CorePidProbeResult.Fatal -> return coreRes.outcome
                    is CorePidProbeResult.Success -> {
                        val (protocol, atdpRaw) = resolveStandardProtocol(steps, matchedScanProto, forcedProtocolHint)
                        onStateChange(ConnectionState.VehicleBusDetected(atdpRaw ?: protocol.displayName))
                        return finishReady(
                            firmwareId = firmwareId,
                            deviceDesc = deviceDesc,
                            batteryVoltage = batteryVoltage,
                            protocol = protocol,
                            protocolDescription = atdpRaw?.removePrefix("AUTO, ")?.trim(),
                            supportedPids = coreRes.pids,
                            ecus = coreRes.ecus,
                            voltageWarning = voltageWarning,
                            steps = steps,
                            onStateChange = onStateChange,
                            negotiatedInitCommands = activeExtraCommands
                        )
                    }
                    CorePidProbeResult.Empty -> Unit
                }
            }
            val hint = buildUnreachableHint(batteryVoltage)
            return when (probeErr) {
                is ObdOutcome.NoData -> ObdOutcome.NoData("$probeRaw\n$hint")
                is ObdOutcome.VehicleUnreachable -> ObdOutcome.VehicleUnreachable("$probeRaw\n$hint")
                else -> probeErr
            }
        }

        val (protocol, atdpRaw) = resolveStandardProtocol(steps, matchedScanProto, forcedProtocolHint)
        val messages = IsoTpReassembler.parseCompleteMessages(probeLines, protocol.family)
        if (messages.isEmpty()) {
            return ObdOutcome.ParseFailure("Vehicle 0100 reply contained no decodable ECU frames", probeRaw)
        }

        val nrc01 = IsoTpReassembler.extractNegativeResponse(messages, 0x01)
        val supportedBlock = SupportedPidDecoder.decodeBitmap(
            messages = messages,
            expectedResponseMode = 0x41,
            blockBasePid = 0x00
        )

        val hasPollableBitmapPids = supportedBlock.supportedPids.any { it !in DiscoveredPidSet.bitmapMarkerPids }
        if (supportedBlock.supportedPids.isEmpty()) {
            return when (val coreRes = probeCoreMode01Pids(protocol.family, steps)) {
                is CorePidProbeResult.Fatal -> coreRes.outcome
                is CorePidProbeResult.Success -> {
                    val (updatedProto, updatedAtdpRaw) = if (protocol == ObdProtocol.AUTO) {
                        resolveStandardProtocol(steps, matchedScanProto, forcedProtocolHint)
                    } else {
                        protocol to atdpRaw
                    }
                    onStateChange(ConnectionState.VehicleBusDetected(updatedAtdpRaw ?: updatedProto.displayName))
                    finishReady(
                        firmwareId = firmwareId,
                        deviceDesc = deviceDesc,
                        batteryVoltage = batteryVoltage,
                        protocol = updatedProto,
                        protocolDescription = updatedAtdpRaw?.removePrefix("AUTO, ")?.trim(),
                        supportedPids = coreRes.pids,
                        ecus = coreRes.ecus,
                        voltageWarning = voltageWarning,
                        steps = steps,
                        onStateChange = onStateChange,
                        negotiatedInitCommands = activeExtraCommands
                    )
                }
                CorePidProbeResult.Empty -> {
                    nrc01 ?: ObdOutcome.ParseFailure(
                        "Vehicle ECU replied to 0100 with no decodable Mode 01 PIDs and did not respond to 010C/0105. " +
                            "For Japanese K-Line vehicles (Suzuki/Toyota/Daihatsu), select the matching JOBD profile in Settings.",
                        probeRaw
                    )
                }
            }
        }

        val initialSupportedPids = linkedSetOf<Int>().apply { addAll(supportedBlock.supportedPids) }
        val ecus = messages.map { it.ecuAddress }.toMutableSet()
        if (!hasPollableBitmapPids) {
            when (val coreRes = probeCoreMode01Pids(protocol.family, steps)) {
                is CorePidProbeResult.Fatal -> return coreRes.outcome
                is CorePidProbeResult.Success -> {
                    initialSupportedPids.addAll(coreRes.pids)
                    ecus.addAll(coreRes.ecus)
                }
                CorePidProbeResult.Empty -> Unit
            }
        }

        onStateChange(ConnectionState.VehicleBusDetected(atdpRaw ?: protocol.displayName))

        return finishReady(
            firmwareId = firmwareId,
            deviceDesc = deviceDesc,
            batteryVoltage = batteryVoltage,
            protocol = protocol,
            protocolDescription = atdpRaw?.removePrefix("AUTO, ")?.trim(),
            supportedPids = initialSupportedPids,
            ecus = ecus,
            voltageWarning = voltageWarning,
            steps = steps,
            onStateChange = onStateChange,
            negotiatedInitCommands = activeExtraCommands
        )
    }

    private suspend fun probeCoreMode01Pids(
        protocolFamily: ProtocolFamily,
        steps: MutableList<InitStepRecord>
    ): CorePidProbeResult {
        val probeTimeoutMs = minOf(config.vehicleProbeTimeoutMs, 4_000L)
        val discoveredPids = linkedSetOf<Int>()
        val discoveredEcus = linkedSetOf<String>()

        suspend fun queryPid(pid: Int): ObdOutcome<Nothing>? {
            val cmd = "01" + pid.toString(16).uppercase().padStart(2, '0')
            val res = session.executeRaw(cmd, timeoutMs = probeTimeoutMs)
            return when (res) {
                is ObdOutcome.TransportFailure -> res
                is ObdOutcome.Timeout -> if (!res.resynced) res else {
                    steps += InitStepRecord(cmd, succeeded = false, rawSummary = "Timeout resynced")
                    null
                }
                is ObdOutcome.Success -> {
                    val lines = ElmResponseNormalizer.normalizeLines(res.value, cmd)
                    val err = ElmResponseNormalizer.classifyAdapterError(lines, res.value)
                    if (err == null && lines.isNotEmpty()) {
                        val msgs = IsoTpReassembler.parseCompleteMessages(lines, protocolFamily)
                        val decoded = PidCatalog.decodeMode01(pid, msgs, 0L)
                        if (decoded.isNotEmpty()) {
                            discoveredPids += pid
                            decoded.forEach { if (it.ecuAddress.isNotBlank()) discoveredEcus += it.ecuAddress }
                            steps += InitStepRecord(cmd, succeeded = true, rawSummary = lines.joinToString(" "))
                        } else {
                            steps += InitStepRecord(cmd, succeeded = false, rawSummary = lines.joinToString(" "))
                        }
                    } else {
                        steps += InitStepRecord(cmd, succeeded = false, rawSummary = lines.joinToString(" "))
                    }
                    null
                }
                else -> null
            }
        }

        // Gate probe: RPM (010C) and Coolant Temp (0105).
        for (gatePid in listOf(0x0C, 0x05)) {
            val fatal = queryPid(gatePid)
            if (fatal != null) return CorePidProbeResult.Fatal(fatal)
        }
        if (discoveredPids.isEmpty()) {
            return CorePidProbeResult.Empty
        }

        for (extraPid in listOf(0x0D, 0x0F, 0x11, 0x0B, 0x04, 0x06, 0x07, 0x10, 0x42)) {
            val fatal = queryPid(extraPid)
            if (fatal != null) return CorePidProbeResult.Fatal(fatal)
        }
        if (discoveredEcus.isEmpty()) {
            discoveredEcus += "ECU"
        }
        return CorePidProbeResult.Success(discoveredPids, discoveredEcus)
    }

    private fun isExplicitBusInitFailure(error: ObdOutcome<Nothing>?): Boolean =
        error is ObdOutcome.VehicleUnreachable ||
            (error is ObdOutcome.AdapterError && (error.token == "BUS INIT ERROR" || error.token == "FB ERROR"))

    private suspend fun executeFastInit(
        steps: MutableList<InitStepRecord>,
        timeoutMs: Long
    ): Mode21ProbeResult? {
        runOptionalAt("ATPC", steps)
        return when (val res = session.executeRaw("ATFI", timeoutMs = timeoutMs)) {
            is ObdOutcome.TransportFailure -> Mode21ProbeResult.Terminal(res)
            is ObdOutcome.Timeout -> {
                steps += InitStepRecord("ATFI", succeeded = false, rawSummary = "Timeout")
                if (!res.resynced) Mode21ProbeResult.Terminal(res) else Mode21ProbeResult.BusInitFailed
            }
            is ObdOutcome.Success -> {
                val lines = ElmResponseNormalizer.normalizeLines(res.value, "ATFI")
                val err = ElmResponseNormalizer.classifyAdapterError(lines, res.value)
                val summary = lines.joinToString(" ").ifBlank { res.value.trim() }
                steps += InitStepRecord("ATFI", succeeded = err == null, rawSummary = summary)
                if (isExplicitBusInitFailure(err)) Mode21ProbeResult.BusInitFailed else null
            }
            else -> null
        }
    }

    private suspend fun tryMode21Probe(
        steps: MutableList<InitStepRecord>,
        firmwareId: String?,
        deviceDesc: String?,
        batteryVoltage: Double?,
        voltageWarning: String?,
        onStateChange: (ConnectionState) -> Unit,
        activeExtraCommands: List<String>,
        fallbackKwp: ObdProtocol,
        runFastInit: Boolean = false,
        probeTimeoutMs: Long = config.vehicleProbeTimeoutMs
    ): Mode21ProbeResult {
        val fastInit = runFastInit && fallbackKwp == ObdProtocol.ISO_14230_4_KWP_FAST
        if (fastInit) {
            val initTimeoutMs = minOf(maxOf(config.commandTimeoutMs, 5_000L), maxOf(probeTimeoutMs, 5_000L))
            executeFastInit(steps, timeoutMs = initTimeoutMs)?.let { return it }
        }
        val keepAliveTimeoutMs = if (fastInit) minOf(probeTimeoutMs, config.commandTimeoutMs) else probeTimeoutMs
        when (val keepAlive = session.executeRaw("3E", timeoutMs = keepAliveTimeoutMs)) {
            is ObdOutcome.TransportFailure -> return Mode21ProbeResult.Terminal(keepAlive)
            is ObdOutcome.Timeout -> {
                steps += InitStepRecord("3E", succeeded = false, rawSummary = "Timeout")
                if (!keepAlive.resynced) return Mode21ProbeResult.Terminal(keepAlive)
            }
            is ObdOutcome.Success -> {
                val lines = ElmResponseNormalizer.normalizeLines(keepAlive.value, "3E")
                val err = ElmResponseNormalizer.classifyAdapterError(lines, keepAlive.value)
                steps += InitStepRecord("3E", succeeded = err == null, rawSummary = lines.joinToString(" "))
                if (isExplicitBusInitFailure(err)) return Mode21ProbeResult.BusInitFailed
            }
            else -> Unit
        }

        val negotiatedCommands = if (fastInit) activeExtraCommands + "ATFI" else activeExtraCommands
        val localPidsToProbe = if (config.vehicleProfile == VehicleProtocolProfile.JOBD_SUZUKI_KLINE) {
            listOf(0x01, 0x00)
        } else {
            listOf(0x01)
        }

        suspend fun probeLocalPids(
            localPids: List<Int>,
            effectiveNegotiated: List<String>
        ): Mode21ProbeResult {
            var negativeResponse: ObdOutcome.NegativeResponse? = null
            for (localPid in localPids) {
                val command = "21" + localPid.toString(16).padStart(2, '0')
                when (val reply = session.executeRaw(command, timeoutMs = probeTimeoutMs)) {
                    is ObdOutcome.TransportFailure -> return Mode21ProbeResult.Terminal(reply)
                    is ObdOutcome.Timeout -> if (!reply.resynced) return Mode21ProbeResult.Terminal(reply)
                    is ObdOutcome.Success -> {
                        val lines = ElmResponseNormalizer.normalizeLines(reply.value, command)
                        val error = ElmResponseNormalizer.classifyAdapterError(lines, reply.value)
                        if (isExplicitBusInitFailure(error)) return Mode21ProbeResult.BusInitFailed
                        val messages = if (error == null) {
                            IsoTpReassembler.parseCompleteMessages(lines, ProtocolFamily.LEGACY)
                        } else {
                            emptyList()
                        }
                        val readings = if (error != null && config.vehicleProfile == VehicleProtocolProfile.JOBD_NISSAN_KLINE) {
                            val dump = runOptionalAt("ATBD", steps)
                            dump?.let { JobdMode21Engine.decodeNissanSingleByteHeader(it, localPid, 0L) }.orEmpty()
                        } else {
                            JobdMode21Engine.decodeMode21(localPid, messages, 0L)
                        }
                        if (readings.isNotEmpty()) {
                            return Mode21ProbeResult.Terminal(
                                finishExtendedReady(
                                    steps = steps,
                                    firmwareId = firmwareId,
                                    deviceDesc = deviceDesc,
                                    batteryVoltage = batteryVoltage,
                                    voltageWarning = voltageWarning,
                                    onStateChange = onStateChange,
                                    ecus = readings.mapTo(linkedSetOf()) { it.ecuAddress },
                                    fallbackProtocol = fallbackKwp,
                                    negotiatedInitCommands = effectiveNegotiated,
                                    jobdLocalPids = if (localPid == 0) JobdMode21Engine.block00LocalPids else JobdMode21Engine.defaultLocalPids,
                                    jobdSupportedPids = readings.mapTo(linkedSetOf()) { it.pid }
                                )
                            )
                        }
                        if (negativeResponse == null) {
                            negativeResponse = IsoTpReassembler.extractNegativeResponse(messages, 0x21)
                        }
                    }
                    else -> Unit
                }
            }
            return Mode21ProbeResult.NoMatch(negativeResponse)
        }

        val primaryResult = probeLocalPids(localPidsToProbe, negotiatedCommands)
        if (primaryResult !is Mode21ProbeResult.NoMatch || primaryResult.negativeResponse != null) {
            return primaryResult
        }

        // Some Suzuki KWP2000 ECUs fast-init on 3-byte ATSH81xxF1, then require 4-byte ATSH80xxF1 length headers.
        if (config.vehicleProfile == VehicleProtocolProfile.JOBD_SUZUKI_KLINE) {
            val activeHeaderCmd = activeExtraCommands.lastOrNull {
                it.startsWith("ATSH81", ignoreCase = true) && it.length == 10 && it.endsWith("F1", ignoreCase = true)
            }
            val ecuHex = activeHeaderCmd?.substring(6, 8)?.uppercase()
            if (activeHeaderCmd != null && ecuHex != null && ecuHex != "33") {
                val fourByteHeader = "ATSH80${ecuHex}F1"
                runOptionalAt(fourByteHeader, steps)
                val fourByteResult = probeLocalPids(listOf(0x00, 0x01), negotiatedCommands + fourByteHeader)
                if (fourByteResult is Mode21ProbeResult.Terminal) {
                    return fourByteResult
                }
                runOptionalAt(activeHeaderCmd, steps)
                if (fourByteResult is Mode21ProbeResult.BusInitFailed ||
                    (fourByteResult is Mode21ProbeResult.NoMatch && fourByteResult.negativeResponse != null)
                ) {
                    return fourByteResult
                }
            }
        }
        return primaryResult
    }

    private suspend fun initializeJobdOrStandard(
        steps: MutableList<InitStepRecord>,
        firmwareId: String?,
        deviceDesc: String?,
        batteryVoltage: Double?,
        voltageWarning: String?,
        onStateChange: (ConnectionState) -> Unit,
        activeExtraCommands: List<String>,
        initialProtoCode: Char,
        forcedProtocolHint: ObdProtocol?
    ): ObdOutcome<AdapterInitReport> {
        val stdAttempt = initializeStandardMode01(
            steps = steps,
            firmwareId = firmwareId,
            deviceDesc = deviceDesc,
            batteryVoltage = batteryVoltage,
            voltageWarning = voltageWarning,
            onStateChange = onStateChange,
            activeExtraCommands = activeExtraCommands,
            forcedProtocolHint = forcedProtocolHint
        )
        if (stdAttempt is ObdOutcome.Success) return stdAttempt
        if (stdAttempt is ObdOutcome.TransportFailure) return stdAttempt
        if (stdAttempt is ObdOutcome.Timeout && !stdAttempt.resynced) return stdAttempt

        val customSelection = activeExtraCommands.lastOrNull { it.startsWith("ATSP") || it.startsWith("ATTP") }
        val customProtocol = customSelection?.takeIf { it.length == 5 }?.drop(4)?.let(ObdProtocol::fromAtdpn)
        val initialProtocol = if (config.preferredProtocol != ObdProtocol.AUTO) {
            config.preferredProtocol
        } else if (initialProtoCode == '0' || customSelection != null) {
            ObdProtocol.fromAtdpn(runOptionalAt("ATDPN", steps).orEmpty())
        } else {
            ObdProtocol.fromAtdpn(initialProtoCode.toString())
        }
        var lastNrcOutcome: ObdOutcome<AdapterInitReport>? = stdAttempt as? ObdOutcome.NegativeResponse
        val kwpCandidates = when {
            customProtocol != null && customProtocol != ObdProtocol.AUTO && !customProtocol.isKwp -> emptyList()
            initialProtocol.isKwp -> listOf(initialProtocol)
            initialProtocol != ObdProtocol.AUTO || config.preferredProtocol != ObdProtocol.AUTO ||
                (batteryVoltage != null && batteryVoltage < 9.0) -> emptyList()
            customProtocol?.isKwp == true -> listOf(customProtocol)
            initialProtoCode == '0' && (customProtocol == null || customProtocol == ObdProtocol.AUTO) ->
                listOf(ObdProtocol.ISO_14230_4_KWP_FAST, ObdProtocol.ISO_14230_4_KWP_5BAUD)
            else -> emptyList()
        }
        val kwpExtras = activeExtraCommands.filterNot { it.startsWith("ATSP") || it.startsWith("ATTP") }
        for (candidateProtocol in kwpCandidates) {
            if (candidateProtocol != initialProtocol) {
                runOptionalAt("ATPC", steps)
                val switch = selectProtocol(candidateProtocol.code, steps)
                if (switch is ObdOutcome.TransportFailure || switch is ObdOutcome.Timeout && !switch.resynced) return switch
                if (switch != null) continue
                for (command in kwpExtras) runOptionalAt(command, steps)
            }
            when (val result = tryMode21Probe(
                steps, firmwareId, deviceDesc, batteryVoltage, voltageWarning, onStateChange,
                kwpExtras, candidateProtocol, runFastInit = candidateProtocol == ObdProtocol.ISO_14230_4_KWP_FAST
            )) {
                is Mode21ProbeResult.Terminal -> return result.outcome
                is Mode21ProbeResult.NoMatch -> if (result.negativeResponse != null) lastNrcOutcome = result.negativeResponse
                Mode21ProbeResult.BusInitFailed -> Unit
            }
        }

        val hasCustomHeader = config.customInitCommands.any { it.startsWith("ATSH") }
        if (config.vehicleProfile == VehicleProtocolProfile.JOBD_SUZUKI_KLINE &&
            !hasCustomHeader &&
            (batteryVoltage == null || batteryVoltage >= 9.0)
        ) {
            val allCandidates = listOf(
                SuzukiProbeCandidate('5', listOf("ATAL", "ATIB10", "ATKW0", "ATSW00", "ATAT0", "ATSH8111F1", "ATST62"), tryMode21 = true, tryMode01 = true, runFastInit = true),
                SuzukiProbeCandidate('5', listOf("ATAL", "ATIB10", "ATKW0", "ATSW00", "ATSH8110F1", "ATST62"), tryMode21 = true, tryMode01 = true, runFastInit = true),
                SuzukiProbeCandidate('5', listOf("ATAL", "ATIB10", "ATKW0", "ATSW00", "ATSH8101F1", "ATST62"), tryMode21 = true, tryMode01 = true, runFastInit = true),
                SuzukiProbeCandidate('5', listOf("ATAL", "ATKW0", "ATSW00", "ATSHC133F1", "ATST62"), tryMode21 = false, tryMode01 = true, runFastInit = false),
                SuzukiProbeCandidate('5', listOf("ATAL", "ATKW0", "ATSW00", "ATSH8133F1", "ATST62"), tryMode21 = false, tryMode01 = true, runFastInit = true),
                SuzukiProbeCandidate('4', listOf("ATAL", "ATKW0", "ATSW00", "ATSHC133F1", "ATST62"), tryMode21 = false, tryMode01 = true),
                SuzukiProbeCandidate('4', listOf("ATAL", "ATKW0", "ATSW00", "ATIIA12", "ATSH8112F1", "ATST62"), tryMode21 = true, tryMode01 = true),
                SuzukiProbeCandidate('4', listOf("ATAL", "ATKW0", "ATSW00", "ATIIA11", "ATSH8111F1", "ATST62"), tryMode21 = true, tryMode01 = true),
                SuzukiProbeCandidate('4', listOf("ATAL", "ATKW0", "ATSW00", "ATIIA10", "ATSH8110F1", "ATST62"), tryMode21 = true, tryMode01 = true),
                SuzukiProbeCandidate('4', listOf("ATAL", "ATKW0", "ATSW00", "ATIIA13", "ATSH8113F1", "ATST62"), tryMode21 = true, tryMode01 = true),
                SuzukiProbeCandidate('4', listOf("ATAL", "ATIB96", "ATKW0", "ATSW00", "ATAT0", "ATIIA11", "ATSH8111F1", "ATST62"), tryMode21 = true, tryMode01 = true),
                SuzukiProbeCandidate('3', listOf("ATAL", "ATSH686AF1", "ATST62"), tryMode21 = false, tryMode01 = true)
            )
            val candidates = if (config.preferredProtocol == ObdProtocol.AUTO) {
                allCandidates
            } else {
                allCandidates.filter { it.protoCode == config.preferredProtocol.code }
            }
            val customCandidateCommands = activeExtraCommands.filter { command ->
                command in config.customInitCommands && !command.startsWith("ATSP") && !command.startsWith("ATTP")
            }
            val candidateProbeTimeoutMs = minOf(config.vehicleProbeTimeoutMs, 6_000L)
            for (candidate in candidates) {
                runOptionalAt("ATPC", steps)
                val switch = selectProtocol(candidate.protoCode, steps)
                if (switch is ObdOutcome.TransportFailure || switch is ObdOutcome.Timeout && !switch.resynced) return switch
                if (switch != null) continue
                val candidateExtra = (candidate.baseCommands + customCandidateCommands).distinct()
                for (cmd in candidateExtra) {
                    runOptionalAt(cmd, steps)
                }
                val candidateProto = ObdProtocol.fromAtdpn(candidate.protoCode.toString())
                if (candidate.runFastInit && !candidate.tryMode21) {
                    when (val fastInitRes = executeFastInit(steps, timeoutMs = candidateProbeTimeoutMs)) {
                        is Mode21ProbeResult.Terminal -> return fastInitRes.outcome
                        Mode21ProbeResult.BusInitFailed -> continue
                        else -> Unit
                    }
                }
                var skipMode01OnDeadBus = false
                if (candidate.tryMode21) {
                    when (val res21 = tryMode21Probe(
                        steps = steps,
                        firmwareId = firmwareId,
                        deviceDesc = deviceDesc,
                        batteryVoltage = batteryVoltage,
                        voltageWarning = voltageWarning,
                        onStateChange = onStateChange,
                        activeExtraCommands = candidateExtra,
                        fallbackKwp = candidateProto,
                        runFastInit = candidate.runFastInit,
                        probeTimeoutMs = candidateProbeTimeoutMs
                    )) {
                        is Mode21ProbeResult.Terminal -> return res21.outcome
                        Mode21ProbeResult.BusInitFailed -> skipMode01OnDeadBus = true
                        is Mode21ProbeResult.NoMatch -> if (res21.negativeResponse != null) lastNrcOutcome = res21.negativeResponse
                    }
                }
                if (candidate.tryMode01 && !skipMode01OnDeadBus) {
                    when (val res01 = initializeStandardMode01(
                        steps = steps,
                        firmwareId = firmwareId,
                        deviceDesc = deviceDesc,
                        batteryVoltage = batteryVoltage,
                        voltageWarning = voltageWarning,
                        onStateChange = onStateChange,
                        activeExtraCommands = if (candidate.runFastInit) candidateExtra + "ATFI" else candidateExtra,
                        forcedProtocolHint = candidateProto,
                        probeTimeoutMs = candidateProbeTimeoutMs
                    )) {
                        is ObdOutcome.Success,
                        is ObdOutcome.TransportFailure -> return res01
                        is ObdOutcome.Timeout -> if (!res01.resynced) return res01
                        is ObdOutcome.NegativeResponse -> if (lastNrcOutcome == null) lastNrcOutcome = res01
                        else -> Unit
                    }
                }
            }
        }

        return lastNrcOutcome ?: stdAttempt
    }

    private suspend fun initializeUdsOrStandard(
        steps: MutableList<InitStepRecord>,
        firmwareId: String?,
        deviceDesc: String?,
        batteryVoltage: Double?,
        voltageWarning: String?,
        onStateChange: (ConnectionState) -> Unit,
        activeExtraCommands: List<String>
    ): ObdOutcome<AdapterInitReport> {
        runOptionalAt(UdsAndZevEngine.EXTENDED_SESSION_CMD, steps)
        for (probeCmd in listOf("22F45B", "22F190", "22F40C", "0100")) {
            val res = session.executeRaw(probeCmd, timeoutMs = config.vehicleProbeTimeoutMs)
            when (res) {
                is ObdOutcome.TransportFailure, is ObdOutcome.Timeout -> return res
                is ObdOutcome.Success -> {
                    val lines = ElmResponseNormalizer.normalizeLines(res.value, probeCmd)
                    if (ElmResponseNormalizer.classifyAdapterError(lines, res.value) == null && lines.isNotEmpty()) {
                        val msgs = IsoTpReassembler.parseCompleteMessages(lines, ProtocolFamily.UNKNOWN)
                        val expectedPrefix = if (probeCmd == "0100") "4100" else "62" + probeCmd.drop(2)
                        val responding = msgs.filter { message ->
                            val payload = message.payload
                            payload.size > expectedPrefix.length / 2 && payload.indices.take(expectedPrefix.length / 2).all { index ->
                                (payload[index].toInt() and 0xFF) == expectedPrefix.substring(index * 2, index * 2 + 2).toInt(16)
                            }
                        }
                        if (responding.isNotEmpty()) {
                            val ecus = responding.mapTo(linkedSetOf()) { it.ecuAddress }
                            return finishExtendedReady(steps, firmwareId, deviceDesc, batteryVoltage, voltageWarning, onStateChange, ecus, ObdProtocol.ISO_15765_4_CAN_11BIT_500K, activeExtraCommands)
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
        onStateChange: (ConnectionState) -> Unit,
        activeExtraCommands: List<String>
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
        val ecus = decoded.readings.mapTo(linkedSetOf()) { it.ecuAddress }
        if (ecus.isEmpty()) return ObdOutcome.NoData("No valid J1939 engine response was received.")
        return finishExtendedReady(steps, firmwareId, deviceDesc, batteryVoltage, voltageWarning, onStateChange, ecus, ObdProtocol.SAE_J1939_CAN, activeExtraCommands)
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
        defaultPids: Set<Int>,
        activeExtraCommands: List<String>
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
            if (config.vehicleProfile == VehicleProtocolProfile.RAW_KLINE_DIRECT) {
                when (val core = probeCoreMode01Pids(ProtocolFamily.LEGACY, steps)) {
                    is CorePidProbeResult.Fatal -> return core.outcome
                    is CorePidProbeResult.Success -> {
                        val atdpRaw = runOptionalAt("ATDP", steps) ?: fallbackLabel
                        onStateChange(ConnectionState.VehicleBusDetected(atdpRaw))
                        return finishReady(
                            firmwareId, deviceDesc, batteryVoltage,
                            ObdProtocol.ISO_14230_4_KWP_FAST, atdpRaw,
                            core.pids, core.ecus, voltageWarning, steps, onStateChange, activeExtraCommands
                        )
                    }
                    CorePidProbeResult.Empty -> {
                        when (
                            val mode21 = tryMode21Probe(
                                steps = steps,
                                firmwareId = firmwareId,
                                deviceDesc = deviceDesc,
                                batteryVoltage = batteryVoltage,
                                voltageWarning = voltageWarning,
                                onStateChange = onStateChange,
                                activeExtraCommands = activeExtraCommands,
                                fallbackKwp = ObdProtocol.ISO_14230_4_KWP_FAST,
                                runFastInit = false
                            )
                        ) {
                            is Mode21ProbeResult.Terminal -> return mode21.outcome
                            is Mode21ProbeResult.NoMatch -> mode21.negativeResponse?.let { return it }
                            Mode21ProbeResult.BusInitFailed -> Unit
                        }
                    }
                }
            }
            return ObdOutcome.NoData("$raw\nEnsure direct FTDI cable is attached to the vehicle diagnostic pin with ignition ON.")
        }
        val ecus = if (config.vehicleProfile == VehicleProtocolProfile.RAW_KLINE_DIRECT) {
            val messages = IsoTpReassembler.parseCompleteMessages(lines, ProtocolFamily.LEGACY)
            val nrc = IsoTpReassembler.extractNegativeResponse(messages, 0x01)
            if (nrc != null) {
                when (
                    val mode21 = tryMode21Probe(
                        steps = steps,
                        firmwareId = firmwareId,
                        deviceDesc = deviceDesc,
                        batteryVoltage = batteryVoltage,
                        voltageWarning = voltageWarning,
                        onStateChange = onStateChange,
                        activeExtraCommands = activeExtraCommands,
                        fallbackKwp = ObdProtocol.ISO_14230_4_KWP_FAST,
                        runFastInit = false
                    )
                ) {
                    is Mode21ProbeResult.Terminal -> return mode21.outcome
                    is Mode21ProbeResult.NoMatch -> mode21.negativeResponse?.let { return it }
                    Mode21ProbeResult.BusInitFailed -> Unit
                }
                return nrc
            }
            val responding = messages.filter { it.payload.size >= 6 && it.payload[0] == 0x41.toByte() && it.payload[1] == 0.toByte() }
                .mapTo(linkedSetOf()) { it.ecuAddress }
            val advertisedPids = SupportedPidDecoder.decodeBitmap(messages, expectedResponseMode = 0x41, blockBasePid = 0x00)
                .supportedPids
            if (responding.isNotEmpty() && advertisedPids.isNotEmpty()) {
                val atdpRaw = runOptionalAt("ATDP", steps) ?: fallbackLabel
                onStateChange(ConnectionState.VehicleBusDetected(atdpRaw))
                return finishReady(
                    firmwareId = firmwareId,
                    deviceDesc = deviceDesc,
                    batteryVoltage = batteryVoltage,
                    protocol = ObdProtocol.ISO_14230_4_KWP_FAST,
                    protocolDescription = atdpRaw,
                    supportedPids = advertisedPids,
                    ecus = responding,
                    voltageWarning = voltageWarning,
                    steps = steps,
                    onStateChange = onStateChange,
                    negotiatedInitCommands = activeExtraCommands
                )
            }
            responding
        } else {
            lines.mapNotNullTo(linkedSetOf()) { line ->
                if (!line.startsWith("ALDL ")) return@mapNotNullTo null
                val tokens = line.removePrefix("ALDL ").split(Regex("\\s+"))
                val bytes = tokens.mapNotNull { token -> token.takeIf { it.length == 2 }?.toIntOrNull(16)?.toByte() }
                if (bytes.size != tokens.size || !GmAldlProtocol.verifyChecksum(bytes.toByteArray())) return@mapNotNullTo null
                "GM-ALDL-${tokens.first().uppercase()}"
            }
        }
        if (ecus.isEmpty()) return ObdOutcome.ParseFailure("Direct adapter did not return a valid ECU response", raw)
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
            ecus = ecus,
            voltageWarning = voltageWarning,
            steps = steps,
            onStateChange = onStateChange,
            negotiatedInitCommands = activeExtraCommands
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
        fallbackProtocol: ObdProtocol,
        negotiatedInitCommands: List<String>,
        jobdLocalPids: List<Int> = emptyList(),
        jobdSupportedPids: Set<Int> = emptySet()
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
            onStateChange = onStateChange,
            negotiatedInitCommands = negotiatedInitCommands,
            jobdLocalPids = jobdLocalPids,
            jobdSupportedPids = jobdSupportedPids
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
        onStateChange: (ConnectionState) -> Unit,
        negotiatedInitCommands: List<String> = emptyList(),
        jobdLocalPids: List<Int> = emptyList(),
        jobdSupportedPids: Set<Int> = emptySet()
    ): ObdOutcome<AdapterInitReport> {
        if (config.vehicleProfile.transportMode == ProtocolTransportMode.ELM327 &&
            config.preferredProtocol != ObdProtocol.AUTO && protocol != config.preferredProtocol
        ) {
            return ObdOutcome.AdapterError("Adapter reported a different protocol from the manual selection", protocol.displayName)
        }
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
                vehicleProfile = config.vehicleProfile,
                negotiatedInitCommands = negotiatedInitCommands,
                jobdLocalPids = jobdLocalPids,
                jobdSupportedPids = jobdSupportedPids
            )
        )
    }

    private suspend fun runCheckedAt(
        cmd: String,
        steps: MutableList<InitStepRecord>
    ): ObdOutcome<Nothing>? {
        return when (val res = session.executeRaw(cmd, timeoutMs = config.commandTimeoutMs)) {
            is ObdOutcome.TransportFailure -> res
            is ObdOutcome.Timeout -> res
            is ObdOutcome.Success -> {
                val lines = ElmResponseNormalizer.normalizeLines(res.value, cmd)
                val err = ElmResponseNormalizer.classifyAdapterError(lines, res.value)
                if (err != null || lines.none { it.equals("OK", ignoreCase = true) }) {
                    steps += InitStepRecord(cmd, succeeded = false, rawSummary = lines.joinToString(" "))
                    err ?: ObdOutcome.AdapterError("Missing acknowledgement for $cmd", res.value)
                } else {
                    steps += InitStepRecord(cmd, succeeded = true, rawSummary = lines.joinToString(" "))
                    null
                }
            }
            else -> null
        }
    }

    private suspend fun selectProtocol(
        code: Char,
        steps: MutableList<InitStepRecord>,
        tryFirst: Boolean = false
    ): ObdOutcome<Nothing>? {
        val commands = if (tryFirst) listOf("ATTP$code", "ATSP$code") else listOf("ATSP$code")
        var lastFailure: ObdOutcome<Nothing>? = null
        for (command in commands) {
            val failure = runCheckedAt(command, steps) ?: return null
            if (failure is ObdOutcome.TransportFailure || failure is ObdOutcome.Timeout && !failure.resynced) return failure
            if (ObdProtocol.matchesAtdpn(runOptionalAt("ATDPN", steps).orEmpty(), code)) return null
            lastFailure = failure
        }
        return lastFailure
    }

    private suspend fun runOptionalAt(
        cmd: String,
        steps: MutableList<InitStepRecord>,
        timeoutMs: Long = config.commandTimeoutMs
    ): String? {
        return when (val res = session.executeRaw(cmd, timeoutMs = timeoutMs)) {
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

    private fun isKwpSpecificInitCommand(rawCmd: String): Boolean {
        val upper = rawCmd.uppercase().replace(" ", "")
        return upper.startsWith("ATIB") ||
            upper.startsWith("ATIIA") ||
            upper.startsWith("ATSW") ||
            upper.startsWith("ATKW") ||
            upper.startsWith("ATWM81") ||
            upper.startsWith("ATWM82") ||
            upper.startsWith("ATSH81") ||
            upper.startsWith("ATSH80") ||
            upper.startsWith("ATSHC1")
    }
}

/** Probes non-destructive AT commands plus bogus `ATQQ` to flag fake-OK ELM327 clones. */
class AdapterCapabilityVerifier(
    private val session: Elm327Session,
    private val timeoutMs: Long = 2_000L
) {
    private val probeCommands = listOf("ATI", "AT@1", "ATRV", "ATDP", "ATDPN")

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
