package com.avik.engine.input

import com.avik.engine.core.math.Vec2
import com.avik.engine.core.ports.InputPort
import com.avik.engine.core.ports.InputState

/**
 * Thread-safe InputPort bridge between UI touch/key callbacks and fixed-step simulation.
 * Applies smooth radial deadzone rescaling ([deadzone..1f] -> [0f..1f]) and guards non-finite inputs.
 */
class InputController(
    private val defaultDeadzone: Float = 0.08f
) : InputPort {
    private val lock = Any()
    private val heldActions = mutableSetOf<String>()
    private val pendingPressed = mutableSetOf<String>()
    private val pendingReleased = mutableSetOf<String>()
    private val axes = mutableMapOf<String, Vec2>()

    init {
        require(defaultDeadzone.isFinite() && defaultDeadzone in 0f..MAX_DEADZONE) {
            "defaultDeadzone must be in 0..$MAX_DEADZONE, got $defaultDeadzone"
        }
    }

    fun setActionHeld(action: String, held: Boolean) {
        synchronized(lock) {
            val wasHeld = action in heldActions
            if (held == wasHeld) return
            if (held) {
                heldActions.add(action)
                pendingPressed.add(action)
            } else {
                heldActions.remove(action)
                pendingReleased.add(action)
            }
        }
    }

    fun setAxis(name: String, raw: Vec2, deadzone: Float = defaultDeadzone) {
        val safeDeadzone = if (deadzone.isFinite()) {
            deadzone.coerceIn(0f, MAX_DEADZONE)
        } else {
            defaultDeadzone
        }

        val processed = if (!raw.x.isFinite() || !raw.y.isFinite()) {
            Vec2.ZERO
        } else {
            val len = raw.length()
            if (!len.isFinite() || len <= safeDeadzone) {
                Vec2.ZERO
            } else {
                val clampedLen = len.coerceAtMost(1f)
                val rescaled = ((clampedLen - safeDeadzone) / (1f - safeDeadzone)).coerceIn(0f, 1f)
                raw * (rescaled / len)
            }
        }

        synchronized(lock) {
            if (processed == Vec2.ZERO) {
                axes.remove(name)
            } else {
                axes[name] = processed
            }
        }
    }

    fun setDigitalAxis(
        name: String,
        left: Boolean,
        right: Boolean,
        up: Boolean = false,
        down: Boolean = false
    ) {
        val x = (if (right) 1f else 0f) - (if (left) 1f else 0f)
        val y = (if (down) 1f else 0f) - (if (up) 1f else 0f)
        setAxis(name, Vec2(x, y), deadzone = 0f)
    }

    override fun poll(): InputState = synchronized(lock) {
        val snapshot = InputState(
            axes = axes.toMap(),
            heldActions = heldActions.toSet(),
            pressedActions = pendingPressed.toSet(),
            releasedActions = pendingReleased.toSet()
        )
        pendingPressed.clear()
        pendingReleased.clear()
        snapshot
    }

    /**
     * Releases all held actions and axes.
     * Pass [emitReleases] = true on pause/interrupt if gameplay needs justReleased edge events.
     */
    fun clear(emitReleases: Boolean = false) {
        synchronized(lock) {
            if (emitReleases) {
                pendingReleased.addAll(heldActions)
            } else {
                pendingReleased.clear()
            }
            heldActions.clear()
            pendingPressed.clear()
            axes.clear()
        }
    }

    companion object {
        private const val MAX_DEADZONE = 0.95f
    }
}