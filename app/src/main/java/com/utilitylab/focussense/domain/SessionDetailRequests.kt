package com.utilitylab.focussense.domain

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

    fun close() { current = null }

    fun invalidate(sessionId: Long): Boolean {
        if (current?.sessionId != sessionId) return false
        close()
        return true
    }
}
