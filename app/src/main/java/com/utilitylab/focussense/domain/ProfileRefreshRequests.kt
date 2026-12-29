package com.utilitylab.focussense.domain

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Main-thread confined latest-request fence for optional calibration reads.
 * A newer request supersedes every older result, including after a failure.
 * Only a successful current read updates the last valid profile.
 */
internal class ProfileRefreshRequests {
    private var latestSerial = 0L

    suspend fun refresh(
        load: suspend () -> PersonalFocusProfile,
        publish: (PersonalFocusProfile) -> Unit,
        onFailure: () -> Unit = {}
    ) {
        currentCoroutineContext().ensureActive()
        val serial = ++latestSerial
        val loaded = try {
            load()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            if (serial == latestSerial) onFailure()
            return
        }
        // A non-cooperative read may return after its caller was cancelled.
        currentCoroutineContext().ensureActive()
        if (serial == latestSerial) publish(loaded)
    }
}
