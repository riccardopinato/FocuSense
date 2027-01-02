package com.utilitylab.focussense.domain

import androidx.datastore.core.CorruptionException
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class PreferenceStatus { LOADING, CURRENT, RETRYING, STALE, UNAVAILABLE }

data class PreferenceSnapshot<T>(
    val value: T? = null,
    val status: PreferenceStatus = PreferenceStatus.LOADING,
    val retryAfterMs: Long? = null,
    val corrupted: Boolean = false
) {
    val currentValue: T? get() = value.takeIf { status == PreferenceStatus.CURRENT }
    val failed: Boolean get() = status == PreferenceStatus.STALE || status == PreferenceStatus.UNAVAILABLE
}

private sealed interface PreferenceEvent<out T> {
    data class Available<T>(val value: T): PreferenceEvent<T>
    data class Failed(val retryAfterMs: Long?, val corrupted: Boolean): PreferenceEvent<Nothing>
}

/** One application-owned observer; never replaces unread data with defaults. */
internal class PreferenceReadRecovery<T>(scope: CoroutineScope, source: Flow<T>) {
    private val retryRequests = MutableStateFlow(0L)
    private val _snapshot = MutableStateFlow(PreferenceSnapshot<T>())
    val snapshot = _snapshot.asStateFlow()

    init {
        scope.launch {
            while (true) {
                var terminal = false
                var failures = 0
                source.map<T, PreferenceEvent<T>> {
                    failures = 0
                    PreferenceEvent.Available(it)
                }.retryWhen { failure, _ ->
                    if (failure !is IOException || failure is CorruptionException || failures >= 3) false
                    else {
                        val wait = 1000L shl failures
                        failures++
                        emit(PreferenceEvent.Failed(wait, false))
                        delay(wait)
                        true
                    }
                }.catch { failure ->
                    if (failure is IOException) emit(PreferenceEvent.Failed(null, failure is CorruptionException))
                    else throw failure
                }.collect { event ->
                    when (event) {
                        is PreferenceEvent.Available -> _snapshot.value = PreferenceSnapshot(event.value, PreferenceStatus.CURRENT)
                        is PreferenceEvent.Failed -> {
                            val value = _snapshot.value.value
                            if (event.retryAfterMs != null) {
                                _snapshot.value = PreferenceSnapshot(value, PreferenceStatus.RETRYING, event.retryAfterMs)
                            } else {
                                terminal = true
                                // Read the generation BEFORE publishing terminal state. An
                                // immediate Retry cannot be lost between publication and wait.
                                val generation = retryRequests.value
                                _snapshot.value = PreferenceSnapshot(value,
                                    if (value == null) PreferenceStatus.UNAVAILABLE else PreferenceStatus.STALE,
                                    corrupted = event.corrupted)
                                retryRequests.first { it != generation }
                                _snapshot.value = PreferenceSnapshot(value, PreferenceStatus.RETRYING)
                            }
                        }
                    }
                }
                // DataStore normally never completes; a finite test source may.
                if (!terminal) break
            }
        }
    }

    fun retry() {
        if (_snapshot.value.failed) retryRequests.update { it + 1L }
    }
}
