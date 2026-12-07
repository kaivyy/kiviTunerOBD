package com.kaivylabs.kivitunerobd.data.storage

data class PlaybackFrame(
    val timestampMs: Long,
    val elapsedMs: Long,
    val valuesByPid: Map<Int, Double>
)

/**
 * Converts recorded session samples into ordered time-aligned [PlaybackFrame] snapshots
 * with bounded hold-over across sensors that poll at different frequencies.
 */
object SessionPlaybackBuilder {

    fun buildFrames(
        samples: List<LiveDataSampleRow>,
        bucketWindowMs: Long = 250L,
        holdWindowMs: Long = 5_000L
    ): List<PlaybackFrame> {
        if (samples.isEmpty()) return emptyList()

        val ordered = samples.sortedBy { it.timestampMs }
        val startMs = ordered.first().timestampMs
        val frames = mutableListOf<PlaybackFrame>()

        var bucketStart = startMs
        val lastSeenByPid = linkedMapOf<Int, Pair<Long, Double>>()
        var pendingInBucket = false

        fun emitFrame(frameTs: Long) {
            val activeMap = linkedMapOf<Int, Double>()
            val iter = lastSeenByPid.entries.iterator()
            while (iter.hasNext()) {
                val (pid, pair) = iter.next()
                if (frameTs - pair.first <= holdWindowMs) {
                    activeMap[pid] = pair.second
                }
            }
            frames += PlaybackFrame(
                timestampMs = frameTs,
                elapsedMs = (frameTs - startMs).coerceAtLeast(0L),
                valuesByPid = activeMap
            )
            pendingInBucket = false
        }

        for (sample in ordered) {
            if (pendingInBucket && sample.timestampMs - bucketStart >= bucketWindowMs) {
                emitFrame(bucketStart)
                bucketStart = sample.timestampMs
            } else if (!pendingInBucket) {
                bucketStart = sample.timestampMs
            }
            lastSeenByPid[sample.pid] = sample.timestampMs to sample.rawValue
            pendingInBucket = true
        }

        if (pendingInBucket) {
            emitFrame(bucketStart)
        }
        return frames
    }
}
