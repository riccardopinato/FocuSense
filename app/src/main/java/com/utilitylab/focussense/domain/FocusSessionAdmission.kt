package com.utilitylab.focussense.domain

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * One process-local admission owner across recreated view models and the
 * foreground service. A dispatched start reserves its exact session until
 * that service instance finishes teardown; ACTIVE alone is too late.
 */
class FocusSessionAdmission {
    private enum class Phase { IDLE, RECOVERING, PREPARING, DISPATCHED, RUNNING }
    private var phase = Phase.IDLE
    private var generation = 0L
    private var sessionId: Long? = null
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    @Synchronized
    fun beginStart(): Long? = begin(Phase.PREPARING)

    @Synchronized
    fun beginRecovery(): Long? = begin(Phase.RECOVERING)

    private fun begin(next: Phase): Long? {
        if (phase != Phase.IDLE) return null
        generation++
        phase = next
        _busy.value = true
        return generation
    }

    @Synchronized
    fun prepared(ticket: Long, id: Long): Boolean {
        if (phase != Phase.PREPARING || ticket != generation || id <= 0L) return false
        sessionId = id
        phase = Phase.DISPATCHED
        return true
    }

    @Synchronized
    fun acceptServiceStart(id: Long): Boolean {
        if (phase != Phase.DISPATCHED || sessionId != id) return false
        phase = Phase.RUNNING
        return true
    }

    enum class StopDecision { OWNED_SESSION, THIS_START_REQUEST_ONLY, IGNORE }

    /** An unowned STOP must not set the service's stopping flag or release
     * another request's reservation. Android can stop only that startId. */
    @Synchronized
    fun stopDecision(serviceOwnerId: Long?, requestedId: Long?): StopDecision =
        when {
            serviceOwnerId == null -> StopDecision.THIS_START_REQUEST_ONLY
            phase == Phase.RUNNING && sessionId == serviceOwnerId &&
                requestedId == serviceOwnerId -> StopDecision.OWNED_SESSION
            else -> StopDecision.IGNORE
        }

    @Synchronized
    fun cancelBeforeDispatch(ticket: Long) {
        if (ticket == generation &&
            (phase == Phase.PREPARING || phase == Phase.DISPATCHED)) release()
    }

    @Synchronized
    fun finishRecovery(ticket: Long) {
        if (ticket == generation && phase == Phase.RECOVERING) release()
    }

    @Synchronized
    fun finishService(id: Long) {
        if (phase == Phase.RUNNING && sessionId == id) release()
    }

    private fun release() {
        sessionId = null
        phase = Phase.IDLE
        _busy.value = false
    }
}
