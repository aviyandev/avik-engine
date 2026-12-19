package com.avik.engine.core.sprite

/**
 * Normalized UV sub-rectangle within a sprite sheet or texture asset.
 */
data class TextureRegion(
    val assetId: String,
    val u0: Float = 0f,
    val v0: Float = 0f,
    val u1: Float = 1f,
    val v1: Float = 1f
) {
    init {
        require(assetId.isNotBlank()) { "assetId must not be blank" }
        require(u0.isFinite() && v0.isFinite() && u1.isFinite() && v1.isFinite()) {
            "UV coordinates must be finite: ($u0, $v0, $u1, $v1)"
        }
    }

    fun flipped(flipX: Boolean = false, flipY: Boolean = false): TextureRegion {
        if (!flipX && !flipY) return this
        return copy(
            u0 = if (flipX) u1 else u0,
            u1 = if (flipX) u0 else u1,
            v0 = if (flipY) v1 else v0,
            v1 = if (flipY) v0 else v1
        )
    }

    companion object {
        fun full(assetId: String): TextureRegion = TextureRegion(assetId)

        /**
         * Builds a TextureRegion from pixel coordinates inside an atlas texture.
         * Applies a half-pixel inset (clamped for tiny rects) to prevent GL_LINEAR neighbor bleeding.
         */
        fun fromPixelRect(
            assetId: String,
            x: Int,
            y: Int,
            width: Int,
            height: Int,
            atlasWidth: Int,
            atlasHeight: Int,
            halfPixelInset: Float = 0.5f
        ): TextureRegion {
            require(atlasWidth > 0 && atlasHeight > 0) {
                "Atlas dimensions must be > 0, got ${atlasWidth}x$atlasHeight"
            }
            require(width > 0 && height > 0) {
                "Region dimensions must be > 0, got ${width}x$height"
            }
            require(x >= 0 && y >= 0 && x + width <= atlasWidth && y + height <= atlasHeight) {
                "Region ($x,$y,${width}x$height) is out of atlas bounds (${atlasWidth}x$atlasHeight)"
            }
            require(halfPixelInset.isFinite() && halfPixelInset >= 0f) {
                "halfPixelInset must be finite and >= 0, got $halfPixelInset"
            }

            val insetX = minOf(halfPixelInset, width * 0.25f)
            val insetY = minOf(halfPixelInset, height * 0.25f)
            val invW = 1f / atlasWidth.toFloat()
            val invH = 1f / atlasHeight.toFloat()
            return TextureRegion(
                assetId = assetId,
                u0 = (x + insetX) * invW,
                v0 = (y + insetY) * invH,
                u1 = (x + width - insetX) * invW,
                v1 = (y + height - insetY) * invH
            )
        }
    }
}
