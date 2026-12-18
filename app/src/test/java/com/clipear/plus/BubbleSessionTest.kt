package com.clipear.plus

import org.junit.Assert.*
import org.junit.Test

class BubbleSessionTest {
    private val session = BubbleSession()
    private val fb = "com.facebook.katana"

    @Test fun dismissalOnlyLastsForOneVisit() {
        session.enter(fb)
        session.dismiss()
        session.enter(fb)
        assertTrue(session.dismissed)
        session.enter(null)
        session.enter(fb)
        assertFalse(session.dismissed)
        session.dismiss()
        session.enter("org.telegram.plus")
        assertFalse(session.dismissed)
        session.dismiss()
        session.reset()
        assertFalse(session.dismissed)
    }

    @Test fun transientWindowsAreNotApps() {
        assertFalse(session.acceptsWindow(fb, "android.widget.ListView"))
        assertFalse(session.acceptsWindow("com.miui.home", "android.view.View"))
        assertFalse(session.acceptsWindow("com.android.systemui", "NotificationShade"))
        assertFalse(session.acceptsWindow("com.google.android.permissioncontroller", "Permissions"))
        assertFalse(session.acceptsWindow(fb, "android.app.AlertDialog"))
        assertTrue(session.acceptsWindow(fb, "com.facebook.MainActivity"))
        assertTrue(CopySignals.homeOrRecents("com.miui.home", "RecentsActivity"))
        assertTrue(CopySignals.homeOrRecents("com.android.launcher3", "Launcher"))
        assertFalse(CopySignals.homeOrRecents("com.android.systemui", "NotificationPanel"))
    }

    @Test fun onlyEnabledAppsCanHostTheBubble() {
        val apps = setOf(fb, "org.telegram.plus")
        for (other in listOf("com.miui.home", "com.android.launcher3", "com.clipear.plus",
                "com.android.settings", "com.android.systemui", null)) {
            session.enter(fb)
            assertEquals(fb, session.visiblePackage(apps::contains))
            session.dismiss()
            session.enter(fb)
            assertNull(session.visiblePackage(apps::contains))
            session.enter(other)
            assertNull(session.visiblePackage(apps::contains))
            session.enter(fb)
            assertEquals(fb, session.visiblePackage(apps::contains))
            session.enter(other)
            assertNull(session.visiblePackage(apps::contains))
        }
        session.enter("org.telegram.plus")
        assertEquals("org.telegram.plus", session.visiblePackage(apps::contains))
        assertNull(session.visiblePackage { false })
    }

    @Test fun systemPanelsAndOverviewHaveDifferentRules() {
        val ui = "com.android.systemui"
        assertTrue(session.transientSystemWindow(ui, "VolumeDialog"))
        assertTrue(session.transientSystemWindow(ui, "NotificationShade"))
        assertTrue(session.transientSystemWindow("com.miui.notification", "ControlCenter"))
        assertFalse(session.transientSystemWindow(ui, "RecentsActivity"))
        assertFalse(session.transientSystemWindow("com.miui.home", "Launcher"))
        assertFalse(session.transientSystemWindow("com.miui.securitycenter", "MainActivity"))
    }

    @Test fun scrollingDoesNotReplaceTheHostApp() {
        val chrome = "com.android.chrome"
        val apps = setOf(fb, "org.telegram.plus")
        session.enter(fb)
        for (pkg in listOf(chrome, "com.android.settings", "com.miui.home", "com.clipear.plus")) {
            assertFalse(session.confirmsChange(pkg, fb, apps::contains))
            assertFalse(session.confirmsChange(pkg, null, apps::contains))
            assertTrue(session.confirmsChange(pkg, pkg, apps::contains))
        }
        val both = apps + chrome
        assertFalse(session.confirmsChange(chrome, fb, both::contains))
        assertTrue(session.confirmsChange(chrome, chrome, both::contains))
        assertTrue(session.transientSystemWindow("com.android.systemui", "android.view.View"))
        assertTrue(session.transientSystemWindow("com.google.android.webview", "AdView"))
        session.enter(null)
        assertTrue(session.confirmsChange(fb, "com.miui.home", apps::contains))
        assertTrue(session.confirmsChange("org.telegram.plus", null, apps::contains))
    }
}
