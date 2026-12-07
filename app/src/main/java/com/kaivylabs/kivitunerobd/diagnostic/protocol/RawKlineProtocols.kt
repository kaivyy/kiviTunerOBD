package com.kaivylabs.kivitunerobd.diagnostic.protocol

import com.kaivylabs.kivitunerobd.diagnostic.dtc.DtcRecord
import com.kaivylabs.kivitunerobd.diagnostic.dtc.DtcStatus
import com.kaivylabs.kivitunerobd.diagnostic.dtc.DtcSystem
import com.kaivylabs.kivitunerobd.diagnostic.pid.DecodedPidReading
import com.kaivylabs.kivitunerobd.diagnostic.pid.UnitKind

/**
 * Clean-room framers and decoders for direct USB FTDI KKL / L9637D K-Line protocols:
 * - ISO 14230 KWP2000 Direct (cars & pre-Euro 5 motorcycles)
 * - VAG KW1281 (5-baud VW/Audi/Skoda/Seat)
 * - BMW DS2 (MS41 / MS42 / MS43 / E36 / E46)
 * - Nissan Consult I (14-pin 9600 baud)
 */
object RawKlineProtocols {

    object Kwp2000Direct {
        const val BAUD_RATE = 10400

        fun checksum(bytes: ByteArray, length: Int = bytes.size): Int {
            var sum = 0
            for (i in 0 until minOf(length, bytes.size)) {
                sum = (sum + (bytes[i].toInt() and 0xFF)) and 0xFF
            }
            return sum
        }

        fun buildFrame(targetAddr: Int, sourceAddr: Int, servicePayload: ByteArray): ByteArray {
            val addrBits = if ((targetAddr and 0xFF) == 0x33) 0xC0 else 0x80
            val format = (addrBits or (servicePayload.size and 0x3F)).toByte()
            val headerAndData = byteArrayOf(format, targetAddr.toByte(), sourceAddr.toByte()) + servicePayload
            return headerAndData + byteArrayOf(checksum(headerAndData).toByte())
        }

        fun startCommunicationPacket(targetAddr: Int = 0x33, sourceAddr: Int = 0xF1): ByteArray =
            buildFrame(targetAddr, sourceAddr, byteArrayOf(0x81.toByte()))

        fun testerPresentPacket(targetAddr: Int = 0x33, sourceAddr: Int = 0xF1): ByteArray =
            buildFrame(targetAddr, sourceAddr, byteArrayOf(0x3E))

        fun verifyChecksum(frame: ByteArray): Boolean {
            if (frame.size < 5) return false
            return checksum(frame, frame.size - 1) == (frame.last().toInt() and 0xFF)
        }

        fun extractPayload(frame: ByteArray): ByteArray? {
            if (!verifyChecksum(frame)) return null
            val fmt = frame[0].toInt() and 0xFF
            val lenInFmt = fmt and 0x3F
            return if (lenInFmt > 0 && 3 + lenInFmt <= frame.size - 1) {
                frame.copyOfRange(3, 3 + lenInFmt)
            } else if (frame.size >= 6) {
                val lenByte = frame[3].toInt() and 0xFF
                if (4 + lenByte <= frame.size - 1) frame.copyOfRange(4, 4 + lenByte) else null
            } else {
                null
            }
        }
    }

    object VagKw1281 {
        const val END_OF_BLOCK: Int = 0x03

        data class KwBlock(
            val counter: Int,
            val title: Int,
            val data: ByteArray
        ) {
            override fun equals(other: Any?): Boolean {
                if (this === other) return true
                if (other !is KwBlock) return false
                return counter == other.counter && title == other.title && data.contentEquals(other.data)
            }

            override fun hashCode(): Int = 31 * (31 * counter + title) + data.contentHashCode()
        }

        fun complementByte(b: Int): Int = (b xor 0xFF) and 0xFF

        fun parseBlock(raw: ByteArray): KwBlock? {
            if (raw.size < 4) return null
            val blockLen = raw[0].toInt() and 0xFF
            if (raw.size < blockLen + 1) return null
            if ((raw[blockLen].toInt() and 0xFF) != END_OF_BLOCK) return null
            val counter = raw[1].toInt() and 0xFF
            val title = raw[2].toInt() and 0xFF
            val payload = if (blockLen > 3) raw.copyOfRange(3, blockLen) else ByteArray(0)
            return KwBlock(counter = counter, title = title, data = payload)
        }

        fun decodeFaultBlock(block: KwBlock, timestampMs: Long): List<DtcRecord> {
            if (block.title != 0xFC || block.data.size < 3) return emptyList()
            val out = mutableListOf<DtcRecord>()
            var idx = 0
            while (idx + 2 < block.data.size) {
                val hi = block.data[idx].toInt() and 0xFF
                val lo = block.data[idx + 1].toInt() and 0xFF
                val status = block.data[idx + 2].toInt() and 0xFF
                idx += 3
                val dtcNum = (hi shl 8) or lo
                if (dtcNum == 0xFFFF || dtcNum == 0) continue
                val code = "VAG-${dtcNum.toString().padStart(5, '0')}"
                out += DtcRecord(
                    code = code,
                    status = DtcStatus.STORED,
                    ecuAddress = "KW1281",
                    timestampMs = timestampMs,
                    system = DtcSystem.POWERTRAIN,
                    isGeneric = false,
                    subsystem = "VAG KW1281",
                    description = "VAG Fault $code (status 0x${status.toString(16).uppercase()})"
                )
            }
            return out
        }
    }

    object BmwDs2 {
        fun xorChecksum(bytes: ByteArray, length: Int = bytes.size): Int {
            var acc = 0
            for (i in 0 until minOf(length, bytes.size)) {
                acc = acc xor (bytes[i].toInt() and 0xFF)
            }
            return acc and 0xFF
        }

        fun buildFrame(moduleAddress: Int, payload: ByteArray): ByteArray {
            val totalLen = payload.size + 3
            val body = byteArrayOf(moduleAddress.toByte(), totalLen.toByte()) + payload
            return body + byteArrayOf(xorChecksum(body).toByte())
        }

        fun verifyFrame(frame: ByteArray): Boolean {
            if (frame.size < 4) return false
            val expectedLen = frame[1].toInt() and 0xFF
            if (expectedLen != frame.size) return false
            return xorChecksum(frame, frame.size - 1) == (frame.last().toInt() and 0xFF)
        }
    }

    object NissanConsult1 {
        const val BAUD_RATE = 9600
        val INIT_SEQUENCE = byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0xEF.toByte())
        const val ACK_BYTE: Int = 0x10

        fun isInitAck(byteVal: Int): Boolean = (byteVal and 0xFF) == ACK_BYTE

        fun buildReadRegisterCommand(register: Int): ByteArray =
            byteArrayOf(0x5A, register.toByte(), 0xF0.toByte())

        fun decodeSingleRegister(
            register: Int,
            rawByte: Int,
            ecu: String,
            timestampMs: Long
        ): DecodedPidReading? {
            val v = rawByte and 0xFF
            return when (register and 0xFF) {
                0x08 -> DecodedPidReading(0x05, ecu, v - 50.0, UnitKind.TEMP_C, timestampMs) // Coolant
                0x0B -> DecodedPidReading(0x0D, ecu, v * 2.0, UnitKind.SPEED_KMH, timestampMs) // Speed km/h
                0x0C -> DecodedPidReading(0x42, ecu, v * 0.08, UnitKind.VOLTAGE, timestampMs) // Battery V
                0x0D -> DecodedPidReading(0x11, ecu, (v * 0.02 / 5.0 * 100.0).coerceIn(0.0, 100.0), UnitKind.PERCENT, timestampMs) // TPS
                else -> null
            }
        }

        fun decodeRpmPair(msb: Int, lsb: Int, ecu: String, timestampMs: Long): DecodedPidReading {
            val rpm = (((msb and 0xFF) shl 8) or (lsb and 0xFF)) * 12.5
            return DecodedPidReading(0x0C, ecu, rpm, UnitKind.RPM, timestampMs)
        }
    }
}
