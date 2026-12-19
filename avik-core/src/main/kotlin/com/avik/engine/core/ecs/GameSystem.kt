package com.avik.engine.core.ecs

import com.avik.engine.core.event.EventBus

class SystemContext(
    val world: World,
    val commands: CommandBuffer,
    val events: EventBus
)

/**
 * Pure simulation system executed by World in ascending priority order.
 */
interface GameSystem {
    fun onAttach(world: World) {}
    fun update(context: SystemContext, deltaSeconds: Float)
    fun onDetach(world: World) {}
}