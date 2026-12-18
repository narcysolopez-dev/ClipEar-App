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
}
