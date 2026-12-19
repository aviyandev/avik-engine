package com.avik.engine.fx

import com.avik.engine.core.math.Rect
import com.avik.engine.core.math.Vec2
import com.avik.engine.core.ports.CameraSnapshot
import kotlin.math.exp

/**
 * Pure-Kotlin 2D/2.5D camera controller with frame-rate-independent follow,
 * optional world-bounds clamping, and quadratic trauma-based screen shake.
 */
class Camera2D(
    val viewportWidth: Float,
    val viewportHeight: Float,
    initialPosition: Vec2 = Vec2.ZERO,
    initialZoom: Float = 1f,
    var bounds: Rect? = null,
    var maxShakeOffset: Float = 18f,
    var maxShakeAngle: Float = 2.5f,
    var shakeDecay: Float = 2.4f,
    seed: Long = 0x5EED_1234L
) {
    var position: Vec2 = initialPosition
        private set

    var zoom: Float = initialZoom
        set(value) {
            require(value.isFinite() && value > 0f) { "zoom must be finite and > 0, got $value" }
            field = value
        }

    var rotationDegrees: Float = 0f

    var trauma: Float = 0f
        private set

    var shakeOffset: Vec2 = Vec2.ZERO
        private set

    var shakeAngle: Float = 0f
        private set

    private var rngState: Long = seed

    init {
        require(viewportWidth.isFinite() && viewportWidth >= 0f) {
            "viewportWidth must be finite and >= 0, got $viewportWidth"
        }
        require(viewportHeight.isFinite() && viewportHeight >= 0f) {
            "viewportHeight must be finite and >= 0, got $viewportHeight"
        }
        require(initialZoom.isFinite() && initialZoom > 0f) {
            "initialZoom must be finite and > 0, got $initialZoom"
        }
        position = clampToBounds(initialPosition)
    }

    fun snapTo(target: Vec2) {
        position = clampToBounds(target)
    }

    fun follow(target: Vec2, deltaSeconds: Float, smoothing: Float = 8f) {
        if (!deltaSeconds.isFinite() || deltaSeconds <= 0f) return
        if (smoothing <= 0f) {
            position = clampToBounds(target)
            return
        }
        val factor = (1f - exp(-smoothing * deltaSeconds)).coerceIn(0f, 1f)
        position = clampToBounds(position.lerp(target, factor))
    }

    fun addShake(amount: Float) {
        if (!amount.isFinite() || amount <= 0f) return
        trauma = (trauma + amount).coerceIn(0f, 1f)
    }

    fun update(deltaSeconds: Float) {
        if (!deltaSeconds.isFinite() || deltaSeconds <= 0f) return
        if (trauma <= 0f) {
            shakeOffset = Vec2.ZERO
            shakeAngle = 0f
            return
        }

        trauma = (trauma - shakeDecay * deltaSeconds).coerceAtLeast(0f)
        if (trauma == 0f) {
            shakeOffset = Vec2.ZERO
            shakeAngle = 0f
            return
        }

        val intensity = trauma * trauma
        shakeOffset = Vec2(
            x = nextSignedFloat() * maxShakeOffset * intensity,
            y = nextSignedFloat() * maxShakeOffset * intensity
        )
        shakeAngle = nextSignedFloat() * maxShakeAngle * intensity
    }

    fun resetShake() {
        trauma = 0f
        shakeOffset = Vec2.ZERO
        shakeAngle = 0f
    }

    fun toSnapshot(): CameraSnapshot = CameraSnapshot(
        position = position + shakeOffset,
        zoom = zoom,
        rotationDegrees = rotationDegrees + shakeAngle,
        viewportWidth = viewportWidth,
        viewportHeight = viewportHeight
    )

    private fun clampToBounds(pos: Vec2): Vec2 {
        val b = bounds ?: return pos
        val halfViewW = (viewportWidth * 0.5f) / zoom
        val halfViewH = (viewportHeight * 0.5f) / zoom

        val clampedX = if (halfViewW * 2f >= b.width) {
            b.centerX
        } else {
            pos.x.coerceIn(b.left + halfViewW, b.right - halfViewW)
        }
        val clampedY = if (halfViewH * 2f >= b.height) {
            b.centerY
        } else {
            pos.y.coerceIn(b.top + halfViewH, b.bottom - halfViewH)
        }
        return Vec2(clampedX, clampedY)
    }

    private fun nextSignedFloat(): Float {
        rngState = rngState * 6364136223846793005L + 1442695040888963407L
        val bits = (rngState ushr 40).toInt()
        return (bits / 8388607.5f) - 1f
    }
}