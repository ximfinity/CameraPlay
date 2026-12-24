package com.openplay.audio

import kotlin.random.Random

/** Every sound effect the games can play. All are synthesized on the fly; there are no audio files. */
enum class Sfx(val loud: Boolean = false) {
    /** Wooden bat on ball. */
    CRACK(loud = true),
    /** A softer, mistimed hit (a foul tip). */
    TIP,
    /** The bat cutting the air. */
    SWOOSH,
    /** The ball smacking into the catcher's mitt. */
    MITT,
    /** The pitcher's throw. */
    THROW,
    POP, CHIME, BEEP, CLICK, BONK, FANFARE(loud = true), CHEER(loud = true), BIG_CHEER(loud = true), AWW, THUD,
    /** A paddle in water. */
    SPLASH,
    /** Dance bass kick drum. */
    KICK,
    /** Dance snare/handclap. */
    CLAP,
    /** Crisp dance hi-hat tick. */
    HIHAT,
    /** Mechanical camera shutter click-clack for freeze snaps and scans. */
    SHUTTER,
    /** Silly cartoon spring boing when switching funhouse mirrors. */
    BOING;

    internal fun voices(gain: Float, pan: Float, rng: Random): List<Voice> {
        val seed = rng.nextInt()
        fun ms(x: Float) = (x * SAMPLE_RATE).toInt()
        return when (this) {
            CRACK -> listOf(
                NoiseVoice(0.09f, 0.0005f, 9000f, 2500f, gain * 0.9f, pan, seed = seed),
                ToneVoice(1150f, 900f, 0.08f, 0.0005f, Wave.TRIANGLE, gain * 0.45f, pan),
                ToneVoice(240f, 120f, 0.12f, 0.001f, Wave.SINE, gain * 0.6f, pan),
            )
            TIP -> listOf(
                NoiseVoice(0.05f, 0.0005f, 5000f, 1500f, gain * 0.5f, pan, seed = seed),
                ToneVoice(700f, 500f, 0.05f, 0.0005f, Wave.TRIANGLE, gain * 0.25f, pan),
            )
            SPLASH -> listOf(
                NoiseVoice(0.3f, 0.004f, 1600f, 350f, gain * 0.6f, pan, seed = seed),
                NoiseVoice(0.12f, 0.002f, 5000f, 2000f, gain * 0.25f, pan, highpass = true, seed = seed + 1),
            )
            KICK -> listOf(
                ToneVoice(145f, 46f, 0.16f, 0.001f, Wave.SINE, gain * 0.85f, pan),
                NoiseVoice(0.02f, 0.0005f, 2200f, 600f, gain * 0.25f, pan, seed = seed),
            )
            CLAP -> listOf(
                NoiseVoice(0.11f, 0.001f, 4800f, 1400f, gain * 0.55f, pan, highpass = true, seed = seed),
                ToneVoice(220f, 140f, 0.06f, 0.001f, Wave.TRIANGLE, gain * 0.22f, pan),
            )
            HIHAT -> listOf(
                NoiseVoice(0.045f, 0.0005f, 9000f, 6000f, gain * 0.3f, pan, highpass = true, seed = seed),
            )
            SHUTTER -> listOf(
                NoiseVoice(0.03f, 0.0005f, 6500f, 2200f, gain * 0.7f, pan, highpass = true, seed = seed),
                ToneVoice(1450f, 880f, 0.025f, 0.0005f, Wave.TRIANGLE, gain * 0.28f, pan),
                ToneVoice(1180f, 620f, 0.03f, 0.0005f, Wave.TRIANGLE, gain * 0.24f, pan, ms(0.055f)),
            )
            BOING -> listOf(
                ToneVoice(210f, 540f, 0.22f, 0.003f, Wave.SINE, gain * 0.5f, pan),
                ToneVoice(420f, 320f, 0.18f, 0.005f, Wave.TRIANGLE, gain * 0.22f, pan, ms(0.08f)),
            )
            SWOOSH -> listOf(NoiseVoice(0.28f, 0.08f, 600f, 3200f, gain * 0.45f, pan, highpass = true, seed = seed))
            MITT -> listOf(
                NoiseVoice(0.07f, 0.0008f, 2500f, 400f, gain * 0.8f, pan, seed = seed),
                ToneVoice(150f, 70f, 0.1f, 0.001f, Wave.SINE, gain * 0.7f, pan),
            )
            THROW -> listOf(NoiseVoice(0.35f, 0.15f, 300f, 1500f, gain * 0.3f, pan, seed = seed))
            POP -> listOf(
                NoiseVoice(0.05f, 0.001f, 6000f, 2000f, gain * 0.6f, pan, seed = seed),
                ToneVoice(900f, 260f, 0.08f, 0.001f, Wave.SINE, gain * 0.45f, pan),
                ToneVoice(1568f, 1568f, 0.35f, 0.002f, Wave.SINE, gain * 0.15f, pan, ms(0.05f)),
            )
            CHIME -> listOf(784f, 1047f, 1319f).mapIndexed { i, f ->
                ToneVoice(f, f, 0.5f, 0.003f, Wave.SINE, gain * 0.2f, pan, ms(i * 0.07f))
            }
            BEEP -> listOf(ToneVoice(880f, 880f, 0.12f, 0.003f, Wave.SQUARE, gain * 0.3f, pan))
            CLICK -> listOf(NoiseVoice(0.015f, 0.001f, 4500f, 4500f, gain * 0.6f, pan, seed = seed))
            BONK -> listOf(ToneVoice(420f, 170f, 0.16f, 0.002f, Wave.TRIANGLE, gain * 0.6f, pan))
            FANFARE -> listOf(523f, 659f, 784f, 1047f).mapIndexed { i, f ->
                ToneVoice(f, f, if (i == 3) 0.6f else 0.16f, 0.005f, Wave.SQUARE, gain * 0.22f, pan, ms(i * 0.13f))
            }
            CHEER -> listOf(CheerVoice(1.8f, gain * 0.45f, pan, seed))
            BIG_CHEER -> listOf(
                CheerVoice(3.5f, gain * 0.6f, pan * 0.5f, seed),
                CheerVoice(3.2f, gain * 0.4f, -pan * 0.5f, seed + 7),
            )
            // A disappointed crowd: a falling "awww".
            AWW -> listOf(
                ToneVoice(330f, 220f, 0.9f, 0.1f, Wave.TRIANGLE, gain * 0.12f, pan),
                ToneVoice(392f, 262f, 0.9f, 0.1f, Wave.TRIANGLE, gain * 0.1f, pan),
                NoiseVoice(0.9f, 0.1f, 1200f, 500f, gain * 0.25f, pan, seed = seed),
            )
            THUD -> listOf(
                ToneVoice(110f, 50f, 0.18f, 0.002f, Wave.SINE, gain * 0.6f, pan),
                NoiseVoice(0.1f, 0.001f, 900f, 200f, gain * 0.4f, pan, seed = seed),
            )
        }
    }
}

/** Continuous background sound. Each field is a level from 0 (off) upward. */
data class Ambience(
    /** Stadium murmur. */
    val crowd: Float = 0f,
    /** Occasional organ notes / claps per second. */
    val organ: Float = 0f,
) {
    companion object {
        val SILENT = Ambience()
        val BALLPARK = Ambience(crowd = 0.5f, organ = 0.05f)
        val JUNGLE = Ambience(crowd = 0.08f, organ = 0.04f)
    }
}

/** Where games send sound events. */
interface SoundSink {
    /** [pan] -1 (left) .. 1 (right). */
    fun play(sfx: Sfx, volume: Float = 1f, pan: Float = 0f)
    /** Plays a single musical synth note (used for beat-synced music in Dance Party!). */
    fun playNote(freqHz: Float, duration: Float, wave: Wave = Wave.TRIANGLE, volume: Float = 0.25f, pan: Float = 0f) = Unit

    object None : SoundSink {
        override fun play(sfx: Sfx, volume: Float, pan: Float) = Unit
    }
}

/** Where the frame loop sends sound: effects to play now and the game's background bed. */
interface SoundOutput : SoundSink {
    fun setAmbience(ambience: Ambience)

    object None : SoundOutput {
        override fun play(sfx: Sfx, volume: Float, pan: Float) = Unit
        override fun setAmbience(ambience: Ambience) = Unit
    }
}

/** Renders one effect without an audio device (for tests). Returns the left channel and whether all voices ended. */
internal fun renderOffline(sfx: Sfx, seconds: Float): Pair<FloatArray, Boolean> {
    val n = (seconds * SAMPLE_RATE).toInt()
    val left = FloatArray(n)
    val voices = sfx.voices(1f, 0f, Random(1)).toMutableList()
    var pos = 0
    val block = 512
    val l = FloatArray(block)
    val r = FloatArray(block)
    while (pos < n && voices.isNotEmpty()) {
        l.fill(0f); r.fill(0f)
        val it = voices.iterator()
        while (it.hasNext()) if (!it.next().render(l, r, block)) it.remove()
        for (i in 0 until minOf(block, n - pos)) left[pos + i] = l[i]
        pos += block
    }
    return left to voices.isEmpty()
}
