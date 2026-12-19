package com.avik.engine.core.sprite

import com.avik.engine.core.math.Vec3
import com.avik.engine.core.ports.RenderCommand
import com.avik.engine.core.ports.RenderSnapshotBuilder

/**
 * Immutable frame sequence for sprite-sheet animation.
 */
data class SpriteAnimation(
    val name: String,
    val frames: List<TextureRegion>,
    val frameDurationsSeconds: List<Float>,
    val loop: Boolean = true
) {
    constructor(
        name: String,
        frames: List<TextureRegion>,
        frameDurationSeconds: Float,
        loop: Boolean = true
    ) : this(
        name = name,
        frames = frames.toList(),
        frameDurationsSeconds = List(frames.size) { frameDurationSeconds },
        loop = loop
    )

    init {
        require(name.isNotBlank()) { "SpriteAnimation name must not be blank" }
        require(frames.isNotEmpty()) { "SpriteAnimation '$name' must have at least 1 frame" }
        require(frameDurationsSeconds.size == frames.size) {
            "frameDurationsSeconds.size (${frameDurationsSeconds.size}) must match frames.size (${frames.size})"
        }
        for (i in frameDurationsSeconds.indices) {
            val d = frameDurationsSeconds[i]
            require(d.isFinite() && d > 0f) {
                "Frame $i duration must be finite and > 0, got $d"
            }
        }
    }

    companion object {
        fun single(region: TextureRegion, name: String = "static"): SpriteAnimation =
            SpriteAnimation(
                name = name,
                frames = listOf(region),
                frameDurationSeconds = 1f,
                loop = true
            )
    }
}

/**
 * Stateful single-track sprite animation player.
 */
class SpriteAnimator(initialAnimation: SpriteAnimation? = null) {
    var currentAnimation: SpriteAnimation? = initialAnimation
        private set

    var currentFrameIndex: Int = 0
        private set

    var isPlaying: Boolean = initialAnimation != null
        private set

    var isFinished: Boolean = false
        private set

    private var elapsedInFrame: Float = 0f

    fun play(animation: SpriteAnimation, restart: Boolean = false) {
        if (!restart && currentAnimation === animation && isPlaying && !isFinished) {
            return
        }
        if (!restart && currentAnimation == animation && !isFinished) {
            isPlaying = true
            return
        }
        currentAnimation = animation
        currentFrameIndex = 0
        elapsedInFrame = 0f
        isFinished = false
        isPlaying = true
    }

    fun stop() {
        isPlaying = false
    }

    fun reset() {
        currentFrameIndex = 0
        elapsedInFrame = 0f
        isFinished = false
    }

    fun update(deltaSeconds: Float) {
        val anim = currentAnimation ?: return
        if (!isPlaying || isFinished) return
        if (!deltaSeconds.isFinite() || deltaSeconds <= 0f) return

        // Cap delta to prevent runaway frame jumps after long pauses.
        var remaining = deltaSeconds.coerceAtMost(MAX_UPDATE_DELTA_SECONDS)
        var guard = 0
        while (remaining > 0f && guard < MAX_FRAME_ADVANCES_PER_UPDATE) {
            val frameDuration = anim.frameDurationsSeconds[currentFrameIndex]
            val needed = frameDuration - elapsedInFrame
            if (remaining < needed) {
                elapsedInFrame += remaining
                return
            }
            remaining -= needed
            elapsedInFrame = 0f
            guard++

            if (currentFrameIndex + 1 < anim.frames.size) {
                currentFrameIndex++
            } else if (anim.loop) {
                currentFrameIndex = 0
            } else {
                currentFrameIndex = anim.frames.lastIndex
                isFinished = true
                isPlaying = false
                return
            }
        }
    }

    fun currentRegion(): TextureRegion? = currentAnimation?.frames?.getOrNull(currentFrameIndex)

    fun toSpriteCommand(
        position: Vec3,
        width: Float,
        height: Float,
        flipX: Boolean = false,
        flipY: Boolean = false,
        rotationDegrees: Float = 0f,
        scaleX: Float = 1f,
        scaleY: Float = 1f,
        pivotX: Float = 0.5f,
        pivotY: Float = 0.5f,
        alpha: Float = 1f,
        tintArgb: Int = RenderCommand.WHITE_ARGB,
        layer: Int = 0,
        sortY: Float = position.y,
        tieBreaker: Long = 0L
    ): RenderCommand.Sprite? {
        val region = currentRegion()?.flipped(flipX = flipX, flipY = flipY) ?: return null
        return region.toSpriteCommand(
            position = position,
            width = width,
            height = height,
            rotationDegrees = rotationDegrees,
            scaleX = scaleX,
            scaleY = scaleY,
            pivotX = pivotX,
            pivotY = pivotY,
            alpha = alpha,
            tintArgb = tintArgb,
            layer = layer,
            sortY = sortY,
            tieBreaker = tieBreaker
        )
    }

    companion object {
        private const val MAX_UPDATE_DELTA_SECONDS = 0.25f
        private const val MAX_FRAME_ADVANCES_PER_UPDATE = 64
    }
}

fun TextureRegion.toSpriteCommand(
    position: Vec3,
    width: Float,
    height: Float,
    rotationDegrees: Float = 0f,
    scaleX: Float = 1f,
    scaleY: Float = 1f,
    pivotX: Float = 0.5f,
    pivotY: Float = 0.5f,
    alpha: Float = 1f,
    tintArgb: Int = RenderCommand.WHITE_ARGB,
    layer: Int = 0,
    sortY: Float = position.y,
    tieBreaker: Long = 0L
): RenderCommand.Sprite = RenderCommand.Sprite(
    assetId = assetId,
    position = position,
    width = width,
    height = height,
    rotationDegrees = rotationDegrees,
    scaleX = scaleX,
    scaleY = scaleY,
    pivotX = pivotX,
    pivotY = pivotY,
    alpha = alpha,
    tintArgb = tintArgb,
    layer = layer,
    sortY = sortY,
    tieBreaker = tieBreaker,
    u0 = u0,
    v0 = v0,
    u1 = u1,
    v1 = v1
)

fun RenderSnapshotBuilder.addSprite(
    region: TextureRegion,
    position: Vec3,
    width: Float,
    height: Float,
    rotationDegrees: Float = 0f,
    scaleX: Float = 1f,
    scaleY: Float = 1f,
    pivotX: Float = 0.5f,
    pivotY: Float = 0.5f,
    alpha: Float = 1f,
    tintArgb: Int = RenderCommand.WHITE_ARGB,
    layer: Int = 0,
    sortY: Float = position.y,
    tieBreaker: Long = 0L
) {
    add(
        region.toSpriteCommand(
            position = position,
            width = width,
            height = height,
            rotationDegrees = rotationDegrees,
            scaleX = scaleX,
            scaleY = scaleY,
            pivotX = pivotX,
            pivotY = pivotY,
            alpha = alpha,
            tintArgb = tintArgb,
            layer = layer,
            sortY = sortY,
            tieBreaker = tieBreaker
        )
    )
}
