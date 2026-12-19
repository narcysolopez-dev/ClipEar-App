package com.clipear.plus

import org.junit.Assert.*
import org.junit.Test

class ReaderPowerTest {
    private val fb = "com.facebook.katana"
    private val plus = "org.telegram.plus"
    private val apps = setOf(fb, plus)

    @Test fun powerOffSurvivesReturningFromShade() {
        assertFalse(shouldWakeReader(fb, fb, false, true, apps::contains))
        assertFalse(shouldWakeReader(fb, "com.miui.home", false, true, apps::contains))
        assertFalse(shouldWakeReader(null, "com.clipear.plus", false, true, apps::contains))
    }

    @Test fun onlyNewAllowedEntriesWakeTheReader() {
        assertTrue(shouldWakeReader(null, fb, false, true, apps::contains))
        assertTrue(shouldWakeReader("com.miui.home", fb, false, true, apps::contains))
        assertTrue(shouldWakeReader(fb, plus, false, true, apps::contains))
        assertFalse(shouldWakeReader(fb, plus, true, true, apps::contains))
        assertFalse(shouldWakeReader(fb, plus, false, true) { false })
    }

    @Test fun masterOffBlocksNewSessionsAndReconnects() {
        for (pkg in apps) {
            assertFalse(shouldWakeReader(null, pkg, false, false, apps::contains))
            assertFalse(shouldWakeReader("com.miui.home", pkg, false, false, apps::contains))
            assertTrue(shouldWakeReader("com.miui.home", pkg, false, true, apps::contains))
        }
    }
}
