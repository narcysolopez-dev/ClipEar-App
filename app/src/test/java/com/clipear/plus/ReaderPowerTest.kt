package com.clipear.plus

import org.junit.Assert.*
import org.junit.Test

class ReaderPowerTest {
    private val fb = "com.facebook.katana"
    private val plus = "org.telegram.plus"
    private val apps = setOf(fb, plus)

    @Test fun powerOffSurvivesReturningFromShade() {
        assertFalse(shouldWakeReader(fb, fb, false, apps::contains))
        assertFalse(shouldWakeReader(fb, "com.miui.home", false, apps::contains))
        assertFalse(shouldWakeReader(null, "com.clipear.plus", false, apps::contains))
    }

    @Test fun onlyNewAllowedEntriesWakeTheReader() {
        assertTrue(shouldWakeReader(null, fb, false, apps::contains))
        assertTrue(shouldWakeReader("com.miui.home", fb, false, apps::contains))
        assertTrue(shouldWakeReader(fb, plus, false, apps::contains))
        assertFalse(shouldWakeReader(fb, plus, true, apps::contains))
        assertFalse(shouldWakeReader(fb, plus, false) { false })
    }
}
