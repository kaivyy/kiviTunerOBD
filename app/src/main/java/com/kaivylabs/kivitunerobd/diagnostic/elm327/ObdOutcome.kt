package com.kaivylabs.kivitunerobd.diagnostic.elm327

/** Typed diagnostic outcome separating transport drops, adapter errors, UDS NRCs, and parse errors. */
sealed interface ObdOutcome<out T> {
    data class Success<out T>(val value: T) : ObdOutcome<T>
    data class NoData(val rawResponse: String) : ObdOutcome<Nothing>
    data class VehicleUnreachable(val rawResponse: String) : ObdOutcome<Nothing>
    data class AdapterError(val token: String, val rawResponse: String) : ObdOutcome<Nothing>
    data class NegativeResponse(
        val ecuAddress: String,
        val serviceId: Int,
        val nrc: Int,
        val description: String
    ) : ObdOutcome<Nothing>
    data class ParseFailure(val reason: String, val rawResponse: String) : ObdOutcome<Nothing>
    data class TransportFailure(val reason: String, val cause: Throwable? = null) : ObdOutcome<Nothing>
    data class Timeout(val command: String, val timeoutMs: Long, val resynced: Boolean) : ObdOutcome<Nothing>
}

object Iso14229NrcCatalog {
    private val descriptions = mapOf(
        0x10 to "General reject",
        0x11 to "Service not supported by ECU",
        0x12 to "Sub-function not supported",
        0x13 to "Incorrect message length or invalid format",
        0x14 to "Response too long",
        0x21 to "ECU busy, repeat request",
        0x22 to "Conditions not correct (check ignition ON / engine OFF)",
        0x24 to "Request sequence error",
        0x25 to "No response from subnet component",
        0x26 to "Failure prevents execution of requested action",
        0x31 to "Request out of range",
        0x33 to "Security access denied",
        0x35 to "Invalid security key",
        0x36 to "Exceeded number of security access attempts",
        0x37 to "Required time delay not expired",
        0x70 to "Upload/download not accepted",
        0x71 to "Transfer data suspended",
        0x72 to "General programming failure",
        0x73 to "Wrong block sequence counter",
        0x78 to "Response pending",
        0x7E to "Sub-function not supported in active session",
        0x7F to "Service not supported in active session"
    )

    fun describe(nrc: Int): String =
        descriptions[nrc and 0xFF] ?: "Negative response code 0x${(nrc and 0xFF).toString(16).uppercase().padStart(2, '0')}"
}
