package com.avik.engine.input

import com.avik.engine.core.math.Vec2
import com.avik.engine.core.ports.InputPort
import com.avik.engine.core.ports.InputState

/**
 * Thread-safe InputPort bridge between UI touch/key callbacks and fixed-step simulation.
 * Call poll() once per fixed simulation tick so edge events (justPressed/justReleased)
 * fire cleanly even for ultra-quick taps between frames.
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
        require(defaultDeadzone.isFinite() && defaultDeadzone in 0f..0.95f) {
            "defaultDeadzone must be in 0..0.95, got $defaultDeadzone"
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
        val len = raw.length()
        val processed = if (!len.isFinite() || len <= deadzone) {
            Vec2.ZERO
        } else if (len > 1f) {
            raw / len
        } else {
            raw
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
     * Releases all held actions and axes (call on app pause/background to prevent stuck controls).
     */
    fun clear() {
        synchronized(lock) {
            heldActions.clear()
            pendingPressed.clear()
            pendingReleased.clear()
            axes.clear()
        }
    }
}