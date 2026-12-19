package com.avik.engine.render.compose

import android.graphics.Paint as AndroidPaint
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import com.avik.engine.core.EngineLoop
import com.avik.engine.core.ports.RenderSnapshot

private class FrameTimestamp(var lastNanos: Long = 0L)

/**
 * Thin Compose host that drives EngineLoop using Choreographer (withFrameNanos)
 * and renders the latest immutable RenderSnapshot.
 */
@Composable
fun AvikGameCanvas(
    loop: EngineLoop,
    snapshot: RenderSnapshot?,
    modifier: Modifier = Modifier,
    backgroundColor: Color = Color(0xFF0D1117),
    spriteProvider: (assetId: String) -> ImageBitmap? = { null },
    drawMissingSpritePlaceholder: Boolean = true
) {
    val textPaint = remember {
        AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            isSubpixelText = true
            isLinearText = true
        }
    }
    val frameTime = remember(loop) { FrameTimestamp() }

    LaunchedEffect(loop) {
        frameTime.lastNanos = 0L
        while (true) {
            withFrameNanos { nowNanos ->
                val rawDelta = if (frameTime.lastNanos == 0L) {
                    0f
                } else {
                    ((nowNanos - frameTime.lastNanos) / 1_000_000_000.0).toFloat()
                }
                frameTime.lastNanos = nowNanos
                loop.stepFrame(rawDelta)
            }
        }
    }

    Canvas(modifier = modifier) {
        if (snapshot != null) {
            drawRenderSnapshot(
                snapshot = snapshot,
                textPaint = textPaint,
                backgroundColor = backgroundColor,
                spriteProvider = spriteProvider,
                drawMissingSpritePlaceholder = drawMissingSpritePlaceholder
            )
        } else {
            drawRect(color = backgroundColor)
        }
    }
}