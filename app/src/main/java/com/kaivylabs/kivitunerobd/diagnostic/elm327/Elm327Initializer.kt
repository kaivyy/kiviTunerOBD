package com.kaivylabs.kivitunerobd.diagnostic.elm327

import com.kaivylabs.kivitunerobd.core.model.ConnectionState
import com.kaivylabs.kivitunerobd.diagnostic.obd.EcuMessage
import com.kaivylabs.kivitunerobd.diagnostic.obd.IsoTpReassembler
import com.kaivylabs.kivitunerobd.diagnostic.obd.SupportedPidDecoder
import com.kaivylabs.kivitunerobd.diagnostic.pid.PidCatalog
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
    val vehicleProfile: VehicleProtocolProfile = VehicleProtocolProfile.OBD2_AUTO,
    val negotiatedInitCommands: List<String> = emptyList()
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

    private data class SuzukiProbeCandidate(
        val protoCode: Char,
        val baseCommands: List<String>,
        val tryMode21: Boolean,
        val tryMode01: Boolean
    )

    private suspend fun resolveStandardProtocol(
        steps: MutableList<InitStepRecord>,
        matchedScanProto: ObdProtocol?,
        forcedProtocolHint: ObdProtocol?
    ): Pair<ObdProtocol, String?> {
        val atdpnRaw = runOptionalAt("ATDPN", steps).orEmpty()
        val atdpRaw = runOptionalAt("ATDP", steps)
        val parsedAtdpn = if (atdpnRaw.isNotBlank()) ObdProtocol.fromAtdpn(atdpnRaw) else ObdProtocol.AUTO
        val protocol = when {
            parsedAtdpn != ObdProtocol.AUTO -> parsedAtdpn
            matchedScanProto != null -> matchedScanProto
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
        forcedProtocolHint: ObdProtocol? = null
    ): ObdOutcome<AdapterInitReport> {
        // Wake vehicle ECU bus before querying ATDPN/ATDP so negotiated protocol is known.
        val probeOutcome = session.executeRaw("0100", timeoutMs = config.vehicleProbeTimeoutMs)
        var probeRaw = when (probeOutcome) {
            is ObdOutcome.Success -> probeOutcome.value
            is ObdOutcome.TransportFailure,
            is ObdOutcome.Timeout -> return probeOutcome
            else -> return ObdOutcome.VehicleUnreachable(probeOutcome.toString())
        }

        var probeLines = ElmResponseNormalizer.normalizeLines(probeRaw, "0100")
        var probeErr = ElmResponseNormalizer.classifyAdapterError(probeLines, probeRaw)
        var matchedScanProto: ObdProtocol? = null

        if (probeErr != null &&
            config.preferredProtocol == ObdProtocol.AUTO &&
            config.enableProtocolScanFallback &&
            (batteryVoltage == null || batteryVoltage >= 9.0) &&
            (probeErr is ObdOutcome.NoData || probeErr is ObdOutcome.VehicleUnreachable)
        ) {
            val scanTimeoutMs = minOf(config.vehicleProbeTimeoutMs, 6_000L)
            var bestNonEmptyScan: Triple<String, List<String>, ObdProtocol>? = null
            for (protoCode in listOf('6', '7', '5', '4', '3', '8', '9')) {
                runOptionalAt("ATTP$protoCode", steps)
                val retryOutcome = session.executeRaw("0100", timeoutMs = scanTimeoutMs)
                if (retryOutcome is ObdOutcome.TransportFailure || retryOutcome is ObdOutcome.Timeout) {
                    return retryOutcome
                }
                if (retryOutcome is ObdOutcome.Success) {
                    val retryLines = ElmResponseNormalizer.normalizeLines(retryOutcome.value, "0100")
                    val retryErr = ElmResponseNormalizer.classifyAdapterError(retryLines, retryOutcome.value)
                    if (retryErr == null && retryLines.isNotEmpty()) {
                        val candidateProto = ObdProtocol.fromAtdpn(protoCode.toString())
                        val retryMsgs = IsoTpReassembler.parseAndReassemble(retryLines, candidateProto.family)
                        val retryBitmap = SupportedPidDecoder.decodeBitmap(retryMsgs, 0x41, 0x00)
                        if (retryBitmap.supportedPids.isNotEmpty()) {
                            probeRaw = retryOutcome.value
                            probeLines = retryLines
                            probeErr = null
                            matchedScanProto = candidateProto
                            break
                        } else if (bestNonEmptyScan == null) {
                            bestNonEmptyScan = Triple(retryOutcome.value, retryLines, candidateProto)
                        }
                    }
                }
            }
            if (probeErr != null) {
                if (bestNonEmptyScan != null) {
                    probeRaw = bestNonEmptyScan.first
                    probeLines = bestNonEmptyScan.second
                    matchedScanProto = bestNonEmptyScan.third
                    probeErr = null
                    runOptionalAt("ATSP${bestNonEmptyScan.third.code}", steps)
                } else {
                    val restoreCode = forcedProtocolHint?.takeIf { it != ObdProtocol.AUTO }?.code ?: config.preferredProtocol.code
                    runOptionalAt("ATSP$restoreCode", steps)
                }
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
        val messages = IsoTpReassembler.parseAndReassemble(probeLines, protocol.family)
        if (messages.isEmpty()) {
            return ObdOutcome.ParseFailure("Vehicle 0100 reply contained no decodable ECU frames", probeRaw)
        }

        val nrc01 = IsoTpReassembler.extractNegativeResponse(messages, 0x01)
        val supportedBlock = SupportedPidDecoder.decodeBitmap(
            messages = messages,
            expectedResponseMode = 0x41,
            blockBasePid = 0x00
        )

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

        onStateChange(ConnectionState.VehicleBusDetected(atdpRaw ?: protocol.displayName))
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
                        val msgs = IsoTpReassembler.parseAndReassemble(lines, protocolFamily)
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

    private suspend fun tryMode21Probe(
        steps: MutableList<InitStepRecord>,
        firmwareId: String?,
        deviceDesc: String?,
        batteryVoltage: Double?,
        voltageWarning: String?,
        onStateChange: (ConnectionState) -> Unit,
        activeExtraCommands: List<String>,
        fallbackKwp: ObdProtocol
    ): ObdOutcome<AdapterInitReport>? {
        val probe21 = session.executeRaw("2101", timeoutMs = config.vehicleProbeTimeoutMs)
        val raw21 = when (probe21) {
            is ObdOutcome.Success -> probe21.value
            is ObdOutcome.TransportFailure,
            is ObdOutcome.Timeout -> return probe21
            else -> return null
        }
        val lines21 = ElmResponseNormalizer.normalizeLines(raw21, "2101")
        val err21 = ElmResponseNormalizer.classifyAdapterError(lines21, raw21)
        if (err21 != null && config.vehicleProfile == VehicleProtocolProfile.JOBD_NISSAN_KLINE) {
            val atbdRaw = runOptionalAt("ATBD", steps)
            if (atbdRaw != null && JobdMode21Engine.decodeNissanSingleByteHeader(atbdRaw, 0x01, 0L).isNotEmpty()) {
                return finishExtendedReady(
                    steps = steps,
                    firmwareId = firmwareId,
                    deviceDesc = deviceDesc,
                    batteryVoltage = batteryVoltage,
                    voltageWarning = voltageWarning,
                    onStateChange = onStateChange,
                    ecus = setOf("NISSAN-KL"),
                    fallbackProtocol = ObdProtocol.ISO_14230_4_KWP_FAST,
                    negotiatedInitCommands = activeExtraCommands
                )
            }
            return null
        }
        if (err21 != null || lines21.isEmpty()) return null
        val msgs = IsoTpReassembler.parseAndReassemble(lines21, ProtocolFamily.LEGACY)
        val nrc21 = IsoTpReassembler.extractNegativeResponse(msgs, 0x21)
        if (nrc21 != null) return nrc21
        val hasPositive6101 = msgs.any { msg ->
            msg.payload.size >= 3 &&
                (msg.payload[0].toInt() and 0xFF) == 0x61 &&
                (msg.payload[1].toInt() and 0xFF) == 0x01
        }
        if (!hasPositive6101) return null
        val ecus = msgs.map { it.ecuAddress }.ifEmpty { listOf("JOBD-ECU") }.toSet()
        return finishExtendedReady(
            steps = steps,
            firmwareId = firmwareId,
            deviceDesc = deviceDesc,
            batteryVoltage = batteryVoltage,
            voltageWarning = voltageWarning,
            onStateChange = onStateChange,
            ecus = ecus,
            fallbackProtocol = fallbackKwp,
            negotiatedInitCommands = activeExtraCommands
        )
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
        if (stdAttempt is ObdOutcome.TransportFailure || stdAttempt is ObdOutcome.Timeout) return stdAttempt

        val fallbackKwp = if (initialProtoCode == '5' || config.vehicleProfile.defaultAtProtocolCode == '5') {
            ObdProtocol.ISO_14230_4_KWP_FAST
        } else {
            ObdProtocol.ISO_14230_4_KWP_5BAUD
        }

        // Fallback to JOBD Mode 21 (2101) wake-up for K-Line ECUs that reject standard 0100.
        var lastNrcOutcome: ObdOutcome<AdapterInitReport>? = stdAttempt as? ObdOutcome.NegativeResponse
        when (val m21 = tryMode21Probe(steps, firmwareId, deviceDesc, batteryVoltage, voltageWarning, onStateChange, activeExtraCommands, fallbackKwp)) {
            is ObdOutcome.Success,
            is ObdOutcome.TransportFailure,
            is ObdOutcome.Timeout -> return m21
            is ObdOutcome.NegativeResponse -> lastNrcOutcome = m21
            else -> Unit
        }

        val hasCustomHeader = config.customInitCommands.any { it.startsWith("ATSH") }
        if (config.vehicleProfile == VehicleProtocolProfile.JOBD_SUZUKI_KLINE &&
            !hasCustomHeader &&
            (batteryVoltage == null || batteryVoltage >= 9.0)
        ) {
            val candidates = buildList {
                add(SuzukiProbeCandidate('5', listOf("ATSH8111F1", "ATWM8111F13E", "ATST62"), tryMode21 = true, tryMode01 = true))
                add(SuzukiProbeCandidate('5', listOf("ATSH8110F1", "ATWM8110F13E", "ATST62"), tryMode21 = true, tryMode01 = true))
                add(SuzukiProbeCandidate('5', listOf("ATSHC133F1", "ATWM8133F13E", "ATST62"), tryMode21 = false, tryMode01 = true))
                if (config.preferredProtocol == ObdProtocol.AUTO) {
                    add(SuzukiProbeCandidate('4', listOf("ATSHC133F1", "ATWM8133F13E", "ATST62"), tryMode21 = false, tryMode01 = true))
                    // Older Suzuki K-Line ECUs that need the 5-baud slow init (KWP 5-baud, init address 13).
                    add(SuzukiProbeCandidate('4', listOf("ATIIA13", "ATSH8113F1", "ATWM8113F13E", "ATST62"), tryMode21 = true, tryMode01 = true))
                    // Plain ISO 9141-2 (5-baud init, default 68 6A F1 header).
                    add(SuzukiProbeCandidate('3', listOf("ATSH686AF1", "ATST62"), tryMode21 = false, tryMode01 = true))
                }
            }
            var currentProtoCode = initialProtoCode
            for (candidate in candidates) {
                if (candidate.protoCode != currentProtoCode) {
                    val switchErr = runCheckedAt("ATSP${candidate.protoCode}", steps, requiredOk = false)
                    if (switchErr is ObdOutcome.TransportFailure || switchErr is ObdOutcome.Timeout) {
                        return switchErr
                    }
                    currentProtoCode = candidate.protoCode
                }
                val candidateExtra = (candidate.baseCommands + config.customInitCommands).distinct()
                for (cmd in candidateExtra) {
                    runOptionalAt(cmd, steps)
                }
                val candidateProto = ObdProtocol.fromAtdpn(candidate.protoCode.toString())
                if (candidate.tryMode21) {
                    when (val res21 = tryMode21Probe(steps, firmwareId, deviceDesc, batteryVoltage, voltageWarning, onStateChange, candidateExtra, candidateProto)) {
                        is ObdOutcome.Success,
                        is ObdOutcome.TransportFailure,
                        is ObdOutcome.Timeout -> return res21
                        is ObdOutcome.NegativeResponse -> lastNrcOutcome = res21
                        else -> Unit
                    }
                }
                if (candidate.tryMode01) {
                    when (val res01 = initializeStandardMode01(
                        steps = steps,
                        firmwareId = firmwareId,
                        deviceDesc = deviceDesc,
                        batteryVoltage = batteryVoltage,
                        voltageWarning = voltageWarning,
                        onStateChange = onStateChange,
                        activeExtraCommands = candidateExtra,
                        forcedProtocolHint = candidateProto
                    )) {
                        is ObdOutcome.Success,
                        is ObdOutcome.TransportFailure,
                        is ObdOutcome.Timeout -> return res01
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
                        val msgs = IsoTpReassembler.parseAndReassemble(lines, ProtocolFamily.CAN_11BIT)
                        if (msgs.isNotEmpty()) {
                            val ecus = msgs.map { it.ecuAddress }.ifEmpty { listOf("7E8") }.toSet()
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
        val ecus = decoded.readings.map { it.ecuAddress }.ifEmpty { listOf("J1939-00") }.toSet()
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
        negotiatedInitCommands: List<String>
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
            negotiatedInitCommands = negotiatedInitCommands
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
        negotiatedInitCommands: List<String> = emptyList()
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
                vehicleProfile = config.vehicleProfile,
                negotiatedInitCommands = negotiatedInitCommands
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
