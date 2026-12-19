package com.clipear.plus

/** La puntuación solo se usa para elegir dónde cortar si el bloque no cabe. */
internal fun speechChunks(text: String, firstLimit: Int = 320, max: Int = 320): List<String> {
    require(firstLimit >= 2 && max >= 2)
    val result = ArrayList<String>()
    var start = 0
    while (start < text.length) {
        while (start < text.length && text[start].isWhitespace()) start++
        if (start == text.length) break
        val limit = if (result.isEmpty()) minOf(firstLimit, max) else max
        var end = minOf(start + limit, text.length)
        if (end < text.length) {
            val range = end downTo start + 1
            val paragraph = range.firstOrNull { text[it] == '\n' }
            val sentence = range.firstOrNull { text[it].isWhitespace() && text[it - 1] in ".!?…" }
            val space = range.firstOrNull { text[it].isWhitespace() }
            end = paragraph ?: sentence ?: space ?: end
            if (text[end - 1].isHighSurrogate() && text[end].isLowSurrogate()) end--
        }
        result.add(text.substring(start, end).trimEnd())
        start = end
    }
    return result
}
