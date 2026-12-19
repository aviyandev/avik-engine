package com.avik.engine.core.state

data class StateCallbacks<S : Any>(
    val onEnter: (from: S?) -> Unit = {},
    val onUpdate: (deltaSeconds: Float) -> Unit = {},
    val onExit: (to: S) -> Unit = {}
)

/**
 * Simple guarded finite state machine for game phases (MENU, PLAYING, PAUSED) or AI.
 * Register states first, then call start(initialState).
 */
class StateMachine<S : Any>(
    private val canTransition: (from: S, to: S) -> Boolean = { _, _ -> true }
) {
    private val states = mutableMapOf<S, StateCallbacks<S>>()
    private var inTransition = false

    var currentState: S? = null
        private set

    var previousState: S? = null
        private set

    var timeInCurrentState: Float = 0f
        private set

    fun register(state: S, callbacks: StateCallbacks<S>): StateMachine<S> {
        states[state] = callbacks
        return this
    }

    fun register(
        state: S,
        onEnter: (from: S?) -> Unit = {},
        onUpdate: (deltaSeconds: Float) -> Unit = {},
        onExit: (to: S) -> Unit = {}
    ): StateMachine<S> = register(state, StateCallbacks(onEnter, onUpdate, onExit))

    fun start(initialState: S) {
        check(currentState == null) { "StateMachine already started in state $currentState" }
        currentState = initialState
        previousState = null
        timeInCurrentState = 0f
        states[initialState]?.onEnter?.invoke(null)
    }

    fun transitionTo(next: S, force: Boolean = false): Boolean {
        val current = checkNotNull(currentState) {
            "Call start(initialState) before transitionTo($next)"
        }
        check(!inTransition) { "Nested transitionTo($next) inside enter/exit is not supported" }

        if (!force && current == next) return false
        if (!force && !canTransition(current, next)) return false

        inTransition = true
        try {
            states[current]?.onExit?.invoke(next)
            previousState = current
            currentState = next
            timeInCurrentState = 0f
            states[next]?.onEnter?.invoke(current)
        } finally {
            inTransition = false
        }
        return true
    }

    fun update(deltaSeconds: Float) {
        val current = currentState ?: return
        if (deltaSeconds.isFinite() && deltaSeconds > 0f) {
            timeInCurrentState += deltaSeconds
        }
        states[current]?.onUpdate?.invoke(deltaSeconds)
    }

    /**
     * Resets the machine without firing onExit of the previous state.
     * If [initialState] is null, leaves the machine unstarted so [start] can be called again.
     */
    fun reset(initialState: S? = null, notifyEnter: Boolean = false) {
        check(!inTransition) { "Nested reset() inside enter/exit is not supported" }
        previousState = null
        timeInCurrentState = 0f
        currentState = initialState
        if (initialState != null && notifyEnter) {
            inTransition = true
            try {
                states[initialState]?.onEnter?.invoke(null)
            } finally {
                inTransition = false
            }
        }
    }
}