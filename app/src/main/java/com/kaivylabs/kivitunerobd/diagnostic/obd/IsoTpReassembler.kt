package com.kaivylabs.kivitunerobd.diagnostic.obd

import com.kaivylabs.kivitunerobd.diagnostic.elm327.Iso14229NrcCatalog
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ObdOutcome
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ProtocolFamily

enum class WireFraming {
    ISO_TP_CAN11,
    ISO_TP_CAN29,
    LEGACY_HEADER,
    HEADERLESS_MULTIFRAME,
    BARE,
    DOIP
}

data class EcuMessage(
    val ecuAddress: String,
    val payload: ByteArray,
    val framing: WireFraming,
    val sequenceError: Boolean = false
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is EcuMessage) return false
        return ecuAddress == other.ecuAddress &&
            payload.contentEquals(other.payload) &&
            framing == other.framing &&
            sequenceError == other.sequenceError
    }

    override fun hashCode(): Int {
        var result = ecuAddress.hashCode()
        result = 31 * result + payload.contentHashCode()
        result = 31 * result + framing.hashCode()
        result = 31 * result + sequenceError.hashCode()
        return result
    }
}

/**
 * Reassembles ELM327 hex lines across 11-bit CAN, 29-bit CAN, legacy J1850/ISO9141/KWP headers,
 * headerless numbered multi-frame CAN (`0:`..`F:`), and bare single-line replies.
 * Preserves per-ECU provenance and validates ISO 15765-2 consecutive frame sequence nibbles.
 */
object IsoTpReassembler {

    private data class PartialIsoTp(
        val ecuAddress: String,
        val expectedLength: Int,
        var nextExpectedSeq: Int,
        val bytes: MutableList<Int>,
        val framing: WireFraming,
        var sequenceError: Boolean = false
    )

    private data class PartialIndexed(
        val ecuAddress: String,
        var expectedLength: Int? = null,
        var nextExpectedSeq: Int = 0,
        val bytes: MutableList<Int> = mutableListOf(),
        val framing: WireFraming,
        var sequenceError: Boolean = false
    )

    private val hex3Regex = Regex("^[0-9A-Fa-f]{3}$")
    private val paddedCan11Regex = Regex("^0[0-7][0-9A-Fa-f]{2}$")
    private val hex8Regex = Regex("^[0-9A-Fa-f]{8}$")
    private val hex2Regex = Regex("^[0-9A-Fa-f]{2}$")
    private val indexedPrefixRegex = Regex("^([0-9A-Fa-f]):(.*)$")
    private val headedIndexedRegex = Regex("^([0-9A-Fa-f]{3}|0[0-7][0-9A-Fa-f]{2}|[0-9A-Fa-f]{8})\\s+([0-9A-Fa-f]):(.*)$")
    private val headedLengthRegex = Regex("^([0-9A-Fa-f]{3}|0[0-7][0-9A-Fa-f]{2}|[0-9A-Fa-f]{8})\\s+([0-9A-Fa-f]{3})$")
    private val evenHexRegex = Regex("^[0-9A-Fa-f]+$")

    fun parseAndReassemble(
        lines: List<String>,
        protocolFamily: ProtocolFamily = ProtocolFamily.UNKNOWN
    ): List<EcuMessage> {
        val completed = mutableListOf<EcuMessage>()
        val pending = linkedMapOf<String, PartialIsoTp>()
        val headedIndexedPending = linkedMapOf<String, PartialIndexed>()
        var headerlessPendingLen: Int? = null
        val headerlessBuffer = mutableListOf<Int>()
        var headerlessNextSeq = 0
        var headerlessSeqError = false

        for (rawLine in lines) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) continue

            // The DoIP bridge supplies a complete UDS payload with its original logical address.
            if (trimmed.startsWith("DOIP ")) {
                val parts = trimmed.split(' ', limit = 3)
                if (parts.size == 3 && parts[1].length == 4 && evenHexRegex.matches(parts[1])) {
                    val payload = parseCompactHexBytes(parts[2])
                    if (!payload.isNullOrEmpty()) {
                        completed += EcuMessage(parts[1].uppercase(), payload.toByteArrayFromInts(), WireFraming.DOIP)
                    }
                }
                continue
            }

            // Check headerless numbered ISO-TP multi-frame (`0: ...`, `1: ...`, ..., `F: ...`).
            val indexedMatch = indexedPrefixRegex.matchEntire(trimmed)
            if (indexedMatch != null) {
                val frameIdx = indexedMatch.groupValues[1].toInt(16)
                val body = indexedMatch.groupValues[2].trim()
                val frameBytes = parseFlexibleHexBytes(body) ?: continue
                if (headerlessBuffer.isEmpty() && frameIdx != 0 && frameIdx != 1) {
                    headerlessSeqError = true
                } else if (headerlessBuffer.isNotEmpty() && frameIdx != (headerlessNextSeq and 0x0F)) {
                    headerlessSeqError = true
                }
                headerlessBuffer.addAll(frameBytes)
                headerlessNextSeq = (frameIdx + 1) and 0x0F
                continue
            }

            // Preceding 3-hex-char total byte length line before headerless `0:` frames (e.g. `014`).
            if (hex3Regex.matches(trimmed) && !trimmed.contains(' ')) {
                headerlessPendingLen = trimmed.toInt(16)
                continue
            }

            // Check headed CAN colon-indexed multi-frame and preceding total length lines (e.g. `7E8 00A`, `7E8 0: ...`).
            if (protocolFamily != ProtocolFamily.LEGACY) {
                val headedLenMatch = headedLengthRegex.matchEntire(trimmed)
                if (headedLenMatch != null) {
                    val (ecu, framing) = normalizeCanHeader(headedLenMatch.groupValues[1])
                    val entry = headedIndexedPending.getOrPut(ecu) { PartialIndexed(ecuAddress = ecu, framing = framing) }
                    entry.expectedLength = headedLenMatch.groupValues[2].toInt(16)
                    continue
                }
                val headedIdxMatch = headedIndexedRegex.matchEntire(trimmed)
                if (headedIdxMatch != null) {
                    val (ecu, framing) = normalizeCanHeader(headedIdxMatch.groupValues[1])
                    val frameIdx = headedIdxMatch.groupValues[2].toInt(16)
                    val body = headedIdxMatch.groupValues[3].trim()
                    val frameBytes = parseFlexibleHexBytes(body) ?: continue
                    val entry = headedIndexedPending.getOrPut(ecu) { PartialIndexed(ecuAddress = ecu, framing = framing) }
                    if (entry.bytes.isEmpty() && frameIdx != 0 && frameIdx != 1) {
                        entry.sequenceError = true
                    } else if (entry.bytes.isNotEmpty() && frameIdx != (entry.nextExpectedSeq and 0x0F)) {
                        entry.sequenceError = true
                    }
                    entry.bytes.addAll(frameBytes)
                    entry.nextExpectedSeq = (frameIdx + 1) and 0x0F
                    continue
                }
            }

            val tokens = trimmed.split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (tokens.isEmpty()) continue

            // 1. CAN 11-bit with space-separated 3-char or zero-padded 4-char header (e.g. `7E8 04 41 0C 0B B8` or `07E8 ...`).
            if (protocolFamily != ProtocolFamily.LEGACY &&
                tokens.size >= 2 &&
                (hex3Regex.matches(tokens[0]) || paddedCan11Regex.matches(tokens[0])) &&
                tokens.drop(1).all { hex2Regex.matches(it) }
            ) {
                val (ecu, framing) = normalizeCanHeader(tokens[0])
                val frameBytes = tokens.drop(1).map { it.toInt(16) }
                ingestIsoTpFrame(ecu, frameBytes, framing, pending, completed)
                continue
            }

            // 1b. Spaceless 11-bit CAN fallback if clone ignores ATS1 (e.g. `7E804410C0BB8`).
            if ((protocolFamily == ProtocolFamily.CAN_11BIT ||
                    (protocolFamily == ProtocolFamily.UNKNOWN && tokens[0].startsWith("7", ignoreCase = true))) &&
                tokens.size == 1 &&
                tokens[0].length >= 7 &&
                tokens[0].length % 2 == 1 &&
                evenHexRegex.matches(tokens[0])
            ) {
                val ecu = tokens[0].substring(0, 3).uppercase()
                val bodyBytes = parseCompactHexBytes(tokens[0].substring(3))
                if (bodyBytes != null &&
                    bodyBytes.isNotEmpty() &&
                    ((bodyBytes[0] ushr 4) in 0..2 || isObdOrKwpResponseSid(bodyBytes[0]) || bodyBytes[0] == 0x59)
                ) {
                    ingestIsoTpFrame(ecu, bodyBytes, WireFraming.ISO_TP_CAN11, pending, completed)
                    continue
                }
            }

            // 2. CAN 29-bit with 4 space-separated header bytes (e.g. `18 DA F1 10 04 41 0C ...` or J1939).
            if (tokens.size >= 5 &&
                tokens.take(4).all { hex2Regex.matches(it) } &&
                tokens.drop(4).all { hex2Regex.matches(it) } &&
                (
                    protocolFamily == ProtocolFamily.CAN_29BIT ||
                        (
                            protocolFamily != ProtocolFamily.LEGACY &&
                                protocolFamily != ProtocolFamily.CAN_11BIT &&
                                tokens[0].equals("18", ignoreCase = true) &&
                                (tokens[1].equals("DA", ignoreCase = true) || tokens[1].equals("DB", ignoreCase = true))
                            )
                    )
            ) {
                val ecu = tokens.take(4).joinToString("") { it.uppercase() }
                val frameBytes = tokens.drop(4).map { it.toInt(16) }
                ingestIsoTpFrame(ecu, frameBytes, WireFraming.ISO_TP_CAN29, pending, completed)
                continue
            }

            // 2b. Fused 8-char 29-bit CAN ID (e.g. `18DAF110 04 41 0C ...`).
            if (protocolFamily != ProtocolFamily.LEGACY &&
                tokens.size >= 2 &&
                hex8Regex.matches(tokens[0]) &&
                tokens.drop(1).all { hex2Regex.matches(it) }
            ) {
                val ecu = tokens[0].uppercase()
                val frameBytes = tokens.drop(1).map { it.toInt(16) }
                ingestIsoTpFrame(ecu, frameBytes, WireFraming.ISO_TP_CAN29, pending, completed)
                continue
            }

            val bareBytes = parseFlexibleHexBytes(trimmed) ?: continue

            // 3. Legacy J1850 / ISO 9141-2 / KWP2000 framing inside legacy or auto protocol family.
            if (protocolFamily == ProtocolFamily.LEGACY || protocolFamily == ProtocolFamily.UNKNOWN) {
                val b0 = bareBytes[0]
                val b1 = if (bareBytes.size > 1) bareBytes[1] else -1

                // 3a. Checksum-verified 3- or 4-byte legacy J1850 / ISO 9141-2 / KWP2000 header.
                if (bareBytes.size >= 5 &&
                    isLegacyHeader(bareBytes) &&
                    isValidLegacyChecksum(bareBytes)
                ) {
                    val ecu = bareBytes[2].toHex2()
                    val addressedKwp = b1 in 0xF0..0xF9 && (b0 and 0x80) != 0
                    val inlineLength = b0 and 0x3F
                    var payloadStart = if (addressedKwp && inlineLength == 0) 4 else 3
                    if (addressedKwp) {
                        val declared = if (inlineLength == 0) bareBytes[3] else inlineLength
                        if (declared == 0 || payloadStart + declared + 1 != bareBytes.size) {
                            // ISO 14230-2 allows format 0x80/0xC0 without a separate length byte (KB1 bit 0 = 1).
                            if (inlineLength == 0 && isObdOrKwpResponseSid(bareBytes[3])) {
                                payloadStart = 3
                            } else {
                                continue
                            }
                        }
                    }
                    val payload = bareBytes.subList(payloadStart, bareBytes.size - 1).toByteArrayFromInts()
                    completed += EcuMessage(ecuAddress = ecu, payload = payload, framing = WireFraming.LEGACY_HEADER)
                    continue
                }

                // 3b. Checksum-verified KWP2000 1-byte and 2-byte no-address headers.
                if (b0 in 0x01..0x3F &&
                    bareBytes.size == b0 + 2 &&
                    isValidLegacyChecksum(bareBytes) &&
                    isObdOrKwpResponseSid(bareBytes[1])
                ) {
                    val payload = bareBytes.subList(1, 1 + b0).toByteArrayFromInts()
                    completed += EcuMessage(ecuAddress = "KWP", payload = payload, framing = WireFraming.LEGACY_HEADER)
                    continue
                }
                if (b0 == 0x00 &&
                    bareBytes.size >= 5 &&
                    bareBytes[1] in 0x02..0xFF &&
                    bareBytes.size == bareBytes[1] + 3 &&
                    isValidLegacyChecksum(bareBytes) &&
                    isObdOrKwpResponseSid(bareBytes[2])
                ) {
                    val payload = bareBytes.subList(2, 2 + bareBytes[1]).toByteArrayFromInts()
                    completed += EcuMessage(ecuAddress = "KWP", payload = payload, framing = WireFraming.LEGACY_HEADER)
                    continue
                }

                // 3c. Clone ELM327 that omitted trailing checksum on KWP2000 3- or 4-byte headers.
                val kwpLen = b0 and 0x3F
                if (bareBytes.size >= 4 &&
                    (b0 and 0x80) != 0 &&
                    b1 in 0xF0..0xF9 &&
                    kwpLen >= 1 &&
                    bareBytes.size == 3 + kwpLen &&
                    isObdOrKwpResponseSid(bareBytes[3])
                ) {
                    val ecu = bareBytes[2].toHex2()
                    val payload = bareBytes.subList(3, 3 + kwpLen).toByteArrayFromInts()
                    completed += EcuMessage(ecuAddress = ecu, payload = payload, framing = WireFraming.LEGACY_HEADER)
                    continue
                }
                if (bareBytes.size >= 5 &&
                    (b0 == 0x80 || b0 == 0xC0) &&
                    b1 in 0xF0..0xF9 &&
                    bareBytes[3] >= 1 &&
                    bareBytes.size == 4 + bareBytes[3] &&
                    isObdOrKwpResponseSid(bareBytes[4])
                ) {
                    val ecu = bareBytes[2].toHex2()
                    val payload = bareBytes.subList(4, 4 + bareBytes[3]).toByteArrayFromInts()
                    completed += EcuMessage(ecuAddress = ecu, payload = payload, framing = WireFraming.LEGACY_HEADER)
                    continue
                }
                // Clone ELM327 that omitted trailing checksum on ISO 9141-2 / J1850 3-byte headers (max 7 data bytes).
                if (bareBytes.size in 4..10 &&
                    (b0 == 0x48 || b0 == 0x41) &&
                    b1 == 0x6B &&
                    isObdOrKwpResponseSid(bareBytes[3])
                ) {
                    val ecu = bareBytes[2].toHex2()
                    val payload = bareBytes.subList(3, bareBytes.size).toByteArrayFromInts()
                    completed += EcuMessage(ecuAddress = ecu, payload = payload, framing = WireFraming.LEGACY_HEADER)
                    continue
                }
            }

            // 4. Bare single-line response (when ATH0 or legacy headerless).
            if (bareBytes.isNotEmpty()) {
                completed += EcuMessage(
                    ecuAddress = "DEFAULT",
                    payload = bareBytes.toByteArrayFromInts(),
                    framing = WireFraming.BARE
                )
            }
        }

        if (headerlessBuffer.isNotEmpty()) {
            val declaredLength = headerlessPendingLen
            val expected = declaredLength?.coerceAtMost(headerlessBuffer.size) ?: headerlessBuffer.size
            completed += EcuMessage(
                ecuAddress = "DEFAULT",
                payload = headerlessBuffer.take(expected).toByteArrayFromInts(),
                framing = WireFraming.HEADERLESS_MULTIFRAME,
                sequenceError = headerlessSeqError || (declaredLength != null && declaredLength > headerlessBuffer.size)
            )
        }

        // Flush any headed colon-indexed multi-frame buffers accumulated per ECU.
        for (partial in headedIndexedPending.values) {
            if (partial.bytes.isNotEmpty()) {
                val declaredLength = partial.expectedLength
                val expected = declaredLength?.coerceAtMost(partial.bytes.size) ?: partial.bytes.size
                completed += EcuMessage(
                    ecuAddress = partial.ecuAddress,
                    payload = partial.bytes.take(expected).toByteArrayFromInts(),
                    framing = partial.framing,
                    sequenceError = partial.sequenceError || (declaredLength != null && declaredLength > partial.bytes.size)
                )
            }
        }

        // Flush any remaining partial ISO-TP transfers so partial/truncated frames are never lost silently.
        for (partial in pending.values) {
            if (partial.bytes.isNotEmpty()) {
                val truncated = partial.bytes.size < partial.expectedLength
                val slice = partial.bytes.take(partial.expectedLength.coerceAtMost(partial.bytes.size))
                completed += EcuMessage(
                    ecuAddress = partial.ecuAddress,
                    payload = slice.toByteArrayFromInts(),
                    framing = partial.framing,
                    sequenceError = partial.sequenceError || truncated
                )
            }
        }

        return orderPrimaryEcuFirst(completed)
    }

    fun parseCompleteMessages(
        lines: List<String>,
        protocolFamily: ProtocolFamily = ProtocolFamily.UNKNOWN
    ): List<EcuMessage> = parseAndReassemble(lines, protocolFamily).filterNot { it.sequenceError }

    fun extractNegativeResponse(
        messages: List<EcuMessage>,
        requestedService: Int
    ): ObdOutcome.NegativeResponse? {
        val targetSid = requestedService and 0xFF
        var pendingNrc: ObdOutcome.NegativeResponse? = null
        for (msg in messages) {
            if (msg.sequenceError) continue
            val p = msg.payload
            if (p.size >= 3 && (p[0].toInt() and 0xFF) == 0x7F && (p[1].toInt() and 0xFF) == targetSid) {
                val nrc = p[2].toInt() and 0xFF
                val outcome = ObdOutcome.NegativeResponse(
                    ecuAddress = msg.ecuAddress,
                    serviceId = targetSid,
                    nrc = nrc,
                    description = Iso14229NrcCatalog.describe(nrc)
                )
                if (nrc == 0x78) {
                    if (pendingNrc == null) pendingNrc = outcome
                } else {
                    return outcome
                }
            }
        }
        return pendingNrc
    }

    private fun ingestIsoTpFrame(
        ecu: String,
        frameBytes: List<Int>,
        framing: WireFraming,
        pending: MutableMap<String, PartialIsoTp>,
        completed: MutableList<EcuMessage>
    ) {
        if (frameBytes.isEmpty()) return
        val pci = frameBytes[0]
        val pciType = (pci ushr 4) and 0x0F

        when (pciType) {
            0 -> {
                // Single Frame: low nibble holds byte count (1..7).
                val len = pci and 0x0F
                if (len == 0 || 1 + len > frameBytes.size) return
                completed += EcuMessage(
                    ecuAddress = ecu,
                    payload = frameBytes.subList(1, 1 + len).toByteArrayFromInts(),
                    framing = framing
                )
            }
            1 -> {
                // First Frame: 12-bit length across low nibble of byte 0 and byte 1.
                if (frameBytes.size < 3) return
                val totalLen = ((pci and 0x0F) shl 8) or frameBytes[1]
                if (totalLen <= 0) return
                val initial = frameBytes.drop(2).toMutableList()
                if (initial.size >= totalLen) {
                    completed += EcuMessage(
                        ecuAddress = ecu,
                        payload = initial.take(totalLen).toByteArrayFromInts(),
                        framing = framing
                    )
                } else {
                    pending[ecu] = PartialIsoTp(
                        ecuAddress = ecu,
                        expectedLength = totalLen,
                        nextExpectedSeq = 1,
                        bytes = initial,
                        framing = framing
                    )
                }
            }
            2 -> {
                // Consecutive Frame: low nibble holds sequence index 0..F (starts at 1).
                val transfer = pending[ecu] ?: return
                val seq = pci and 0x0F
                if (seq != transfer.nextExpectedSeq) {
                    transfer.sequenceError = true
                }
                transfer.nextExpectedSeq = (seq + 1) and 0x0F
                transfer.bytes.addAll(frameBytes.drop(1))
                if (transfer.bytes.size >= transfer.expectedLength) {
                    pending.remove(ecu)
                    completed += EcuMessage(
                        ecuAddress = ecu,
                        payload = transfer.bytes.take(transfer.expectedLength).toByteArrayFromInts(),
                        framing = transfer.framing,
                        sequenceError = transfer.sequenceError
                    )
                }
            }
            else -> {
                if (frameBytes.size >= 2 && (isObdOrKwpResponseSid(frameBytes[0]) || frameBytes[0] == 0x59)) {
                    completed += EcuMessage(
                        ecuAddress = ecu,
                        payload = frameBytes.toByteArrayFromInts(),
                        framing = framing
                    )
                }
            }
        }
    }

    private fun isObdOrKwpResponseSid(byte: Int): Boolean =
        byte in 0x41..0x4A ||
            byte == 0x53 ||
            byte == 0x54 ||
            byte == 0x57 ||
            byte == 0x58 ||
            byte == 0x61 ||
            byte == 0x62 ||
            byte == 0x7E ||
            byte == 0x7F

    private fun isLegacyHeader(bytes: List<Int>): Boolean {
        val b0 = bytes[0]
        val b1 = bytes[1]
        // J1850 PWM (41 6B), J1850 VPW / ISO 9141-2 (48 6B),
        // ISO 14230-2 KWP2000 physical (80..BF F1) & functional (C0..FF F1) frames supporting 0..63 byte lengths,
        // alternate KWP2000 tester addresses (F0..F9) carrying a valid OBD/KWP response SID,
        // or ISO frames addressed to tester 0xF1 carrying an OBD response SID.
        val isObdResponsePayload = bytes[3] in 0x41..0x4A || bytes[3] == 0x7F
        val isAltKwpTester = b1 in 0xF0..0xF9 &&
            (b0 and 0x80) != 0 &&
            (
                isObdOrKwpResponseSid(bytes[3]) ||
                    ((b0 == 0x80 || b0 == 0xC0) && bytes.size >= 6 && bytes[3] > 0 && isObdOrKwpResponseSid(bytes[4]))
                )
        return (b0 == 0x41 && b1 == 0x6B) ||
            (b0 == 0x48 && b1 == 0x6B) ||
            ((b0 and 0x80) != 0 && b1 == 0xF1) ||
            isAltKwpTester ||
            (b1 == 0xF1 && b0 !in 0x41..0x4A && isObdResponsePayload)
    }

    private fun isValidLegacyChecksum(bytes: List<Int>): Boolean {
        if (bytes.size < 2) return false
        var sum = 0
        for (i in 0 until bytes.size - 1) {
            sum += bytes[i]
        }
        if ((sum and 0xFF) == bytes.last()) {
            return true
        }
        val b0 = bytes[0]
        val b1 = bytes[1]
        if ((b0 == 0x41 && b1 == 0x6B) || (b0 == 0x48 && b1 == 0x6B)) {
            return isValidJ1850Crc8(bytes)
        }
        return false
    }

    private fun isValidJ1850Crc8(bytes: List<Int>): Boolean {
        var crc = 0xFF
        for (i in 0 until bytes.size - 1) {
            crc = crc xor (bytes[i] and 0xFF)
            repeat(8) {
                crc = if ((crc and 0x80) != 0) {
                    ((crc shl 1) xor 0x1D) and 0xFF
                } else {
                    (crc shl 1) and 0xFF
                }
            }
        }
        return (crc xor 0xFF) == (bytes.last() and 0xFF)
    }

    private fun normalizeCanHeader(raw: String): Pair<String, WireFraming> {
        val upper = raw.uppercase()
        return when {
            upper.length == 4 && paddedCan11Regex.matches(upper) -> upper.substring(1) to WireFraming.ISO_TP_CAN11
            upper.length == 8 -> upper to WireFraming.ISO_TP_CAN29
            else -> upper to WireFraming.ISO_TP_CAN11
        }
    }

    private fun orderPrimaryEcuFirst(messages: List<EcuMessage>): List<EcuMessage> {
        if (messages.size <= 1) return messages
        return messages.sortedBy { msg ->
            when {
                msg.ecuAddress == "7E8" || msg.ecuAddress.endsWith("F110") || msg.ecuAddress == "10" -> 0
                msg.ecuAddress == "7E9" || msg.ecuAddress.endsWith("F118") || msg.ecuAddress == "18" -> 1
                else -> 2
            }
        }
    }

    private fun parseFlexibleHexBytes(text: String): List<Int>? {
        val compact = text.replace(" ", "")
        if (compact.isEmpty()) return null
        val tokens = text.split(Regex("\\s+")).filter { it.isNotEmpty() }
        return if (tokens.size > 1) {
            if (!tokens.all { hex2Regex.matches(it) }) null else tokens.map { it.toInt(16) }
        } else {
            parseCompactHexBytes(compact)
        }
    }

    private fun parseCompactHexBytes(compact: String): List<Int>? {
        if (compact.length < 2 || compact.length % 2 != 0 || !evenHexRegex.matches(compact)) {
            return null
        }
        val out = ArrayList<Int>(compact.length / 2)
        var i = 0
        while (i < compact.length) {
            out.add(compact.substring(i, i + 2).toInt(16))
            i += 2
        }
        return out
    }

    private fun List<Int>.toByteArrayFromInts(): ByteArray =
        ByteArray(size) { idx -> (this[idx] and 0xFF).toByte() }

    private fun Int.toHex2(): String =
        (this and 0xFF).toString(16).uppercase().padStart(2, '0')
}
