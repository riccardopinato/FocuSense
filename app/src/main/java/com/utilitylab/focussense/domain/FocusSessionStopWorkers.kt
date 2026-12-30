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

/** Optional reminder delivery cannot crash the live focus timer. A failed
 * platform post is not evidence that a reminder was posted. Fatal errors and
 * coroutine cancellation are not converted into ordinary reminder failure.
 */
internal suspend fun postOptionalSessionReminder(post: () -> Unit): Boolean {
    currentCoroutineContext().ensureActive()
    return try {
        post()
        true
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        currentCoroutineContext().ensureActive()
        false
    }
}

/** A calibration read is optional; ordinary read failure keeps the generic profile. */
internal suspend fun loadOptionalSessionProfile(
    load: suspend () -> PersonalFocusProfile
): PersonalFocusProfile? {
    currentCoroutineContext().ensureActive()
    return try {
        val loaded = load()
        currentCoroutineContext().ensureActive()
        loaded
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        currentCoroutineContext().ensureActive()
        null
    }
}

/** Called on the service main thread alongside session admission and terminal claim. */
internal fun mayPublishSessionProfile(
    requestedId: Long,
    currentSessionId: Long,
    admittedSessionId: Long?,
    terminalClaimed: Boolean
): Boolean = requestedId > 0L && requestedId == currentSessionId &&
    requestedId == admittedSessionId && !terminalClaimed
