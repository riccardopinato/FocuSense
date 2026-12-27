package com.utilitylab.focussense.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.utilitylab.focussense.data.local.AppDatabase
import com.utilitylab.focussense.data.local.FocusSessionEntity
import com.utilitylab.focussense.data.local.SensorSampleEntity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HistoryDeletionTest {
    private lateinit var db: AppDatabase
    private lateinit var repo: FocusRepository

    @Before fun setup() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java
        ).build()
        repo = FocusRepository(db)
    }

    @After fun close() { db.close() }

    @Test fun activeAndStaleIdentityAreRejectedButCompletedSessionDeletesOnce() = runBlocking {
        val dao = db.focusSessionDao()
        val active = FocusSessionEntity(
            startedAt = 100L, plannedDurationMinutes = 25, sessionStatusKey = "ACTIVE"
        )
        val id = dao.insert(active)
        val expected = active.copy(id = id)
        repo.addSample(SensorSampleEntity(
            sessionId = id, timestamp = 150L, noiseDbfs = -20f, lightLux = 1f,
            motionIndex = 0f, gyroMagnitude = 0f, deviceStable = true, faceUp = true
        ))

        assertFalse(repo.deleteCompletedSession(expected))
        assertEquals(0, dao.deleteCompletedByIdentity(id, 100L, 200L))
        assertEquals(expected, dao.getById(id))
        assertEquals(1, repo.samples(id).size)

        val completed = expected.copy(endedAt = 200L, sessionStatusKey = "COMPLETED")
        dao.update(completed)
        assertFalse(repo.deleteCompletedSession(expected))
        assertFalse(repo.deleteCompletedSession(completed.copy(startedAt = 99L)))
        assertFalse(repo.deleteCompletedSession(completed.copy(endedAt = 201L)))
        assertEquals(completed, dao.getById(id))
        assertEquals(1, repo.samples(id).size)
        assertTrue(repo.deleteCompletedSession(completed))
        assertFalse(repo.deleteCompletedSession(completed))
        assertNull(dao.getById(id))
        assertTrue(repo.samples(id).isEmpty())
    }

    @Test fun failedDispatchCleanupRemainsAvailableForUnfinishedSession() = runBlocking {
        val id = repo.createSession(25)
        assertNotNull(db.focusSessionDao().getById(id))
        repo.deleteSession(id)
        assertNull(db.focusSessionDao().getById(id))
    }
}
