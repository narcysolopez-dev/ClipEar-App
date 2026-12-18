package com.clipear.plus

internal class BubbleSession {
    var current: String? = null
        private set
    private var dismissedForCurrentApp: String? = null
    val dismissed get() = dismissedForCurrentApp != null

    fun enter(pkg: String?) {
        if (current != pkg) reset()
        current = pkg
    }

    fun dismiss() { dismissedForCurrentApp = current ?: "startup" }
    fun reset() { dismissedForCurrentApp = null }

    fun acceptsWindow(pkg: String, name: String?): Boolean {
        if (pkg.endsWith(".permissioncontroller") || pkg.endsWith(".packageinstaller")) return false
        val cls = name.orEmpty()
        return !cls.startsWith("android.widget.") && !cls.startsWith("android.view.") &&
            !cls.contains("PopupWindow", true) && !cls.endsWith("Dialog", true) &&
            !cls.contains("GrantPermissions", true) && !CopySignals.panel(name)
    }
}
