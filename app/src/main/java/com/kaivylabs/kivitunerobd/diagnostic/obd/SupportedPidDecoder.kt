package com.kaivylabs.kivitunerobd.diagnostic.obd

data class SupportedPidBlock(
    val supportedPids: Set<Int>,
    val perEcu: Map<String, Set<Int>>,
    val hasNextBlock: Boolean
)

/** Decodes 32-bit OBD-II supported PID / MID / InfoType bitmasks across all responding ECUs. */
object SupportedPidDecoder {

    fun decodeBitmap(
        messages: List<EcuMessage>,
        expectedResponseMode: Int,
        blockBasePid: Int,
        hasFrameEchoByte: Boolean = false
    ): SupportedPidBlock {
        val merged = linkedSetOf<Int>()
        val perEcu = linkedMapOf<String, Set<Int>>()
        var hasNext = false
        val headerSize = if (hasFrameEchoByte) 3 else 2

        for (msg in messages) {
            val p = msg.payload
            if (p.size < headerSize + 4) continue
            val mode = p[0].toInt() and 0xFF
            val pid = p[1].toInt() and 0xFF
            if (mode != (expectedResponseMode and 0xFF) || pid != (blockBasePid and 0xFF)) continue

            val effectiveHeaderSize = if (!hasFrameEchoByte &&
                mode == 0x49 &&
                p.size >= 7 &&
                (p[2].toInt() and 0xFF) == 0x01 &&
                (p[6].toInt() and 0xFF) != 0xAA &&
                (p[6].toInt() and 0xFF) != 0x55
            ) {
                3
            } else {
                headerSize
            }
            if (p.size < effectiveHeaderSize + 4) continue

            val b0 = p[effectiveHeaderSize].toInt() and 0xFF
            val b1 = p[effectiveHeaderSize + 1].toInt() and 0xFF
            val b2 = p[effectiveHeaderSize + 2].toInt() and 0xFF
            val b3 = p[effectiveHeaderSize + 3].toInt() and 0xFF

            val mask = (b0.toLong() shl 24) or
                (b1.toLong() shl 16) or
                (b2.toLong() shl 8) or
                b3.toLong()

            val ecuPids = linkedSetOf<Int>()
            for (bitIndex in 0 until 32) {
                val bit = (mask ushr (31 - bitIndex)) and 1L
                if (bit == 1L) {
                    val candidatePid = blockBasePid + bitIndex + 1
                    ecuPids += candidatePid
                    merged += candidatePid
                    if (bitIndex == 31) {
                        hasNext = true
                    }
                }
            }
            if (ecuPids.isNotEmpty()) {
                perEcu[msg.ecuAddress] = ecuPids
            }
        }

        return SupportedPidBlock(
            supportedPids = merged,
            perEcu = perEcu,
            hasNextBlock = hasNext
        )
    }
}
