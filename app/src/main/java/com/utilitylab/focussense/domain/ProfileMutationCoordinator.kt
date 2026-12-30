package com.utilitylab.focussense.domain

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/** Serialize the optional profile operation and report only acknowledged local writes. */
class ProfileMutationCoordinator(private val localClearTimeoutMillis: Long = 5_000) {
    enum class Outcome {
        LINKED, LOCAL_UNLINKED, LOCAL_UNLINKED_CREDENTIAL_CLEAR_FAILED,
        SIGN_IN_FAILED, SAVE_FAILED, CLEAR_FAILED, BUSY
    }

    private val mutex = Mutex()

    suspend fun <T> link(
        signIn: suspend () -> T,
        save: suspend (T) -> Unit
    ): Outcome {
        if (!mutex.tryLock()) return Outcome.BUSY
        try {
            val profile = try {
                signIn()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return Outcome.SIGN_IN_FAILED
            }
            return try {
                save(profile)
                Outcome.LINKED
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                Outcome.SAVE_FAILED
            }
        } finally {
            mutex.unlock()
        }
    }

    suspend fun unlink(
        clearCredential: suspend () -> Unit,
        clearLocal: suspend () -> Unit
    ): Outcome {
        if (!mutex.tryLock()) return Outcome.BUSY
        try {
            // The deliberate local deletion must survive screen teardown.
            // Only the small DataStore mutation is cancellation-shielded and
            // bounded; Google SDK work remains in the caller's cancellable scope.
            try {
                withContext(NonCancellable) {
                    withTimeout(localClearTimeoutMillis) { clearLocal() }
                }
            } catch (_: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive()
                return Outcome.CLEAR_FAILED
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                return Outcome.CLEAR_FAILED
            }

            // Do not start an Activity-bound SDK operation after teardown.
            currentCoroutineContext().ensureActive()
            return try {
                clearCredential()
                Outcome.LOCAL_UNLINKED
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                Outcome.LOCAL_UNLINKED_CREDENTIAL_CLEAR_FAILED
            }
        } finally {
            mutex.unlock()
        }
    }
}
