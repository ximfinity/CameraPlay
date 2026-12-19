package com.openplay.audio

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/** Building blocks for procedural sound: every effect is generated live, no audio files. */
const val SAMPLE_RATE = 44_100
private const val TWO_PI = (2 * PI).toFloat()

/** Fast xorshift white noise in [-1, 1]. */
internal class Noise(seed: Int) {
    private var s = if (seed == 0) 0x9E3779B9.toInt() else seed
    fun next(): Float {
        s = s xor (s shl 13); s = s xor (s ushr 17); s = s xor (s shl 5)
        return (s and 0xFFFFFF) / 8388608f - 1f
    }
}

/** One-pole low-pass filter. */
internal class OnePole {
    private var z = 0f
    fun lp(x: Float, cutoffHz: Float): Float {
        val a = 1f - exp(-TWO_PI * cutoffHz / SAMPLE_RATE)
        z += (x - z) * a
        return z
    }
}

/** A sound being played. Renders additively into stereo buffers; returns false when finished. */
internal abstract class Voice(val gain: Float, pan: Float, var delaySamples: Int = 0) {
    private val l = sqrt((1f - pan.coerceIn(-1f, 1f)) * 0.5f)
    private val r = sqrt((1f + pan.coerceIn(-1f, 1f)) * 0.5f)
    protected var t = 0 // samples rendered

    fun render(left: FloatArray, right: FloatArray, n: Int): Boolean {
        var i = 0
        while (i < n && delaySamples > 0) { delaySamples--; i++ }
        while (i < n) {
            val s = sample() * gain
            left[i] += s * l
            right[i] += s * r
            t++
            i++
            if (done()) return false
        }
        return true
    }

    protected abstract fun sample(): Float
    protected abstract fun done(): Boolean
    protected val seconds get() = t.toFloat() / SAMPLE_RATE
}

/** Attack then exponential decay envelope over [dur] seconds. */
internal fun envelope(time: Float, attack: Float, dur: Float): Float {
    if (time < attack) return time / attack
    val k = (time - attack) / (dur - attack).coerceAtLeast(1e-3f)
    return exp(-k * 5f)
}

/** Filtered noise burst whose low-pass cutoff glides from [cutFrom] to [cutTo]. */
internal class NoiseVoice(
    private val dur: Float, private val attack: Float, private val cutFrom: Float, private val cutTo: Float,
    gain: Float, pan: Float, private val highpass: Boolean = false, seed: Int = 1,
) : Voice(gain, pan) {
    private val noise = Noise(seed)
    private val f = OnePole()
    override fun sample(): Float {
        val k = (seconds / dur).coerceIn(0f, 1f)
        val cut = cutFrom + (cutTo - cutFrom) * k
        val n = noise.next()
        val lp = f.lp(n, cut)
        return (if (highpass) n - lp else lp) * envelope(seconds, attack, dur)
    }
    override fun done() = seconds >= dur
}

enum class Wave { SINE, SQUARE, TRIANGLE, SAW }

/** Oscillator with a pitch glide and envelope. */
internal class ToneVoice(
    private val from: Float, private val to: Float, private val dur: Float, private val attack: Float,
    private val wave: Wave, gain: Float, pan: Float, delay: Int = 0,
) : Voice(gain, pan, delay) {
    private var phase = 0f
    override fun sample(): Float {
        val k = (seconds / dur).coerceIn(0f, 1f)
        phase += (from + (to - from) * k) / SAMPLE_RATE
        if (phase > 1f) phase -= 1f
        val s = when (wave) {
            Wave.SINE -> sin(phase * TWO_PI)
            Wave.SQUARE -> if (phase < 0.5f) 0.6f else -0.6f
            Wave.TRIANGLE -> 4f * kotlin.math.abs(phase - 0.5f) - 1f
            Wave.SAW -> (2f * phase - 1f) * 0.7f
        }
        return s * envelope(seconds, attack, dur)
    }
    override fun done() = seconds >= dur
}

/** Sparse random clicks: crackle, skitter, rustle, sizzle. [rate] = clicks per second. */
internal class CrackleVoice(
    private val dur: Float, private val rate: Float, private val cutoff: Float, gain: Float, pan: Float,
    seed: Int = 7, delay: Int = 0,
) : Voice(gain, pan, delay) {
    private val noise = Noise(seed)
    private val f = OnePole()
    private var click = 0f
    override fun sample(): Float {
        if ((noise.next() + 1f) * 0.5f < rate / SAMPLE_RATE) click = 0.6f + 0.4f * noise.next()
        click *= 0.993f
        val fade = 1f - (seconds / dur).coerceIn(0f, 1f)
        return f.lp(noise.next() * click, cutoff) * fade
    }
    override fun done() = seconds >= dur
}

/** Rises fast, holds, then fades over the last [release] seconds. */
internal fun holdEnvelope(time: Float, attack: Float, dur: Float, release: Float): Float = when {
    time < attack -> time / attack
    time > dur - release -> ((dur - time) / release).coerceIn(0f, 1f)
    else -> 1f
}

/**
 * A crowd cheering: band-passed noise (a stadium full of voices) swelling up and fading, with
 * a few rising "woo!" tones on top. [excitement] 0..1 scales loudness and length.
 */
internal class CheerVoice(private val dur: Float, gain: Float, pan: Float, seed: Int) : Voice(gain, pan) {
    private val noise = Noise(seed)
    private val lo = OnePole()
    private val hi = OnePole()
    private val wooPhase = FloatArray(3)
    private val wooStart = FloatArray(3) { 0.1f + it * 0.35f + (Noise(seed + it).next() + 1f) * 0.15f }
    private val wooPitch = FloatArray(3) { 520f + it * 90f }
    override fun sample(): Float {
        val s = seconds
        val n = noise.next()
        val band = lo.lp(n, 2600f) - hi.lp(n, 500f)
        val swell = holdEnvelope(s, 0.35f, dur, dur * 0.55f) * (0.85f + 0.15f * sin(s * 13f) * sin(s * 5.3f))
        var woo = 0f
        for (i in 0 until 3) {
            val t = s - wooStart[i]
            if (t < 0f || t > 0.6f) continue
            wooPhase[i] += wooPitch[i] * (1f + t * 0.8f) / SAMPLE_RATE
            if (wooPhase[i] > 1f) wooPhase[i] -= 1f
            woo += sin(wooPhase[i] * TWO_PI) * holdEnvelope(t, 0.08f, 0.6f, 0.3f) * 0.12f
        }
        return band * swell * 1.3f + woo
    }
    override fun done() = seconds >= dur
}
