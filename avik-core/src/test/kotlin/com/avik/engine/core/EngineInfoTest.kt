package com.avik.engine.core

import org.junit.Assert.assertEquals
import org.junit.Test

class EngineInfoTest {
    @Test
    fun reportsEngineIdentity() {
        assertEquals("AVIK Engine", EngineInfo.NAME)
        assertEquals("0.1.0", EngineInfo.VERSION)
    }
}