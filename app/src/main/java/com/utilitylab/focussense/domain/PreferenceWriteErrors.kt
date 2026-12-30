package com.utilitylab.focussense.domain

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Ordinary local preference writes may fail without terminating the UI scope. */
class PreferenceWriteErrors {
    private val _failed = MutableStateFlow(false)
    val failed = _failed.asStateFlow()

    suspend fun save(write: suspend () -> Unit) {
        try {
            write()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // The persisted flow remains authoritative. Never replay, replace,
            // or reset other settings after an uncertain write.
            _failed.value = true
        }
        // A successful unrelated write must not hide an earlier failure.
    }

    fun dismiss() {
        _failed.value = false
    }
}
