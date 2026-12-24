package com.openplay.audio

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Snapshot of live room-audio energy, 4-band spectrum, beat pulses, and estimated tempo (BPM),
 * produced by [BeatTracker] (from the microphone on Android, or synthetic test feeds in JVM tests).
 */
data class AudioBeatState(
    /** True while the platform audio listener is actively capturing audio. */
    val listening: Boolean = false,
    /** True when audible music/sound is currently detected above the room noise floor. */
    val signalActive: Boolean = false,
    /** Estimated live tempo in beats per minute (typically 72..168), or 0 before lock. */
    val bpm: Float = 0f,
    /** 0..1 confidence in the estimated [bpm] based on inter-beat consistency. */
    val confidence: Float = 0f,
    /** 0..1 decaying visual pulse that spikes to 1 on every detected beat onset. */
    val beatPulse: Float = 0f,
    /** Monotonic counter incremented by 1 on every detected beat onset. */
    val beatCount: Int = 0,
    /** 0..1 normalized overall loudness level. */
    val level: Float = 0f,
    /** 0..1 normalized sub-bass / kick band (~40–160 Hz). */
    val bass: Float = 0f,
    /** 0..1 normalized low-mid / snare & bassline band (~160–600 Hz). */
    val midLow: Float = 0f,
    /** 0..1 normalized high-mid / melody & vocals band (~600–2400 Hz). */
    val midHigh: Float = 0f,
    /** 0..1 normalized treble / hi-hats band (~2400–6500 Hz). */
    val treble: Float = 0f,
)

/** Supplies the latest [AudioBeatState] to the engine each frame. */
fun interface AudioBeatSource {
    fun latest(nowNanos: Long): AudioBeatState

    companion object {
        val None = AudioBeatSource { AudioBeatState() }
    }
}

/**
 * Lightweight, zero-allocation real-time audio onset, 4-band spectrum, and BPM tempo tracker.
 *
 * Splits incoming PCM audio with cascaded 1st-order IIR filters into bass, low-mid, high-mid,
 * and treble bands, detects bass/energy flux onsets against an adaptive threshold, and estimates
 * live tempo (BPM) via octave-folded inter-onset interval (IOI) consensus clustering.
 */
class BeatTracker(private val sampleRate: Int = 16_000) {

    // 1st-order low-pass filter coefficients for 4-band crossover (160 Hz, 600 Hz, 2400 Hz).
    private val aBass = lpCoeff(160f)
    private val aMidLow = lpCoeff(600f)
    private val aMidHigh = lpCoeff(2400f)
    private var lpBass = 0f
    private var lpMidLow = 0f
    private var lpMidHigh = 0f

    // Adaptive auto-gain followers so both quiet room speakers and loud TVs fill 0..1 cleanly.
    private var peakFull = 0.06f
    private var peakBass = 0.04f
    private var peakMidLow = 0.04f
    private var peakMidHigh = 0.03f
    private var peakTreble = 0.025f

    // Smoothed display bands.
    private var smLevel = 0f
    private var smBass = 0f
    private var smMidLow = 0f
    private var smMidHigh = 0f
    private var smTreble = 0f

    // Onset spectral-flux state.
    private var prevBassE = 0f
    private var prevFullE = 0f
    private var fluxMean = 0f
    private var fluxVar = 0.0001f

    // Beat timestamps ring buffer (seconds) for IOI tempo clustering.
    private val beatTimes = DoubleArray(MAX_BEAT_HISTORY)
    private var beatHead = 0
    private var beatStored = 0
    private var lastBeatSec = -10.0
    private var lastSignalSec = -10.0
    private var lastUpdateSec = -1.0

    private var beatCount = 0
    private var beatPulse = 0f
    private var estimatedBpm = 0f
    private var tempoConfidence = 0f

    @Volatile
    private var listening = false

    @Volatile
    private var current = AudioBeatState()

    private fun lpCoeff(cutoffHz: Float): Float {
        val rc = 1.0 / (2.0 * PI * cutoffHz)
        val dt = 1.0 / sampleRate
        return (dt / (rc + dt)).toFloat()
    }

    /** Marks the tracker active/inactive and resets state when stopped. */
    fun setListening(active: Boolean) {
        listening = active
        if (!active) reset() else publish()
    }

    /** Clears all filter, onset, and tempo history. */
    fun reset() {
        lpBass = 0f; lpMidLow = 0f; lpMidHigh = 0f
        peakFull = 0.06f; peakBass = 0.04f; peakMidLow = 0.04f; peakMidHigh = 0.03f; peakTreble = 0.025f
        smLevel = 0f; smBass = 0f; smMidLow = 0f; smMidHigh = 0f; smTreble = 0f
        prevBassE = 0f; prevFullE = 0f; fluxMean = 0f; fluxVar = 0.0001f
        beatHead = 0; beatStored = 0
        lastBeatSec = -10.0; lastSignalSec = -10.0; lastUpdateSec = -1.0
        beatCount = 0; beatPulse = 0f; estimatedBpm = 0f; tempoConfidence = 0f
        publish()
    }

    /** Feeds one chunk of mono signed 16-bit PCM audio at [nowNanos]. */
    fun processPcm16(samples: ShortArray, count: Int, nowNanos: Long) {
        if (count <= 0) return
        val nowSec = nowNanos / 1e9
        val dt = if (lastUpdateSec < 0.0) count.toFloat() / sampleRate else (nowSec - lastUpdateSec).toFloat().coerceIn(0.005f, 0.2f)
        lastUpdateSec = nowSec

        var sumFull = 0f
        var sumBass = 0f
        var sumMidLow = 0f
        var sumMidHigh = 0f
        var sumTreble = 0f
        val invScale = 1f / 32768f

        var i = 0
        while (i < count) {
            val x = samples[i] * invScale
            lpBass += aBass * (x - lpBass)
            lpMidLow += aMidLow * (x - lpMidLow)
            lpMidHigh += aMidHigh * (x - lpMidHigh)

            val b = lpBass
            val ml = lpMidLow - lpBass
            val mh = lpMidHigh - lpMidLow
            val tr = x - lpMidHigh

            sumFull += x * x
            sumBass += b * b
            sumMidLow += ml * ml
            sumMidHigh += mh * mh
            sumTreble += tr * tr
            i++
        }

        val invN = 1f / count
        val rmsFull = sqrt(sumFull * invN)
        val rmsBass = sqrt(sumBass * invN)
        val rmsMidLow = sqrt(sumMidLow * invN)
        val rmsMidHigh = sqrt(sumMidHigh * invN)
        val rmsTreble = sqrt(sumTreble * invN)

        // Adaptive peak followers (fast attack, gentle ~2.5s decay, floor above mic self-noise).
        val decay = exp(-dt * 0.42f)
        peakFull = max(0.025f, max(rmsFull, peakFull * decay))
        peakBass = max(0.018f, max(rmsBass, peakBass * decay))
        peakMidLow = max(0.015f, max(rmsMidLow, peakMidLow * decay))
        peakMidHigh = max(0.012f, max(rmsMidHigh, peakMidHigh * decay))
        peakTreble = max(0.010f, max(rmsTreble, peakTreble * decay))

        val nLevel = (rmsFull / peakFull).coerceIn(0f, 1f)
        val nBass = (rmsBass / peakBass).coerceIn(0f, 1f)
        val nMidLow = (rmsMidLow / peakMidLow).coerceIn(0f, 1f)
        val nMidHigh = (rmsMidHigh / peakMidHigh).coerceIn(0f, 1f)
        val nTreble = (rmsTreble / peakTreble).coerceIn(0f, 1f)

        // Fast attack, smooth release for crisp visual meters.
        fun follow(cur: Float, target: Float): Float {
            val rate = if (target > cur) 26f else 8.5f
            return cur + (target - cur) * (1f - exp(-dt * rate))
        }
        smLevel = follow(smLevel, if (rmsFull > NOISE_FLOOR) nLevel else 0f)
        smBass = follow(smBass, if (rmsFull > NOISE_FLOOR) nBass else 0f)
        smMidLow = follow(smMidLow, if (rmsFull > NOISE_FLOOR) nMidLow else 0f)
        smMidHigh = follow(smMidHigh, if (rmsFull > NOISE_FLOOR) nMidHigh else 0f)
        smTreble = follow(smTreble, if (rmsFull > NOISE_FLOOR) nTreble else 0f)

        val audible = rmsFull > NOISE_FLOOR
        if (audible) lastSignalSec = nowSec

        // Positive bass + full-band energy flux for punchy kick/beat onset detection.
        val bassFlux = max(0f, rmsBass - prevBassE)
        val fullFlux = max(0f, rmsFull - prevFullE)
        val flux = bassFlux * 1.45f + fullFlux * 0.55f
        prevBassE = rmsBass
        prevFullE = rmsFull

        val statRate = (dt * 2.2f).coerceIn(0.02f, 0.25f)
        val diff = flux - fluxMean
        fluxMean += diff * statRate
        fluxVar += (diff * diff - fluxVar) * statRate
        val fluxStd = sqrt(fluxVar.coerceAtLeast(1e-8f))
        val threshold = max(0.008f, fluxMean + 1.35f * fluxStd)

        beatPulse = (beatPulse - dt * 3.8f).coerceAtLeast(0f)

        if (audible && flux > threshold && (nowSec - lastBeatSec) >= MIN_BEAT_GAP_SEC) {
            onBeatDetected(nowSec)
        }

        // Slowly relax confidence if no beats have arrived recently.
        if (nowSec - lastBeatSec > 2.5) {
            tempoConfidence = (tempoConfidence - dt * 0.35f).coerceAtLeast(0f)
        }
        if (nowSec - lastSignalSec > 2.8) {
            estimatedBpm = 0f
            tempoConfidence = 0f
            beatStored = 0
        }

        publish(nowSec)
    }

    private fun onBeatDetected(nowSec: Double) {
        lastBeatSec = nowSec
        beatCount++
        beatPulse = 1f
        beatTimes[beatHead] = nowSec
        beatHead = (beatHead + 1) % MAX_BEAT_HISTORY
        if (beatStored < MAX_BEAT_HISTORY) beatStored++

        if (beatStored >= 4) {
            estimateTempo(nowSec)
        }
    }

    /**
     * Computes BPM by clustering recent inter-onset intervals (consecutive & skip-1) folded
     * into [MIN_BPM]..[MAX_BPM] with a Gaussian kernel consensus vote.
     */
    private fun estimateTempo(nowSec: Double) {
        // Collect beat timestamps from the last 10 seconds in chronological order.
        val recent = DoubleArray(beatStored)
        var n = 0
        for (k in 0 until beatStored) {
            val idx = (beatHead - beatStored + k + MAX_BEAT_HISTORY * 2) % MAX_BEAT_HISTORY
            val t = beatTimes[idx]
            if (nowSec - t <= 10.0) recent[n++] = t
        }
        if (n < 4) return

        // Gather candidate BPMs from adjacent and skip-1 beat gaps.
        val candidates = FloatArray(n * 2)
        val weights = FloatArray(n * 2)
        var cCount = 0
        for (i in 1 until n) {
            val dt1 = (recent[i] - recent[i - 1]).toFloat()
            if (dt1 in 0.25f..1.8f) {
                candidates[cCount] = foldBpm(60f / dt1)
                weights[cCount] = 1.0f
                cCount++
            }
            if (i >= 2) {
                val dt2 = (recent[i] - recent[i - 2]).toFloat()
                if (dt2 in 0.5f..2.6f) {
                    // Two-beat span (half-note) -> divide interval by 2.
                    candidates[cCount] = foldBpm(120f / dt2)
                    weights[cCount] = 0.65f
                    cCount++
                }
            }
        }
        if (cCount < 3) return

        // Kernel density consensus around each candidate BPM.
        var bestScore = -1f
        var bestBpm = 110f
        var totalWeight = 0f
        for (i in 0 until cCount) totalWeight += weights[i]

        for (i in 0 until cCount) {
            val center = candidates[i]
            var score = 0f
            var weightedSum = 0f
            for (j in 0 until cCount) {
                val d = (candidates[j] - center) / 3.8f
                val k = exp(-d * d) * weights[j]
                score += k
                weightedSum += candidates[j] * k
            }
            if (score > bestScore) {
                bestScore = score
                bestBpm = weightedSum / score.coerceAtLeast(1e-4f)
            }
        }

        val conf = ((bestScore / totalWeight.coerceAtLeast(1f)) * (n.coerceAtMost(8) / 8f)).coerceIn(0f, 1f)
        tempoConfidence = tempoConfidence * 0.55f + conf * 0.45f
        estimatedBpm = if (estimatedBpm <= 0f) {
            bestBpm
        } else {
            // Smoothly track tempo changes while resisting single-beat jitter.
            val blend = if (kotlin.math.abs(bestBpm - estimatedBpm) > 12f && conf > 0.55f) 0.45f else 0.22f
            estimatedBpm + (bestBpm - estimatedBpm) * blend
        }
    }

    private fun foldBpm(raw: Float): Float {
        var b = raw
        while (b < MIN_BPM) b *= 2f
        while (b > MAX_BPM) b *= 0.5f
        return b.coerceIn(MIN_BPM, MAX_BPM)
    }

    private fun publish(nowSec: Double = lastUpdateSec) {
        val active = listening && (nowSec - lastSignalSec) < 2.2
        current = AudioBeatState(
            listening = listening,
            signalActive = active,
            bpm = if (active) estimatedBpm else 0f,
            confidence = if (active) tempoConfidence else 0f,
            beatPulse = if (active) beatPulse else 0f,
            beatCount = beatCount,
            level = if (active) smLevel else 0f,
            bass = if (active) smBass else 0f,
            midLow = if (active) smMidLow else 0f,
            midHigh = if (active) smMidHigh else 0f,
            treble = if (active) smTreble else 0f,
        )
    }

    /** Latest immutable snapshot; safe to call from the GL thread at any time. */
    fun latest(nowNanos: Long): AudioBeatState {
        val snap = current
        if (!snap.listening || lastUpdateSec < 0.0) return snap
        val age = (nowNanos / 1e9 - lastUpdateSec).toFloat().coerceAtLeast(0f)
        if (age <= 0.04f) return snap
        // Smooth visual decay between audio buffers so meters stay silky at 60 fps.
        val decay = exp(-age * 4.5f)
        return snap.copy(
            beatPulse = (snap.beatPulse - age * 3.8f).coerceAtLeast(0f),
            level = snap.level * decay,
            bass = snap.bass * decay,
            midLow = snap.midLow * decay,
            midHigh = snap.midHigh * decay,
            treble = snap.treble * decay,
        )
    }

    companion object {
        const val MIN_BPM = 72f
        const val MAX_BPM = 168f
        private const val MIN_BEAT_GAP_SEC = 0.27
        private const val NOISE_FLOOR = 0.008f
        private const val MAX_BEAT_HISTORY = 12
    }
}
