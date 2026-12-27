package com.utilitylab.focussense.domain

import org.junit.Assert.*
import com.utilitylab.focussense.domain.FocusSessionAdmission.StopDecision
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class FocusSessionAdmissionTest {
    @Test
    fun concurrentStartsHaveOnlyOnePreparationOwner() {
        val gate = FocusSessionAdmission()
        val ready = CountDownLatch(2)
        val go = CountDownLatch(1)
        val tickets = java.util.Collections.synchronizedList(mutableListOf<Long?>())
        val threads = List(2) {
            thread {
                ready.countDown()
                check(go.await(5, TimeUnit.SECONDS))
                tickets.add(gate.beginStart())
            }
        }
        assertTrue(ready.await(5, TimeUnit.SECONDS))
        go.countDown()
        threads.forEach { it.join(5_000) }
        assertTrue(threads.none { it.isAlive })
        assertEquals(2, tickets.size)
        assertEquals(1, tickets.count { it != null })
        assertTrue(gate.busy.value)
    }

    @Test
    fun dispatchWindowAndTeardownRemainExclusive() {
        val gate = FocusSessionAdmission()
        val ticket = gate.beginStart()!!
        assertNull(gate.beginRecovery())
        assertNull(gate.beginStart())
        assertTrue(gate.prepared(ticket, 17))
        assertNull(gate.beginStart())
        assertFalse(gate.acceptServiceStart(18))
        assertTrue(gate.acceptServiceStart(17))
        assertFalse(gate.acceptServiceStart(17))
        gate.cancelBeforeDispatch(ticket)
        gate.finishService(18)
        assertTrue(gate.busy.value)
        assertNull(gate.beginStart())
        gate.finishService(17)
        assertFalse(gate.busy.value)
        assertNotNull(gate.beginStart())
    }

    @Test
    fun dispatchFailureReleasesOnlyTheMatchingTicket() {
        val gate = FocusSessionAdmission()
        val first = gate.beginStart()!!
        assertTrue(gate.prepared(first, 22))
        gate.cancelBeforeDispatch(first)
        val second = gate.beginStart()!!
        gate.cancelBeforeDispatch(first)
        assertFalse(gate.prepared(first, 23))
        assertTrue(gate.prepared(second, 24))
        assertFalse(gate.acceptServiceStart(22))
        assertTrue(gate.acceptServiceStart(24))
        gate.finishService(22)
        assertTrue(gate.busy.value)
        gate.finishService(24)
        assertFalse(gate.busy.value)
    }

    @Test
    fun recoveryCannotOverlapSessionCreation() {
        val gate = FocusSessionAdmission()
        val recovery = gate.beginRecovery()!!
        assertNull(gate.beginStart())
        assertNull(gate.beginRecovery())
        gate.finishRecovery(recovery)
        val start = gate.beginStart()!!
        gate.finishRecovery(recovery)
        assertTrue(gate.prepared(start, 31))
        assertTrue(gate.acceptServiceStart(31))
        assertNull(gate.beginRecovery())
        gate.finishService(31)
        assertNotNull(gate.beginRecovery())
    }

    @Test
    fun staleProcessIntentCannotStartUnownedSession() {
        val gate = FocusSessionAdmission()
        assertFalse(gate.acceptServiceStart(17))
        assertFalse(gate.busy.value)
        val ticket = gate.beginStart()!!
        gate.cancelBeforeDispatch(ticket)
        assertFalse(gate.busy.value)
    }

    @Test
    fun stopBeforeStartDoesNotConsumeDispatchedReservation() {
        val gate = FocusSessionAdmission()
        val ticket = gate.beginStart()!!
        assertTrue(gate.prepared(ticket, 55))
        // STOP delivered to an ownerless service while a newer START is
        // pending: only Android's matching startId may be stopped.
        assertEquals(StopDecision.THIS_START_REQUEST_ONLY, gate.stopDecision(null, 54))
        assertTrue(gate.busy.value)
        assertNull(gate.beginStart())
        assertTrue(gate.acceptServiceStart(55))
        assertEquals(StopDecision.IGNORE, gate.stopDecision(55, 54))
        assertEquals(StopDecision.IGNORE, gate.stopDecision(55, null))
        assertEquals(StopDecision.OWNED_SESSION, gate.stopDecision(55, 55))
        gate.finishService(55)
        assertFalse(gate.busy.value)
    }

    @Test
    fun failedServiceStartupKeepsAdmissionUntilOwnedTeardown() {
        val gate = FocusSessionAdmission()
        val first = gate.beginStart()!!
        assertTrue(gate.prepared(first, 77))
        assertTrue(gate.acceptServiceStart(77))
        // Even after the active runtime is cleared on startup failure, no
        // second owner may enter until that same service reaches teardown.
        assertNull(gate.beginStart())
        assertNull(gate.beginRecovery())
        assertEquals(StopDecision.OWNED_SESSION, gate.stopDecision(77, 77))
        gate.finishService(77)
        val recovery = gate.beginRecovery()!!
        assertNull(gate.beginStart())
        gate.finishRecovery(recovery)
        val next = gate.beginStart()!!
        assertTrue(gate.prepared(next, 78))
        assertTrue(gate.acceptServiceStart(78))
        gate.finishService(77)
        assertEquals(StopDecision.IGNORE, gate.stopDecision(78, 77))
        assertTrue(gate.busy.value)
        gate.finishService(78)
        assertFalse(gate.busy.value)
    }
}
