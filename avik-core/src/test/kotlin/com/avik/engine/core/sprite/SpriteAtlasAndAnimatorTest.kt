package com.avik.engine.core.sprite

import com.avik.engine.core.math.Vec3
import com.avik.engine.core.ports.RenderCommand
import com.avik.engine.core.ports.RenderSnapshotBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpriteAtlasAndAnimatorTest {
    private val tol = 1e-5f

    @Test
    fun textureRegionPixelRectAndFlipMathAreExact() {
        val region = TextureRegion.fromPixelRect(
            assetId = "sheet",
            x = 32,
            y = 64,
            width = 32,
            height = 32,
            atlasWidth = 128,
            atlasHeight = 128,
            halfPixelInset = 0.5f
        )
        assertEquals(32.5f / 128f, region.u0, tol)
        assertEquals(64.5f / 128f, region.v0, tol)
        assertEquals(63.5f / 128f, region.u1, tol)
        assertEquals(95.5f / 128f, region.v1, tol)

        val flippedX = region.flipped(flipX = true)
        assertEquals(region.u1, flippedX.u0, tol)
        assertEquals(region.u0, flippedX.u1, tol)
        assertEquals(region.v0, flippedX.v0, tol)
        assertEquals(region.v1, flippedX.v1, tol)

        val flippedBoth = flippedX.flipped(flipX = true, flipY = true).flipped(flipY = true)
        assertEquals(region, flippedBoth)

        val full = TextureRegion.full("hero")
        assertEquals(TextureRegion("hero", 0f, 0f, 1f, 1f), full)
    }

    @Test
    fun spriteAtlasSliceGridAndNamesWithMarginAndPadding() {
        // 2x2 grid of 16x16 cells, margin=4, padding=2 -> total width = 4 + 16 + 2 + 16 + 4 = 42
        val atlas = SpriteAtlas.sliceGrid(
            assetId = "tiles",
            atlasWidth = 64,
            atlasHeight = 64,
            cellWidth = 16,
            cellHeight = 16,
            cols = 2,
            rows = 2,
            prefix = "tile_",
            padding = 2,
            margin = 4,
            halfPixelInset = 0f
        )

        assertEquals(4, atlas.size)
        assertTrue("tile_0" in atlas)
        assertTrue("tile_3" in atlas)
        assertNull(atlas["missing"])

        val t0 = atlas.require("tile_0")
        assertEquals(4f / 64f, t0.u0, tol)
        assertEquals(4f / 64f, t0.v0, tol)
        assertEquals(20f / 64f, t0.u1, tol)
        assertEquals(20f / 64f, t0.v1, tol)

        val t3 = atlas.require("tile_3")
        assertEquals(22f / 64f, t3.u0, tol)
        assertEquals(22f / 64f, t3.v0, tol)
        assertEquals(38f / 64f, t3.u1, tol)
        assertEquals(38f / 64f, t3.v1, tol)

        val named = SpriteAtlas.sliceNames(
            assetId = "tiles",
            atlasWidth = 64,
            atlasHeight = 64,
            cellWidth = 16,
            cellHeight = 16,
            cols = 2,
            rows = 2,
            names = listOf("idle", "run_1", "run_2"),
            padding = 2,
            margin = 4,
            halfPixelInset = 0f
        )
        assertEquals(setOf("idle", "run_1", "run_2"), named.names)
        assertEquals(t0, named.require("idle"))
    }

    @Test
    fun spriteAnimatorHandlesLoopingFinishRestartAndInvalidDeltas() {
        val frames = listOf(
            TextureRegion("sheet", 0f, 0f, 0.5f, 1f),
            TextureRegion("sheet", 0.5f, 0f, 1f, 1f)
        )
        val loopAnim = SpriteAnimation("walk", frames, frameDurationSeconds = 0.1f, loop = true)
        val onceAnim = SpriteAnimation("attack", frames, frameDurationSeconds = 0.1f, loop = false)

        val animator = SpriteAnimator()
        assertNull(animator.currentRegion())

        animator.play(loopAnim)
        assertTrue(animator.isPlaying)
        assertFalse(animator.isFinished)
        assertEquals(0, animator.currentFrameIndex)

        // NaN, negative, and zero deltas must not advance or corrupt state
        animator.update(Float.NaN)
        animator.update(-0.5f)
        animator.update(0f)
        assertEquals(0, animator.currentFrameIndex)

        animator.update(0.11f)
        assertEquals(1, animator.currentFrameIndex)

        // Calling play(loopAnim, restart = false) does not reset frame
        animator.play(loopAnim, restart = false)
        assertEquals(1, animator.currentFrameIndex)

        // Calling play(loopAnim, restart = true) restarts to frame 0
        animator.play(loopAnim, restart = true)
        assertEquals(0, animator.currentFrameIndex)

        // Loop wraps back to 0
        animator.update(0.21f)
        assertEquals(0, animator.currentFrameIndex)
        assertTrue(animator.isPlaying)

        // Non-looping finishes on last frame
        animator.play(onceAnim)
        animator.update(0.25f)
        assertEquals(1, animator.currentFrameIndex)
        assertTrue(animator.isFinished)
        assertFalse(animator.isPlaying)

        // Command emission with flipX + RenderSnapshotBuilder.addSprite
        val cmd = animator.toSpriteCommand(Vec3(10f, 20f, 0f), 32f, 32f, flipX = true)!!
        assertEquals(1f, cmd.u0, tol)
        assertEquals(0.5f, cmd.u1, tol)

        val builder = RenderSnapshotBuilder()
        builder.addSprite(frames[0], Vec3.ZERO, 16f, 16f)
        val snapshot = builder.build(1L, 0.0, 0f)
        val built = snapshot.commands.single() as RenderCommand.Sprite
        assertEquals(0.5f, built.u1, tol)
    }

    @Test
    fun spriteAnimationSingleResolvesExactRegionAcrossUpdates() {
        val region = TextureRegion("atlas", 0.25f, 0.25f, 0.5f, 0.5f)
        val singleAnim = SpriteAnimation.single(region, name = "bullet")
        val animator = SpriteAnimator(singleAnim)

        assertEquals(region, animator.currentRegion())
        animator.update(0.1f)
        animator.update(2.5f)
        assertTrue(animator.isPlaying)
        assertFalse(animator.isFinished)
        assertEquals(0, animator.currentFrameIndex)
        assertEquals(region, animator.currentRegion())
    }
}
