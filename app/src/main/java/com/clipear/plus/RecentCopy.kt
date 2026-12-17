package com.clipear.plus

/** Compartido por los dos detectores. Solo confirma copias entregadas al lector. */
internal class RecentCopy {
    private var lastReadText = ""
    private var lastTime = 0L
    private var lastStamp = 0L

    fun accept(raw: String, stamp: Long, now: Long, explicit: Boolean, start: (String) -> Boolean): Boolean {
        val lines = cleanSpeechLines(raw)
        val text = lines.replace('\n', ' ')
        if (text.isBlank()) return true
        if (!explicit && text == lastReadText &&
            (now - lastTime < 2000L || (stamp > 0 && stamp == lastStamp))) return true
        val previous = lastReadText
        lastReadText = text
        if (!start(lines)) {
            lastReadText = previous
            return false
        }
        lastTime = now
        lastStamp = stamp
        return true
    }
}

internal fun sameCopy(stamp: Long, raw: String, currentStamp: Long, current: String?) =
    raw.isNotBlank() && stamp == currentStamp && raw == current
