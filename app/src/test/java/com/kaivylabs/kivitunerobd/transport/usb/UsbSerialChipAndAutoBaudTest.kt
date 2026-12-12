package com.kaivylabs.kivitunerobd.transport.usb

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UsbSerialChipAndAutoBaudTest {

    @Test
    fun `native CH34x break preserves unrelated UART bits`() {
        val on = UsbSerialChip.ch34xBreakRegisterValue(0xCBA7, enabled = true)
        assertEquals(0x8BA6, on)
        assertEquals(0xCBA7, UsbSerialChip.ch34xBreakRegisterValue(on, enabled = false))
    }

    @Test
    fun `chip matcher identifies FTDI CP210x CH34x PL2303 and CDC-ACM correctly`() {
        assertEquals(UsbChipFamily.FTDI, UsbSerialChip.match(0x0403, 0x6001))
        assertEquals(UsbChipFamily.FTDI, UsbSerialChip.match(0x0403, 0x6015))
        assertEquals(UsbChipFamily.CP210X, UsbSerialChip.match(0x10C4, 0xEA60))
        assertEquals(UsbChipFamily.CH34X, UsbSerialChip.match(0x1A86, 0x7523))
        assertEquals(UsbChipFamily.PL2303, UsbSerialChip.match(0x067B, 0x2303))
        assertEquals(UsbChipFamily.CDC_ACM, UsbSerialChip.match(0x1234, 0x5678, interfaceClass = UsbSerialChip.USB_CLASS_COMM))
        assertNull(UsbSerialChip.match(0x1234, 0x5678, interfaceClass = 8))
    }

    @Test
    fun `cdc line coding encodes 38400 and 115200 8N1 little-endian`() {
        val b115200 = UsbSerialChip.cdcLineCodingBytes(115_200)
        assertEquals(7, b115200.size)
        assertArrayEquals(
            byteArrayOf(0x00, 0xC2.toByte(), 0x01, 0x00, 0x00, 0x00, 0x08),
            b115200
        )

        val (ftdiVal, ftdiIdx) = UsbSerialChip.ftdiBaudDivisor(38_400)
        assertTrue(ftdiVal > 0)
        assertTrue(ftdiIdx in 0..1)

        val (chReg1, _) = UsbSerialChip.ch34xBaudDivisor(115_200)
        assertTrue(chReg1 != 0)
    }

    @Test
    fun `stripFtdiModemStatus removes 2-byte status header from single and multi-packet reads`() {
        // Packet 1 (64 bytes): 2 modem status bytes + 62 ASCII bytes
        val pkt1 = ByteArray(64)
        pkt1[0] = 0x31
        pkt1[1] = 0x60
        for (i in 2 until 64) pkt1[i] = 'A'.code.toByte()

        // Packet 2 (5 bytes): 2 modem status bytes + "OK>"
        val pkt2 = byteArrayOf(0x31, 0x60, 'O'.code.toByte(), 'K'.code.toByte(), '>'.code.toByte())
        val combined = pkt1 + pkt2

        val stripped = UsbSerialChip.stripFtdiModemStatus(combined, combined.size, maxPacketSize = 64)
        assertEquals(65, stripped.size)
        assertTrue(stripped.decodeToString().endsWith("OK>"))
        assertEquals(0, UsbSerialChip.stripFtdiModemStatus(byteArrayOf(0x31, 0x60), 2).size)
    }

    @Test
    fun `auto baud prober rejects binary garbage and locks onto valid ATI prompt`() = runBlocking {
        assertFalse(UsbAutoBaudProber.isValidAtiResponse(byteArrayOf(0xFF.toByte(), 0x80.toByte(), 0x1B)))
        assertFalse(UsbAutoBaudProber.isValidAtiResponse("NO PROMPT".toByteArray()))
        assertTrue(UsbAutoBaudProber.isValidAtiResponse("ELM327 v1.5\r>".toByteArray()))
        assertTrue(UsbAutoBaudProber.isValidAtiResponse("STN2120 v4.1.1\r>".toByteArray()))

        var activeBaud = 0
        val detected = UsbAutoBaudProber.probeBaud(
            preferredBaud = null,
            configureBaud = { baud -> activeBaud = baud },
            exchangeAti = {
                if (activeBaud == 115_200) {
                    "ELM327 v1.5\r\r>".toByteArray(Charsets.US_ASCII)
                } else {
                    byteArrayOf(0xFE.toByte(), 0x99.toByte(), 0x02)
                }
            }
        )
        assertEquals(115_200, detected)

        // Verify 38400 settles on second attempt and 4800 is included in fallback probe bauds
        var settleTries = 0
        val settled = UsbAutoBaudProber.probeBaud(
            preferredBaud = null,
            configureBaud = {},
            exchangeAti = {
                settleTries++
                if (settleTries == 2) "ELM327 v1.5\r>".toByteArray(Charsets.US_ASCII) else ByteArray(0)
            }
        )
        assertEquals(38_400, settled)
        assertTrue(4800 in UsbAutoBaudProber.PROBE_BAUDS)
    }
}
