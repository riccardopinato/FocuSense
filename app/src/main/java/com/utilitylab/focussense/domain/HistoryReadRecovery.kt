package com.utilitylab.focussense.domain

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.flow.update

enum class HistoryReadAvailability(
    val hasEmission: Boolean,
    val isCurrent: Boolean,
    val failed: Boolean
) {
    INITIAL_LOADING(false, false, false),
    AVAILABLE(true, true, false),
    UNAVAILABLE(false, false, true),
    REFRESHING(true, false, false),
    STALE(true, false, true)
}

/**
 * Protects the single shared history observer, not its consumers or storage.
 * Keep its last genuine emission, clearly distinguishing unavailable, stale
 * and refreshing data. Never invent empty data or rewrite the database.
 */
internal class HistoryReadRecovery {
    private val retryRequests = MutableStateFlow(0L)
    private val _availability = MutableStateFlow(HistoryReadAvailability.INITIAL_LOADING)
    val availability = _availability.asStateFlow()
    private var hasEmission = false

    fun <T> observe(source: Flow<T>): Flow<T> =
        source.onStart {
            _availability.value = if (hasEmission) HistoryReadAvailability.REFRESHING
            else HistoryReadAvailability.INITIAL_LOADING
        }.transform { value ->
            // The shared history receives the actual value before the UI is
            // allowed to treat it as available, including a real empty list.
            emit(value)
            hasEmission = true
            _availability.value = HistoryReadAvailability.AVAILABLE
        }.retryWhen { cause, _ ->
            if (cause is CancellationException || cause !is Exception) {
                false
            } else {
                val failedAttempt = retryRequests.value
                _availability.value = if (hasEmission) HistoryReadAvailability.STALE
                else HistoryReadAvailability.UNAVAILABLE
                retryRequests.first { it != failedAttempt }
                true
            }
        }

    fun retry() {
        if (_availability.value.failed) retryRequests.update { it + 1L }
    }
}
