package com.utilitylab.focussense.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.utilitylab.focussense.data.local.AppDatabase
import com.utilitylab.focussense.data.local.SensorSampleEntity
import com.utilitylab.focussense.domain.FocusRuntimeSnapshot
import com.utilitylab.focussense.domain.SessionStatus
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TerminalPersistenceTest {
    private lateinit var db: AppDatabase
    private lateinit var repo: FocusRepository

    @Before fun setup() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java
        ).build()
        repo = FocusRepository(db)
    }

    @After fun close() { db.close() }

    @Test fun terminalRetryAndProcessDeathRecoveryPreserveCommittedHistory() = runBlocking {
        val id = repo.createSession(25)
        val start = db.focusSessionDao().getById(id)!!.startedAt
        assertTrue(repo.finalizeSession(id,
            runtime = FocusRuntimeSnapshot(elapsedSeconds = 600, plannedSeconds = 1500),
            stoppedAt = start + 600_000, requestedStatus = SessionStatus.INTERRUPTED))
        assertTrue(repo.saveSelfRatings(id, 4, 3, "Preserve"))
        val committed = db.focusSessionDao().getById(id)!!
        assertEquals(SessionStatus.INTERRUPTED.name, committed.sessionStatusKey)
        assertEquals(600L, committed.actualDurationSeconds)
        assertTrue(repo.finalizeSession(id,
            runtime = FocusRuntimeSnapshot(elapsedSeconds = 1500, plannedSeconds = 1500),
            stoppedAt = start + 1_500_000, requestedStatus = SessionStatus.COMPLETED))
        assertEquals(committed, db.focusSessionDao().getById(id))
        assertFalse(repo.finalizeSession(Long.MAX_VALUE,
            runtime = FocusRuntimeSnapshot(elapsedSeconds = 0, plannedSeconds = 1500),
            stoppedAt = start, requestedStatus = SessionStatus.INTERRUPTED))


        // Existing unfinished row after a process death and forward wall-clock
        // jump: keep civil time, but never persist more than the planned 25 min.
        val unfinishedId = repo.createSession(25)
        val unfinishedStart = db.focusSessionDao().getById(unfinishedId)!!.startedAt
        val lastSample = unfinishedStart + 7_200_000L
        repo.addSample(SensorSampleEntity(
            sessionId = unfinishedId, timestamp = lastSample,
            noiseDbfs = -60f, lightLux = 100f, motionIndex = 0f,
            gyroMagnitude = 0f, deviceStable = true, faceUp = true
        ))
        val noSampleId = repo.createSession(5)
        assertEquals(2, repo.recoverUnfinishedSessions())
        val recovered = db.focusSessionDao().getById(unfinishedId)!!
        assertEquals(lastSample, recovered.endedAt)
        assertEquals(1500L, recovered.actualDurationSeconds)
        assertEquals(SessionStatus.INTERRUPTED.name, recovered.sessionStatusKey)
        assertNull(recovered.focusScore)
        assertNull(recovered.environmentScore)
        assertNull(recovered.integrityScore)
        assertEquals(0, recovered.growthPoints)
        val noSample = db.focusSessionDao().getById(noSampleId)!!
        assertEquals(noSample.startedAt, noSample.endedAt)
        assertEquals(0L, noSample.actualDurationSeconds)
        assertEquals(0, repo.recoverUnfinishedSessions())
        assertEquals(committed, db.focusSessionDao().getById(id))
        assertEquals(recovered, db.focusSessionDao().getById(unfinishedId))

        // The existing workflow explicitly runs this single integrated test.
        // Extend its terminal persistence assertions without changing the CI test count.
        ratingWritesRequireTerminalRowAndPreserveUnrelatedFields()
    }

    private suspend fun ratingWritesRequireTerminalRowAndPreserveUnrelatedFields() {
        val id = repo.createSession(25)
        val dao = db.focusSessionDao()
        val active = dao.getById(id)!!
        assertFalse(repo.saveSelfRatings(id, 5, 3, "active"))
        assertEquals(active, dao.getById(id))
        assertFalse(repo.saveSelfRatings(Long.MAX_VALUE, 4, null, "missing"))
        val terminal = active.copy(
            endedAt = active.startedAt + 600_000L,
            actualDurationSeconds = 600L,
            focusScore = 85,
            integrityScore = 80,
            sessionStatusKey = SessionStatus.COMPLETED.name,
            growthPoints = 50
        )
        dao.update(terminal)
        assertTrue(repo.saveSelfRatings(id, 9, -2, "x".repeat(501)))
        val rated = terminal.copy(selfFocusRating = 5, postureRating = 1, note = "x".repeat(500))
        assertEquals(rated, dao.getById(id))
        assertTrue(repo.saveSelfRatings(id, 9, -2, "x".repeat(501)))
        assertEquals(rated, dao.getById(id))
        assertTrue(repo.deleteCompletedSession(rated))
        assertFalse(repo.saveSelfRatings(id, 4, null, "deleted"))
        assertNull(dao.getById(id))
    }
}
