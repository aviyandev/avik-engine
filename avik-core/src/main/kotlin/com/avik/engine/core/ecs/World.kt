package com.avik.engine.core.ecs

import com.avik.engine.core.event.EventBus
import kotlin.reflect.KClass

/**
 * Owns entities, component stores, deferred commands, events, and priority-ordered systems.
 * Zero Android/UI dependencies: fully deterministic and headless-testable.
 */
class World {
    private val generations = mutableListOf<Int>()
    private val aliveFlags = mutableListOf<Boolean>()
    private val freeIndices = ArrayDeque<Int>()

    private val componentStores =
        mutableMapOf<KClass<out Component>, MutableMap<EntityId, Component>>()
    private val entityComponentTypes =
        mutableMapOf<EntityId, MutableSet<KClass<out Component>>>()

    private class SystemEntry(
        val system: GameSystem,
        val priority: Int,
        var enabled: Boolean = true,
        var attached: Boolean = true
    )

    private val systems = mutableListOf<SystemEntry>()

    val commands = CommandBuffer()
    val events = EventBus()

    private val context = SystemContext(this, commands, events)

    var aliveCount: Int = 0
        private set

    fun isAlive(entity: EntityId): Boolean {
        val index = entity.index
        if (index < 0 || index >= generations.size) return false
        return aliveFlags[index] && generations[index] == entity.generation
    }

    fun createEntity(): EntityId {
        val index = if (freeIndices.isNotEmpty()) {
            freeIndices.removeFirst()
        } else {
            generations.add(0)
            aliveFlags.add(false)
            generations.lastIndex
        }
        aliveFlags[index] = true
        aliveCount++
        return EntityId.of(index, generations[index])
    }

    fun spawn(vararg components: Component): EntityId {
        val id = createEntity()
        for (component in components) {
            set(id, component)
        }
        return id
    }

    fun destroyEntity(entity: EntityId): Boolean {
        if (!isAlive(entity)) return false
        val index = entity.index
        aliveFlags[index] = false
        generations[index] = (generations[index] + 1) and 0x7FFF_FFFF
        freeIndices.addLast(index)
        aliveCount--

        val types = entityComponentTypes.remove(entity)
        if (types != null) {
            for (type in types) {
                val store = componentStores[type] ?: continue
                store.remove(entity)
                if (store.isEmpty()) componentStores.remove(type)
            }
        }
        return true
    }

    fun set(entity: EntityId, component: Component): Boolean {
        if (!isAlive(entity)) return false
        val type = component::class
        componentStores.getOrPut(type) { LinkedHashMap() }[entity] = component
        entityComponentTypes.getOrPut(entity) { mutableSetOf() }.add(type)
        return true
    }

    fun remove(entity: EntityId, type: KClass<out Component>): Boolean {
        if (!isAlive(entity)) return false
        val store = componentStores[type] ?: return false
        val removed = store.remove(entity) != null
        if (removed) {
            if (store.isEmpty()) componentStores.remove(type)
            entityComponentTypes[entity]?.let { types ->
                types.remove(type)
                if (types.isEmpty()) entityComponentTypes.remove(entity)
            }
        }
        return removed
    }

    inline fun <reified T : Component> remove(entity: EntityId): Boolean =
        remove(entity, T::class)

    @Suppress("UNCHECKED_CAST")
    fun <T : Component> get(entity: EntityId, type: KClass<T>): T? {
        if (!isAlive(entity)) return null
        return componentStores[type]?.get(entity) as? T
    }

    inline fun <reified T : Component> get(entity: EntityId): T? = get(entity, T::class)

    fun has(entity: EntityId, type: KClass<out Component>): Boolean {
        if (!isAlive(entity)) return false
        return componentStores[type]?.containsKey(entity) == true
    }

    inline fun <reified T : Component> has(entity: EntityId): Boolean = has(entity, T::class)

    fun entitiesWith(vararg types: KClass<out Component>): List<EntityId> {
        if (types.isEmpty()) {
            val all = ArrayList<EntityId>(aliveCount)
            for (i in aliveFlags.indices) {
                if (aliveFlags[i]) all.add(EntityId.of(i, generations[i]))
            }
            return all
        }

        var smallestStore: Map<EntityId, Component>? = null
        for (type in types) {
            val store = componentStores[type] ?: return emptyList()
            if (smallestStore == null || store.size < smallestStore.size) {
                smallestStore = store
            }
        }

        val seed = smallestStore ?: return emptyList()
        val result = ArrayList<EntityId>(seed.size)
        for (entity in seed.keys) {
            if (!isAlive(entity)) continue
            var matchesAll = true
            for (type in types) {
                if (componentStores[type]?.containsKey(entity) != true) {
                    matchesAll = false
                    break
                }
            }
            if (matchesAll) result.add(entity)
        }
        return result
    }

    inline fun <reified A : Component> forEach(action: (EntityId, A) -> Unit) {
        for (id in entitiesWith(A::class)) {
            val a = get<A>(id) ?: continue
            action(id, a)
        }
    }

    inline fun <reified A : Component, reified B : Component> forEach(
        action: (EntityId, A, B) -> Unit
    ) {
        for (id in entitiesWith(A::class, B::class)) {
            val a = get<A>(id) ?: continue
            val b = get<B>(id) ?: continue
            action(id, a, b)
        }
    }

    inline fun <reified A : Component, reified B : Component, reified C : Component> forEach(
        action: (EntityId, A, B, C) -> Unit
    ) {
        for (id in entitiesWith(A::class, B::class, C::class)) {
            val a = get<A>(id) ?: continue
            val b = get<B>(id) ?: continue
            val c = get<C>(id) ?: continue
            action(id, a, b, c)
        }
    }

    fun addSystem(system: GameSystem, priority: Int = 0): GameSystem {
        require(systems.none { it.system === system }) { "System already registered: $system" }
        systems.add(SystemEntry(system, priority))
        systems.sortBy { it.priority }
        system.onAttach(this)
        return system
    }

    fun addSystem(priority: Int = 0, block: (SystemContext, Float) -> Unit): GameSystem {
        val system = object : GameSystem {
            override fun update(context: SystemContext, deltaSeconds: Float) {
                block(context, deltaSeconds)
            }
        }
        return addSystem(system, priority)
    }

    fun removeSystem(system: GameSystem): Boolean {
        val index = systems.indexOfFirst { it.system === system }
        if (index < 0) return false
        val entry = systems.removeAt(index)
        entry.attached = false
        entry.system.onDetach(this)
        return true
    }

    fun setSystemEnabled(system: GameSystem, enabled: Boolean): Boolean {
        val entry = systems.firstOrNull { it.system === system } ?: return false
        entry.enabled = enabled
        return true
    }

    fun flushCommands() {
        commands.flush(this)
    }

    fun step(deltaSeconds: Float) {
        flushCommands()
        val snapshot = systems.toList()
        if (snapshot.isEmpty()) {
            events.dispatch()
            return
        }
        for (entry in snapshot) {
            if (!entry.attached || !entry.enabled) continue
            entry.system.update(context, deltaSeconds)
            flushCommands()
            events.dispatch()
        }
    }

    fun clearEntities() {
        for (i in aliveFlags.indices) {
            if (aliveFlags[i]) {
                aliveFlags[i] = false
                generations[i] = (generations[i] + 1) and 0x7FFF_FFFF
                freeIndices.addLast(i)
            }
        }
        aliveCount = 0
        componentStores.clear()
        entityComponentTypes.clear()
        commands.clear()
    }

    fun clearSystems() {
        val snapshot = systems.toList()
        systems.clear()
        for (entry in snapshot) {
            entry.attached = false
            entry.system.onDetach(this)
        }
    }

    fun reset() {
        clearEntities()
        events.clear()
        clearSystems()
    }
}