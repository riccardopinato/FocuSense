package com.utilitylab.focussense.domain

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class SessionDetailRequestsTest {
    @Test fun delayedDetailCannotReopenAfterDeleteOrClose() = runTest {
        val selection = SessionDetailRequests()
        val load = CompletableDeferred<String>()
        val first = selection.open(7)
        var displayed: String? = null
        launch {
            val result = load.await()
            if (selection.accepts(first)) displayed = result
        }
        runCurrent()
        assertTrue(selection.invalidate(7))
        assertNull(selection.currentFor(7))
        load.complete("old deleted detail")
        runCurrent()
        assertNull(displayed)

        val second = selection.open(8)
        selection.close()
        assertFalse(selection.accepts(second))
        val reopen = selection.open(8)
        assertTrue(selection.accepts(reopen))
        assertFalse(selection.accepts(second))
    }

    @Test fun lateRatingRefreshCannotReplaceNewerSelectionAndUnrelatedDeleteDoesNotCloseIt() = runTest {
        val selection = SessionDetailRequests()
        val pending = CompletableDeferred<String>()
        val old = selection.open(7)
        val captured = requireNotNull(selection.currentFor(7))
        var displayed = "new detail"
        launch {
            val result = pending.await()
            if (selection.accepts(captured)) displayed = result
        }
        runCurrent()
        val next = selection.open(9)
        assertFalse(selection.invalidate(7))
        assertTrue(selection.accepts(next))
        assertFalse(selection.accepts(old))
        assertNull(selection.currentFor(7))
        pending.complete("old rating")
        runCurrent()
        assertEquals("new detail", displayed)
    }

    @Test fun currentReadFailureIsRecoverableAndMissingIsNotSuccess() = runTest {
        val selection = SessionDetailRequests()
        val results = mutableListOf<String?>()
        var failures = 0
        val failing = selection.open(7)
        selection.read<String>(failing, { throw IllegalStateException("Room read failed") },
            { results.add(it) }, { failures++ })
        assertEquals(1, failures)
        assertTrue(results.isEmpty())

        val missing = selection.open(7)
        selection.read<String>(missing, { null }, { results.add(it) }, { failures++ })
        assertEquals(listOf<String?>(null), results)
        assertEquals(1, failures)

        val retry = selection.open(7)
        selection.read(retry, { "recovered detail" }, { results.add(it) }, { failures++ })
        assertEquals(listOf(null, "recovered detail"), results)
        assertEquals(1, failures)
    }

    @Test fun staleReadFailureOrMissingCannotReplaceNewerDetailOrClosedSelection() = runTest {
        val selection = SessionDetailRequests()
        val pendingFailure = CompletableDeferred<String?>()
        val pendingMissing = CompletableDeferred<String?>()
        val results = mutableListOf<String?>()
        var failures = 0
        val first = selection.open(7)
        launch {
            selection.read(first, { pendingFailure.await() }, { results.add(it) }, { failures++ })
        }
        runCurrent()
        val second = selection.open(9)
        selection.read(second, { "new detail" }, { results.add(it) }, { failures++ })
        pendingFailure.completeExceptionally(IllegalStateException("old read failed"))
        runCurrent()
        assertEquals(listOf("new detail"), results)
        assertEquals(0, failures)

        val third = selection.open(8)
        launch {
            selection.read(third, { pendingMissing.await() }, { results.add(it) }, { failures++ })
        }
        runCurrent()
        assertTrue(selection.invalidate(8))
        pendingMissing.complete(null)
        runCurrent()
        assertEquals(listOf("new detail"), results)
        assertEquals(0, failures)
    }

    @Test fun cancellationPropagatesWithoutPublishingErrorOrSuccess() = runTest {
        val selection = SessionDetailRequests()
        val pending = CompletableDeferred<String>()
        val ticket = selection.open(7)
        var published = false
        var failed = false
        var cancelled = false
        val job = launch {
            try {
                selection.read(ticket, { pending.await() }, { published = true }, { failed = true })
            } catch (expected: CancellationException) {
                cancelled = true
                throw expected
            }
        }
        runCurrent()
        job.cancelAndJoin()
        assertTrue(cancelled)
        assertFalse(published)
        assertFalse(failed)
    }
}
