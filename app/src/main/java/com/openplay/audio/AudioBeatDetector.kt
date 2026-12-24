package com.openplay.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Captures room audio (e.g. Spotify / YouTube Music playing on the TV or speakers) through the
 * device microphone and feeds [BeatTracker] to extract live BPM, beats, and 4-band EQ levels.
 *
 * Only runs while Dance Party's My Music mode is active and RECORD_AUDIO permission is granted.
 */
class AudioBeatDetector : AudioBeatSource {

    private val tracker = BeatTracker(SAMPLE_RATE)
    private val running = AtomicBoolean(false)
    private var thread: Thread? = null

    val isRunning: Boolean get() = running.get()

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (running.get()) return true
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuf <= 0) return false
        val bufferBytes = maxOf(minBuf, CHUNK_SAMPLES * 4)

        val record = createRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, bufferBytes)
            ?: createRecord(MediaRecorder.AudioSource.MIC, bufferBytes)
            ?: return false

        return try {
            record.startRecording()
            if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                record.release()
                return false
            }
            tracker.reset()
            tracker.setListening(true)
            running.set(true)
            thread = Thread({
                val buf = ShortArray(CHUNK_SAMPLES)
                try {
                    while (running.get()) {
                        val n = record.read(buf, 0, buf.size)
                        if (n > 0) {
                            tracker.processPcm16(buf, n, System.nanoTime())
                        }
                    }
                } catch (_: Throwable) {
                    // Audio device detached or interrupted; shut down cleanly.
                } finally {
                    try { record.stop() } catch (_: Throwable) {}
                    try { record.release() } catch (_: Throwable) {}
                    tracker.setListening(false)
                    running.set(false)
                }
            }, "AudioBeatDetector").apply {
                isDaemon = true
                start()
            }
            true
        } catch (_: Throwable) {
            try { record.release() } catch (_: Throwable) {}
            tracker.setListening(false)
            running.set(false)
            false
        }
    }

    @SuppressLint("MissingPermission")
    private fun createRecord(source: Int, bufferBytes: Int): AudioRecord? {
        return try {
            val r = AudioRecord(
                source,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferBytes,
            )
            if (r.state == AudioRecord.STATE_INITIALIZED) r else {
                r.release()
                null
            }
        } catch (_: Throwable) {
            null
        }
    }

    fun stop() {
        if (!running.getAndSet(false)) {
            tracker.setListening(false)
            return
        }
        val t = thread
        thread = null
        try {
            t?.join(250)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        tracker.setListening(false)
    }

    override fun latest(nowNanos: Long): AudioBeatState = tracker.latest(nowNanos)

    companion object {
        const val SAMPLE_RATE = 16_000
        /** 512 samples @ 16 kHz = 32 ms per analysis hop (~31 Hz beat & EQ updates). */
        const val CHUNK_SAMPLES = 512
    }
}
