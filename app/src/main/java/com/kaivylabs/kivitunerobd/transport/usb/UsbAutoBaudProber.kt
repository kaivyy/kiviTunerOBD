package com.kaivylabs.kivitunerobd.transport.usb

/**
 * Pure-Kotlin USB-to-serial auto-baud prober using `ATI\r` instead of slow `ATZ`
 * and rejecting binary wrong-baud noise strictly.
 */
object UsbAutoBaudProber {

    val PROBE_BAUDS: List<Int> = listOf(38400, 115200, 500000, 9600, 57600, 230400, 4800)

    fun isValidAtiResponse(rawBytes: ByteArray): Boolean {
        if (rawBytes.isEmpty()) return false
        val sb = StringBuilder(rawBytes.size)
        for (raw in rawBytes) {
            val code = raw.toInt() and 0xFF
            if (code == 0x00) continue
            val isAllowedCtrl = code == '\r'.code || code == '\n'.code || code == '\t'.code
            val isPrintableAscii = code in 0x20..0x7E
            if (!isAllowedCtrl && !isPrintableAscii) {
                return false
            }
            sb.append(code.toChar())
        }
        val text = sb.toString().uppercase()
        if (!text.contains('>')) return false
        return text.contains("ELM") ||
            text.contains("STN") ||
            text.contains("OBD") ||
            text.contains("OK") ||
            text.contains("?")
    }

    suspend fun probeBaud(
        preferredBaud: Int?,
        configureBaud: suspend (Int) -> Unit,
        exchangeAti: suspend () -> ByteArray
    ): Int? {
        if (preferredBaud != null) {
            configureBaud(preferredBaud)
            return preferredBaud
        }
        for (baud in PROBE_BAUD_ORDER) {
            configureBaud(baud)
            val attempts = if (baud == 38400) 2 else 1
            repeat(attempts) {
                val reply = exchangeAti()
                if (isValidAtiResponse(reply)) {
                    return baud
                }
            }
        }
        return null
    }

    private val PROBE_BAUD_ORDER = PROBE_BAUDS
}
