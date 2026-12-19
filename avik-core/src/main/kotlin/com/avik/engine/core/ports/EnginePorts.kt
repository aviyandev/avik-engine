package com.avik.engine.core.ports

import com.avik.engine.core.math.Vec2
import com.avik.engine.core.math.Vec3
import java.util.Collections

/**
 * Renderer-agnostic draw command using world-space Vec3 (+X right, +Y down, +Z height).
 * Adapters (Compose 2D, OpenGL ES 3.0, or future 2.5D/3D renderers) consume these directly.
 */
sealed interface RenderCommand {
    val position: Vec3
    val layer: Int
    val sortY: Float
    val tieBreaker: Long

    data class Sprite(
        val assetId: String,
        override val position: Vec3,
        val width: Float,
        val height: Float,
        val rotationDegrees: Float = 0f,
        val scaleX: Float = 1f,
        val scaleY: Float = 1f,
        val pivotX: Float = 0.5f,
        val pivotY: Float = 0.5f,
        val alpha: Float = 1f,
        val tintArgb: Int = WHITE_ARGB,
        override val layer: Int = 0,
        override val sortY: Float = position.y,
        override val tieBreaker: Long = 0L,
        val u0: Float = 0f,
        val v0: Float = 0f,
        val u1: Float = 1f,
        val v1: Float = 1f
    ) : RenderCommand

    data class Shadow(
        override val position: Vec3,
        val radiusX: Float,
        val radiusY: Float,
        val alpha: Float = 0.35f,
        val colorArgb: Int = BLACK_ARGB,
        override val layer: Int = -1,
        override val sortY: Float = position.y,
        override val tieBreaker: Long = 0L
    ) : RenderCommand

    data class Rect(
        override val position: Vec3,
        val width: Float,
        val height: Float,
        val colorArgb: Int = WHITE_ARGB,
        val rotationDegrees: Float = 0f,
        val filled: Boolean = true,
        val strokeWidth: Float = 2f,
        override val layer: Int = 0,
        override val sortY: Float = position.y,
        override val tieBreaker: Long = 0L
    ) : RenderCommand

    data class Circle(
        override val position: Vec3,
        val radius: Float,
        val colorArgb: Int = WHITE_ARGB,
        val filled: Boolean = true,
        val strokeWidth: Float = 2f,
        override val layer: Int = 0,
        override val sortY: Float = position.y,
        override val tieBreaker: Long = 0L
    ) : RenderCommand

    data class Line(
        override val position: Vec3,
        val end: Vec3,
        val colorArgb: Int = WHITE_ARGB,
        val strokeWidth: Float = 2f,
        override val layer: Int = 0,
        override val sortY: Float = maxOf(position.y, end.y),
        override val tieBreaker: Long = 0L
    ) : RenderCommand

    data class Text(
        val text: String,
        override val position: Vec3,
        val sizeWorld: Float = 16f,
        val colorArgb: Int = WHITE_ARGB,
        override val layer: Int = 100,
        override val sortY: Float = position.y,
        override val tieBreaker: Long = 0L
    ) : RenderCommand

    companion object {
        const val WHITE_ARGB: Int = -1
        const val BLACK_ARGB: Int = 0xFF000000.toInt()
    }
}

data class CameraSnapshot(
    val position: Vec2 = Vec2.ZERO,
    val zoom: Float = 1f,
    val rotationDegrees: Float = 0f,
    val viewportWidth: Float = 0f,
    val viewportHeight: Float = 0f
)

/**
 * Immutable frame snapshot passed from simulation to any renderer adapter.
 */
data class RenderSnapshot(
    val frameId: Long,
    val simTimeSeconds: Double,
    val alpha: Float,
    val camera: CameraSnapshot,
    val commands: List<RenderCommand>
) {
    companion object {
        // Primitive comparisons avoid boxing overhead in TimSort hot paths.
        private val ORDER: Comparator<RenderCommand> = Comparator { a, b ->
            val layerCmp = a.layer.compareTo(b.layer)
            if (layerCmp != 0) return@Comparator layerCmp
            val yCmp = a.sortY.compareTo(b.sortY)
            if (yCmp != 0) return@Comparator yCmp
            a.tieBreaker.compareTo(b.tieBreaker)
        }

        private fun isAlreadySorted(list: List<RenderCommand>): Boolean {
            for (i in 1 until list.size) {
                if (ORDER.compare(list[i - 1], list[i]) > 0) return false
            }
            return true
        }

        internal fun sortedOwned(
            frameId: Long,
            simTimeSeconds: Double,
            alpha: Float,
            camera: CameraSnapshot,
            ownedList: MutableList<RenderCommand>
        ): RenderSnapshot {
            if (ownedList.size > 1 && !isAlreadySorted(ownedList)) {
                ownedList.sortWith(ORDER)
            }
            return RenderSnapshot(
                frameId = frameId,
                simTimeSeconds = simTimeSeconds,
                alpha = alpha,
                camera = camera,
                commands = Collections.unmodifiableList(ownedList)
            )
        }

        fun sorted(
            frameId: Long,
            simTimeSeconds: Double,
            alpha: Float,
            camera: CameraSnapshot,
            commands: List<RenderCommand>
        ): RenderSnapshot {
            if (commands.isEmpty()) {
                return RenderSnapshot(frameId, simTimeSeconds, alpha, camera, emptyList())
            }
            return sortedOwned(frameId, simTimeSeconds, alpha, camera, ArrayList(commands))
        }
    }
}

class RenderSnapshotBuilder {
    private var commands = ArrayList<RenderCommand>(64)

    fun clear() {
        commands.clear()
    }

    fun add(command: RenderCommand) {
        commands.add(command)
    }

    fun build(
        frameId: Long,
        simTimeSeconds: Double,
        alpha: Float,
        camera: CameraSnapshot = CameraSnapshot(),
        sort: Boolean = true
    ): RenderSnapshot {
        if (commands.isEmpty()) {
            return RenderSnapshot(frameId, simTimeSeconds, alpha, camera, emptyList())
        }
        val out = commands
        commands = ArrayList(out.size.coerceAtLeast(16))
        return if (sort) {
            RenderSnapshot.sortedOwned(frameId, simTimeSeconds, alpha, camera, out)
        } else {
            RenderSnapshot(
                frameId = frameId,
                simTimeSeconds = simTimeSeconds,
                alpha = alpha,
                camera = camera,
                commands = Collections.unmodifiableList(out)
            )
        }
    }
}

interface RendererPort {
    fun submit(snapshot: RenderSnapshot)
}

interface AudioPort {
    fun playSfx(soundId: String, volume: Float = 1f, pitch: Float = 1f)
    fun playMusic(trackId: String, volume: Float = 1f, loop: Boolean = true)
    fun stopMusic()
    fun setMuted(muted: Boolean)
    fun stopAll()
}

data class InputState(
    val axes: Map<String, Vec2> = emptyMap(),
    val heldActions: Set<String> = emptySet(),
    val pressedActions: Set<String> = emptySet(),
    val releasedActions: Set<String> = emptySet()
) {
    fun axis(name: String): Vec2 = axes[name] ?: Vec2.ZERO
    fun isHeld(action: String): Boolean = action in heldActions
    fun justPressed(action: String): Boolean = action in pressedActions
    fun justReleased(action: String): Boolean = action in releasedActions

    companion object {
        val EMPTY = InputState()
    }
}

fun interface InputPort {
    fun poll(): InputState
}