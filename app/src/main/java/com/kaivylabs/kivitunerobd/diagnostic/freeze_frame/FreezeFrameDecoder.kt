package com.kaivylabs.kivitunerobd.diagnostic.freeze_frame

import com.kaivylabs.kivitunerobd.diagnostic.dtc.DtcDecoder
import com.kaivylabs.kivitunerobd.diagnostic.obd.EcuMessage
import com.kaivylabs.kivitunerobd.diagnostic.pid.DecodedPidReading
import com.kaivylabs.kivitunerobd.diagnostic.pid.PidCatalog

data class FreezeFrameSnapshot(
    val frameIndex: Int,
    val triggerDtc: String?,
    val ecuAddress: String,
    val readings: List<DecodedPidReading>
)

/** Decodes SAE J1979 Mode 02 freeze-frame DTC (`020200`) and parameter snapshots (`02<PID><FRAME>`). */
object FreezeFrameDecoder {

    fun decodeTriggerDtc(
        messages: List<EcuMessage>,
        expectedFrame: Int = 0
    ): Pair<String, String>? {
        for (msg in messages) {
            val p = msg.payload
            if (p.size < 5) continue
            val mode = p[0].toInt() and 0xFF
            val pid = p[1].toInt() and 0xFF
            val frame = p[2].toInt() and 0xFF
            if (mode != 0x42 || pid != 0x02 || frame != expectedFrame) continue
            val code = DtcDecoder.decodeTwoByteDtc(p[3].toInt() and 0xFF, p[4].toInt() and 0xFF)
                ?: continue
            return msg.ecuAddress to code
        }
        return null
    }

    fun decodePid(
        pid: Int,
        expectedFrame: Int,
        messages: List<EcuMessage>,
        timestampMs: Long
    ): List<DecodedPidReading> {
        val def = PidCatalog.find(pid) ?: return emptyList()
        val out = mutableListOf<DecodedPidReading>()
        for (msg in messages) {
            val p = msg.payload
            // Mode 02 echoes `[0x42, pid, frameNumber]` before the PID data bytes.
            if (p.size < 3 + def.expectedDataBytes) continue
            val mode = p[0].toInt() and 0xFF
            val respPid = p[1].toInt() and 0xFF
            val frame = p[2].toInt() and 0xFF
            if (mode != 0x42 || respPid != pid || frame != expectedFrame) continue
            val data = p.copyOfRange(3, 3 + def.expectedDataBytes)
            out += DecodedPidReading(
                pid = pid,
                ecuAddress = msg.ecuAddress,
                value = def.decode(data),
                unitKind = def.unitKind,
                timestampMs = timestampMs
            )
        }
        return out
    }
}
