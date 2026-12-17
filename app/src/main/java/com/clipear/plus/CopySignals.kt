package com.clipear.plus

internal object CopySignals {
    const val SETTLE_MS = 200L
    private val word = Regex("""\b(copiad[oa]s?|portapapeles|copied|clipboard)\b""", RegexOption.IGNORE_CASE)
    private val panels = listOf("notificationshade", "notificationpanel", "controlcenter",
        "quicksettings", "statusbarwindow", "notificationstack", "qscontainer")
    fun system(pkg: String) = pkg == "android" || pkg.startsWith("com.android.systemui") ||
        pkg.startsWith("com.miui.") || pkg.startsWith("com.xiaomi.systemui") ||
        pkg.startsWith("com.android.controlcenter") || pkg.startsWith("com.google.android.systemui")
    fun panel(name: String?) = name != null && panels.any { name.contains(it, ignoreCase = true) }
    fun notice(label: String) = word.containsMatchIn(label)
}
