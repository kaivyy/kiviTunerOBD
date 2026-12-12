package com.kaivylabs.kivitunerobd.diagnostic.protocol

data class DoipFrame(
    val protocolVersion: Int,
    val payloadType: Int,
    val payload: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DoipFrame) return false
        return protocolVersion == other.protocolVersion &&
            payloadType == other.payloadType &&
            payload.contentEquals(other.payload)
    }

    override fun hashCode(): Int =
        31 * (31 * protocolVersion + payloadType) + payload.contentHashCode()
}

data class DoipVehicleAnnouncement(
    val vin: String?,
    val logicalAddress: Int,
    val eidHex: String,
    val gidHex: String,
    val hostAddress: String = ""
)

data class DoipDiagnosticPayload(
    val sourceAddress: Int,
    val targetAddress: Int,
    val udsBytes: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DoipDiagnosticPayload) return false
        return sourceAddress == other.sourceAddress &&
            targetAddress == other.targetAddress &&
            udsBytes.contentEquals(other.udsBytes)
    }

    override fun hashCode(): Int =
        31 * (31 * sourceAddress + targetAddress) + udsBytes.contentHashCode()
}

/**
 * Clean-room ISO 13400-2 DoIP (Diagnostics over Internet Protocol) binary codec.
 * Supports Vehicle Identification UDP discovery, Routing Activation, and UDS Diagnostic Messages.
 */
object DoipProtocol {

    const val VERSION_2012 = 0x02
    const val HEADER_SIZE = 8
    const val DEFAULT_PORT = 13400

    const val TYPE_VEHICLE_IDENT_REQ = 0x0001
    const val TYPE_VEHICLE_IDENT_RESP = 0x0004
    const val TYPE_ROUTING_ACTIVATION_REQ = 0x0005
    const val TYPE_ROUTING_ACTIVATION_RESP = 0x0006
    const val TYPE_ALIVE_CHECK_REQ = 0x0007
    const val TYPE_ALIVE_CHECK_RESP = 0x0008
    const val TYPE_DIAG_MESSAGE = 0x8001
    const val TYPE_DIAG_MESSAGE_POS_ACK = 0x8002
    const val TYPE_DIAG_MESSAGE_NEG_ACK = 0x8003

    const val ROUTING_SUCCESS = 0x10

    fun encodeFrame(
        payloadType: Int,
        payload: ByteArray,
        version: Int = VERSION_2012
    ): ByteArray {
        val len = payload.size
        val out = ByteArray(HEADER_SIZE + len)
        out[0] = (version and 0xFF).toByte()
        out[1] = (version.inv() and 0xFF).toByte()
        out[2] = ((payloadType ushr 8) and 0xFF).toByte()
        out[3] = (payloadType and 0xFF).toByte()
        out[4] = ((len ushr 24) and 0xFF).toByte()
        out[5] = ((len ushr 16) and 0xFF).toByte()
        out[6] = ((len ushr 8) and 0xFF).toByte()
        out[7] = (len and 0xFF).toByte()
        System.arraycopy(payload, 0, out, HEADER_SIZE, len)
        return out
    }

    fun parseSingleFrame(bytes: ByteArray): DoipFrame? {
        if (bytes.size < HEADER_SIZE) return null
        val ver = bytes[0].toInt() and 0xFF
        val inv = bytes[1].toInt() and 0xFF
        if ((ver xor inv) != 0xFF) return null
        val type = ((bytes[2].toInt() and 0xFF) shl 8) or (bytes[3].toInt() and 0xFF)
        val len = ((bytes[4].toLong() and 0xFFL) shl 24) or
            ((bytes[5].toLong() and 0xFFL) shl 16) or
            ((bytes[6].toLong() and 0xFFL) shl 8) or
            (bytes[7].toLong() and 0xFFL)
        if (len < 0 || len > 65_536 || HEADER_SIZE + len > bytes.size) return null
        val payload = bytes.copyOfRange(HEADER_SIZE, HEADER_SIZE + len.toInt())
        return DoipFrame(protocolVersion = ver, payloadType = type, payload = payload)
    }

    fun buildVehicleIdentRequest(): ByteArray = encodeFrame(TYPE_VEHICLE_IDENT_REQ, ByteArray(0), version = 0xFF)

    fun parseVehicleIdentResponse(frame: DoipFrame, hostAddress: String = ""): DoipVehicleAnnouncement? {
        if (frame.payloadType != TYPE_VEHICLE_IDENT_RESP || frame.payload.size < 32) return null
        val p = frame.payload
        val rawVin = p.copyOfRange(0, 17).toString(Charsets.US_ASCII).trim('\u0000', ' ')
        val logicalAddress = ((p[17].toInt() and 0xFF) shl 8) or (p[18].toInt() and 0xFF)
        val eidHex = p.copyOfRange(19, 25).joinToString("") { hex2(it.toInt()) }
        val gidHex = p.copyOfRange(25, 31).joinToString("") { hex2(it.toInt()) }
        return DoipVehicleAnnouncement(
            vin = rawVin.takeIf { it.isNotEmpty() },
            logicalAddress = logicalAddress,
            eidHex = eidHex,
            gidHex = gidHex,
            hostAddress = hostAddress
        )
    }

    fun buildRoutingActivationRequest(
        testerAddress: Int = 0x0E80,
        activationType: Int = 0x00
    ): ByteArray {
        val payload = byteArrayOf(
            ((testerAddress ushr 8) and 0xFF).toByte(),
            (testerAddress and 0xFF).toByte(),
            (activationType and 0xFF).toByte(),
            0x00, 0x00, 0x00, 0x00
        )
        return encodeFrame(TYPE_ROUTING_ACTIVATION_REQ, payload)
    }

    /** Returns pair `(routingAccepted, ecuLogicalAddress)` or null if invalid. */
    fun parseRoutingActivationResponse(frame: DoipFrame, expectedTesterAddress: Int? = null): Pair<Boolean, Int>? {
        if (frame.payloadType != TYPE_ROUTING_ACTIVATION_RESP || frame.payload.size < 9) return null
        val tester = ((frame.payload[0].toInt() and 0xFF) shl 8) or (frame.payload[1].toInt() and 0xFF)
        if (expectedTesterAddress != null && tester != expectedTesterAddress) return null
        val ecuAddr = ((frame.payload[2].toInt() and 0xFF) shl 8) or (frame.payload[3].toInt() and 0xFF)
        val code = frame.payload[4].toInt() and 0xFF
        return (code == ROUTING_SUCCESS) to ecuAddr
    }

    fun buildAliveCheckResponse(testerAddress: Int = 0x0E80): ByteArray {
        val payload = byteArrayOf(
            ((testerAddress ushr 8) and 0xFF).toByte(),
            (testerAddress and 0xFF).toByte()
        )
        return encodeFrame(TYPE_ALIVE_CHECK_RESP, payload)
    }

    fun buildDiagnosticMessage(
        sourceAddress: Int,
        targetAddress: Int,
        udsPayload: ByteArray
    ): ByteArray {
        val payload = ByteArray(4 + udsPayload.size)
        payload[0] = ((sourceAddress ushr 8) and 0xFF).toByte()
        payload[1] = (sourceAddress and 0xFF).toByte()
        payload[2] = ((targetAddress ushr 8) and 0xFF).toByte()
        payload[3] = (targetAddress and 0xFF).toByte()
        System.arraycopy(udsPayload, 0, payload, 4, udsPayload.size)
        return encodeFrame(TYPE_DIAG_MESSAGE, payload)
    }

    fun parseDiagnosticMessage(frame: DoipFrame): DoipDiagnosticPayload? {
        if (frame.payloadType != TYPE_DIAG_MESSAGE || frame.payload.size < 5) return null
        val src = ((frame.payload[0].toInt() and 0xFF) shl 8) or (frame.payload[1].toInt() and 0xFF)
        val dst = ((frame.payload[2].toInt() and 0xFF) shl 8) or (frame.payload[3].toInt() and 0xFF)
        val uds = frame.payload.copyOfRange(4, frame.payload.size)
        return DoipDiagnosticPayload(sourceAddress = src, targetAddress = dst, udsBytes = uds)
    }

    private fun hex2(v: Int): String = (v and 0xFF).toString(16).uppercase().padStart(2, '0')
}
