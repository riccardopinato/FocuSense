package com.utilitylab.focussense.sensors

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import kotlin.concurrent.thread
import kotlin.math.log10
import kotlin.math.sqrt

class AmbientAudioMonitor(private val context: Context) {
    private val sampleRate = 16_000
    private val channel = AudioFormat.CHANNEL_IN_MONO
    private val encoding = AudioFormat.ENCODING_PCM_16BIT
    private val minBuffer = AudioRecord.getMinBufferSize(sampleRate, channel, encoding)
        .coerceAtLeast(sampleRate / 2)

    private val recorderLock = Any()
    @Volatile private var running = false
    @Volatile var currentDbfs: Float = -90f
        private set

    @Volatile private var audioRecord: AudioRecord? = null
    private var worker: Thread? = null

    val available: Boolean
        get() = context.packageManager.hasSystemFeature(PackageManager.FEATURE_MICROPHONE)

    val active: Boolean
        get() = running

    @SuppressLint("MissingPermission")
    @Synchronized
    fun start(): Boolean {
        if (running) return true
        stop()
        if (!available) return false
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            throw SecurityException("RECORD_AUDIO non concesso")
        }

        val recorder = createRecorder(MediaRecorder.AudioSource.UNPROCESSED)
            ?: createRecorder(MediaRecorder.AudioSource.MIC)
            ?: return false

        return try {
            recorder.startRecording()
            if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                recorder.release()
                false
            } else {
                synchronized(recorderLock) {
                    audioRecord = recorder
                    running = true
                }
                worker = thread(name = "FocusSense-Audio", start = true) {
                    val buffer = ShortArray(minBuffer / 2)
                    try {
                        var emptyReads = 0
                        while (running && audioRecord === recorder) {
                            val read = recorder.read(buffer, 0, buffer.size)
                            if (read < 0) break
                            if (read == 0) {
                                if (++emptyReads >= 10) break
                                Thread.sleep(20)
                                continue
                            }
                            emptyReads = 0
                            val dbfs = rmsToDbfs(buffer, read)
                            synchronized(recorderLock) {
                                if (running && audioRecord === recorder) currentDbfs = dbfs
                            }
                        }
                    } catch (_: Exception) {
                        // Permission revocation or recorder failure: stop sampling.
                    } finally {
                        buffer.fill(0)
                        synchronized(recorderLock) {
                            if (audioRecord === recorder) {
                                audioRecord = null
                                running = false
                                currentDbfs = -90f
                                stopRecorder(recorder)
                                runCatching { recorder.release() }
                            }
                        }
                    }
                }
                true
            }
        } catch (_: Throwable) {
            synchronized(recorderLock) {
                if (audioRecord === recorder) audioRecord = null
                running = false
                currentDbfs = -90f
                stopRecorder(recorder)
                runCatching { recorder.release() }
            }
            false
        }
    }

    @SuppressLint("MissingPermission")
    private fun createRecorder(source: Int): AudioRecord? = runCatching {
        AudioRecord(
            source,
            sampleRate,
            channel,
            encoding,
            minBuffer
        ).let { recorder ->
            if (recorder.state == AudioRecord.STATE_INITIALIZED) recorder
            else {
                recorder.release()
                null
            }
        }
    }.getOrNull()

    @Synchronized
    fun stop() {
        val recorder = synchronized(recorderLock) {
            running = false
            currentDbfs = -90f
            audioRecord.also { audioRecord = null }
        }
        // Do not hold recorderLock while waiting for the worker's finally block.
        if (recorder != null) stopRecorder(recorder)
        runCatching { worker?.join(750) }
        runCatching { recorder?.release() }
        worker = null
    }

    private fun stopRecorder(recorder: AudioRecord) {
        runCatching {
            if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop()
        }
    }

    private fun rmsToDbfs(buffer: ShortArray, size: Int): Float {
        if (size <= 0) return -90f
        var sum = 0.0
        for (i in 0 until size) {
            val normalized = buffer[i] / 32768.0
            sum += normalized * normalized
        }
        val rms = sqrt(sum / size).coerceAtLeast(1e-9)
        return (20.0 * log10(rms)).toFloat().coerceIn(-90f, 0f)
    }
}
