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

    @Test
    fun wavCacheFileNameHashesContentAndSanitizesSoundId() {
        val pcmA = SynthGenerator.generatePcm16(
            SynthPatch(waveform = Waveform.SINE, startFreqHz = 440f, durationSeconds = 0.1f, volume = 0.5f),
            sampleRate = 44_100
        )
        val pcmB = SynthGenerator.generatePcm16(
            SynthPatch(waveform = Waveform.SINE, startFreqHz = 880f, durationSeconds = 0.1f, volume = 0.5f),
            sampleRate = 44_100
        )
        val wavA = SynthGenerator.encodeWav16Mono(pcmA, 44_100)
        val wavB = SynthGenerator.encodeWav16Mono(pcmB, 44_100)
        assertEquals(wavA.size, wavB.size)

        val nameA1 = SynthGenerator.wavCacheFileName("laser", 44_100, wavA)
        val nameA2 = SynthGenerator.wavCacheFileName("laser", 44_100, wavA)
        val nameB = SynthGenerator.wavCacheFileName("laser", 44_100, wavB)
        assertEquals(nameA1, nameA2)
        assertTrue(nameA1 != nameB)

        val sanitized = SynthGenerator.wavCacheFileName("../bad:id/1", 44_100, wavA)
        assertTrue(sanitized.startsWith("avik_sfx____bad_id_1_44100_"))
        assertTrue(sanitized.endsWith(".wav"))
    }

    @Test
    fun sfxCooldownStaleFilterAndBoundedQueueBehaveDeterministically() {
        val cooldown = SfxCooldownTracker(defaultCooldownNanos = 45_000_000L)
        assertTrue(cooldown.shouldAllow("laser", 100_000_000L))
        // Within 45ms window -> throttled
        org.junit.Assert.assertFalse(cooldown.shouldAllow("laser", 120_000_000L))
        // Independent soundId allowed
        assertTrue(cooldown.shouldAllow("explosion", 120_000_000L))
        // Past 45ms window -> allowed
        assertTrue(cooldown.shouldAllow("laser", 145_000_000L))

        org.junit.Assert.assertFalse(SfxCooldownTracker.isStale(100_000_000L, 200_000_000L))
        assertTrue(SfxCooldownTracker.isStale(100_000_000L, 225_000_000L))

        val queue = BoundedSfxQueue<Int>(maxCapacity = 3)
        org.junit.Assert.assertFalse(queue.offerDropOldest(1))
        org.junit.Assert.assertFalse(queue.offerDropOldest(2))
        org.junit.Assert.assertFalse(queue.offerDropOldest(3))
        assertTrue(queue.offerDropOldest(4)) // drops 1
        assertEquals(3, queue.size)
        assertEquals(2, queue.poll())
        assertEquals(3, queue.poll())
        assertEquals(4, queue.poll())
        assertEquals(null, queue.poll())
    }
}