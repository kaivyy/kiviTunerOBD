package com.kaivylabs.kivitunerobd.diagnostic.elm327

/** Normalizes raw ELM327 responses into clean payload/status lines and classifies adapter errors. */
object ElmResponseNormalizer {

    private val noDataTokens = listOf("NO DATA", "NODATA")
    private val unreachableTokens = listOf("UNABLE TO CONNECT", "NABLETO")
    private val adapterErrorTokens = listOf(
        "CAN ERROR",
        "BUS BUSY",
        "BUS ERROR",
        "FB ERROR",
        "BUFFER FULL",
        "<DATA ERROR",
        "DATA ERROR",
        "RX ERROR",
        "STOPPED",
        "LV RESET",
        "ACT ALERT",
        "ERROR",
        "?"
    )

    private val hexTokenRegex = Regex("^[0-9A-Fa-f]{2,3}$")
    private val compactHexRegex = Regex("^[0-9A-Fa-f]{4,}$")
    private val indexedHexRegex = Regex("^(?:(?:[0-9A-Fa-f]{3}|0[0-7][0-9A-Fa-f]{2}|[0-9A-Fa-f]{8})\\s+)?[0-9A-Fa-f]:[0-9A-Fa-f\\s]{2,}$")
    private val voltageRegex = Regex("([0-9]+(?:\\.[0-9]+)?)\\s*[Vv]?")

    fun normalizeLines(raw: String, sentCommand: String? = null): List<String> {
        val cleanedCommand = sentCommand?.replace(" ", "")?.uppercase()
        return raw
            .replace("\u0000", "")
            .replace(">", "")
            .split('\r', '\n')
            .asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .filterNot { line ->
                val upper = line.uppercase()
                upper.startsWith("SEARCHING") ||
                    (upper.startsWith("BUS INIT") && upper.endsWith("OK")) ||
                    upper == "BUS INIT..." ||
                    line.startsWith("+")
            }
            .filterNot { line ->
                cleanedCommand != null &&
                    line.replace(" ", "").equals(cleanedCommand, ignoreCase = true)
            }
            .toList()
    }

    fun classifyAdapterError(lines: List<String>, raw: String): ObdOutcome<Nothing>? {
        var sawNoData = false
        for (line in lines) {
            val upper = line.uppercase()
            if (noDataTokens.any { upper == it || upper.startsWith(it) }) {
                sawNoData = true
                continue
            }
            if (unreachableTokens.any { upper.contains(it) }) {
                return ObdOutcome.VehicleUnreachable(raw)
            }
            if (upper.startsWith("BUS INIT") && upper.contains("ERR")) {
                return ObdOutcome.AdapterError("BUS INIT ERROR", raw)
            }
            val matchedError = adapterErrorTokens.firstOrNull { token ->
                upper == token || upper.startsWith("$token:") || upper.startsWith("$token ") ||
                    (token == "ERROR" && upper.contains("ERROR"))
            }
            if (matchedError != null) {
                return ObdOutcome.AdapterError(matchedError, raw)
            }
        }
        return if (sawNoData && !hasVehicleHexData(lines)) {
            ObdOutcome.NoData(raw)
        } else {
            null
        }
    }

    fun hasVehicleHexData(lines: List<String>): Boolean =
        lines.any { rawLine ->
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) return@any false
            if (indexedHexRegex.matches(trimmed)) return@any true
            val tokens = trimmed.split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (tokens.count { hexTokenRegex.matches(it) } >= 2) return@any true
            tokens.size == 1 &&
                compactHexRegex.matches(tokens[0]) &&
                (tokens[0].length % 2 == 0 || tokens[0].length >= 7)
        }

    fun parseVoltage(raw: String): Double? {
        val lines = normalizeLines(raw, "ATRV")
        for (line in lines) {
            val match = voltageRegex.find(line) ?: continue
            val value = match.groupValues[1].toDoubleOrNull()
            if (value != null && value in 0.0..40.0) {
                return value
            }
        }
        return null
    }
}
