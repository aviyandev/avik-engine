package com.avik.engine.render.gles

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.opengl.GLES30
import android.opengl.GLUtils
import kotlin.math.ceil

internal data class UvRect(val u0: Float, val v0: Float, val u1: Float, val v1: Float)

internal data class CachedText(
    val textureId: Int,
    val widthPx: Int,
    val heightPx: Int,
    val baselineOffsetPx: Float
)

internal fun uploadBitmapTexture(bitmap: Bitmap): Int {
    val ids = IntArray(1)
    GLES30.glGenTextures(1, ids, 0)
    val texId = ids[0]
    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texId)
    GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
    GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
    GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
    GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
    GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bitmap, 0)
    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
    return texId
}

/**
 * Single 256x64 procedural atlas holding white pixel, crisp AA circle, and soft radial shadow.
 * Keeps rects, lines, circles, particles, and shadows in ONE draw call.
 */
internal class GlesShapeAtlas {
    var textureId: Int = 0
        private set

    val whiteUv = UvRect(8f / ATLAS_W, 8f / ATLAS_H, 8f / ATLAS_W, 8f / ATLAS_H)
    val circleUv = UvRect(24f / ATLAS_W, 0f, 88f / ATLAS_W, 1f)
    val shadowUv = UvRect(96f / ATLAS_W, 0f, 160f / ATLAS_W, 1f)

    fun create() {
        release()
        val bitmap = Bitmap.createBitmap(ATLAS_W, ATLAS_H, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        // Solid white block for rects, lines, and outlines
        paint.color = Color.WHITE
        canvas.drawRect(0f, 0f, 16f, 16f, paint)

        // Crisp anti-aliased solid white circle (4px transparent padding inside 64x64 cell)
        canvas.drawCircle(56f, 32f, 28.5f, paint)

        // Soft radial falloff shadow (white tinted to shadow color at draw time)
        paint.shader = RadialGradient(
            128f,
            32f,
            30f,
            intArrayOf(
                Color.argb(255, 255, 255, 255),
                Color.argb(205, 255, 255, 255),
                Color.argb(70, 255, 255, 255),
                Color.argb(0, 255, 255, 255)
            ),
            floatArrayOf(0f, 0.45f, 0.78f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(128f, 32f, 30f, paint)

        textureId = uploadBitmapTexture(bitmap)
        bitmap.recycle()
    }

    fun release() {
        if (textureId != 0) {
            GLES30.glDeleteTextures(1, intArrayOf(textureId), 0)
            textureId = 0
        }
    }

    companion object {
        private const val ATLAS_W = 256
        private const val ATLAS_H = 64
    }
}

/**
 * LRU-bounded texture cache rendering crisp white alpha text once per unique string.
 */
internal class GlesTextCache(private val maxEntries: Int = 64) {
    private val entries = LinkedHashMap<String, CachedText>(32, 0.75f, true)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = RASTER_TEXT_SIZE_PX
        textAlign = Paint.Align.LEFT
        isSubpixelText = true
    }

    fun getOrCreate(text: String): CachedText? {
        if (text.isEmpty()) return null
        entries[text]?.let { return it }

        if (entries.size >= maxEntries) {
            val iterator = entries.entries.iterator()
            if (iterator.hasNext()) {
                val eldest = iterator.next().value
                GLES30.glDeleteTextures(1, intArrayOf(eldest.textureId), 0)
                iterator.remove()
            }
        }

        val fm = paint.fontMetrics
        val pad = 4
        val width = (ceil(paint.measureText(text).toDouble()).toInt() + pad * 2).coerceIn(2, 2048)
        val height = (ceil((fm.descent - fm.ascent).toDouble()).toInt() + pad * 2).coerceIn(2, 512)
        val baseline = -fm.ascent + pad

        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawText(text, pad.toFloat(), baseline, paint)

        val texId = uploadBitmapTexture(bitmap)
        bitmap.recycle()

        val cached = CachedText(texId, width, height, baseline)
        entries[text] = cached
        return cached
    }

    fun release() {
        if (entries.isEmpty()) return
        val ids = IntArray(entries.size)
        var i = 0
        for (entry in entries.values) {
            ids[i++] = entry.textureId
        }
        GLES30.glDeleteTextures(ids.size, ids, 0)
        entries.clear()
    }

    companion object {
        const val RASTER_TEXT_SIZE_PX = 64f
    }
}

/**
 * Caches sprite Bitmap -> OpenGL texture IDs safely across EGL context recreation.
 */
internal class GlesSpriteCache {
    private val textureIds = mutableMapOf<String, Int>()
    private val missingIds = mutableSetOf<String>()

    fun resolve(assetId: String, provider: (String) -> Bitmap?): Int {
        textureIds[assetId]?.let { return it }
        if (assetId in missingIds) return 0

        val bitmap = provider(assetId)
        if (bitmap == null || bitmap.isRecycled) {
            missingIds.add(assetId)
            return 0
        }

        val texId = uploadBitmapTexture(bitmap)
        textureIds[assetId] = texId
        return texId
    }

    fun invalidate(assetId: String? = null) {
        if (assetId == null) {
            release()
            return
        }
        missingIds.remove(assetId)
        textureIds.remove(assetId)?.let { texId ->
            GLES30.glDeleteTextures(1, intArrayOf(texId), 0)
        }
    }

    fun release() {
        if (textureIds.isNotEmpty()) {
            val ids = textureIds.values.toIntArray()
            GLES30.glDeleteTextures(ids.size, ids, 0)
            textureIds.clear()
        }
        missingIds.clear()
    }
}