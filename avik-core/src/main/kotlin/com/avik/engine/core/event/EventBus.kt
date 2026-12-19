package com.avik.engine.core.event

import kotlin.reflect.KClass

interface GameEvent

fun interface EventSubscription {
    fun cancel()
}

/**
 * Deferred, exact-type publish/subscribe event bus.
 * Events emitted during dispatch are delivered on the next dispatch() call
 * to prevent re-entrant infinite loops.
 */
class EventBus {
    private val listeners = mutableMapOf<KClass<out GameEvent>, MutableList<(GameEvent) -> Unit>>()
    private val pending = mutableListOf<GameEvent>()

    val pendingCount: Int get() = pending.size

    fun <T : GameEvent> subscribe(type: KClass<T>, handler: (T) -> Unit): EventSubscription {
        @Suppress("UNCHECKED_CAST")
        val wrapper: (GameEvent) -> Unit = { event -> handler(event as T) }
        listeners.getOrPut(type) { mutableListOf() }.add(wrapper)

        var active = true
        return EventSubscription {
            if (active) {
                active = false
                listeners[type]?.let { current ->
                    current.remove(wrapper)
                    if (current.isEmpty()) listeners.remove(type)
                }
            }
        }
    }

    inline fun <reified T : GameEvent> subscribe(
        noinline handler: (T) -> Unit
    ): EventSubscription = subscribe(T::class, handler)

    fun emit(event: GameEvent) {
        pending.add(event)
    }

    fun dispatch() {
        if (pending.isEmpty()) return
        val batch = pending.toList()
        pending.clear()

        for (event in batch) {
            val handlers = listeners[event::class]?.toList() ?: continue
            for (handler in handlers) {
                handler(event)
            }
        }
    }

    fun clearPending() {
        pending.clear()
    }

    fun clear() {
        pending.clear()
        listeners.clear()
    }
}