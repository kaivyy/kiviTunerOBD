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

    /**
     * Honda PGM-FI / Keihin 10400-baud K-Line protocol (4-pin motorcycle DLC: Beat FI K25/K81, Vario, CBR).
     * Uses 70ms low / 120ms high wakeup pulse, `FE 04 72 8C` wakeup, `72 05 00 F0 99` init,
     * and table read commands `72 05 71 <tableId> <cs>`.
     */
    object HondaKeihin {
        const val BAUD_RATE = 10400
        const val IDLE_BEFORE_BREAK_MS = 300L
        const val WAKE_LOW_MS = 70L
        const val WAKE_HIGH_MS = 120L

        val WAKEUP_PACKET: ByteArray = byteArrayOf(0xFE.toByte(), 0x04, 0x72, 0x8C.toByte())
        val INIT_PACKET: ByteArray = byteArrayOf(0x72, 0x05, 0x00, 0xF0.toByte(), 0x99.toByte())
        val LIVE_TABLE_CANDIDATES: List<Int> = listOf(0x17, 0x11, 0x10)

        data class HondaTableTelemetry(
            val tableId: Int,
            val rpm: Double? = null,
            val tpsPercent: Double? = null,
            val ectC: Double? = null,
            val iatC: Double? = null,
            val mapKpa: Double? = null,
            val batteryVoltage: Double? = null,
            val timingDeg: Double? = null
        ) {
            fun supportedMode01Block00Pids(): Set<Int> = buildSet {
                if (ectC != null) add(0x05)
                if (mapKpa != null) add(0x0B)
                if (rpm != null) add(0x0C)
                if (timingDeg != null) add(0x0E)
                if (iatC != null) add(0x0F)
                if (tpsPercent != null) add(0x11)
            }

            fun hasBlock40Pids(): Boolean = batteryVoltage != null
        }

        fun checksum(bytes: ByteArray, length: Int = bytes.size): Int {
            var sum = 0
            for (i in 0 until minOf(length, bytes.size)) {
                sum = (sum + (bytes[i].toInt() and 0xFF)) and 0xFF
            }
            return (0x100 - sum) and 0xFF
        }

        fun buildPacket(bodyWithoutChecksum: ByteArray): ByteArray =
            bodyWithoutChecksum + byteArrayOf(checksum(bodyWithoutChecksum).toByte())

        fun readTablePacket(tableId: Int): ByteArray =
            buildPacket(byteArrayOf(0x72, 0x05, 0x71, (tableId and 0xFF).toByte()))

        fun readDtcPacket(commandByte: Int = 0x74, subIndex: Int = 0x01): ByteArray =
            buildPacket(byteArrayOf(0x72, 0x05, (commandByte and 0xFF).toByte(), (subIndex and 0xFF).toByte()))

        fun clearDtcPacket(): ByteArray =
            buildPacket(byteArrayOf(0x72, 0x05, 0x60, 0x01))

        fun verifyFrame(frame: ByteArray): Boolean {
            if (frame.size < 4) return false
            val declaredLen = frame[1].toInt() and 0xFF
            if (declaredLen != frame.size) return false
            var sum = 0
            for (b in frame) {
                sum = (sum + (b.toInt() and 0xFF)) and 0xFF
            }
            return sum == 0
        }

        fun extractReply(
            raw: ByteArray,
            request: ByteArray,
            expectedCommand: Int,
            expectedSub: Int? = null
        ): ByteArray? {
            if (raw.size < 4) return null
            val echoBytes = minOf(raw.size, request.size)
            val hasEcho = (0 until echoBytes).all { raw[it] == request[it] }
            val start = if (hasEcho) request.size else 0
            for (idx in start..(raw.size - 4)) {
                val hdr = raw[idx].toInt() and 0xFF
                if (hdr != 0x02 && hdr != 0x0E) continue
                val frameLen = raw[idx + 1].toInt() and 0xFF
                if (frameLen < 4 || frameLen > 64 || idx + frameLen > raw.size) continue
                val cmd = raw[idx + 2].toInt() and 0xFF
                if (cmd != (expectedCommand and 0xFF)) continue
                if (expectedSub != null && (raw[idx + 3].toInt() and 0xFF) != (expectedSub and 0xFF)) continue
                val candidate = raw.copyOfRange(idx, idx + frameLen)
                if (verifyFrame(candidate)) return candidate
            }
            return null
        }

        fun decodeLiveTable(tableId: Int, frame: ByteArray): HondaTableTelemetry? {
            if (!verifyFrame(frame) || frame.size < 12) return null
            if ((frame[2].toInt() and 0xFF) != 0x71) return null
            val d = frame.copyOfRange(4, frame.size - 1)
            if (d.size < 10) return null

            fun u(idx: Int): Int = d[idx].toInt() and 0xFF

            val rpm = ((u(0) shl 8) or u(1)).takeIf { it <= 18_000 }?.toDouble()
            val tpsPct = if (d.size >= 4) {
                val rawAngle = u(3)
                val scaled = if (rawAngle > 0 || u(2) <= 0x20) {
                    (rawAngle / 1.6).coerceIn(0.0, 100.0)
                } else {
                    (((u(2) * 5.0 / 256.0) - 0.45) / 4.05 * 100.0).coerceIn(0.0, 100.0)
                }
                scaled
            } else {
                null
            }
            val ect = if (d.size >= 6 && (u(4) != 0xFF || u(5) in 35..215) && u(5) != 0xFF) {
                u(5) - 40.0
            } else {
                null
            }
            val iat = if (d.size >= 8 && (u(6) != 0xFF || u(7) in 20..160) && u(7) != 0xFF) {
                u(7) - 40.0
            } else {
                null
            }
            val map = if (d.size >= 10 && u(8) != 0xFF && u(9) != 0xFF) {
                u(9).toDouble()
            } else {
                null
            }
            val battery = if (d.size >= 11 && u(10) in 40..200) {
                u(10) * 0.1
            } else {
                null
            }
            val timing = if (d.size >= 14 && u(13) != 0xFF) {
                -64.0 + (u(13) * 0.5)
            } else {
                null
            }
            return HondaTableTelemetry(
                tableId = tableId and 0xFF,
                rpm = rpm,
                tpsPercent = tpsPct,
                ectC = ect,
                iatC = iat,
                mapKpa = map,
                batteryVoltage = battery,
                timingDeg = timing
            )
        }

        fun decodeDtcFrame(frame: ByteArray, timestampMs: Long): List<DtcRecord> {
            if (!verifyFrame(frame) || frame.size <= 5) return emptyList()
            val startIdx = if ((frame.size - 5) % 2 == 1 && frame[4] == 0.toByte()) 5 else 4
            val endLimit = frame.size - 1
            val out = mutableListOf<DtcRecord>()
            val seen = hashSetOf<String>()
            var i = startIdx
            while (i + 1 < endLimit) {
                val main = frame[i].toInt() and 0xFF
                val sub = frame[i + 1].toInt() and 0xFF
                i += 2
                if (main == 0 && sub == 0 || main == 0xFF) continue
                val code = "H${main.toString().padStart(2, '0')}-${sub}"
                if (!seen.add(code)) continue
                out += DtcRecord(
                    code = code,
                    status = DtcStatus.STORED,
                    ecuAddress = "HONDA-KL",
                    timestampMs = timestampMs,
                    system = DtcSystem.POWERTRAIN,
                    isGeneric = false,
                    subsystem = "Honda PGM-FI K-Line",
                    description = describeBlinkCode(main, sub)
                )
            }
            return out
        }

        private fun describeBlinkCode(main: Int, sub: Int): String {
            val component = when (main) {
                1 -> "MAP Sensor"
                7 -> "ECT / EOT Sensor"
                8 -> "TPS Sensor"
                9 -> "IAT Sensor"
                12 -> "Fuel Injector"
                21 -> "O2 Sensor"
                29 -> "IACV Valve"
                33 -> "ECM EEPROM"
                54 -> "Bank Angle Sensor"
                else -> "PGM-FI Blink Code $main"
            }
            return "$component (MIL $main-$sub)"
        }
    }
}
