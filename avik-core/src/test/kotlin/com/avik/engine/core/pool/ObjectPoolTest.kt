package com.avik.engine.core.pool

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ObjectPoolTest {
    private class Bullet(var value: Int = 0)

    @Test
    fun reusesItemsBlocksDoubleReleaseAndRespectsCap() {
        val pool = ObjectPool(
            factory = { Bullet() },
            reset = { it.value = 0 },
            initialCapacity = 2,
            maxCapacity = 3
        )
        assertEquals(2, pool.totalCreated)
        assertEquals(2, pool.availableCount)

        val a = pool.acquire()
        a.value = 42
        assertEquals(1, pool.availableCount)
        assertEquals(2, pool.totalCreated)

        assertTrue(pool.release(a))
        assertEquals(0, a.value)
        assertEquals(2, pool.availableCount)
        assertFalse(pool.release(a))
        assertEquals(2, pool.availableCount)

        val x = pool.acquire()
        val y = pool.acquire()
        val z = pool.acquire()
        val w = pool.acquire()
        assertEquals(4, pool.totalCreated)
        assertEquals(0, pool.availableCount)

        assertTrue(pool.release(x))
        assertTrue(pool.release(y))
        assertTrue(pool.release(z))
        assertFalse(pool.release(w))
        assertEquals(3, pool.availableCount)
    }
}