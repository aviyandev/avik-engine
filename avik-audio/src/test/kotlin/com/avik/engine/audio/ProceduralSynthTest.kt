package com.avik.engine.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProceduralSynthTest {
    @Test
    fun generatesDeterministicNonSilentPresets() {
        val coinPatch = DefaultSfxPresets.ALL.getValue("coin")
        val a = SynthGenerator.generatePcm16(coinPatch, sampleRate = 22_050, seed = 99)
        val b = SynthGenerator.generatePcm16(coinPatch, sampleRate = 22_050, seed = 99)

        assertEquals(a.size, b.size)
        assertTrue(a.contentEquals(b))
        assertTrue(a.any { it != 0.toShort() })
        assertEquals(0.toShort(), a.first()) // attack starts cleanly at 0 (no click)
    }

    @Test
    fun allDefaultPresetsGenerateCleanly() {
        for ((name, patch) in DefaultSfxPresets.ALL) {
            val pcm = SynthGenerator.generatePcm16(patch)
            assertTrue("Preset '$name' was empty", pcm.isNotEmpty())
            assertTrue("Preset '$name' was silent", pcm.any { it != 0.toShort() })
        }
    }

    @Test
    fun encodeWav16MonoWritesValidRiffHeaderAndPayload() {
        val pcm = SynthGenerator.generatePcm16(DefaultSfxPresets.ALL.getValue("laser"), sampleRate = 44_100)
        val wav = SynthGenerator.encodeWav16Mono(pcm, sampleRate = 44_100)

        assertEquals(44 + pcm.size * 2, wav.size)
        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))
        assertEquals("fmt ", String(wav, 12, 4, Charsets.US_ASCII))
        assertEquals("data", String(wav, 36, 4, Charsets.US_ASCII))

        val encodedSampleRate = (wav[24].toInt() and 0xFF) or
            ((wav[25].toInt() and 0xFF) shl 8) or
            ((wav[26].toInt() and 0xFF) shl 16) or
            ((wav[27].toInt() and 0xFF) shl 24)
        assertEquals(44_100, encodedSampleRate)
        assertTrue(wav.copyOfRange(44, wav.size).any { it != 0.toByte() })
    }
}