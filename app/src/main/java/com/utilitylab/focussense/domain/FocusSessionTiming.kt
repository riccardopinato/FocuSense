package com.utilitylab.focussense.domain

/** Session duration is monotonic. Wall-clock time remains presentation/history metadata. */
internal object FocusSessionTiming {
    fun elapsedSeconds(
        startedRealtimeMs: Long,
        nowRealtimeMs: Long,
        plannedSeconds: Long
    ): Long = ((nowRealtimeMs - startedRealtimeMs).coerceAtLeast(0L) / 1000L)
        .coerceAtMost(plannedSeconds.coerceAtLeast(0L))

    /** A zero/duplicate tick is not another elapsed second; missed ticks are not inferred. */
    fun shouldObserve(lastObservedSecond: Long, elapsedSeconds: Long): Boolean =
        elapsedSeconds > lastObservedSecond

    /** Keep final persisted duration in the same bounds as the live timer. */
    fun storedDurationSeconds(runtime: FocusRuntimeSnapshot): Long =
        runtime.elapsedSeconds.coerceIn(0L, runtime.plannedSeconds.coerceAtLeast(0L))

    /**
     * Process-death recovery has only persisted wall timestamps, not the live
     * monotonic clock. Preserve a bounded estimate, never an impossible
     * duration beyond the planned session, even after a wall-clock jump.
     */
    fun recoveredDurationSeconds(startedAtMs: Long, lastSampleMs: Long?, plannedSeconds: Long): Long {
        if (lastSampleMs == null || lastSampleMs <= startedAtMs || plannedSeconds <= 0L) return 0L
        val elapsedMs = try {
            Math.subtractExact(lastSampleMs, startedAtMs)
        } catch (_: ArithmeticException) {
            // Corrupt/saturated timestamps cannot supply a useful estimate.
            return 0L
        }
        return (elapsedMs / 1000L).coerceAtMost(plannedSeconds)
    }

    /** Preserve actual civil stop time, without a reversed history interval after clock rollback. */
    fun wallEndTimestamp(startedAtMs: Long, stoppedAtMs: Long): Long =
        stoppedAtMs.coerceAtLeast(startedAtMs)

    /** Preserve the product's existing 90% completion rule, using monotonic duration. */
    fun completionStatus(
        requestedStatus: SessionStatus,
        actualSeconds: Long,
        plannedSeconds: Long
    ): SessionStatus {
        val completionRatio = if (plannedSeconds <= 0L) 1f
        else actualSeconds.toFloat() / plannedSeconds
        return when {
            requestedStatus == SessionStatus.INTERRUPTED -> SessionStatus.INTERRUPTED
            requestedStatus == SessionStatus.COMPLETED || completionRatio >= .90f -> SessionStatus.COMPLETED
            else -> SessionStatus.ABANDONED
        }
    }
}
