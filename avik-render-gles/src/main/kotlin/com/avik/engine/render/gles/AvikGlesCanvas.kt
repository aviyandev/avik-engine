package com.avik.engine.render.gles

import android.graphics.Bitmap
import android.opengl.GLSurfaceView
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.avik.engine.core.EngineLoop
import com.avik.engine.core.ports.RenderSnapshot

private class GlesFrameTime(var lastNanos: Long = 0L)

/**
 * Drop-in OpenGL ES 3.0 replacement for AvikGameCanvas.
 * Drives EngineLoop on the main thread (keeping Compose HUD state safe)
 * and streams immutable RenderSnapshots to the GL thread via AtomicReference.
 */
@Composable
fun AvikGlesCanvas(
    loop: EngineLoop,
    snapshot: RenderSnapshot?,
    modifier: Modifier = Modifier,
    backgroundColor: Color = Color(0xFF0D1117),
    spriteProvider: (assetId: String) -> Bitmap? = { null },
    drawMissingSpritePlaceholder: Boolean = true,
    onStatsUpdate: ((GlesFrameStats) -> Unit)? = null
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val bgArgb = backgroundColor.toArgb()
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val currentOnStatsUpdate by rememberUpdatedState(onStatsUpdate)
    val hasStatsCallback = onStatsUpdate != null
    val statsDispatcher: ((GlesFrameStats) -> Unit)? = remember(hasStatsCallback, mainHandler) {
        if (!hasStatsCallback) {
            null
        } else {
            { stats ->
                mainHandler.post { currentOnStatsUpdate?.invoke(stats) }
            }
        }
    }

    val renderer = remember {
        AvikGlesRenderer(
            backgroundColorArgb = bgArgb,
            spriteProvider = spriteProvider,
            drawMissingSpritePlaceholder = drawMissingSpritePlaceholder,
            onStatsUpdate = statsDispatcher
        )
    }
    renderer.setBackgroundColor(bgArgb)
    renderer.spriteProvider = spriteProvider
    renderer.drawMissingSpritePlaceholder = drawMissingSpritePlaceholder
    renderer.onStatsUpdate = statsDispatcher
    if (snapshot != null) {
        renderer.submit(snapshot)
    }

    val glViewHolder = remember { arrayOfNulls<GLSurfaceView>(1) }
    val frameTime = remember(loop) { GlesFrameTime() }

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

    DisposableEffect(hasStatsCallback, mainHandler) {
        if (!hasStatsCallback) {
            mainHandler.removeCallbacksAndMessages(null)
        }
        onDispose {
            mainHandler.removeCallbacksAndMessages(null)
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> glViewHolder[0]?.onPause()
                Lifecycle.Event.ON_RESUME -> glViewHolder[0]?.onResume()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            glViewHolder[0]?.onPause()
            glViewHolder[0] = null
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { context ->
            GLSurfaceView(context).apply {
                setEGLContextClientVersion(3)
                preserveEGLContextOnPause = true
                setRenderer(renderer)
                renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
                glViewHolder[0] = this
            }
        }
    )
}