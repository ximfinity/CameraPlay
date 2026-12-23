package com.openplay.audio

import kotlin.math.sin
import kotlin.math.tanh
import kotlin.random.Random

/**
 * The real-time synthesizer, independent of any audio API: games call [play] (from any thread)
 * and the platform's audio callback calls [render] to mix effects and the [Ambience] bed into
 * float buffers. Android feeds it to an AudioTrack.
 */
class SoundMixer : SoundOutput {

    @Volatile var enabled = true
    @Volatile var volume = 0.8f

    private class Request(val sfx: Sfx, val volume: Float, val pan: Float)
    private class NoteRequest(val freqHz: Float, val duration: Float, val wave: Wave, val volume: Float, val pan: Float)

    private val requests = ArrayList<Request>()
    private val noteRequests = ArrayList<NoteRequest>()
    @Volatile private var target = Ambience.SILENT
    private var crowd = 0f
    private var organ = 0f
    private val voices = ArrayList<Voice>()
    private val rng = Random(5)
    private val noise = Noise(99)
    private val murmurLo = OnePole()
    private val murmurHi = OnePole()
    private var t = 0L

    override fun play(sfx: Sfx, volume: Float, pan: Float) {
        if (!enabled) return
        synchronized(requests) { if (requests.size < 64) requests.add(Request(sfx, volume, pan)) }
    }

    override fun playNote(freqHz: Float, duration: Float, wave: Wave, volume: Float, pan: Float) {
        if (!enabled) return
        synchronized(requests) { if (noteRequests.size < 64) noteRequests.add(NoteRequest(freqHz, duration, wave, volume, pan)) }
    }

    override fun setAmbience(ambience: Ambience) {
        target = ambience
    }

    /** Drops queued effects and playing voices (e.g. when audio output stops). */
    fun reset() {
        synchronized(requests) { requests.clear(); noteRequests.clear() }
        voices.clear()
    }

    /** Mixes the next [n] samples into [left] and [right] (overwriting them), soft-clipped into -1..1. Audio thread only. */
    fun render(left: FloatArray, right: FloatArray, n: Int) {
        var queued: List<Request>? = null
        var queuedNotes: List<NoteRequest>? = null
        synchronized(requests) {
            if (requests.isNotEmpty()) { queued = requests.toList(); requests.clear() }
            if (noteRequests.isNotEmpty()) { queuedNotes = noteRequests.toList(); noteRequests.clear() }
        }
        queued?.forEach { voices.addAll(it.sfx.voices(it.volume, it.pan, rng)) }
        queuedNotes?.forEach { voices.add(ToneVoice(it.freqHz, it.freqHz, it.duration, 0.004f, it.wave, it.volume, it.pan)) }
        val k = (n / (1.5f * SAMPLE_RATE)).coerceAtMost(1f)
        crowd += (target.crowd - crowd) * k
        organ = target.organ
        for (i in 0 until n) {
            var s = 0f
            if (crowd > 0.001f) {
                val time = ((t + i) % (SAMPLE_RATE * 3600L)).toFloat() / SAMPLE_RATE
                val swell = 0.75f + 0.25f * sin(time * 0.43f) * sin(time * 0.17f + 1f)
                val x = noise.next()
                s += (murmurLo.lp(x, 1100f) - murmurHi.lp(x, 250f)) * crowd * 0.35f * swell
            }
            left[i] = s
            right[i] = s
        }
        t += n
        if (organ > 0f && rng.nextFloat() < organ * n / SAMPLE_RATE) voices.addAll(Sfx.CHIME.voices(0.35f, rng.nextFloat() * 2f - 1f, rng))
        val it = voices.iterator()
        while (it.hasNext()) if (!it.next().render(left, right, n)) it.remove()
        while (voices.size > MAX_VOICES) voices.removeAt(0)
        val v = if (enabled) volume else 0f
        for (i in 0 until n) {
            left[i] = tanh(left[i] * v)
            right[i] = tanh(right[i] * v)
        }
    }

    private companion object {
        const val MAX_VOICES = 48
    }
}
