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

    fun dismiss() { dismissedForCurrentApp = current }
    fun reset() { dismissedForCurrentApp = null }

    fun visiblePackage(allowed: (String) -> Boolean): String? =
        current?.takeIf { !dismissed && allowed(it) }

    fun transientSystemWindow(pkg: String, name: String?): Boolean {
        if (CopySignals.homeOrRecents(pkg, name)) return false
        if (pkg.startsWith("com.android.systemui") || pkg.startsWith("com.google.android.systemui") ||
            pkg.startsWith("com.xiaomi.systemui") || pkg == "com.google.android.webview" ||
            pkg == "com.android.webview") return true
        if (pkg == "com.miui.notification" || pkg == "com.android.controlcenter") return true
        if (!CopySignals.system(pkg)) return false
        val cls = name.orEmpty()
        return CopySignals.panel(cls) || CopySignals.clipOverlay(cls) ||
            cls.contains("Volume", true) || cls.contains("NotificationShade", true) ||
            cls.contains("StatusBar", true) || cls.contains("QuickSettings", true)
    }

    // Chrome puede emitir eventos dentro de otra app sin ser la ventana activa.
    fun needsRoot(pkg: String, allowed: (String) -> Boolean): Boolean =
        !allowed(pkg) || (pkg == "com.android.chrome" && current != pkg &&
            current?.let(allowed) == true)

    fun confirmsChange(pkg: String, root: String?, allowed: (String) -> Boolean): Boolean =
        !needsRoot(pkg, allowed) || (pkg.isNotBlank() && root == pkg)

    fun acceptsWindow(pkg: String, name: String?): Boolean {
        if (pkg.endsWith(".permissioncontroller") || pkg.endsWith(".packageinstaller")) return false
        val cls = name.orEmpty()
        return !cls.startsWith("android.widget.") && !cls.startsWith("android.view.") &&
            !cls.contains("PopupWindow", true) && !cls.endsWith("Dialog", true) &&
            !cls.contains("GrantPermissions", true) && !CopySignals.panel(name)
    }
}
