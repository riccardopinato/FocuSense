package com.utilitylab.focussense.domain

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Main-thread selection tokens keep a delayed read or rating refresh from
 * reopening a closed/deleted detail or replacing a newer detail.
 */
internal class SessionDetailRequests {
    internal data class Ticket(val sessionId: Long, val serial: Long)
    private var nextSerial = 0L
    private var current: Ticket? = null

    fun open(sessionId: Long): Ticket =
        Ticket(sessionId, ++nextSerial).also { current = it }

    fun currentFor(sessionId: Long): Ticket? = current?.takeIf { it.sessionId == sessionId }

    fun accepts(ticket: Ticket): Boolean = current == ticket

    /**
     * Room reads may fail or return a missing row. Only the current ticket may
     * publish either outcome, and caller cancellation is never a read error.
     */
    suspend fun <T> read(
        ticket: Ticket,
        load: suspend () -> T?,
        publish: (T?) -> Unit,
        onFailure: () -> Unit
    ) {
        currentCoroutineContext().ensureActive()
        if (!accepts(ticket)) return
        val result = try {
            load()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            if (accepts(ticket)) onFailure()
            return
        }
        currentCoroutineContext().ensureActive()
        if (accepts(ticket)) publish(result)
    }

    fun close() { current = null }

    fun invalidate(sessionId: Long): Boolean {
        if (current?.sessionId != sessionId) return false
        close()
        return true
    }
}
