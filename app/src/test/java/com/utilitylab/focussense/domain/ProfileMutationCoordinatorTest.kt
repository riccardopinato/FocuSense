package com.utilitylab.focussense.domain

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import com.utilitylab.focussense.domain.ProfileMutationCoordinator.Outcome

class ProfileMutationCoordinatorTest {
    @Test fun linkWaitsForLocalReceiptAndRejectsConcurrentUnlink() = runTest {
        val coordinator = ProfileMutationCoordinator()
        val entered = CompletableDeferred<Unit>()
        val receipt = CompletableDeferred<Unit>()
        val linking = async {
            coordinator.link(signIn = { "fixture" }, save = {
                assertEquals("fixture", it)
                entered.complete(Unit)
                receipt.await()
            })
        }
        entered.await()
        assertFalse(linking.isCompleted)
        assertEquals(Outcome.BUSY, coordinator.unlink(
            clearCredential = { fail("unexpected concurrent credential clear") },
            clearLocal = { fail("unexpected concurrent local clear") }
        ))
        receipt.complete(Unit)
        assertEquals(Outcome.LINKED, linking.await())
    }

    @Test fun signInAndLocalWriteFailureAreDistinctAndRetryable() = runTest {
        val coordinator = ProfileMutationCoordinator()
        assertEquals(Outcome.SIGN_IN_FAILED, coordinator.link<String>(
            signIn = { error("sign-in failed") }, save = { fail("unexpected save") }
        ))
        assertEquals(Outcome.SAVE_FAILED, coordinator.link(
            signIn = { "fixture" }, save = { error("disk write failed") }
        ))
        assertEquals(Outcome.LINKED, coordinator.link(
            signIn = { "fixture" }, save = {}
        ))
    }

    @Test fun credentialFailureStillClearsLocalAndLocalFailureIsNeverSuccess() = runTest {
        val coordinator = ProfileMutationCoordinator()
        var clears = 0
        assertEquals(Outcome.LOCAL_UNLINKED_CREDENTIAL_CLEAR_FAILED,
            coordinator.unlink(clearCredential = { error("SDK unavailable") },
                clearLocal = { clears++ }))
        assertEquals(1, clears)
        assertEquals(Outcome.CLEAR_FAILED, coordinator.unlink(
            clearCredential = { fail("SDK must not start after failed local clear") },
            clearLocal = { error("disk clear failed") }
        ))
        assertEquals(Outcome.LOCAL_UNLINKED, coordinator.unlink(
            clearCredential = {}, clearLocal = { clears++ }
        ))
        assertEquals(2, clears)
    }

    @Test fun localClearSurvivesCancellationAndRejectsConcurrentLink() = runTest {
        val coordinator = ProfileMutationCoordinator()
        val entered = CompletableDeferred<Unit>()
        val receipt = CompletableDeferred<Unit>()
        var cleared = false
        var sdkCalled = false
        val unlinking = async {
            coordinator.unlink(clearCredential = { sdkCalled = true },
                clearLocal = {
                    entered.complete(Unit)
                    receipt.await()
                    cleared = true
                })
        }
        entered.await()
        assertEquals(Outcome.BUSY, coordinator.link(
            signIn = { "fixture" }, save = { fail("unexpected concurrent save") }
        ))
        unlinking.cancel()
        assertFalse(cleared)
        receipt.complete(Unit)
        unlinking.join()
        assertTrue(unlinking.isCancelled)
        assertTrue(cleared)
        assertFalse(sdkCalled)
        assertEquals(Outcome.LOCAL_UNLINKED, coordinator.unlink(
            clearCredential = {}, clearLocal = {}
        ))
    }

    @Test fun sdkCancellationCannotUndoAcknowledgedLocalDeletion() = runTest {
        val coordinator = ProfileMutationCoordinator()
        val sdkEntered = CompletableDeferred<Unit>()
        var cleared = false
        val unlinking = async {
            coordinator.unlink(clearLocal = { cleared = true },
                clearCredential = {
                    sdkEntered.complete(Unit)
                    awaitCancellation()
                })
        }
        sdkEntered.await()
        assertTrue(cleared)
        unlinking.cancelAndJoin()
        assertTrue(cleared)
        assertTrue(unlinking.isCancelled)
    }

    @Test fun localTimeoutReportsFailureWithoutStartingSdkAndReleasesFence() = runTest {
        val coordinator = ProfileMutationCoordinator(localClearTimeoutMillis = 100)
        assertEquals(Outcome.CLEAR_FAILED, coordinator.unlink(
            clearLocal = { awaitCancellation() },
            clearCredential = { fail("SDK must not start after unconfirmed local clear") }
        ))
        assertEquals(Outcome.LOCAL_UNLINKED, coordinator.unlink(
            clearLocal = {}, clearCredential = {}
        ))
    }

    @Test fun cancellationPropagatesAndReleasesFence() = runTest {
        val coordinator = ProfileMutationCoordinator()
        try {
            coordinator.link(signIn = { "fixture" },
                save = { throw CancellationException("screen left") })
            fail("Cancellation must propagate")
        } catch (_: CancellationException) {
            // Expected.
        }
        assertEquals(Outcome.LOCAL_UNLINKED, coordinator.unlink(
            clearCredential = {}, clearLocal = {}
        ))
    }
}
