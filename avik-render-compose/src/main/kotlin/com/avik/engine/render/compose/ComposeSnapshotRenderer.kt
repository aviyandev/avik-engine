package com.avik.engine.render.compose

import android.graphics.Paint as AndroidPaint
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.avik.engine.core.ports.RenderCommand
import com.avik.engine.core.ports.RenderSnapshot
import kotlin.math.roundToInt

/**
 * Draws an immutable RenderSnapshot onto a Jetpack Compose DrawScope.
 * Convention: shapes/sprites are centered at position, and screen Y applies 2.5D height (y - z).
 */
fun DrawScope.drawRenderSnapshot(
    snapshot: RenderSnapshot,
    textPaint: AndroidPaint,
    backgroundColor: Color = Color(0xFF0D1117),
    spriteProvider: (assetId: String) -> ImageBitmap? = { null },
    drawMissingSpritePlaceholder: Boolean = true
) {
    drawRect(color = backgroundColor)

    val cam = snapshot.camera
    val baseScale = if (cam.viewportWidth > 0f && cam.viewportHeight > 0f) {
        minOf(size.width / cam.viewportWidth, size.height / cam.viewportHeight)
    } else {
        1f
    }
    val pixelsPerUnit = (baseScale * cam.zoom).coerceAtLeast(0.0001f)

    clipRect {
        withTransform({
            translate(left = size.width * 0.5f, top = size.height * 0.5f)
            scale(scaleX = pixelsPerUnit, scaleY = pixelsPerUnit, pivot = Offset.Zero)
            if (cam.rotationDegrees != 0f) {
                rotate(degrees = -cam.rotationDegrees, pivot = Offset.Zero)
            }
            translate(left = -cam.position.x, top = -cam.position.y)
        }) {
            for (cmd in snapshot.commands) {
                when (cmd) {
                    is RenderCommand.Shadow -> drawShadowCommand(cmd)
                    is RenderCommand.Rect -> drawRectCommand(cmd)
                    is RenderCommand.Circle -> drawCircleCommand(cmd)
                    is RenderCommand.Line -> drawLineCommand(cmd)
                    is RenderCommand.Sprite -> drawSpriteCommand(
                        cmd = cmd,
                        spriteProvider = spriteProvider,
                        drawPlaceholder = drawMissingSpritePlaceholder
                    )
                    is RenderCommand.Text -> drawTextCommand(cmd, textPaint)
                }
            }
        }
    }
}

private fun DrawScope.drawShadowCommand(cmd: RenderCommand.Shadow) {
    val drawY = cmd.position.y - cmd.position.z
    drawOval(
        color = Color(cmd.colorArgb).copy(alpha = cmd.alpha.coerceIn(0f, 1f)),
        topLeft = Offset(cmd.position.x - cmd.radiusX, drawY - cmd.radiusY),
        size = Size(cmd.radiusX * 2f, cmd.radiusY * 2f)
    )
}

private fun DrawScope.drawRectCommand(cmd: RenderCommand.Rect) {
    val drawY = cmd.position.y - cmd.position.z
    val style = if (cmd.filled) Fill else Stroke(width = cmd.strokeWidth)
    withTransform({
        translate(left = cmd.position.x, top = drawY)
        if (cmd.rotationDegrees != 0f) {
            rotate(degrees = cmd.rotationDegrees, pivot = Offset.Zero)
        }
    }) {
        drawRect(
            color = Color(cmd.colorArgb),
            topLeft = Offset(-cmd.width * 0.5f, -cmd.height * 0.5f),
            size = Size(cmd.width, cmd.height),
            style = style
        )
    }
}

private fun DrawScope.drawCircleCommand(cmd: RenderCommand.Circle) {
    val drawY = cmd.position.y - cmd.position.z
    val style = if (cmd.filled) Fill else Stroke(width = cmd.strokeWidth)
    drawCircle(
        color = Color(cmd.colorArgb),
        radius = cmd.radius,
        center = Offset(cmd.position.x, drawY),
        style = style
    )
}

private fun DrawScope.drawLineCommand(cmd: RenderCommand.Line) {
    drawLine(
        color = Color(cmd.colorArgb),
        start = Offset(cmd.position.x, cmd.position.y - cmd.position.z),
        end = Offset(cmd.end.x, cmd.end.y - cmd.end.z),
        strokeWidth = cmd.strokeWidth
    )
}

private fun DrawScope.drawSpriteCommand(
    cmd: RenderCommand.Sprite,
    spriteProvider: (String) -> ImageBitmap?,
    drawPlaceholder: Boolean
) {
    val bitmap = spriteProvider(cmd.assetId)
    val drawY = cmd.position.y - cmd.position.z
    withTransform({
        translate(left = cmd.position.x, top = drawY)
        if (cmd.rotationDegrees != 0f) {
            rotate(degrees = cmd.rotationDegrees, pivot = Offset.Zero)
        }
        if (cmd.scaleX != 1f || cmd.scaleY != 1f) {
            scale(scaleX = cmd.scaleX, scaleY = cmd.scaleY, pivot = Offset.Zero)
        }
        translate(left = -cmd.width * cmd.pivotX, top = -cmd.height * cmd.pivotY)
    }) {
        if (bitmap != null) {
            val filter = if (cmd.tintArgb == RenderCommand.WHITE_ARGB) {
                null
            } else {
                ColorFilter.tint(Color(cmd.tintArgb), BlendMode.Modulate)
            }
            val safeAlpha = cmd.alpha.coerceIn(0f, 1f)
            val dstSize = IntSize(
                width = cmd.width.roundToInt().coerceAtLeast(1),
                height = cmd.height.roundToInt().coerceAtLeast(1)
            )
            if (cmd.u0 == 0f && cmd.v0 == 0f && cmd.u1 == 1f && cmd.v1 == 1f) {
                drawImage(
                    image = bitmap,
                    dstOffset = IntOffset.Zero,
                    dstSize = dstSize,
                    alpha = safeAlpha,
                    colorFilter = filter
                )
            } else {
                val minU = minOf(cmd.u0, cmd.u1).coerceIn(0f, 1f)
                val maxU = maxOf(cmd.u0, cmd.u1).coerceIn(0f, 1f)
                val minV = minOf(cmd.v0, cmd.v1).coerceIn(0f, 1f)
                val maxV = maxOf(cmd.v0, cmd.v1).coerceIn(0f, 1f)

                val bw = bitmap.width
                val bh = bitmap.height
                val srcX = (minU * bw).roundToInt().coerceIn(0, (bw - 1).coerceAtLeast(0))
                val srcY = (minV * bh).roundToInt().coerceIn(0, (bh - 1).coerceAtLeast(0))
                val srcRight = (maxU * bw).roundToInt().coerceIn(srcX + 1, bw)
                val srcBottom = (maxV * bh).roundToInt().coerceIn(srcY + 1, bh)

                val srcOffset = IntOffset(srcX, srcY)
                val srcSize = IntSize(
                    width = (srcRight - srcX).coerceAtLeast(1),
                    height = (srcBottom - srcY).coerceAtLeast(1)
                )

                val flipX = cmd.u0 > cmd.u1
                val flipY = cmd.v0 > cmd.v1
                if (flipX || flipY) {
                    withTransform({
                        scale(
                            scaleX = if (flipX) -1f else 1f,
                            scaleY = if (flipY) -1f else 1f,
                            pivot = Offset(cmd.width * 0.5f, cmd.height * 0.5f)
                        )
                    }) {
                        drawImage(
                            image = bitmap,
                            srcOffset = srcOffset,
                            srcSize = srcSize,
                            dstOffset = IntOffset.Zero,
                            dstSize = dstSize,
                            alpha = safeAlpha,
                            colorFilter = filter
                        )
                    }
                } else {
                    drawImage(
                        image = bitmap,
                        srcOffset = srcOffset,
                        srcSize = srcSize,
                        dstOffset = IntOffset.Zero,
                        dstSize = dstSize,
                        alpha = safeAlpha,
                        colorFilter = filter
                    )
                }
            }
        } else if (drawPlaceholder) {
            val safeAlpha = cmd.alpha.coerceIn(0f, 1f)
            drawRect(
                color = Color(0x66FF00FF).let { it.copy(alpha = it.alpha * safeAlpha) },
                topLeft = Offset.Zero,
                size = Size(cmd.width, cmd.height)
            )
            drawRect(
                color = Color(0xFFFF00FF).copy(alpha = safeAlpha),
                topLeft = Offset.Zero,
                size = Size(cmd.width, cmd.height),
                style = Stroke(width = 2f)
            )
        }
    }
}

private fun DrawScope.drawTextCommand(cmd: RenderCommand.Text, paint: AndroidPaint) {
    paint.color = cmd.colorArgb
    paint.textSize = cmd.sizeWorld.coerceAtLeast(1f)
    paint.textAlign = AndroidPaint.Align.CENTER
    drawContext.canvas.nativeCanvas.drawText(
        cmd.text,
        cmd.position.x,
        cmd.position.y - cmd.position.z,
        paint
    )
}