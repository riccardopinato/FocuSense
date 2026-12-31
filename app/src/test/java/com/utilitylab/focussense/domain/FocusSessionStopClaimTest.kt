package com.utilitylab.focussense.domain

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class FocusSessionStopClaimTest {
    @Test
    fun timerManualStopAndDestroyCompeteForExactlyOneTerminalOwner() {
        repeat(50) {
            val claim = FocusSessionStopClaim()
            val ready = CountDownLatch(3)
            val go = CountDownLatch(1)
            val outcomes = java.util.Collections.synchronizedList(mutableListOf<Boolean>())
            val contenders = List(3) {
                thread {
                    ready.countDown()
                    check(go.await(5, TimeUnit.SECONDS))
                    outcomes.add(claim.tryClaim())
                }
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS))
            go.countDown()
            contenders.forEach { it.join(5_000) }
            assertTrue(contenders.none { it.isAlive })
            assertEquals(3, outcomes.size)
            assertEquals(1, outcomes.count { it })
            assertTrue(claim.isClaimed())
            assertFalse(claim.tryClaim())
        }
    }

    @Test
    fun startupFailureAndUnexpectedDestroyCannotBothOwnFinalization() {
        val claim = FocusSessionStopClaim()
        assertFalse(claim.isClaimed())
        assertTrue(claim.tryClaim())
        assertTrue(claim.isClaimed())
        assertFalse(claim.tryClaim())
        // A newly created service instance is independent.
        assertFalse(FocusSessionStopClaim().isClaimed())
    }
    @Test
    fun timerCanRequestSiblingTeardownAndWorkersFinishBeforeFinalization() = runBlocking {
        withTimeout(5_000) {
            val ownerScope = this
            val events = mutableListOf<String>()
            val timerReady = CompletableDeferred<Unit>()
            val releaseTimer = CompletableDeferred<Unit>()
            val postureStarted = CompletableDeferred<Unit>()
            val finished = CompletableDeferred<Unit>()
            lateinit var tick: kotlinx.coroutines.Job
            val posture = launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    postureStarted.complete(Unit)
                    awaitCancellation()
                } finally {
                    events.add("posture stopped")
                }
            }
            tick = launch {
                try {
                    timerReady.complete(Unit)
                    releaseTimer.await()
                    // As in the service, terminal work is a sibling, not
                    // awaited by the requesting timer.
                    ownerScope.launch {
                        cancelAndAwaitSessionWorkers(tick, posture)
                        assertTrue(tick.isCompleted)
                        assertTrue(posture.isCompleted)
                        events.add("finalize")
                        finished.complete(Unit)
                    }
                } finally {
                    events.add("tick stopped")
                }
            }
            timerReady.await()
            postureStarted.await()
            releaseTimer.complete(Unit)
            finished.await()
            assertEquals(setOf("tick stopped", "posture stopped"), events.dropLast(1).toSet())
            assertEquals("finalize", events.last())
        }
    }
    @Test
    fun manualStopCancelsOldTickAndPostureBeforeNextSessionCanProceed() = runBlocking {
        withTimeout(5_000) {
            val stopped = mutableListOf<String>()
            val tick = launch(start = CoroutineStart.UNDISPATCHED) {
                try { awaitCancellation() } finally { stopped.add("tick") }
            }
            val posture = launch(start = CoroutineStart.UNDISPATCHED) {
                try { awaitCancellation() } finally { stopped.add("posture") }
            }
            var cleanupRan = false
            cancelAndAwaitSessionWorkers(tick, posture) {
                assertTrue(tick.isCancelled && posture.isCancelled)
                cleanupRan = true
            }
            assertTrue(cleanupRan)
            assertTrue(tick.isCancelled && tick.isCompleted)
            assertTrue(posture.isCancelled && posture.isCompleted)
            assertEquals(setOf("tick", "posture"), stopped.toSet())
        }
    }
    @Test
    fun destructionBeforePersistenceDoesNotReleaseAdmission() {
        val claim = FocusSessionStopClaim()
        assertTrue(claim.tryClaim())
        assertFalse(claim.finishDestruction())
        assertTrue(claim.isDestroyed())
        assertFalse(claim.tryClaim())
        assertTrue(claim.finishPersistence())
        assertFalse(claim.finishPersistence())
        assertFalse(claim.finishDestruction())
    }

    @Test
    fun persistenceBeforeDestructionDoesNotReleaseAdmission() {
        val claim = FocusSessionStopClaim()
        assertTrue(claim.tryClaim())
        assertFalse(claim.finishPersistence())
        assertTrue(claim.finishDestruction())
        assertFalse(claim.finishPersistence())
        assertFalse(claim.finishDestruction())
    }

    @Test
    fun destroyedWorkerScopeCannotCancelAlreadyClaimedTerminalPersistence() = runBlocking {
        withTimeout(5_000) {
            val claim = FocusSessionStopClaim()
            val workers = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob())
            val terminal = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob())
            val began = CompletableDeferred<Unit>()
            val allowSave = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Boolean>()
            try {
                assertTrue(claim.tryClaim())
                terminal.launch {
                    began.complete(Unit)
                    allowSave.await()
                    release.complete(claim.finishPersistence())
                }
                began.await()
                // onDestroy cancels only workers; admission not yet free.
                workers.coroutineContext[kotlinx.coroutines.Job]!!.cancel()
                assertFalse(claim.finishDestruction())
                assertFalse(release.isCompleted)
                allowSave.complete(Unit)
                assertTrue(release.await())
                assertFalse(claim.finishDestruction())
            } finally {
                workers.coroutineContext[kotlinx.coroutines.Job]!!.cancel()
                terminal.coroutineContext[kotlinx.coroutines.Job]!!.cancel()
            }
        }
    }

    @Test
    fun liveTickNormalCompletionDoesNotRequestInterruption() = runBlocking {
        var requests = 0
        runCriticalSessionWorker(onFailure = { requests++ }) { Unit }
        assertEquals(0, requests)
    }

    @Test
    fun liveTickFailureRequestsExactlyOneInterruptedTerminalPath() = runBlocking {
        var requests = 0
        var progressed = false
        fun insertSample(): Unit = throw IllegalStateException("synthetic sample insert failure")
        runCriticalSessionWorker(onFailure = { requests++ }) {
            insertSample()
            progressed = true
        }
        assertEquals(1, requests)
        assertFalse(progressed)
    }

    @Test
    fun workerCancellationIsRethrownAndDoesNotRequestInterruption() = runBlocking {
        var requests = 0
        try {
            runCriticalSessionWorker(onFailure = { requests++ }) {
                throw CancellationException("manual stop")
            }
            fail("Cancellation must escape the worker")
        } catch (_: CancellationException) {
            assertEquals(0, requests)
        }
    }

    @Test
    fun cancelledTickWithConcurrentFailureDoesNotRequestAnotherStop() = runBlocking {
        var requests = 0
        val worker = launch {
            runCriticalSessionWorker(onFailure = { requests++ }) {
                coroutineContext[Job]!!.cancel()
                throw IllegalStateException("synthetic late Room failure")
            }
        }
        worker.join()
        assertTrue(worker.isCancelled)
        assertEquals(0, requests)
    }

    @Test
    fun failedOptionalReminderDoesNotInterruptTimerOrCountUnpostedReminder() = runBlocking {
        var attempts = 0
        var posted = 0
        var timerTicks = 0
        repeat(3) { attempt ->
            if (postOptionalSessionReminder {
                    attempts++
                    if (attempt == 1) throw SecurityException("synthetic platform notification failure")
                }) {
                posted++
            }
            // The session worker continues its own normal progression.
            timerTicks++
        }
        assertEquals(3, attempts)
        assertEquals(2, posted)
        assertEquals(3, timerTicks)
    }

    @Test
    fun optionalReminderCancellationAndFatalFailureRemainTransparent() = runBlocking {
        val cancellation = CancellationException("service stopping")
        val fatal = AssertionError("fatal platform failure")
        assertSame(cancellation, runCatching {
            postOptionalSessionReminder { throw cancellation }
        }.exceptionOrNull())
        assertSame(fatal, runCatching {
            postOptionalSessionReminder { throw fatal }
        }.exceptionOrNull())

        var postedAfterCancellation = false
        val worker = launch {
            coroutineContext[Job]!!.cancel()
            postOptionalSessionReminder { postedAfterCancellation = true }
        }
        worker.join()
        assertTrue(worker.isCancelled)
        assertFalse(postedAfterCancellation)
    }

    @Test
    fun optionalProfileReadFailureKeepsGenericCalibration() = runBlocking {
        var profile = PersonalFocusProfile.generic()
        val loaded = loadOptionalSessionProfile {
            throw IllegalStateException("synthetic history read failure")
        }
        loaded?.let { profile = it }
        assertNull(loaded)
        assertEquals(PersonalFocusProfile.generic(), profile)
    }

    @Test
    fun successfulOptionalProfileReadReturnsPersonalization() = runBlocking {
        val expected = PersonalFocusProfile.generic().copy(confidencePercent = 42)
        assertEquals(expected, loadOptionalSessionProfile { expected })
    }

    @Test
    fun optionalProfileReadCancellationEscapes() = runBlocking {
        try {
            loadOptionalSessionProfile { throw CancellationException("service destroyed") }
            fail("Cancellation must escape optional profile loading")
        } catch (_: CancellationException) {
            // Cancellation is not an ordinary lookup failure.
        }
    }

    @Test
    fun optionalProfileLateSuccessAndLateFailureCannotEscapeCancellation() = runBlocking {
        for (failAfterCancel in listOf(false, true)) {
            var published = false
            val worker = launch {
                val result = loadOptionalSessionProfile {
                    coroutineContext[Job]!!.cancel()
                    if (failAfterCancel) throw IllegalStateException("synthetic late read failure")
                    PersonalFocusProfile.generic()
                }
                published = result != null
            }
            worker.join()
            assertTrue(worker.isCancelled)
            assertFalse(published)
        }
    }

    @Test
    fun optionalReadCancellationDoesNotAwaitNonCooperativeLookup() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var published = false
        val worker = launch {
            val value = loadOptionalSessionProfile {
                withContext(NonCancellable) {
                    started.complete(Unit)
                    release.await()
                    PersonalFocusProfile.generic()
                }
            }
            published = value != null
        }
        try {
            withTimeout(1_000L) { started.await() }
            worker.cancel()
            assertTrue(worker.isCancelled)
            assertFalse(worker.isCompleted)
        } finally {
            release.complete(Unit)
        }
        worker.join()
        assertFalse(published)
    }

    @Test
    fun optionalProfilePublicationRequiresExactOwnedLiveSession() {
        assertTrue(mayPublishSessionProfile(7L, 7L, 7L, false))
        assertFalse(mayPublishSessionProfile(7L, 7L, 7L, true))
        assertFalse(mayPublishSessionProfile(7L, 8L, 8L, false))
        assertFalse(mayPublishSessionProfile(7L, 7L, 8L, false))
        assertFalse(mayPublishSessionProfile(7L, 7L, null, false))
        assertFalse(mayPublishSessionProfile(-1L, -1L, -1L, false))
    }
}
