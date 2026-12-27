package com.utilitylab.focussense.domain

import kotlinx.coroutines.CompletableDeferred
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
}
