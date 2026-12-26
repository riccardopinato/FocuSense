package com.utilitylab.focussense.sensors

import java.util.ArrayDeque
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test

class AmbientAudioMonitorTest {
    private class FakeRecorder(private val sample: (ShortArray, Int) -> Int) : AmbientRecorder {
        @Volatile private var started = false
        override val recording get() = started
        val reads = AtomicInteger()
        val stops = AtomicInteger()
        val releases = AtomicInteger()
        val released = CountDownLatch(1)
        @Volatile var buffer: ShortArray? = null
        @Volatile var readThread: Thread? = null
        override fun startRecording() { started = true }
        override fun read(buffer: ShortArray): Int {
            this.buffer = buffer
            readThread = Thread.currentThread()
            return sample(buffer, reads.incrementAndGet())
        }
        override fun stop() { stops.incrementAndGet(); started = false }
        override fun release() { releases.incrementAndGet(); started = false; released.countDown() }
    }
    private class FakeInput(vararg recorders: FakeRecorder) : AmbientAudioInput {
        private val remaining = ArrayDeque<FakeRecorder>().apply { recorders.forEach { add(it) } }
        override val available = true
        override val permissionGranted = true
        override val bufferShorts = 8
        override fun createRecorder(): AmbientRecorder? = remaining.pollFirst()
    }
    private fun await(latch: CountDownLatch) {
        assertTrue("worker did not reach expected event", latch.await(5, TimeUnit.SECONDS))
    }
    private fun assertClosed(monitor: AmbientAudioMonitor, recorder: FakeRecorder) {
        await(recorder.released)
        assertFalse(monitor.active)
        assertEquals(-90f, monitor.currentDbfs, 0.001f)
        assertEquals(1, recorder.stops.get())
        assertEquals(1, recorder.releases.get())
        assertTrue(recorder.buffer!!.all { it == 0.toShort() })
    }
    @Test fun negativeReadStopsAndClearsAfterValidMeasurement() {
        val recorder = FakeRecorder { buffer, count ->
            buffer.fill(16384.toShort())
            if (count == 1) buffer.size else -6
        }
        val monitor = AmbientAudioMonitor(FakeInput(recorder), {})
        try {
            assertTrue(monitor.start())
            assertClosed(monitor, recorder)
            assertEquals(2, recorder.reads.get())
        } finally { monitor.stop() }
        assertEquals(1, recorder.releases.get())
    }
    @Test fun exceptionOnReadStopsAndClearsPcm() {
        val recorder = FakeRecorder { buffer, _ ->
            buffer.fill(7.toShort())
            throw SecurityException("synthetic permission revocation")
        }
        val monitor = AmbientAudioMonitor(FakeInput(recorder), {})
        try {
            assertTrue(monitor.start())
            assertClosed(monitor, recorder)
            assertEquals(1, recorder.reads.get())
        } finally { monitor.stop() }
        assertEquals(1, recorder.releases.get())
    }
    @Test fun emptyReadCounterResetsAfterPositiveReadAndStopsAtTenConsecutive() {
        val pauses = AtomicInteger()
        val recorder = FakeRecorder { buffer, count ->
            buffer.fill(4000.toShort())
            if (count == 10) buffer.size else 0
        }
        val monitor = AmbientAudioMonitor(FakeInput(recorder), { pauses.incrementAndGet() })
        try {
            assertTrue(monitor.start())
            assertClosed(monitor, recorder)
            assertEquals(20, recorder.reads.get())
            assertEquals(18, pauses.get())
        } finally { monitor.stop() }
    }
    @Test fun lateReadFromStoppedRecorderCannotOverwriteOrStopReplacement() {
        val oldReading = CountDownLatch(1)
        val unblockOld = CountDownLatch(1)
        val newReading = CountDownLatch(1)
        val unblockNew = CountDownLatch(1)
        val old = FakeRecorder { buffer, _ ->
            oldReading.countDown()
            check(unblockOld.await(10, TimeUnit.SECONDS))
            buffer.fill(32767.toShort())
            buffer.size
        }
        val next = FakeRecorder { buffer, count ->
            if (count == 1) {
                buffer.fill(3277.toShort())
                buffer.size
            } else {
                newReading.countDown()
                check(unblockNew.await(10, TimeUnit.SECONDS))
                -6
            }
        }
        val monitor = AmbientAudioMonitor(FakeInput(old, next), {})
        try {
            assertTrue(monitor.start())
            await(oldReading)
            // Old synthetic platform read intentionally ignores stop/release.
            // Bounded 750ms join returns, allowing a real restart interleaving.
            monitor.stop()
            assertEquals(1, old.releases.get())
            assertFalse(monitor.active)
            assertTrue(monitor.start())
            await(newReading)
            assertTrue(monitor.active)
            val replacementDbfs = monitor.currentDbfs
            assertEquals(-20f, replacementDbfs, 0.01f)
            unblockOld.countDown()
            val oldWorker = old.readThread!!
            oldWorker.join(5000)
            assertFalse(oldWorker.isAlive)
            assertTrue(monitor.active)
            assertEquals(replacementDbfs, monitor.currentDbfs, 0.001f)
            assertEquals(1, old.releases.get())
            assertEquals(1, old.stops.get())
            assertTrue(old.buffer!!.all { it == 0.toShort() })
            assertEquals(0, next.releases.get())
            unblockNew.countDown()
            assertClosed(monitor, next)
        } finally {
            unblockOld.countDown()
            unblockNew.countDown()
            monitor.stop()
            old.readThread?.join(5000)
        }
        assertEquals(1, next.releases.get())
    }
}
