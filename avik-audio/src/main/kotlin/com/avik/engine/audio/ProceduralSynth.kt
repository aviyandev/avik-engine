package com.avik.engine.audio

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random
import java.util.zip.CRC32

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
    const val DEFAULT_SAMPLE_RATE = 44_100

    fun encodeWav16Mono(
        pcm: ShortArray,
        sampleRate: Int = DEFAULT_SAMPLE_RATE
    ): ByteArray {
        require(sampleRate > 0) { "sampleRate must be > 0, got $sampleRate" }
        val dataSize = pcm.size * 2
        val totalSize = 44 + dataSize
        val byteRate = sampleRate * 2
        val out = ByteArray(totalSize)

        // RIFF header
        out[0] = 'R'.code.toByte()
        out[1] = 'I'.code.toByte()
        out[2] = 'F'.code.toByte()
        out[3] = 'F'.code.toByte()
        writeIntLE(out, 4, 36 + dataSize)
        out[8] = 'W'.code.toByte()
        out[9] = 'A'.code.toByte()
        out[10] = 'V'.code.toByte()
        out[11] = 'E'.code.toByte()

        // fmt subchunk
        out[12] = 'f'.code.toByte()
        out[13] = 'm'.code.toByte()
        out[14] = 't'.code.toByte()
        out[15] = ' '.code.toByte()
        writeIntLE(out, 16, 16) // PCM subchunk size
        writeShortLE(out, 20, 1) // AudioFormat = 1 (PCM)
        writeShortLE(out, 22, 1) // NumChannels = 1 (Mono)
        writeIntLE(out, 24, sampleRate)
        writeIntLE(out, 28, byteRate)
        writeShortLE(out, 32, 2) // BlockAlign
        writeShortLE(out, 34, 16) // BitsPerSample

        // data subchunk
        out[36] = 'd'.code.toByte()
        out[37] = 'a'.code.toByte()
        out[38] = 't'.code.toByte()
        out[39] = 'a'.code.toByte()
        writeIntLE(out, 40, dataSize)

        var offset = 44
        for (sample in pcm) {
            val v = sample.toInt()
            out[offset] = (v and 0xFF).toByte()
            out[offset + 1] = ((v ushr 8) and 0xFF).toByte()
            offset += 2
        }
        return out
    }

    private fun writeIntLE(dst: ByteArray, offset: Int, value: Int) {
        dst[offset] = (value and 0xFF).toByte()
        dst[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        dst[offset + 2] = ((value ushr 16) and 0xFF).toByte()
        dst[offset + 3] = ((value ushr 24) and 0xFF).toByte()
    }

    private fun writeShortLE(dst: ByteArray, offset: Int, value: Int) {
        dst[offset] = (value and 0xFF).toByte()
        dst[offset + 1] = ((value ushr 8) and 0xFF).toByte()
    }

    private val SAFE_ID_REGEX = Regex("[^a-zA-Z0-9_-]")

    fun sanitizeSoundId(soundId: String): String =
        soundId.replace(SAFE_ID_REGEX, "_").ifBlank { "sfx" }

    fun crc32Hex(bytes: ByteArray): String {
        val crc = CRC32()
        crc.update(bytes)
        return crc.value.toString(16).padStart(8, '0')
    }

    fun wavCachePrefix(soundId: String): String =
        "avik_sfx_${sanitizeSoundId(soundId)}_"

    fun wavCacheFileName(soundId: String, sampleRate: Int, wavBytes: ByteArray): String =
        "${wavCachePrefix(soundId)}${sampleRate}_${crc32Hex(wavBytes)}.wav"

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
            volume = 0.62f,
            attackSeconds = 0.004f,
            decayPower = 2.8f
        ),
        "jump" to SynthPatch(
            waveform = Waveform.TRIANGLE,
            startFreqHz = 220f,
            endFreqHz = 560f,
            durationSeconds = 0.15f,
            volume = 0.68f,
            attackSeconds = 0.004f,
            decayPower = 1.9f
        ),
        "hit" to SynthPatch(
            waveform = Waveform.SAW,
            startFreqHz = 210f,
            endFreqHz = 70f,
            durationSeconds = 0.12f,
            volume = 0.68f,
            attackSeconds = 0.002f,
            decayPower = 3.2f
        ),
        "explosion" to SynthPatch(
            waveform = Waveform.NOISE,
            startFreqHz = 160f,
            endFreqHz = 40f,
            durationSeconds = 0.35f,
            volume = 0.85f,
            attackSeconds = 0.003f,
            decayPower = 3.5f
        ),
        "laser" to SynthPatch(
            waveform = Waveform.SQUARE,
            startFreqHz = 1040f,
            endFreqHz = 260f,
            durationSeconds = 0.11f,
            volume = 0.55f,
            attackSeconds = 0.002f,
            decayPower = 2.6f
        ),
        "click" to SynthPatch(
            waveform = Waveform.SINE,
            startFreqHz = 680f,
            endFreqHz = 420f,
            durationSeconds = 0.05f,
            volume = 0.62f,
            attackSeconds = 0.002f,
            decayPower = 4.0f
        ),
        "powerup" to SynthPatch(
            waveform = Waveform.SINE,
            startFreqHz = 420f,
            endFreqHz = 1120f,
            durationSeconds = 0.28f,
            volume = 0.72f,
            attackSeconds = 0.005f,
            decayPower = 1.4f,
            vibratoHz = 16f,
            vibratoDepthHz = 45f
        )
    )
}