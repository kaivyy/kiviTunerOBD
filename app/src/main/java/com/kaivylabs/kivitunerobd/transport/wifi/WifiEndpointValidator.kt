package com.kaivylabs.kivitunerobd.transport.wifi

data class WifiEndpointPreset(
    val label: String,
    val host: String,
    val port: Int
)

/**
 * Validates user-supplied Wi-Fi ELM327 TCP host/port inputs and provides common adapter defaults.
 */
object WifiEndpointValidator {

    val presets: List<WifiEndpointPreset> = listOf(
        WifiEndpointPreset("Standard (192.168.0.10:35000)", "192.168.0.10", 35000),
        WifiEndpointPreset("Alternate AP (192.168.4.1:35000)", "192.168.4.1", 35000)
    )

    fun validate(rawHost: String, rawPort: String): Result<Pair<String, Int>> {
        val cleanedHost = rawHost.trim()
            .removePrefix("http://")
            .removePrefix("https://")
            .substringBefore('/')
        if (cleanedHost.isEmpty() || cleanedHost.length > 253) {
            return Result.failure(IllegalArgumentException("Enter a valid adapter IP address or hostname."))
        }
        if (cleanedHost.any { it.isWhitespace() || it == '\r' || it == '\n' }) {
            return Result.failure(IllegalArgumentException("Host cannot contain spaces or control characters."))
        }
        val port = rawPort.trim().toIntOrNull()
        if (port == null || port !in 1..65535) {
            return Result.failure(IllegalArgumentException("TCP port must be between 1 and 65535."))
        }
        return Result.success(cleanedHost to port)
    }
}
