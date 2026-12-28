package com.utilitylab.focussense.domain

import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Cancel both workers before cleanup or awaiting either; call only from a sibling job. */
internal suspend fun cancelAndAwaitSessionWorkers(
    tick: Job?,
    posture: Job?,
    onCancelled: () -> Unit = {}
) {
    tick?.cancel()
    posture?.cancel()
    onCancelled()
    tick?.join()
    posture?.join()
}

/** A failed live tick requests normal sibling teardown; cancellation is not a fault. */
internal suspend fun runCriticalSessionWorker(
    onFailure: () -> Unit,
    work: suspend () -> Unit
) {
    try {
        work()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        // A concurrent manual stop/destruction can already have cancelled us.
        currentCoroutineContext().ensureActive()
        onFailure()
    }
}
