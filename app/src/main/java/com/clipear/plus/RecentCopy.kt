package com.clipear.plus

/** Compartido por los dos detectores. Solo confirma copias entregadas al lector. */
internal class RecentCopy {
    private var lastReadText = ""
    private var lastTime = 0L
    private var lastStamp = 0L

    fun accept(raw: String, stamp: Long, now: Long, explicit: Boolean, start: (String) -> Boolean): Boolean {
        val text = cleanTextForSpeech(raw)
        if (text.isBlank()) return true
        if (!explicit && text == lastReadText &&
            (now - lastTime < 2000L || (stamp > 0 && stamp == lastStamp))) return true
        if (!start(text)) return false
        lastReadText = text
        lastTime = now
        lastStamp = stamp
        return true
    }
}
