package com.kaivylabs.kivitunerobd.diagnostic.protocol

import com.kaivylabs.kivitunerobd.diagnostic.pid.PidCategory
import com.kaivylabs.kivitunerobd.diagnostic.pid.PidDefinition
import com.kaivylabs.kivitunerobd.diagnostic.pid.UnitKind
import java.io.StringReader
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.abs
import org.w3c.dom.Element
import org.xml.sax.InputSource
import org.xml.sax.SAXException

data class CustomSignalDef(
    val pidId: Int,
    val name: String,
    val shortName: String,
    val unitLabel: String,
    val unitKind: UnitKind,
    val bitOffset: Int,
    val bitLength: Int,
    val littleEndian: Boolean,
    val signed: Boolean,
    val mul: Double,
    val div: Double,
    val add: Double,
    val minValue: Double,
    val maxValue: Double
)

data class CustomSignalCommand(
    val commandHex: String,
    val headerHex: String?,
    val signals: List<CustomSignalDef>
)

data class ObdbProfile(
    val name: String,
    val commands: List<CustomSignalCommand>,
    val pidDefinitions: List<PidDefinition>
)

data class AdxSignalDef(
    val pidId: Int,
    val name: String,
    val shortName: String,
    val byteOffset: Int,
    val byteSize: Int,
    val signed: Boolean,
    val scale: Double,
    val offset: Double,
    val minValue: Double,
    val maxValue: Double,
    val unitLabel: String,
    val unitKind: UnitKind
)

data class AdxProfile(
    val title: String,
    val baudRate: Int,
    val ecmAddress: Int,
    val requestBytes: ByteArray,
    val payloadOffset: Int,
    val expectedFrameLength: Int,
    val signals: List<AdxSignalDef>,
    val pidDefinitions: List<PidDefinition>
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is AdxProfile) return false
        return title == other.title &&
            baudRate == other.baudRate &&
            ecmAddress == other.ecmAddress &&
            requestBytes.contentEquals(other.requestBytes) &&
            payloadOffset == other.payloadOffset &&
            expectedFrameLength == other.expectedFrameLength &&
            signals == other.signals &&
            pidDefinitions == other.pidDefinitions
    }

    override fun hashCode(): Int {
        var result = title.hashCode()
        result = 31 * result + baudRate
        result = 31 * result + ecmAddress
        result = 31 * result + requestBytes.contentHashCode()
        result = 31 * result + payloadOffset
        result = 31 * result + expectedFrameLength
        result = 31 * result + signals.hashCode()
        result = 31 * result + pidDefinitions.hashCode()
        return result
    }
}

/** Extracts bit-packed values from big- or little-endian vehicle byte payloads. */
object BitSignalExtractor {
    fun extractValue(
        bytes: ByteArray,
        bitOffset: Int,
        bitLength: Int,
        littleEndian: Boolean = false,
        signed: Boolean = false,
        mul: Double = 1.0,
        div: Double = 1.0,
        add: Double = 0.0
    ): Double? {
        if (bitLength <= 0 || bitLength > 32 || bitOffset < 0) return null
        val totalBits = bytes.size * 8
        if (bitOffset > totalBits - bitLength) return null

        var raw = 0L
        if (littleEndian && bitLength % 8 == 0 && bitOffset % 8 == 0) {
            val byteStart = bitOffset / 8
            val count = bitLength / 8
            for (i in 0 until count) {
                raw = raw or ((bytes[byteStart + i].toLong() and 0xFFL) shl (8 * i))
            }
        } else {
            for (i in 0 until bitLength) {
                val absBit = bitOffset + i
                val byteIdx = absBit / 8
                val bitInByte = 7 - (absBit % 8)
                val bit = (bytes[byteIdx].toInt() ushr bitInByte) and 1
                raw = (raw shl 1) or bit.toLong()
            }
        }

        val finalRaw = if (signed && bitLength < 64) {
            val signMask = 1L shl (bitLength - 1)
            if ((raw and signMask) != 0L) raw - (1L shl bitLength) else raw
        } else {
            raw
        }

        val safeDiv = if (div == 0.0) 1.0 else div
        return finalRaw.toDouble() * mul / safeDiv + add
    }
}

/** Minimal zero-dependency JSON parser for OBDb signalsets/v3 across Android & JVM unit tests. */
internal class MinimalJsonReader(private val input: String) {
    private var pos = 0
    private var depth = 0

    fun parseRoot(): Any? {
        skipWhitespace()
        val value = parseValue()
        skipWhitespace()
        if (pos != input.length) {
            throw IllegalArgumentException("Unexpected trailing JSON content at $pos")
        }
        return value
    }

    private fun parseValue(): Any? {
        skipWhitespace()
        if (pos >= input.length) throw IllegalArgumentException("Unexpected end of JSON")
        return when (val ch = input[pos]) {
            '{' -> parseObject()
            '[' -> parseArray()
            '"' -> parseString()
            't' -> parseLiteral("true", true)
            'f' -> parseLiteral("false", false)
            'n' -> parseLiteral("null", null)
            '-', in '0'..'9' -> parseNumber()
            else -> throw IllegalArgumentException("Unexpected character '$ch' at $pos")
        }
    }

    private fun parseObject(): Map<String, Any?> {
        if (++depth > MAX_DEPTH) throw IllegalArgumentException("JSON nesting exceeds $MAX_DEPTH levels")
        expect('{')
        try {
            val map = linkedMapOf<String, Any?>()
            skipWhitespace()
            if (peek() == '}') {
                pos++
                return map
            }
            while (true) {
                skipWhitespace()
                val key = parseString()
                skipWhitespace()
                expect(':')
                val value = parseValue()
                map[key] = value
                skipWhitespace()
                when (peek()) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return map
                    }
                    else -> throw IllegalArgumentException("Expected ',' or '}' at $pos")
                }
            }
        } finally {
            depth--
        }
    }

    private fun parseArray(): List<Any?> {
        if (++depth > MAX_DEPTH) throw IllegalArgumentException("JSON nesting exceeds $MAX_DEPTH levels")
        expect('[')
        try {
            val list = mutableListOf<Any?>()
            skipWhitespace()
            if (peek() == ']') {
                pos++
                return list
            }
            while (true) {
                list += parseValue()
                skipWhitespace()
                when (peek()) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return list
                    }
                    else -> throw IllegalArgumentException("Expected ',' or ']' at $pos")
                }
            }
        } finally {
            depth--
        }
    }

    private fun parseString(): String {
        expect('"')
        val sb = StringBuilder()
        while (pos < input.length) {
            val ch = input[pos++]
            when (ch) {
                '"' -> return sb.toString()
                '\\' -> {
                    if (pos >= input.length) throw IllegalArgumentException("Unterminated escape")
                    when (val esc = input[pos++]) {
                        '"', '\\', '/' -> sb.append(esc)
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            if (pos + 4 > input.length) throw IllegalArgumentException("Invalid unicode escape")
                            val code = input.substring(pos, pos + 4).toInt(16)
                            sb.append(code.toChar())
                            pos += 4
                        }
                        else -> sb.append(esc)
                    }
                }
                else -> sb.append(ch)
            }
        }
        throw IllegalArgumentException("Unterminated string")
    }

    private fun parseNumber(): Double {
        val start = pos
        if (input[pos] == '-') pos++
        while (pos < input.length && (input[pos].isDigit() || input[pos] in setOf('.', 'e', 'E', '+', '-'))) {
            if ((input[pos] == '+' || input[pos] == '-') && input[pos - 1] != 'e' && input[pos - 1] != 'E') {
                break
            }
            pos++
        }
        return input.substring(start, pos).toDouble()
    }

    private fun parseLiteral(literal: String, result: Any?): Any? {
        if (!input.startsWith(literal, pos)) {
            throw IllegalArgumentException("Expected '$literal' at $pos")
        }
        pos += literal.length
        return result
    }

    private fun skipWhitespace() {
        while (pos < input.length && input[pos].isWhitespace()) {
            pos++
        }
    }

    private fun peek(): Char = if (pos < input.length) input[pos] else '\u0000'

    private fun expect(expected: Char) {
        if (pos >= input.length || input[pos] != expected) {
            throw IllegalArgumentException("Expected '$expected' at $pos")
        }
        pos++
    }

    private companion object {
        const val MAX_DEPTH = 64
    }
}

object ObdbSignalSetParser {
    const val MAX_INPUT_BYTES = 512 * 1024
    const val MAX_SIGNALS = 64
    private const val MAX_SIGNAL_BITS = 65_536 * 8
    private val strictHex = Regex("^[0-9A-F]+$")

    fun isReadOnlyCommand(commandHex: String): Boolean {
        if (commandHex.length !in 2..6 || !strictHex.matches(commandHex)) return false
        return when (commandHex.take(2)) {
            "01", "05", "09", "21" -> commandHex.length == 4
            "02", "22" -> commandHex.length == 6
            "03", "07", "0A", "13" -> commandHex.length == 2
            "06" -> commandHex.length == 2 || commandHex.length == 4
            else -> false
        }
    }

    @Suppress("UNCHECKED_CAST")
    fun parse(rawJson: String, fallbackName: String = "Imported OBDb"): Result<ObdbProfile> {
        if (rawJson.length > MAX_INPUT_BYTES) {
            return Result.failure(IllegalArgumentException("OBDb JSON exceeds 512 KB limit."))
        }
        return runCatching {
            val root = MinimalJsonReader(rawJson).parseRoot() as? Map<String, Any?>
                ?: error("OBDb root must be a JSON object.")
            val commandsRaw = root["commands"] as? List<*> ?: error("OBDb JSON missing 'commands' array.")

            var nextPid = 0x4000
            var totalSignals = 0
            val commands = mutableListOf<CustomSignalCommand>()
            val defs = mutableListOf<PidDefinition>()

            for (item in commandsRaw) {
                if (totalSignals >= MAX_SIGNALS) break
                val cmdObj = item as? Map<String, Any?> ?: continue
                val cmdHex = resolveCommandHex(cmdObj["cmd"]) ?: error("Invalid OBDb diagnostic request format.")
                require(isReadOnlyCommand(cmdHex)) { "OBDb definitions may contain only supported read requests." }
                val headerHex = (cmdObj["hdr"] as? String)?.let { raw ->
                    val cleaned = normalizeHex(raw) ?: error("Invalid OBDb request header.")
                    val address = cleaned.toIntOrNull(16) ?: error("Invalid OBDb request header.")
                    require(
                        (cleaned.length == 3 && address <= 0x7FF) || cleaned.length == 6 ||
                            (cleaned.length == 8 && address <= 0x1FFFFFFF)
                    ) { "Invalid OBDb request header." }
                    cleaned
                }

                val sigsRaw = cmdObj["signals"] as? List<*> ?: continue
                val parsedSignals = mutableListOf<CustomSignalDef>()
                for (sigEntry in sigsRaw) {
                    if (totalSignals >= MAX_SIGNALS) break
                    val sig = sigEntry as? Map<String, Any?> ?: continue
                    val fmt = sig["fmt"] as? Map<String, Any?> ?: continue
                    val rawName = (sig["name"] as? String)?.trim()
                        ?: (sig["id"] as? String)?.trim()
                        ?: continue
                    val bitOffset = ((fmt["bix"] as? Number) ?: (fmt["bit"] as? Number))?.toInt() ?: 0
                    val bitLength = (fmt["len"] as? Number)?.toInt() ?: 8
                    require(bitLength in 1..32 && bitOffset in 0..(MAX_SIGNAL_BITS - bitLength)) {
                        "OBDb signal offset or length is out of range."
                    }
                    val mul = (fmt["mul"] as? Number)?.toDouble() ?: 1.0
                    val div = (fmt["div"] as? Number)?.toDouble()?.takeIf { it != 0.0 } ?: 1.0
                    val add = (fmt["add"] as? Number)?.toDouble() ?: 0.0
                    val minVal = (fmt["min"] as? Number)?.toDouble() ?: 0.0
                    val maxVal = (fmt["max"] as? Number)?.toDouble() ?: 100.0
                    val signed = (fmt["sign"] as? Boolean) ?: false
                    val littleEndian = (fmt["endian"] as? String)?.equals("little", ignoreCase = true) == true
                    val unitRaw = (fmt["unit"] as? String)?.trim().orEmpty()
                    val unitKind = mapUnitKind(unitRaw)
                    val pidId = nextPid++
                    val shortName = makeShortName(sig["id"] as? String, rawName)

                    val signalDef = CustomSignalDef(
                        pidId = pidId,
                        name = rawName,
                        shortName = shortName,
                        unitLabel = unitRaw,
                        unitKind = unitKind,
                        bitOffset = bitOffset,
                        bitLength = bitLength,
                        littleEndian = littleEndian,
                        signed = signed,
                        mul = mul,
                        div = div,
                        add = add,
                        minValue = minVal,
                        maxValue = maxVal
                    )
                    parsedSignals += signalDef
                    defs += PidDefinition(
                        pid = pidId,
                        name = rawName,
                        shortName = shortName,
                        category = if (unitKind in setOf(UnitKind.VOLTAGE, UnitKind.CURRENT_A, UnitKind.POWER_KW) ||
                            rawName.contains("SOC", ignoreCase = true) ||
                            rawName.contains("Battery", ignoreCase = true)
                        ) PidCategory.EV_BATTERY else PidCategory.OEM_ENHANCED,
                        unitKind = unitKind,
                        expectedDataBytes = 2,
                        decimals = if (mul < 1.0 || div > 1.0) 1 else 0,
                        minValue = minVal,
                        maxValue = maxVal,
                        customUnitLabel = unitRaw.takeIf { it.isNotEmpty() && unitKind == UnitKind.NONE },
                        decode = { 0.0 }
                    )
                    totalSignals++
                }
                if (parsedSignals.isNotEmpty()) {
                    commands += CustomSignalCommand(
                        commandHex = cmdHex,
                        headerHex = headerHex,
                        signals = parsedSignals
                    )
                }
            }
            if (commands.isEmpty()) error("No valid OBDb commands/signals found.")
            ObdbProfile(name = fallbackName, commands = commands, pidDefinitions = defs)
        }
    }

    private fun resolveCommandHex(rawCmd: Any?): String? {
        return when (rawCmd) {
            is String -> normalizeHex(rawCmd)
            is Map<*, *> -> {
                val fields = rawCmd.entries.map { (key, value) ->
                    val name = (key as? String)?.trim()?.lowercase() ?: return null
                    val part = value as? String ?: return null
                    val hex = if (part.isBlank()) "" else normalizeHex(part) ?: return null
                    name to if (hex.length % 2 == 1) "0$hex" else hex
                }
                val single = fields.singleOrNull()
                if (single != null && single.first.length == 2) {
                    val service = normalizeHex(single.first)
                    if (service != null) return service + single.second
                }
                val serviceFields = fields.filter { it.first in setOf("sid", "mode", "service") }
                val service = serviceFields.singleOrNull()?.second?.takeIf { it.length == 2 } ?: return null
                val parameters = fields.filter { it.first in setOf("pid", "did", "id", "sub", "param") }
                if (parameters.size + 1 != fields.size) return null
                service + parameters.joinToString("") { it.second }
            }
            else -> null
        }
    }

    private fun normalizeHex(input: String): String? = input.trim().uppercase().removePrefix("0X")
        .filterNot { it == ' ' || it == '\t' }
        .takeIf { strictHex.matches(it) }
}

object AdxDefinitionParser {
    const val MAX_INPUT_BYTES = 512 * 1024
    const val MAX_SIGNALS = 64

    fun parse(rawXml: String, fallbackName: String = "Imported ADX"): Result<AdxProfile> {
        if (rawXml.length > MAX_INPUT_BYTES) {
            return Result.failure(IllegalArgumentException("ADX XML exceeds 512 KB limit."))
        }
        return runCatching {
            require(!rawXml.contains("<!DOCTYPE", ignoreCase = true)) { "ADX XML must not contain a document type." }
            val factory = DocumentBuilderFactory.newInstance()
            runCatching { factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
            runCatching { factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { factory.setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            factory.isExpandEntityReferences = false

            val builder = factory.newDocumentBuilder()
            builder.setEntityResolver { _, _ -> throw SAXException("External entities are not supported in ADX XML.") }
            val doc = builder.parse(InputSource(StringReader(rawXml)))
            val root = doc.documentElement

            val title = firstChildText(root, "title")
                ?: firstDescendantText(doc, "title")
                ?: fallbackName
            val baudRate = firstDescendantText(doc, "baud")?.toIntOrNull()?.coerceIn(160, 115200) ?: 8192

            var requestBytes = GmAldlProtocol.buildMode1Request()
            val sendCmds = doc.getElementsByTagName("ADXSENDCOMMAND")
            for (i in 0 until sendCmds.length) {
                val el = sendCmds.item(i) as? Element ?: continue
                val hexText = firstChildText(el, "packetdata") ?: continue
                val parsed = hexText.trim().split(Regex("[\\s,]+"))
                    .map { token ->
                        token.removePrefix("0x").removePrefix("0X").toIntOrNull(16)?.takeIf { it in 0..0xFF }
                            ?: error("Invalid byte in ADX request packet.")
                    }.map { it.toByte() }.toByteArray()
                require(isReadOnlyRequest(parsed)) { "ADX definitions may contain only valid ALDL Mode 1 read packets." }
                if (i == 0) requestBytes = parsed
            }

            var payloadOffset = 3
            var expectedFrameLength = 64
            val packets = doc.getElementsByTagName("ADXCSPACKET")
            if (packets.length > 0) {
                val pEl = packets.item(0) as? Element
                if (pEl != null) {
                    payloadOffset = firstChildText(pEl, "payloadoffset")?.toIntOrNull()?.coerceIn(0, 16) ?: 3
                    expectedFrameLength = firstChildText(pEl, "length")?.toIntOrNull()?.coerceIn(8, 256) ?: 64
                }
            }

            val signals = mutableListOf<AdxSignalDef>()
            val defs = mutableListOf<PidDefinition>()
            val valueNodes = doc.getElementsByTagName("ADXVALUE")
            var nextPid = 0x5000
            for (i in 0 until valueNodes.length) {
                if (signals.size >= MAX_SIGNALS) break
                val el = valueNodes.item(i) as? Element ?: continue
                val name = firstChildText(el, "title")
                    ?: el.getAttribute("id").takeIf { it.isNotBlank() }
                    ?: "ADX Ch ${i + 1}"
                val offset = (firstChildText(el, "packetoffset") ?: firstChildText(el, "offset"))
                    ?.let { parseIntFlexible(it) } ?: continue
                val sizeBits = firstChildText(el, "sizeinbits")?.toIntOrNull()
                    ?: (firstChildText(el, "datasize")?.toIntOrNull()?.times(8))
                    ?: 8
                val byteSize = if (sizeBits > 8) 2 else 1
                require(offset in 0..(expectedFrameLength - payloadOffset - byteSize - 1)) {
                    "ADX signal offset is outside the packet data."
                }
                val signed = firstChildText(el, "signed")?.equals("true", ignoreCase = true) == true ||
                    firstChildText(el, "outputtype")?.equals("3", ignoreCase = true) == true
                val unit = (firstChildText(el, "units") ?: firstChildText(el, "unit")).orEmpty().trim()
                val eq = firstChildText(el, "equation").orEmpty()
                val (scale, addOffset) = parseEquationScaleOffset(eq)
                val minVal = firstChildText(el, "rangelow")?.toDoubleOrNull() ?: 0.0
                val maxVal = firstChildText(el, "rangehigh")?.toDoubleOrNull() ?: 100.0
                val unitKind = mapUnitKind(unit)
                val pidId = nextPid++
                val shortName = makeShortName(el.getAttribute("id"), name)

                signals += AdxSignalDef(
                    pidId = pidId,
                    name = name,
                    shortName = shortName,
                    byteOffset = offset,
                    byteSize = byteSize,
                    signed = signed,
                    scale = scale,
                    offset = addOffset,
                    minValue = minVal,
                    maxValue = maxVal,
                    unitLabel = unit,
                    unitKind = unitKind
                )
                defs += PidDefinition(
                    pid = pidId,
                    name = name,
                    shortName = shortName,
                    category = PidCategory.OEM_ENHANCED,
                    unitKind = unitKind,
                    expectedDataBytes = byteSize,
                    decimals = if (scale < 1.0) 2 else 0,
                    minValue = minVal,
                    maxValue = maxVal,
                    customUnitLabel = unit.takeIf { it.isNotEmpty() && unitKind == UnitKind.NONE },
                    decode = { 0.0 }
                )
            }

            if (signals.isEmpty()) error("No valid <ADXVALUE> definitions found in ADX file.")
            AdxProfile(
                title = title,
                baudRate = baudRate,
                ecmAddress = requestBytes[0].toInt() and 0xFF,
                requestBytes = requestBytes,
                payloadOffset = payloadOffset,
                expectedFrameLength = expectedFrameLength,
                signals = signals,
                pidDefinitions = defs
            )
        }
    }

    fun isReadOnlyRequest(packet: ByteArray): Boolean = packet.size == 5 &&
        packet[1] == 0x57.toByte() && packet[2] == 0x01.toByte() && GmAldlProtocol.verifyChecksum(packet)

    internal fun parseEquationScaleOffset(equation: String): Pair<Double, Double> {
        val cleaned = equation.uppercase().replace(" ", "")
        if (cleaned.isEmpty() || cleaned == "X") return 1.0 to 0.0
        if (cleaned.length > 128) return 1.0 to 0.0

        val y0 = evalLinearEquation(cleaned, 0.0) ?: return 1.0 to 0.0
        val y1 = evalLinearEquation(cleaned, 1.0) ?: return 1.0 to 0.0
        val y2 = evalLinearEquation(cleaned, 2.0) ?: return 1.0 to 0.0
        if (!y0.isFinite() || !y1.isFinite() || !y2.isFinite()) return 1.0 to 0.0

        val d1 = y1 - y0
        val d2 = y2 - y1
        return if (abs(d2 - d1) <= 1e-3) d1 to y0 else 1.0 to 0.0
    }

    private fun evalLinearEquation(expr: String, xVal: Double): Double? =
        LinearEquationEval(expr, xVal).eval()

    private class LinearEquationEval(
        private val expr: String,
        private val xVal: Double
    ) {
        private var idx = 0

        fun eval(): Double? {
            val result = parseExpr(0) ?: return null
            return if (idx == expr.length) result else null
        }

        private fun parseExpr(depth: Int): Double? {
            if (depth > 16) return null
            var left = parseTerm(depth + 1) ?: return null
            while (idx < expr.length && (expr[idx] == '+' || expr[idx] == '-')) {
                val op = expr[idx++]
                val right = parseTerm(depth + 1) ?: return null
                left = if (op == '+') left + right else left - right
            }
            return left
        }

        private fun parseTerm(depth: Int): Double? {
            if (depth > 16) return null
            var left = parseFactor(depth + 1) ?: return null
            while (idx < expr.length && (expr[idx] == '*' || expr[idx] == '/')) {
                val op = expr[idx++]
                val right = parseFactor(depth + 1) ?: return null
                if (op == '*') {
                    left *= right
                } else {
                    if (abs(right) < 1e-12) return null
                    left /= right
                }
            }
            return left
        }

        private fun parseFactor(depth: Int): Double? {
            if (depth > 16 || idx >= expr.length) return null
            return when (expr[idx]) {
                '+' -> {
                    idx++
                    parseFactor(depth + 1)
                }
                '-' -> {
                    idx++
                    parseFactor(depth + 1)?.let { -it }
                }
                '(' -> {
                    idx++
                    val inside = parseExpr(depth + 1) ?: return null
                    if (idx >= expr.length || expr[idx] != ')') return null
                    idx++
                    inside
                }
                'X' -> {
                    idx++
                    xVal
                }
                in '0'..'9', '.' -> {
                    val start = idx
                    var dotSeen = false
                    while (idx < expr.length && (expr[idx] in '0'..'9' || (expr[idx] == '.' && !dotSeen))) {
                        if (expr[idx] == '.') dotSeen = true
                        idx++
                    }
                    expr.substring(start, idx).toDoubleOrNull()
                }
                else -> null
            }
        }
    }

    private fun parseIntFlexible(raw: String): Int? {
        val trimmed = raw.trim()
        return if (trimmed.startsWith("0x", ignoreCase = true)) {
            trimmed.substring(2).toIntOrNull(16)
        } else {
            trimmed.toIntOrNull()
        }
    }

    private fun firstChildText(parent: Element, tag: String): String? {
        val list = parent.getElementsByTagName(tag)
        if (list.length == 0) return null
        return list.item(0).textContent?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun firstDescendantText(doc: org.w3c.dom.Document, tag: String): String? {
        val list = doc.getElementsByTagName(tag)
        if (list.length == 0) return null
        return list.item(0).textContent?.trim()?.takeIf { it.isNotEmpty() }
    }
}

private fun mapUnitKind(raw: String): UnitKind = when (raw.lowercase()) {
    "rpm" -> UnitKind.RPM
    "km/h", "kmh", "kph" -> UnitKind.SPEED_KMH
    "°c", "c", "degc", "celsius" -> UnitKind.TEMP_C
    "kpa" -> UnitKind.PRESSURE_KPA
    "pa" -> UnitKind.PRESSURE_PA
    "%", "percent" -> UnitKind.PERCENT
    "v", "volts", "volt" -> UnitKind.VOLTAGE
    "a", "amp", "amps" -> UnitKind.CURRENT_A
    "ma" -> UnitKind.CURRENT_MA
    "kw" -> UnitKind.POWER_KW
    "g/s" -> UnitKind.MAF_GS
    "deg" -> UnitKind.TIMING_DEG
    "ms" -> UnitKind.MILLISECONDS
    "steps" -> UnitKind.STEPS
    "km" -> UnitKind.DISTANCE_KM
    else -> UnitKind.NONE
}

private fun makeShortName(id: String?, fullName: String): String {
    val candidate = (id?.takeIf { it.isNotBlank() } ?: fullName)
        .uppercase()
        .replace(Regex("[^A-Z0-9 _-]"), "")
        .trim()
    return candidate.take(10).ifEmpty { "SIG" }
}
