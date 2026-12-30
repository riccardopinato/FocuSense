package com.utilitylab.focussense.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.preferencesOf
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class PostureReminderPreferenceEditsTest {
    private val enabledKey = booleanPreferencesKey("posture_reminder_enabled")
    private val minutesKey = intPreferencesKey("posture_reminder_minutes")
    private val otherKey = intPreferencesKey("weekly_session_goal")

    private fun store() = MemoryStore(preferencesOf(
        enabledKey to false,
        minutesKey to 30,
        otherKey to 7
    ))

    @Test fun durationChoiceDoesNotUndoUnobservedEnable() = runTest {
        val store = store()
        // The two independently captured control intents arrive before UI
        // collection of either transaction; the second must not write false.
        store.writePostureReminder(enabled = true)
        store.writePostureReminder(minutes = 45)
        assertEquals(true, store.current[enabledKey])
        assertEquals(45, store.current[minutesKey])
        assertEquals(7, store.current[otherKey])
    }

    @Test fun enableDoesNotUndoUnobservedDuration() = runTest {
        val store = store()
        store.writePostureReminder(minutes = 45)
        store.writePostureReminder(enabled = true)
        assertEquals(true, store.current[enabledKey])
        assertEquals(45, store.current[minutesKey])
        assertEquals(7, store.current[otherKey])
    }

    @Test fun independentDurationKeepsLimitsAndCompoundUpdateStillWorks() = runTest {
        val store = store()
        store.writePostureReminder(enabled = true)
        store.writePostureReminder(minutes = -1)
        assertEquals(10, store.current[minutesKey])
        assertEquals(true, store.current[enabledKey])
        store.writePostureReminder(minutes = 500)
        assertEquals(120, store.current[minutesKey])
        assertEquals(true, store.current[enabledKey])
        store.writePostureReminder(enabled = false, minutes = 20)
        assertEquals(false, store.current[enabledKey])
        assertEquals(20, store.current[minutesKey])
        assertEquals(7, store.current[otherKey])
    }

    // DataStore's edit extension calls updateData with the real Preferences
    // transform. A serialized in-memory store exposes exactly what each
    // completed transaction writes without disk or Android dependencies.
    private class MemoryStore(initial: Preferences) : DataStore<Preferences> {
        private val snapshots = MutableStateFlow(initial)
        override val data: Flow<Preferences> = snapshots
        val current: Preferences get() = snapshots.value

        override suspend fun updateData(
            transform: suspend (t: Preferences) -> Preferences
        ): Preferences {
            return transform(snapshots.value).also { snapshots.value = it }
        }
    }
}
