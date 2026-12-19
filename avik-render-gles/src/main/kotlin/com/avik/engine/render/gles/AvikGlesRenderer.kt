package com.avik.engine.render.gles

import android.graphics.Bitmap
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import com.avik.engine.core.ports.RenderCommand
import com.avik.engine.core.ports.RenderSnapshot
import com.avik.engine.core.ports.RendererPort
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicReference
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

data class GlesFrameStats(
    val fps: Int = 0,
    val drawCalls: Int = 0,
    val quads: Int = 0,
    val renderTimeMs: Float = 0f
)

/**
 * OpenGL ES 3.0 RendererPort consuming immutable RenderSnapshots via lock-free AtomicReference.
 * Config properties are @Volatile so UI thread updates and GL thread reads never tear.
 */
class AvikGlesRenderer(
    backgroundColorArgb: Int = 0xFF0D1117.toInt(),
    @Volatile var spriteProvider: (assetId: String) -> Bitmap? = { null },
    @Volatile var drawMissingSpritePlaceholder: Boolean = true,
    @Volatile var onStatsUpdate: ((GlesFrameStats) -> Unit)? = null
) : GLSurfaceView.Renderer, RendererPort {

    private val snapshotRef = AtomicReference<RenderSnapshot?>(null)
    private val batch = GlesQuadBatch(maxQuads = 2048)
    private val shapes = GlesShapeAtlas()
    private val textCache = GlesTextCache(maxEntries = 64)
    private val spriteCache = GlesSpriteCache()

    private val pendingInvalidations = ConcurrentLinkedQueue<String>()

    @Volatile
    private var invalidateAllSprites: Boolean = false

    @Volatile
    private var bgColorArgb: Int = backgroundColorArgb

    private val viewProj = FloatArray(16)
    private val rgba = FloatArray(4)

    @Volatile
    private var surfaceWidth = 1

    @Volatile
    private var surfaceHeight = 1

    private var lastAssetId: String? = null
    private var lastTexId: Int = 0
    private var statsWindowStartNanos = 0L
    private var statsAccumNanos = 0L
    private var statsFrameCount = 0

    fun setBackgroundColor(argb: Int) {
        bgColorArgb = argb
    }

    /**
     * Thread-safe sprite cache invalidation (call after async bitmap finishes loading or updates).
     * Actual GL texture deletion happens safely on the GL thread on the next frame.
     */
    fun invalidateSprite(assetId: String? = null) {
        if (assetId == null) {
            invalidateAllSprites = true
        } else {
            pendingInvalidations.add(assetId)
        }
    }

    override fun submit(snapshot: RenderSnapshot) {
        snapshotRef.set(snapshot)
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glDisable(GLES30.GL_CULL_FACE)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)

        batch.create()
        shapes.create()
        textCache.release()
        spriteCache.release()
        pendingInvalidations.clear()
        invalidateAllSprites = false
        lastAssetId = null
        lastTexId = 0
        statsWindowStartNanos = System.nanoTime()
        statsAccumNanos = 0L
        statsFrameCount = 0
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        surfaceWidth = width.coerceAtLeast(1)
        surfaceHeight = height.coerceAtLeast(1)
        GLES30.glViewport(0, 0, surfaceWidth, surfaceHeight)
    }

    override fun onDrawFrame(gl: GL10?) {
        drainSpriteInvalidations()

        val bg = bgColorArgb
        GLES30.glClearColor(
            ((bg ushr 16) and 0xFF) / 255f,
            ((bg ushr 8) and 0xFF) / 255f,
            (bg and 0xFF) / 255f,
            ((bg ushr 24) and 0xFF) / 255f
        )
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)

        val snapshot = snapshotRef.get() ?: return
        val provider = spriteProvider
        val showPlaceholder = drawMissingSpritePlaceholder
        val statsCb = onStatsUpdate

        val drawStart = System.nanoTime()
        lastAssetId = null
        lastTexId = 0

        GlesMath.computeViewProjMatrix(snapshot.camera, surfaceWidth, surfaceHeight, viewProj)

        batch.begin(viewProj)
        for (cmd in snapshot.commands) {
            when (cmd) {
                is RenderCommand.Shadow -> drawShadow(cmd)
                is RenderCommand.Rect -> drawRect(cmd)
                is RenderCommand.Circle -> drawCircle(cmd)
                is RenderCommand.Line -> drawLine(cmd)
                is RenderCommand.Sprite -> drawSprite(cmd, provider, showPlaceholder)
                is RenderCommand.Text -> drawText(cmd)
            }
        }
        batch.end()

        reportStatsIfDue(drawStart, statsCb)
    }

    private fun drainSpriteInvalidations() {
        if (invalidateAllSprites) {
            invalidateAllSprites = false
            pendingInvalidations.clear()
            spriteCache.invalidate(null)
            return
        }
        while (true) {
            val id = pendingInvalidations.poll() ?: break
            spriteCache.invalidate(id)
        }
    }

    private fun drawShadow(cmd: RenderCommand.Shadow) {
        GlesMath.unpackPremultipliedColor(cmd.colorArgb, cmd.alpha, rgba)
        val drawY = cmd.position.y - cmd.position.z
        val uv = shapes.shadowUv
        batch.drawQuad(
            textureId = shapes.textureId,
            centerX = cmd.position.x,
            drawY = drawY,
            localLeft = -cmd.radiusX,
            localTop = -cmd.radiusY,
            localRight = cmd.radiusX,
            localBottom = cmd.radiusY,
            rotationDegrees = 0f,
            u0 = uv.u0,
            v0 = uv.v0,
            u1 = uv.u1,
            v1 = uv.v1,
            colorRgba = rgba
        )
    }

    private fun drawRect(cmd: RenderCommand.Rect) {
        GlesMath.unpackPremultipliedColor(cmd.colorArgb, 1f, rgba)
        val drawY = cmd.position.y - cmd.position.z
        val hw = cmd.width * 0.5f
        val hh = cmd.height * 0.5f
        val uv = shapes.whiteUv

        if (cmd.filled) {
            batch.drawQuad(
                textureId = shapes.textureId,
                centerX = cmd.position.x,
                drawY = drawY,
                localLeft = -hw,
                localTop = -hh,
                localRight = hw,
                localBottom = hh,
                rotationDegrees = cmd.rotationDegrees,
                u0 = uv.u0,
                v0 = uv.v0,
                u1 = uv.u1,
                v1 = uv.v1,
                colorRgba = rgba
            )
            return
        }

        val t = cmd.strokeWidth.coerceAtLeast(0.5f)
        batch.drawQuad(shapes.textureId, cmd.position.x, drawY, -hw, -hh, hw, -hh + t, cmd.rotationDegrees, uv.u0, uv.v0, uv.u1, uv.v1, rgba)
        batch.drawQuad(shapes.textureId, cmd.position.x, drawY, -hw, hh - t, hw, hh, cmd.rotationDegrees, uv.u0, uv.v0, uv.u1, uv.v1, rgba)
        batch.drawQuad(shapes.textureId, cmd.position.x, drawY, -hw, -hh, -hw + t, hh, cmd.rotationDegrees, uv.u0, uv.v0, uv.u1, uv.v1, rgba)
        batch.drawQuad(shapes.textureId, cmd.position.x, drawY, hw - t, -hh, hw, hh, cmd.rotationDegrees, uv.u0, uv.v0, uv.u1, uv.v1, rgba)
    }

    private fun drawCircle(cmd: RenderCommand.Circle) {
        GlesMath.unpackPremultipliedColor(cmd.colorArgb, 1f, rgba)
        val drawY = cmd.position.y - cmd.position.z
        if (cmd.filled) {
            val uv = shapes.circleUv
            batch.drawQuad(
                textureId = shapes.textureId,
                centerX = cmd.position.x,
                drawY = drawY,
                localLeft = -cmd.radius,
                localTop = -cmd.radius,
                localRight = cmd.radius,
                localBottom = cmd.radius,
                rotationDegrees = 0f,
                u0 = uv.u0,
                v0 = uv.v0,
                u1 = uv.u1,
                v1 = uv.v1,
                colorRgba = rgba
            )
            return
        }

        val uv = shapes.whiteUv
        val step = (2.0 * PI / CIRCLE_OUTLINE_SEGMENTS).toFloat()
        var prevX = cmd.position.x + cmd.radius
        var prevY = drawY
        for (i in 1..CIRCLE_OUTLINE_SEGMENTS) {
            val angle = i * step
            val nextX = cmd.position.x + cos(angle) * cmd.radius
            val nextY = drawY + sin(angle) * cmd.radius
            batch.drawLine(shapes.textureId, prevX, prevY, nextX, nextY, cmd.strokeWidth, uv.u0, uv.v0, rgba)
            prevX = nextX
            prevY = nextY
        }
    }

    private fun drawLine(cmd: RenderCommand.Line) {
        GlesMath.unpackPremultipliedColor(cmd.colorArgb, 1f, rgba)
        val uv = shapes.whiteUv
        batch.drawLine(
            textureId = shapes.textureId,
            x1 = cmd.position.x,
            y1 = cmd.position.y - cmd.position.z,
            x2 = cmd.end.x,
            y2 = cmd.end.y - cmd.end.z,
            thickness = cmd.strokeWidth,
            u = uv.u0,
            v = uv.v0,
            colorRgba = rgba
        )
    }

    private fun drawSprite(
        cmd: RenderCommand.Sprite,
        provider: (String) -> Bitmap?,
        showPlaceholder: Boolean
    ) {
        val drawY = cmd.position.y - cmd.position.z
        val localLeft = -cmd.width * cmd.pivotX * cmd.scaleX
        val localRight = cmd.width * (1f - cmd.pivotX) * cmd.scaleX
        val localTop = -cmd.height * cmd.pivotY * cmd.scaleY
        val localBottom = cmd.height * (1f - cmd.pivotY) * cmd.scaleY

        val texId = if (cmd.assetId == lastAssetId) {
            lastTexId
        } else {
            spriteCache.resolve(cmd.assetId, provider).also { resolved ->
                lastAssetId = cmd.assetId
                lastTexId = resolved
            }
        }

        if (texId != 0) {
            GlesMath.unpackPremultipliedColor(cmd.tintArgb, cmd.alpha, rgba)
            batch.drawQuad(
                textureId = texId,
                centerX = cmd.position.x,
                drawY = drawY,
                localLeft = localLeft,
                localTop = localTop,
                localRight = localRight,
                localBottom = localBottom,
                rotationDegrees = cmd.rotationDegrees,
                u0 = cmd.u0,
                v0 = cmd.v0,
                u1 = cmd.u1,
                v1 = cmd.v1,
                colorRgba = rgba
            )
        } else if (showPlaceholder) {
            val uv = shapes.whiteUv
            GlesMath.unpackPremultipliedColor(0x88FF00FF.toInt(), cmd.alpha, rgba)
            batch.drawQuad(
                shapes.textureId, cmd.position.x, drawY,
                localLeft, localTop, localRight, localBottom,
                cmd.rotationDegrees, uv.u0, uv.v0, uv.u1, uv.v1, rgba
            )
        }
    }

    private fun drawText(cmd: RenderCommand.Text) {
        val cached = textCache.getOrCreate(cmd.text) ?: return
        val scale = cmd.sizeWorld.coerceAtLeast(1f) / GlesTextCache.RASTER_TEXT_SIZE_PX
        val worldW = cached.widthPx * scale
        val worldH = cached.heightPx * scale
        val pivotY = cached.baselineOffsetPx / cached.heightPx.toFloat()

        GlesMath.unpackPremultipliedColor(cmd.colorArgb, 1f, rgba)
        batch.drawQuad(
            textureId = cached.textureId,
            centerX = cmd.position.x,
            drawY = cmd.position.y - cmd.position.z,
            localLeft = -worldW * 0.5f,
            localTop = -worldH * pivotY,
            localRight = worldW * 0.5f,
            localBottom = worldH * (1f - pivotY),
            rotationDegrees = 0f,
            u0 = 0f,
            v0 = 0f,
            u1 = 1f,
            v1 = 1f,
            colorRgba = rgba
        )
    }

    private fun reportStatsIfDue(
        drawStartNanos: Long,
        callback: ((GlesFrameStats) -> Unit)?
    ) {
        if (callback == null) return
        statsFrameCount++
        statsAccumNanos += System.nanoTime() - drawStartNanos
        val elapsedNanos = System.nanoTime() - statsWindowStartNanos
        if (elapsedNanos >= 500_000_000L) {
            val fps = (statsFrameCount * 1_000_000_000.0 / elapsedNanos).toInt()
            val avgMs = (statsAccumNanos / statsFrameCount.toFloat()) / 1_000_000f
            statsWindowStartNanos = System.nanoTime()
            statsAccumNanos = 0L
            statsFrameCount = 0
            callback(
                GlesFrameStats(
                    fps = fps,
                    drawCalls = batch.frameDrawCalls,
                    quads = batch.frameQuads,
                    renderTimeMs = avgMs
                )
            )
        }
    }

    companion object {
        private const val CIRCLE_OUTLINE_SEGMENTS = 24
    }
}