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
}