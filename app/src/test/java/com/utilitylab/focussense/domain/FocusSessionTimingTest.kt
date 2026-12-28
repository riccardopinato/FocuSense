package com.utilitylab.focussense.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FocusSessionTimingTest {
    @Test
    fun monotonicElapsedIsBoundedByThePlannedDuration() {
        assertEquals(0L, FocusSessionTiming.elapsedSeconds(1000L, 999L, 300L))
        assertEquals(0L, FocusSessionTiming.elapsedSeconds(1000L, 1999L, 300L))
        assertEquals(29L, FocusSessionTiming.elapsedSeconds(1000L, 30000L, 300L))
        assertEquals(300L, FocusSessionTiming.elapsedSeconds(1000L, 301000L, 300L))
        assertEquals(300L, FocusSessionTiming.elapsedSeconds(1000L, 601000L, 300L))
    }

    @Test
    fun initialAndRepeatedTickDoNotCountAnotherObservedSecond() {
        var lastObserved = 0L
        var observations = 0
        for (elapsed in listOf(0L, 1L, 1L, 4L, 4L, 5L)) {
            if (FocusSessionTiming.shouldObserve(lastObserved, elapsed)) {
                lastObserved = elapsed
                observations++
            }
        }
        assertEquals(3, observations)
        assertFalse(FocusSessionTiming.shouldObserve(5L, 5L))
        assertFalse(FocusSessionTiming.shouldObserve(5L, 4L))
        assertTrue(FocusSessionTiming.shouldObserve(5L, 6L))
    }

    @Test
    fun storedDurationUsesStopSnapshotNotLaterWallClockOrSaveTime() {
        val stopped = FocusRuntimeSnapshot(elapsedSeconds = 120L, plannedSeconds = 300L)
        assertEquals(120L, FocusSessionTiming.storedDurationSeconds(stopped))
        assertEquals(300L, FocusSessionTiming.storedDurationSeconds(stopped.copy(elapsedSeconds = 301L)))
        assertEquals(0L, FocusSessionTiming.storedDurationSeconds(stopped.copy(elapsedSeconds = -1L)))
        assertEquals(0L, FocusSessionTiming.storedDurationSeconds(FocusRuntimeSnapshot()))
    }

    @Test
    fun processDeathRecoveryNeverInventsDurationBeyondPlanOrFromMissingTimestamps() {
        val start = 10_000_000L
        val planned = 1500L
        assertEquals(0L, FocusSessionTiming.recoveredDurationSeconds(start, null, planned))
        assertEquals(0L, FocusSessionTiming.recoveredDurationSeconds(start, start - 3_600_000L, planned))
        assertEquals(0L, FocusSessionTiming.recoveredDurationSeconds(start, start + 999, planned))
        assertEquals(120L, FocusSessionTiming.recoveredDurationSeconds(start, start + 120_000L, planned))
        assertEquals(1500L, FocusSessionTiming.recoveredDurationSeconds(start, start + 1_500_000L, planned))
        assertEquals(1500L, FocusSessionTiming.recoveredDurationSeconds(start, start + 7_200_000L, planned))
        assertEquals(0L, FocusSessionTiming.recoveredDurationSeconds(start, start + 7_200_000L, 0L))
        assertEquals(0L, FocusSessionTiming.recoveredDurationSeconds(start, start + 7_200_000L, -5L))
        assertEquals(0L, FocusSessionTiming.recoveredDurationSeconds(Long.MIN_VALUE, Long.MAX_VALUE, planned))
        assertEquals(0L, FocusSessionTiming.recoveredDurationSeconds(Long.MAX_VALUE, Long.MIN_VALUE, planned))
    }

    private data class FakeClock(var realtimeMs: Long, var wallMs: Long) {
        fun advance(realMs: Long, wallMs: Long = realMs) {
            realtimeMs += realMs
            this.wallMs += wallMs
        }
    }

    @Test
    fun wallClockForwardAndBackwardShiftsAndSaveLatencyCannotChangeAbandonedDuration() {
        for (wallShift in listOf(3_600_000L, -3_600_000L, 0L)) {
            val clock = FakeClock(realtimeMs = 50_000L, wallMs = 10_000_000L)
            val startedRealtime = clock.realtimeMs
            val startedWall = clock.wallMs
            clock.advance(realMs = 120_000L, wallMs = 120_000L + wallShift)
            val stoppedAt = clock.wallMs
            val stopped = FocusRuntimeSnapshot(
                elapsedSeconds = FocusSessionTiming.elapsedSeconds(startedRealtime, clock.realtimeMs, 300L),
                plannedSeconds = 300L
            )
            // Simulate save work that finishes long after session stop.
            clock.advance(realMs = 180_000L)
            val oldWallDuration = ((clock.wallMs - startedWall) / 1000L).coerceAtLeast(0L)
            assertFalse(oldWallDuration == 120L)
            if (wallShift >= 0L) {
                // Old wall-clock accounting could mark an aborted 120s session completed.
                assertEquals(
                    SessionStatus.COMPLETED,
                    FocusSessionTiming.completionStatus(SessionStatus.ABANDONED, oldWallDuration, 300L)
                )
            } else {
                assertEquals(0L, oldWallDuration)
            }
            val duration = FocusSessionTiming.storedDurationSeconds(stopped)
            assertEquals(120L, duration)
            // Civil history ends at the captured stop, never after save latency
            // and never before the start if the wall clock moved backwards.
            val historyEnd = FocusSessionTiming.wallEndTimestamp(startedWall, stoppedAt)
            assertEquals(if (wallShift < 0L) startedWall else stoppedAt, historyEnd)
            assertTrue(historyEnd >= startedWall)
            assertFalse(historyEnd == clock.wallMs)
            assertEquals(
                SessionStatus.ABANDONED,
                FocusSessionTiming.completionStatus(SessionStatus.ABANDONED, duration, 300L)
            )
        }
    }

    @Test
    fun existingNinetyPercentRuleAndInterruptedPriorityAreUnchanged() {
        assertEquals(SessionStatus.ABANDONED, FocusSessionTiming.completionStatus(SessionStatus.ABANDONED, 269L, 300L))
        assertEquals(SessionStatus.COMPLETED, FocusSessionTiming.completionStatus(SessionStatus.ABANDONED, 270L, 300L))
        assertEquals(SessionStatus.INTERRUPTED, FocusSessionTiming.completionStatus(SessionStatus.INTERRUPTED, 300L, 300L))
        assertEquals(SessionStatus.COMPLETED, FocusSessionTiming.completionStatus(SessionStatus.COMPLETED, 300L, 300L))
    }
}
