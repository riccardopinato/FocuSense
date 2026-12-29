package com.utilitylab.focussense.domain

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class ProfileRefreshRequestsTest {
    private fun profile(confidence: Int) =
        PersonalFocusProfile.generic().copy(confidencePercent = confidence)

    @Test
    fun currentReadPublishesAndOrdinaryFailureRetainsLastValidProfile() = runBlocking {
        val requests = ProfileRefreshRequests()
        var visible = profile(0)
        var warnings = 0
        requests.refresh(load = { profile(20) }, publish = { visible = it })
        requests.refresh(
            load = { throw IllegalStateException("synthetic history read failure") },
            publish = { visible = it },
            onFailure = { warnings++ }
        )
        assertEquals(profile(20), visible)
        assertEquals(1, warnings)
        requests.refresh(load = { profile(30) }, publish = { visible = it })
        assertEquals(profile(30), visible)
    }

    @Test
    fun deleteRefreshSupersedesEarlierScreenAndRatingReads() = runBlocking {
        val requests = ProfileRefreshRequests()
        var visible = profile(10)
        val screenStarted = CompletableDeferred<Unit>()
        val ratingStarted = CompletableDeferred<Unit>()
        val releaseScreen = CompletableDeferred<Unit>()
        val releaseRating = CompletableDeferred<Unit>()
        val screen = launch {
            requests.refresh(load = {
                screenStarted.complete(Unit)
                releaseScreen.await()
                profile(20)
            }, publish = { visible = it })
        }
        var rating: Job? = null
        try {
            withTimeout(1_000L) { screenStarted.await() }
            rating = launch {
                requests.refresh(load = {
                    ratingStarted.complete(Unit)
                    releaseRating.await()
                    profile(30)
                }, publish = { visible = it })
            }
            withTimeout(1_000L) { ratingStarted.await() }
            requests.refresh(load = { profile(40) }, publish = { visible = it })
            releaseRating.complete(Unit)
            rating.join()
            releaseScreen.complete(Unit)
            screen.join()
            assertEquals(profile(40), visible)
        } finally {
            releaseScreen.complete(Unit)
            releaseRating.complete(Unit)
            screen.cancel()
            rating?.cancel()
        }
    }

    @Test
    fun newerDeleteFailureRetainsLastValidAndDoesNotAllowOldRatingToOverwrite() = runBlocking {
        val requests = ProfileRefreshRequests()
        var visible = profile(10)
        var deleteWarnings = 0
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val rating = launch {
            requests.refresh(load = {
                started.complete(Unit)
                release.await()
                profile(20)
            }, publish = { visible = it })
        }
        try {
            withTimeout(1_000L) { started.await() }
            requests.refresh(
                load = { throw IllegalStateException("synthetic delete-derived read failure") },
                publish = { visible = it },
                onFailure = { deleteWarnings++ }
            )
            release.complete(Unit)
            rating.join()
            assertEquals(profile(10), visible)
            assertEquals(1, deleteWarnings)
        } finally {
            release.complete(Unit)
            rating.cancel()
        }
    }

    @Test
    fun staleDeleteWarningDoesNotOverrideNewSuccessfulRefresh() = runBlocking {
        val requests = ProfileRefreshRequests()
        var visible = profile(10)
        var warnings = 0
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val deletion = launch {
            requests.refresh(
                load = {
                    started.complete(Unit)
                    release.await()
                    throw IllegalStateException("synthetic delayed read failure")
                },
                publish = { visible = it },
                onFailure = { warnings++ }
            )
        }
        try {
            withTimeout(1_000L) { started.await() }
            requests.refresh(load = { profile(30) }, publish = { visible = it })
            release.complete(Unit)
            deletion.join()
            assertEquals(profile(30), visible)
            assertEquals(0, warnings)
        } finally {
            release.complete(Unit)
            deletion.cancel()
        }
    }

    @Test
    fun cancellationEscapesAndNeverPublishesOrWarns() = runBlocking {
        val requests = ProfileRefreshRequests()
        var published = false
        var warned = false
        try {
            requests.refresh(
                load = { throw CancellationException("screen disposed") },
                publish = { published = true },
                onFailure = { warned = true }
            )
            fail("Cancellation must escape")
        } catch (_: CancellationException) {
            assertFalse(published)
            assertFalse(warned)
        }
    }

    @Test
    fun lateSuccessOrFailureAfterCancellationDoesNotPublishOrWarn() = runBlocking {
        for (failAfterCancel in listOf(false, true)) {
            val requests = ProfileRefreshRequests()
            var published = false
            var warned = false
            val worker = launch {
                requests.refresh(
                    load = {
                        coroutineContext[Job]!!.cancel()
                        if (failAfterCancel) throw IllegalStateException("synthetic late read failure")
                        profile(25)
                    },
                    publish = { published = true },
                    onFailure = { warned = true }
                )
            }
            worker.join()
            assertTrue(worker.isCancelled)
            assertFalse(published)
            assertFalse(warned)
        }
    }
}
