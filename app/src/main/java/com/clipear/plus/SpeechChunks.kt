package com.clipear.plus

/** Prefiere una frase completa, después un espacio y por último un corte Unicode seguro. */
internal fun speechChunks(text: String, firstLimit: Int = 84): List<String> {
    val result = ArrayList<String>()
    var start = 0
    while (start < text.length) {
        while (start < text.length && text[start].isWhitespace()) start++
        if (start == text.length) break
        val limit = if (result.isEmpty()) firstLimit else 320
        val min = if (result.isEmpty()) 1 else 250
        var end = minOf(start + limit, text.length)
        if (end < text.length) {
            val range = end downTo start + min
            val sentence = (if (result.isEmpty()) range.reversed() else range).firstOrNull { i ->
                text[i - 1] == '\n' || (text[i - 1] in (if (result.isEmpty()) ",.!?;" else ".!?") && text[i].isWhitespace())
            }
            end = sentence ?: (end downTo start + (if (result.isEmpty()) 55 else 210)).firstOrNull { text[it].isWhitespace() } ?: end
            if (text[end - 1].isHighSurrogate() && text[end].isLowSurrogate()) end--
        }
        result.add(text.substring(start, end).trimEnd())
        start = end
    }
    return result
}
