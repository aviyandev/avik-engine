package com.avik.engine.audio

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

enum class Waveform {
    SINE,
    SQUARE,
    TRIANGLE,
    SAW,
    NOISE
}

data class SynthPatch(
    val waveform: Waveform = Waveform.SINE,
    val startFreqHz: Float = 440f,
    val endFreqHz: Float = startFreqHz,
    val durationSeconds: Float = 0.12f,
    val volume: Float = 0.55f,
    val attackSeconds: Float = 0.005f,
    val decayPower: Float = 2.0f,
    val vibratoHz: Float = 0f,
    val vibratoDepthHz: Float = 0f
)

/**
 * Generates deterministic 16-bit mono PCM samples for zero-asset arcade sound effects.
 */
object SynthGenerator {
    const val DEFAULT_SAMPLE_RATE = 22_050

    fun generatePcm16(
        patch: SynthPatch,
        sampleRate: Int = DEFAULT_SAMPLE_RATE,
        seed: Int = 1337
    ): ShortArray {
        val sampleCount = (patch.durationSeconds.coerceAtLeast(0.01f) * sampleRate).toInt().coerceAtLeast(1)
        val attackSamples = (patch.attackSeconds.coerceAtLeast(0f) * sampleRate).toInt()
        val fadeOutSamples = minOf(sampleCount / 8, (0.01f * sampleRate).toInt()).coerceAtLeast(1)
        val output = ShortArray(sampleCount)
        val rng = Random(seed)

        var phase = 0.0
        val twoPi = PI * 2.0

        for (i in 0 until sampleCount) {
            val t = i.toFloat() / sampleCount.toFloat()
            val timeSec = i.toFloat() / sampleRate.toFloat()

            var freq = patch.startFreqHz + (patch.endFreqHz - patch.startFreqHz) * t
            if (patch.vibratoHz > 0f && patch.vibratoDepthHz != 0f) {
                freq += sin(twoPi * patch.vibratoHz * timeSec).toFloat() * patch.vibratoDepthHz
            }
            freq = freq.coerceIn(20f, sampleRate * 0.45f)
            phase = (phase + freq.toDouble() / sampleRate.toDouble()) % 1.0

            val rawSample = when (patch.waveform) {
                Waveform.SINE -> sin(phase * twoPi)
                Waveform.SQUARE -> if (phase < 0.5) 1.0 else -1.0
                Waveform.TRIANGLE -> if (phase < 0.5) (phase * 4.0 - 1.0) else (3.0 - phase * 4.0)
                Waveform.SAW -> phase * 2.0 - 1.0
                Waveform.NOISE -> rng.nextDouble(-1.0, 1.0)
            }

            val attackEnv = if (attackSamples > 0 && i < attackSamples) {
                i.toDouble() / attackSamples.toDouble()
            } else {
                1.0
            }
            val decayEnv = exp(-patch.decayPower.toDouble() * t.toDouble())
            val endFade = if (i >= sampleCount - fadeOutSamples) {
                ((sampleCount - i).toDouble() / fadeOutSamples.toDouble()).coerceIn(0.0, 1.0)
            } else {
                1.0
            }

            val finalSample = (rawSample * attackEnv * decayEnv * endFade * patch.volume.coerceIn(0f, 1f))
                .coerceIn(-1.0, 1.0)
            output[i] = (finalSample * Short.MAX_VALUE).toInt().toShort()
        }
        return output
    }
}

object DefaultSfxPresets {
    val ALL: Map<String, SynthPatch> = mapOf(
        "coin" to SynthPatch(
            waveform = Waveform.SQUARE,
            startFreqHz = 880f,
            endFreqHz = 1560f,
            durationSeconds = 0.14f,
            volume = 0.28f,
            attackSeconds = 0.004f,
            decayPower = 2.8f
        ),
        "jump" to SynthPatch(
            waveform = Waveform.TRIANGLE,
            startFreqHz = 220f,
            endFreqHz = 560f,
            durationSeconds = 0.15f,
            volume = 0.45f,
            attackSeconds = 0.004f,
            decayPower = 1.9f
        ),
        "hit" to SynthPatch(
            waveform = Waveform.SAW,
            startFreqHz = 210f,
            endFreqHz = 70f,
            durationSeconds = 0.12f,
            volume = 0.40f,
            attackSeconds = 0.002f,
            decayPower = 3.2f
        ),
        "explosion" to SynthPatch(
            waveform = Waveform.NOISE,
            startFreqHz = 160f,
            endFreqHz = 40f,
            durationSeconds = 0.35f,
            volume = 0.55f,
            attackSeconds = 0.003f,
            decayPower = 3.5f
        ),
        "laser" to SynthPatch(
            waveform = Waveform.SQUARE,
            startFreqHz = 1040f,
            endFreqHz = 260f,
            durationSeconds = 0.11f,
            volume = 0.22f,
            attackSeconds = 0.002f,
            decayPower = 2.6f
        ),
        "click" to SynthPatch(
            waveform = Waveform.SINE,
            startFreqHz = 680f,
            endFreqHz = 420f,
            durationSeconds = 0.05f,
            volume = 0.32f,
            attackSeconds = 0.002f,
            decayPower = 4.0f
        ),
        "powerup" to SynthPatch(
            waveform = Waveform.SINE,
            startFreqHz = 420f,
            endFreqHz = 1120f,
            durationSeconds = 0.28f,
            volume = 0.42f,
            attackSeconds = 0.005f,
            decayPower = 1.4f,
            vibratoHz = 16f,
            vibratoDepthHz = 45f
        )
    )
}