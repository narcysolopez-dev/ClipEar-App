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
    @Test fun copyNotices() {
        for (label in listOf("Copiado", "Se copió al portapapeles", "Copied!", "Clipboard"))
            assertTrue(CopySignals.notice(label))
        assertFalse(CopySignals.notice("Notificaciones"))
        assertTrue(CopySignals.SETTLE_MS in 150L..250L)
    }
}
