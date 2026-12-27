package com.utilitylab.focussense.domain

import kotlinx.coroutines.Job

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
