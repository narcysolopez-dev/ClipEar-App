package com.clipear.plus

import org.junit.Assert.*
import org.junit.Test

class CopySignalsTest {
    @Test fun systemPanelsNeverBecomeSourceApps() {
        for (pkg in listOf("com.android.systemui", "com.miui.notification", "com.miui.controlcenter",
            "com.android.systemui.plugin", "com.google.android.systemui")) assertTrue(CopySignals.system(pkg))
        assertFalse(CopySignals.system("com.facebook.katana"))
        assertTrue(CopySignals.panel("NotificationShadeWindowView"))
        assertTrue(CopySignals.panel("MiuiControlCenterPanel"))
        assertFalse(CopySignals.panel("android.widget.Toast"))
    }
    @Test fun overviewAndShade() {
        assertTrue(CopySignals.homeOrRecents("com.miui.home", "Launcher"))
        assertTrue(CopySignals.homeOrRecents("com.android.launcher3", "QuickstepLauncher"))
        assertTrue(CopySignals.homeOrRecents("com.android.systemui", "RecentsActivity"))
        assertTrue(CopySignals.homeOrRecents("com.android.systemui", "Overview"))
        assertFalse(CopySignals.homeOrRecents("com.android.systemui", "NotificationShadeWindowView"))
        assertFalse(CopySignals.homeOrRecents("com.miui.notification", "ControlCenter"))
        assertFalse(CopySignals.homeOrRecents("com.facebook.katana", "Overview"))
    }

    @Test fun speechWithoutTags() {
        assertEquals("Hola mundo", cleanTextForSpeech("Hola #Nación_2026 🔥 mundo"))
        assertEquals("", cleanTextForSpeech("＃Texto #uno#dos 😃"))
    }

    @Test fun copyNotices() {
        for (label in listOf("Copiado", "Se copió al portapapeles", "Copied!", "Clipboard"))
            assertTrue(CopySignals.notice(label))
        assertFalse(CopySignals.notice("Notificaciones"))
        assertEquals(300L, CopySignals.SETTLE_MS)
    }
}
