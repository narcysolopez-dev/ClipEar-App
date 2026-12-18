package com.clipear.plus

import org.junit.Assert.assertEquals
import org.junit.Test

class EngineSelectionTest {
    @Test fun preserveAvailableEngines() {
        for (id in listOf(0, 1, 2, 4)) assertEquals(id, Prefs.supportedEngine(id))
    }

    @Test fun retiredEngineReturnsToEdge() {
        assertEquals(Prefs.EDGE, Prefs.supportedEngine(3))
    }
}
