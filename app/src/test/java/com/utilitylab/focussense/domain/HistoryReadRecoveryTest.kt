package com.utilitylab.focussense.domain

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HistoryReadRecoveryTest {
    @Test
    fun failedReadRetainsLastRealEmissionUntilExplicitRetrySucceeds() = runTest {
        val recovery = HistoryReadRecovery()
        val secondAttempt = CompletableDeferred<Unit>()
        var attempts = 0
        val rows = mutableListOf<List<String>>()
        val source = flow {
            when (++attempts) {
                1 -> {
                    emit(listOf("saved"))
                    throw IOException("temporary read failure")
                }
                2 -> {
                    secondAttempt.complete(Unit)
                    throw IOException("still unavailable")
                }
                else -> emit(listOf("saved", "new"))
            }
        }
        val collector = launch(start = CoroutineStart.UNDISPATCHED) {
            recovery.observe(source).collect { rows.add(it) }
        }
        try {
            assertEquals(1, attempts)
            assertEquals(HistoryReadAvailability.STALE, recovery.availability.value)
            assertEquals(listOf(listOf("saved")), rows)

            recovery.retry()
            withTimeout(5_000L) { secondAttempt.await() }
            assertEquals(2, attempts)
            assertTrue(recovery.availability.value.failed)
            assertEquals(listOf(listOf("saved")), rows)

            recovery.retry()
            withTimeout(5_000L) { collector.join() }
            assertEquals(3, attempts)
            assertFalse(recovery.availability.value.failed)
            assertEquals(listOf(listOf("saved"), listOf("saved", "new")), rows)
        } finally {
            collector.cancelAndJoin()
        }
    }

    @Test
    fun actualSharedStateKeepsCommittedRowsAndDoesNotRetryWithoutUserAction() = runTest {
        val recovery = HistoryReadRecovery()
        var attempts = 0
        val source = flow {
            if (++attempts == 1) {
                emit(listOf("saved"))
                throw IOException("history read failed")
            }
            emit(listOf("saved", "new"))
        }
        val state = recovery.observe(source).stateIn(
            backgroundScope, SharingStarted.Eagerly, emptyList()
        )
        runCurrent()
        assertTrue(recovery.availability.value.failed)
        assertEquals(listOf("saved"), state.value)
        advanceTimeBy(60_000L)
        runCurrent()
        assertEquals(1, attempts)
        assertEquals(listOf("saved"), state.value)

        recovery.retry()
        runCurrent()
        assertEquals(2, attempts)
        assertEquals(listOf("saved", "new"), state.value)
        assertFalse(recovery.availability.value.failed)
    }

    @Test
    fun initialFailureNeverEmitsFakeEmptyHistoryButRealEmptyReadClearsError() = runTest {
        val recovery = HistoryReadRecovery()
        val rows = mutableListOf<List<String>>()
        var attempts = 0
        val source = flow<List<String>> {
            if (++attempts == 1) throw IOException("initial read failure")
            emit(emptyList())
        }
        val collector = launch(start = CoroutineStart.UNDISPATCHED) {
            recovery.observe(source).collect { rows.add(it) }
        }
        try {
            assertEquals(HistoryReadAvailability.UNAVAILABLE, recovery.availability.value)
            assertTrue(rows.isEmpty())
            recovery.retry()
            withTimeout(5_000L) { collector.join() }
            assertEquals(listOf(emptyList<String>()), rows)
            assertEquals(HistoryReadAvailability.AVAILABLE, recovery.availability.value)
        } finally {
            collector.cancelAndJoin()
        }
    }

    @Test
    fun cancellationFatalErrorsAndDownstreamFailuresRemainTransparent() = runTest {
        val recovery = HistoryReadRecovery()
        val cancellation = CancellationException("cancelled")
        val fatal = AssertionError("fatal")
        val downstream = IllegalStateException("consumer")
        val cancelled = runCatching {
            recovery.observe(flow<Int> { throw cancellation }).collect()
        }.exceptionOrNull()
        val thrownFatal = runCatching {
            recovery.observe(flow<Int> { throw fatal }).collect()
        }.exceptionOrNull()
        val thrownDownstream = runCatching {
            recovery.observe(flowOf(1)).collect { throw downstream }
        }.exceptionOrNull()
        assertTrue(cancelled is CancellationException)
        assertSame(fatal, thrownFatal)
        assertSame(downstream, thrownDownstream)
        assertFalse(recovery.availability.value.failed)
    }

    @Test
    fun whileSubscribedFiveSecondRestartRereadsAndLabelsCachedRowsUntilFreshEmission() = runTest {
        val recovery = HistoryReadRecovery()
        val secondEmission = CompletableDeferred<Unit>()
        var attempts = 0
        val source = flow {
            if (++attempts == 1) {
                emit(listOf("saved"))
                throw IOException("history read failed")
            }
            secondEmission.await()
            emit(listOf("saved", "new"))
        }
        val state = recovery.observe(source).stateIn(
            backgroundScope, SharingStarted.WhileSubscribed(5_000L), emptyList()
        )
        val first = backgroundScope.launch { state.collect() }
        runCurrent()
        assertEquals(HistoryReadAvailability.STALE, recovery.availability.value)
        assertEquals(listOf("saved"), state.value)
        first.cancel()
        runCurrent()
        advanceTimeBy(4_999L)
        runCurrent()
        assertEquals(1, attempts)
        advanceTimeBy(1L)
        runCurrent()

        val second = backgroundScope.launch { state.collect() }
        runCurrent()
        assertEquals(2, attempts)
        assertEquals(HistoryReadAvailability.REFRESHING, recovery.availability.value)
        assertEquals(listOf("saved"), state.value)
        secondEmission.complete(Unit)
        runCurrent()
        assertEquals(HistoryReadAvailability.AVAILABLE, recovery.availability.value)
        assertEquals(listOf("saved", "new"), state.value)
        second.cancel()
    }

    @Test
    fun onlyGenuineCurrentEmissionAdmitsListDeletionAndUnknownNeverPretendsEmpty() {
        assertFalse(HistoryReadAvailability.INITIAL_LOADING.hasEmission)
        assertFalse(HistoryReadAvailability.UNAVAILABLE.hasEmission)
        assertTrue(HistoryReadAvailability.STALE.hasEmission)
        assertTrue(HistoryReadAvailability.REFRESHING.hasEmission)
        assertEquals(
            listOf(HistoryReadAvailability.AVAILABLE),
            HistoryReadAvailability.entries.filter { it.isCurrent }
        )
    }

    @Test
    fun cancellationWhileWaitingForRetryDoesNotPreventLaterSubscriberRead() = runTest {
        val recovery = HistoryReadRecovery()
        val collector = launch(start = CoroutineStart.UNDISPATCHED) {
            recovery.observe(flow<Int> { throw IOException("offline") }).collect()
        }
        assertTrue(recovery.availability.value.failed)
        collector.cancelAndJoin()
        val rows = mutableListOf<Int>()
        recovery.observe(flowOf(7)).collect { rows.add(it) }
        assertEquals(listOf(7), rows)
        assertFalse(recovery.availability.value.failed)
    }
}
