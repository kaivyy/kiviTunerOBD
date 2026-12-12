package com.kaivylabs.kivitunerobd.transport.usb

enum class UsbChipFamily(val displayName: String) {
    FTDI("FTDI"),
    CP210X("Silicon Labs CP210x"),
    CH34X("Qinheng CH34x"),
    PL2303("Prolific PL2303"),
    CDC_ACM("CDC-ACM Serial")
}

data class UsbVidPid(
    val vendorId: Int,
    val productId: Int,
    val family: UsbChipFamily,
    val modelName: String
)

/**
 * Known USB-to-UART chipset VID/PID table and pure-Kotlin serial framing helpers
 * (baud divisor math, CDC line coding, and FTDI 2-byte modem status stripping).
 */
object UsbSerialChip {

    const val USB_CLASS_COMM = 2

    val knownChips: List<UsbVidPid> = listOf(
        // FTDI (used by OBDLink EX, ELM327 USB, FT232R)
        UsbVidPid(0x0403, 0x6001, UsbChipFamily.FTDI, "FT232R USB UART"),
        UsbVidPid(0x0403, 0x6010, UsbChipFamily.FTDI, "FT2232H Dual UART"),
        UsbVidPid(0x0403, 0x6011, UsbChipFamily.FTDI, "FT4232H Quad UART"),
        UsbVidPid(0x0403, 0x6014, UsbChipFamily.FTDI, "FT232H Single UART"),
        UsbVidPid(0x0403, 0x6015, UsbChipFamily.FTDI, "FT231X / OBDLink USB"),
        // Silicon Labs CP210x
        UsbVidPid(0x10C4, 0xEA60, UsbChipFamily.CP210X, "CP2102/CP2104 UART"),
        UsbVidPid(0x10C4, 0xEA70, UsbChipFamily.CP210X, "CP2105 Dual UART"),
        UsbVidPid(0x10C4, 0xEA71, UsbChipFamily.CP210X, "CP2108 Quad UART"),
        UsbVidPid(0x10C4, 0xEA80, UsbChipFamily.CP210X, "CP2110 HID-to-UART"),
        // Qinheng CH34x / CH9102
        UsbVidPid(0x1A86, 0x5523, UsbChipFamily.CH34X, "CH341 Serial"),
        UsbVidPid(0x1A86, 0x7523, UsbChipFamily.CH34X, "CH340 Serial"),
        UsbVidPid(0x1A86, 0x55D4, UsbChipFamily.CH34X, "CH9102 USB Serial"),
        // Prolific PL2303
        UsbVidPid(0x067B, 0x2303, UsbChipFamily.PL2303, "PL2303 Serial"),
        UsbVidPid(0x067B, 0x23A3, UsbChipFamily.PL2303, "PL2303G Serial"),
        // Common CDC-ACM & embedded microcontrollers
        UsbVidPid(0x2341, 0x0043, UsbChipFamily.CDC_ACM, "CDC Serial"),
        UsbVidPid(0x0483, 0x5740, UsbChipFamily.CDC_ACM, "STM32 Virtual COM"),
        UsbVidPid(0x16C0, 0x0483, UsbChipFamily.CDC_ACM, "Teensy USB Serial")
    )

    fun match(vendorId: Int, productId: Int, interfaceClass: Int? = null): UsbChipFamily? {
        knownChips.firstOrNull { it.vendorId == vendorId && it.productId == productId }?.let {
            return it.family
        }
        return when (vendorId) {
            0x0403 -> UsbChipFamily.FTDI
            0x10C4 -> UsbChipFamily.CP210X
            0x1A86 -> UsbChipFamily.CH34X
            0x067B -> UsbChipFamily.PL2303
            else -> if (interfaceClass == USB_CLASS_COMM) UsbChipFamily.CDC_ACM else null
        }
    }

    /** Computes 7-byte CDC-ACM SET_LINE_CODING payload: baud(LE32), 1 stop bit, no parity, 8 data bits. */
    fun cdcLineCodingBytes(baudRate: Int): ByteArray = byteArrayOf(
        (baudRate and 0xFF).toByte(),
        ((baudRate ushr 8) and 0xFF).toByte(),
        ((baudRate ushr 16) and 0xFF).toByte(),
        ((baudRate ushr 24) and 0xFF).toByte(),
        0x00, // 1 stop bit
        0x00, // No parity
        0x08  // 8 data bits
    )

    /** Computes FTDI FT232/FT231X `(value, index)` divisor registers for SET_BAUD_RATE (3 MHz base clock). */
    fun ftdiBaudDivisor(baudRate: Int): Pair<Int, Int> {
        val clamped = baudRate.coerceIn(300, 3_000_000)
        val fracCodes = intArrayOf(0, 3, 2, 4, 1, 5, 6, 7)
        val divisor8x = (24_000_000L / clamped).toInt().coerceAtLeast(1)
        val intPart = divisor8x ushr 3
        val fracCode = fracCodes[divisor8x and 0x07]
        val value = (intPart and 0x3FFF) or ((fracCode and 0x03) shl 14)
        val index = (fracCode ushr 2) and 0x01
        return value to index
    }

    internal fun ch34xBreakRegisterValue(registers: Int, enabled: Boolean): Int {
        val breakAndTxBits = 0x4001
        return if (enabled) registers and breakAndTxBits.inv() else registers or breakAndTxBits
    }

    /** Computes CH340/CH341 divisor `(reg1312Value, reg0f2cValue)` for vendor baud setup. */
    fun ch34xBaudDivisor(baudRate: Int): Pair<Int, Int> {
        val factorAndDiv = when (baudRate) {
            500_000 -> 0x03 to 244
            230_400 -> 0x03 to 230
            115_200 -> 0x03 to 204
            57_600 -> 0x03 to 152
            38_400 -> 0x02 to 217
            19_200 -> 0x02 to 178
            9_600 -> 0x02 to 100
            else -> {
                val base = 153_600L
                val factor = if (baudRate >= 57_600) 0x03 else 0x02
                val clock = if (factor == 0x03) 6_000_000L else 750_000L
                val div = (256L - (clock / baudRate.coerceAtLeast(300))).toInt().coerceIn(0, 255)
                factor to div.also { if (base == 0L) Unit }
            }
        }
        val (ps, div) = factorAndDiv
        val reg1312 = (div shl 8) or ps or 0x80
        return reg1312 to 0x0000
    }

    /**
     * FTDI chips prepend 2 modem-status bytes (`0x31 0x60` etc.) to every USB bulk packet.
     * Strips those 2 bytes from each packet boundary inside [length] read bytes.
     */
    fun stripFtdiModemStatus(packet: ByteArray, length: Int, maxPacketSize: Int = 64): ByteArray {
        if (length <= 2 || packet.isEmpty()) return ByteArray(0)
        val pktSize = maxPacketSize.coerceAtLeast(3)
        val totalLimit = minOf(length, packet.size)
        val out = ArrayList<Byte>(totalLimit)
        var offset = 0
        while (offset < totalLimit) {
            val pktEnd = minOf(offset + pktSize, totalLimit)
            val payloadStart = offset + 2
            if (payloadStart < pktEnd) {
                for (i in payloadStart until pktEnd) {
                    out += packet[i]
                }
            }
            offset = pktEnd
        }
        return out.toByteArray()
    }
}
