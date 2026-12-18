package com.clipear.plus

import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

@Suppress("DEPRECATION")
internal suspend fun visibleText(root: AccessibilityNodeInfo, pkg: String): String {
    val context = currentCoroutineContext()
    val nodes = ArrayList<ScreenNode>()
    var remaining = 800
    fun visit(node: AccessibilityNodeInfo, depth: Int) {
        try {
            context.ensureActive()
            remaining--
            if (node.packageName?.toString() != pkg || node.isPassword || node.isEditable) return
            val type = node.className?.toString().orEmpty()
            if (node.isVisibleToUser && !type.endsWith("Button") && !type.endsWith("Switch") &&
                !type.endsWith("CheckBox") && !type.endsWith("EditText")) {
                val text = node.text?.toString().orEmpty()
                val description = node.contentDescription?.toString().orEmpty()
                if (text.isNotBlank() || description.isNotBlank()) {
                    nodes.add(ScreenNode(text, description, type.endsWith("ImageView")))
                }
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
    context.ensureActive()
    return bestScreenText(nodes)
}
