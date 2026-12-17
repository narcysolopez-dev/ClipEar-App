package com.clipear.plus

import org.junit.Assert.*
import org.junit.Test

class RecentCopyTest {
    @Test fun fastReplacementAndTwoSources() {
        val recent = RecentCopy()
        val started = mutableListOf<String>()
        fun copy(raw: String, time: Long, stamp: Long = time, explicit: Boolean = false) {
            assertTrue(recent.accept(raw, stamp, time, explicit) { started.add(it) })
        }
        copy("Una  publicación 🔥", 100)
        copy("Una\npublicación", 120)
        copy("Otra", 150)
        copy("Otra", 160, 150)
        copy("😀", 180)
        copy("Otra", 2149)
        assertEquals(listOf("Una publicación", "Otra"), started)
        copy("Otra", 2150)
        copy("Otra", 2151, explicit = true)
        assertEquals(4, started.size)
    }

    @Test fun retryWhenBackgroundStartRejected() {
        val recent = RecentCopy()
        assertFalse(recent.accept("Prueba", 1, 10, false) { false })
        var attempts = 0
        assertTrue(recent.accept("Prueba", 1, 20, false) { attempts++; true })
        assertEquals(1, attempts)
    }
}
