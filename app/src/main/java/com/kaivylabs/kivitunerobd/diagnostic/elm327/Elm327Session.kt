package com.kaivylabs.kivitunerobd.diagnostic.elm327

import com.kaivylabs.kivitunerobd.transport.ObdTransport
import com.kaivylabs.kivitunerobd.transport.TransportClosedException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

data class CommandTrace(
    val command: String,
    val rawResponse: String,
    val durationMs: Long,
    val timestampMs: Long,
    val succeeded: Boolean
)

/**
 * Serializes all AT and OBD-II commands over an [ObdTransport] using strict half-duplex locking.
 * Handles prompt framing, stale-byte draining, timeout resync, and nestable polling suspension.
 */
class Elm327Session(
    private val transport: ObdTransport,
    private val maxTraces: Int = 500,
    private val resyncTimeoutMs: Long = 1_500L,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    private val commandMutex = Mutex()
    private val suspendDepth = AtomicInteger(0)
    private val _isPollingSuspended = MutableStateFlow(false)
    val isPollingSuspended: StateFlow<Boolean> = _isPollingSuspended.asStateFlow()

    private val traceLock = Any()
    private val traceBuffer = ArrayDeque<CommandTrace>(maxTraces.coerceAtLeast(1))

    fun recentTraces(): List<CommandTrace> = synchronized(traceLock) { traceBuffer.toList() }

    fun suspendPolling() {
        if (suspendDepth.incrementAndGet() > 0) {
            _isPollingSuspended.value = true
        }
    }

    fun resumePolling() {
        val next = suspendDepth.updateAndGet { current -> (current - 1).coerceAtLeast(0) }
        if (next == 0) {
            _isPollingSuspended.value = false
        }
    }

    suspend inline fun <T> withPollingSuspended(crossinline block: suspend () -> T): T {
        suspendPolling()
        return try {
            block()
        } finally {
            resumePolling()
        }
    }

    suspend fun executeRaw(command: String, timeoutMs: Long = 4_000L): ObdOutcome<String> {
        val sanitized = command.trim()
        if (sanitized.isEmpty() || sanitized.length > 128 || sanitized.contains('\r') || sanitized.contains('\n')) {
            return ObdOutcome.ParseFailure("Invalid command format", command)
        }
        if (!transport.isOpen) {
            return ObdOutcome.TransportFailure("Transport is closed")
        }

        return commandMutex.withLock {
            val startedAt = clockMs()
            drainStaleIncomingBytes()

            val payload = "$sanitized\r".toByteArray(Charsets.US_ASCII)
            try {
                transport.write(payload)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                recordTrace(sanitized, "", clockMs() - startedAt, startedAt, succeeded = false)
                return@withLock ObdOutcome.TransportFailure(e.message ?: "Write failed", e)
            }

            val collected = StringBuilder()
            try {
                withTimeout(timeoutMs) {
                    readUntilPrompt(collected)
                }
                val raw = collected.toString()
                recordTrace(sanitized, raw, clockMs() - startedAt, startedAt, succeeded = true)
                ObdOutcome.Success(raw)
            } catch (_: TimeoutCancellationException) {
                // Attempt '\r' resync so an adapter mid-search does not swallow the next command.
                val resynced = attemptResync()
                if (!resynced) {
                    runCatching { transport.close() }
                }
                recordTrace(sanitized, collected.toString(), clockMs() - startedAt, startedAt, succeeded = false)
                ObdOutcome.Timeout(sanitized, timeoutMs, resynced)
            } catch (e: TransportClosedException) {
                recordTrace(sanitized, collected.toString(), clockMs() - startedAt, startedAt, succeeded = false)
                ObdOutcome.TransportFailure(e.message ?: "Transport closed", e)
            } catch (e: CancellationException) {
                runCatching { transport.close() }
                throw e
            } catch (e: Exception) {
                recordTrace(sanitized, collected.toString(), clockMs() - startedAt, startedAt, succeeded = false)
                ObdOutcome.TransportFailure(e.message ?: "Read failed", e)
            }
        }
    }

    private suspend fun readUntilPrompt(out: StringBuilder) {
        while (true) {
            val chunkResult = transport.incomingBytes.receiveCatching()
            val chunk = chunkResult.getOrNull()
                ?: throw TransportClosedException(
                    "Incoming byte stream closed",
                    chunkResult.exceptionOrNull()
                )
            for (b in chunk) {
                val code = b.toInt() and 0xFF
                if (code == 0) continue
                val ch = code.toChar()
                out.append(ch)
                if (ch == '>') {
                    return
                }
                if (out.length >= MAX_RESPONSE_BYTES) {
                    return
                }
            }
        }
    }

    private suspend fun attemptResync(): Boolean {
        return try {
            transport.write(byteArrayOf('\r'.code.toByte()))
            val discard = StringBuilder()
            val finished = withTimeoutOrNull(resyncTimeoutMs) {
                readUntilPrompt(discard)
                true
            } ?: false
            if (finished) {
                drainStaleIncomingBytes()
            }
            finished
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    private fun drainStaleIncomingBytes() {
        while (true) {
            val result = transport.incomingBytes.tryReceive()
            if (!result.isSuccess) break
        }
    }

    private fun recordTrace(
        command: String,
        rawResponse: String,
        durationMs: Long,
        timestampMs: Long,
        succeeded: Boolean
    ) {
        if (maxTraces <= 0) return
        synchronized(traceLock) {
            if (traceBuffer.size >= maxTraces) {
                traceBuffer.removeFirst()
            }
            traceBuffer.addLast(
                CommandTrace(
                    command = command,
                    rawResponse = rawResponse,
                    durationMs = durationMs.coerceAtLeast(0L),
                    timestampMs = timestampMs,
                    succeeded = succeeded
                )
            )
        }
    }

    private companion object {
        const val MAX_RESPONSE_BYTES = 65_536
    }
}
