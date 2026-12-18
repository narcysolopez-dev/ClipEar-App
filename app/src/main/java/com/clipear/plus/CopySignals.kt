package com.clipear.plus

internal object CopySignals {
    const val SETTLE_MS = 300L
    private val word = Regex("""\b(copiad[oa]s?|portapapeles|copied|clipboard)\b""", RegexOption.IGNORE_CASE)
    private val panels = listOf("notificationshade", "notificationpanel", "controlcenter",
        "quicksettings", "statusbarwindow", "notificationstack", "qscontainer")
    fun system(pkg: String) = pkg == "android" || pkg.startsWith("com.android.systemui") ||
        pkg.startsWith("com.miui.") || pkg.startsWith("com.xiaomi.systemui") ||
        pkg.startsWith("com.android.controlcenter") || pkg.startsWith("com.google.android.systemui")
    fun panel(name: String?) = name != null && panels.any { name.contains(it, ignoreCase = true) }
    fun homeOrRecents(pkg: String, name: String?): Boolean {
        if (panel(name)) return false
        val launcher = pkg == "com.miui.home" || pkg == "com.mi.android.globallauncher" ||
            pkg.startsWith("com.android.launcher") || pkg == "com.google.android.apps.nexuslauncher" ||
            pkg == "com.sec.android.app.launcher" || pkg == "com.huawei.android.launcher"
        val overview = name?.let { it.contains("Recents", true) || it.contains("Overview", true) } == true
        return launcher || (overview && (system(pkg) || pkg.contains("launcher") || pkg.contains("recents")))
    }
    fun clipOverlay(name: String?) = name != null && listOf("ClipboardOverlay", "ClipboardToast", "ClipboardListener")
        .any { name.contains(it, ignoreCase = true) }
    const val FOCUS_MS = 120L
    private val action = Regex("""\b(copiar|copy)\b""", RegexOption.IGNORE_CASE)
    private val accents = Regex("""\p{M}+""")
    private fun fold(label: String) = java.text.Normalizer.normalize(label, java.text.Normalizer.Form.NFD)
        .replace(accents, "")
    fun trigger(label: String) = fold(label).let { action.containsMatchIn(it) || word.containsMatchIn(it) }
    fun copyButton(label: String) = action.containsMatchIn(fold(label))
    fun notice(label: String) = word.containsMatchIn(fold(label))
}
