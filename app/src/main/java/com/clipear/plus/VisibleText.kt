package com.clipear.plus

import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private val metadata = Regex("""(?i)(?:hace )?\d+\s*(?:s|min|h|d|horas?|minutos?|días?|semanas?)\.?|(?:icono|ícono|icon|botón|button|foto de perfil)\b.*|me gusta|comentar|compartir|responder|ver más|ver menos|mostrar más comentarios""")

internal fun readableBlock(value: CharSequence?): String {
    val text = value?.toString()?.trim().orEmpty()
    if (text.length < 10 || metadata.matches(text)) return ""
    return cleanTextForSpeech(text).takeIf { it.count(Char::isLetter) >= 6 }.orEmpty()
}

@Suppress("DEPRECATION")
internal suspend fun visibleText(root: AccessibilityNodeInfo, pkg: String): String {
    val context = currentCoroutineContext()
    var best = ""
    var remaining = 800
    fun visit(node: AccessibilityNodeInfo, depth: Int) {
        try {
            context.ensureActive()
            remaining--
            if (node.packageName?.toString() != pkg || node.isPassword || node.isEditable) return
            val type = node.className?.toString().orEmpty()
            if (node.isVisibleToUser && !type.endsWith("Button") && !type.endsWith("Switch") &&
                !type.endsWith("CheckBox") && !type.endsWith("EditText")) {
                val text = readableBlock(node.text).ifBlank { readableBlock(node.contentDescription) }
                if (text.length > best.length) best = text
            }
            if (depth >= 48) return
            for (i in 0 until node.childCount) {
                if (remaining <= 0) break
                node.getChild(i)?.let { visit(it, depth + 1) }
            }
        } finally {
            node.recycle()
        }
    }
    visit(root, 0)
    return best
}
