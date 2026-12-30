package com.utilitylab.focussense.domain

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class PreferenceWriteErrorsTest {
    @Test fun failedWriteIsReportedWithoutThrowingOrAutomaticallyReplaying() = runTest {
        val errors = PreferenceWriteErrors()
        var attempts = 0
        errors.save {
            attempts++
            throw IOException("synthetic disk failure")
        }
        assertEquals(1, attempts)
        assertTrue(errors.failed.value)
        errors.dismiss()
        assertFalse(errors.failed.value)
        errors.save { attempts++ }
        assertEquals(2, attempts)
        assertFalse(errors.failed.value)
    }

    @Test fun laterSuccessDoesNotHideEarlierUnacknowledgedFailure() = runTest {
        val errors = PreferenceWriteErrors()
        val entered = CompletableDeferred<Unit>()
        val receipt = CompletableDeferred<Unit>()
        val saving = async {
            errors.save {
                entered.complete(Unit)
                receipt.await()
            }
        }
        entered.await()
        assertFalse(errors.failed.value)
        errors.save { throw IOException("another write failed") }
        receipt.complete(Unit)
        saving.await()
        assertTrue(errors.failed.value)
        errors.dismiss()
        errors.save { throw IOException("explicit retry failed") }
        assertTrue(errors.failed.value)
    }

    @Test fun cancellationRemainsCancellationWithoutFalseFailure() = runTest {
        val errors = PreferenceWriteErrors()
        try {
            errors.save { throw CancellationException("screen left") }
            fail("Cancellation must propagate")
        } catch (_: CancellationException) {
            // Expected.
        }
        assertFalse(errors.failed.value)
    }
}
