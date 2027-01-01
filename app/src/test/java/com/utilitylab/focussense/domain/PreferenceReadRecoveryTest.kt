package com.utilitylab.focussense.domain

import androidx.datastore.core.CorruptionException
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class PreferenceReadRecoveryTest {
    @Test fun boundedRetryThenManualRecovery() = runTest {
        var reads = 0
        val source = flow {
            reads++
            if (reads <= 4) throw IOException("read")
            emit("genuine")
        }
        val recovery = PreferenceReadRecovery(backgroundScope, source)
        assertEquals(PreferenceStatus.LOADING, recovery.snapshot.value.status)
        runCurrent()
        assertEquals(1, reads)
        assertEquals(1000L, recovery.snapshot.value.retryAfterMs)
        assertNull(recovery.snapshot.value.value)
        advanceTimeBy(1000); runCurrent()
        assertEquals(2, reads)
        assertEquals(2000L, recovery.snapshot.value.retryAfterMs)
        advanceTimeBy(2000); runCurrent()
        assertEquals(3, reads)
        assertEquals(4000L, recovery.snapshot.value.retryAfterMs)
        advanceTimeBy(4000); runCurrent()
        assertEquals(4, reads)
        assertEquals(PreferenceStatus.UNAVAILABLE, recovery.snapshot.value.status)
        assertNull(recovery.snapshot.value.currentValue)
        advanceTimeBy(50_000); runCurrent()
        assertEquals(4, reads)
        recovery.retry(); recovery.retry(); runCurrent()
        assertEquals(5, reads)
        assertEquals("genuine", recovery.snapshot.value.currentValue)
    }

    @Test fun genuineLastValueRetainedAndCorruptionRequiresManualRetry() = runTest {
        var reads = 0
        val source = flow {
            if (++reads == 1) {
                emit(true)
                throw CorruptionException("invalid fixture")
            }
            emit(false)
        }
        val recovery = PreferenceReadRecovery(backgroundScope, source)
        runCurrent()
        val snapshot = recovery.snapshot.value
        assertEquals(PreferenceStatus.STALE, snapshot.status)
        assertEquals(true, snapshot.value)
        assertNull(snapshot.currentValue)
        assertTrue(snapshot.corrupted)
        advanceTimeBy(100_000); runCurrent()
        assertEquals(1, reads)
        recovery.retry(); runCurrent()
        assertEquals(false, recovery.snapshot.value.currentValue)
        assertFalse(recovery.snapshot.value.corrupted)
    }

    @Test fun firstCorruptReadNeverFabricatesDefault() = runTest {
        val recovery = PreferenceReadRecovery(backgroundScope, flow<String> { throw CorruptionException("invalid") })
        runCurrent()
        assertEquals(PreferenceStatus.UNAVAILABLE, recovery.snapshot.value.status)
        assertNull(recovery.snapshot.value.value)
        assertTrue(recovery.snapshot.value.corrupted)
    }

    @Test fun immediateRetryFromTerminalPublicationIsNotLost() = runTest {
        var reads = 0
        val recovery = PreferenceReadRecovery(backgroundScope, flow {
            if (++reads == 1) throw CorruptionException("invalid")
            emit("recovered")
        })
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            recovery.snapshot.collect { if (it.failed) recovery.retry() }
        }
        runCurrent()
        assertEquals(2, reads)
        assertEquals("recovered", recovery.snapshot.value.currentValue)
    }

    @Test fun nonIoPropagatesWithoutRetryOrFallback() = runTest {
        var reads = 0
        val boom = IllegalStateException("unexpected")
        var observed: Throwable? = null
        val handler = CoroutineExceptionHandler { _, failure -> observed = failure }
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler) + handler)
        try {
            val recovery = PreferenceReadRecovery(scope, flow<Int> { reads++; throw boom })
            runCurrent()
            assertSame(boom, observed)
            assertEquals(1, reads)
            assertNull(recovery.snapshot.value.value)
        } finally { scope.cancel() }
    }

    @Test fun cancellationIsNotConvertedToFailure() = runTest {
        var reads = 0
        val recovery = PreferenceReadRecovery(backgroundScope, flow<Int> {
            reads++
            throw CancellationException("cancelled")
        })
        runCurrent()
        assertEquals(1, reads)
        assertEquals(PreferenceStatus.LOADING, recovery.snapshot.value.status)
        assertNull(recovery.snapshot.value.currentValue)
    }
}
