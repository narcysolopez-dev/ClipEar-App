package com.clipear.plus

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log

internal object ClipCleanup {
    private val main = Handler(Looper.getMainLooper())
    var isSelfClearing = false
        private set

    fun clearNow(cm: ClipboardManager, clip: ClipData) {
        val raw = clip.getItemAt(0).text?.toString() ?: return
        val stamp = clip.description.timestamp
        fun unchanged(): Boolean {
            val current = cm.primaryClip ?: return false
            return current.itemCount == clip.itemCount &&
                sameCopy(stamp, raw, current.description.timestamp, current.getItemAt(0).text?.toString())
        }
        try {
            if (!unchanged()) return
            isSelfClearing = true
            if (Build.VERSION.SDK_INT >= 28) {
                try {
                    cm.clearPrimaryClip()
                    if (!unchanged()) return
                } catch (_: RuntimeException) {
                    if (!unchanged()) return
                }
            }
            cm.setPrimaryClip(ClipData.newPlainText("", ""))
        } catch (_: RuntimeException) {
            Log.w("ClipEar", "El sistema impidió limpiar el portapapeles")
        } finally {
            main.post { isSelfClearing = false }
        }
    }
}
