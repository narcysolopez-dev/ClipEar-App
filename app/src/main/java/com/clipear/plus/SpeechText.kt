package com.clipear.plus

private val keycaps = Regex("[0-9#*]\uFE0F?\u20E3")
private val hashtags = Regex("""[#＃][\p{L}\p{M}\p{N}_]*""")
private val faces = Regex("""(?:[:;=][-^']?[)(]+|[:;=][-^']?[DPpOo]|(?<![\p{L}\p{N}])(?:[8xX][-^']?[)(DPpOo]|[:;=][-^']?[/\\]|[xX][dD]|T_T)|<3|\^_\^)(?![\p{L}\p{N}])""")
private val spaces = Regex("""[\s\p{Z}\u0085]+""")

internal fun cleanTextForSpeech(raw: String, fromScreen: Boolean): String =
    cleanTextForSpeech(if (fromScreen) screenBody(raw) else raw)

private val links = Regex("""(?i)\b(?:https?://|www\.)[^\s\p{Z}]+""")
private val breaks = Regex("""[\r\n\u0085\u2028\u2029]+""")

// Convertir cada límite real en una sola pausa, antes de perder los saltos.
internal fun cleanTextForSpeech(raw: String): String = buildString {
    for (line in breaks.splitToSequence(raw)) {
        val part = cleanLine(line)
        if (part.isEmpty() || part.all { it in ".…,:; " }) continue
        if (isNotEmpty()) {
            while (isNotEmpty() && last() in ",;: ") {
                setLength(length - 1)
            }
            if (isNotEmpty() && last() != '.' && last() != '…') append('.')
            if (isNotEmpty()) append(' ')
        }
        append(part)
    }
}

private fun cleanLine(raw: String): String {
    val text = keycaps.replace(links.replace(raw, " "), " ")
    val out = StringBuilder(text.length)
    var i = 0
    while (i < text.length) {
        val cp = text.codePointAt(i)
        i += Character.charCount(cp)
        when (cp) {
            0x200C, 0x200D, 0x20E3, in 0xFE00..0xFE0F, in 0xE0020..0xE007F,
            in 0xE0100..0xE01EF -> continue
            0xA1, 0x21, 0xBF, 0x3F, 0xA9, 0xAE, 0x203C, 0x2049, 0x2122, 0x2139, 0x24C2, 0x3030, 0x303D,
            0x3297, 0x3299, 0x200B, 0xFEFF, in 0x2190..0x21FF, in 0x2300..0x23FF,
            in 0x2500..0x27BF, in 0x2934..0x2935, in 0x2B00..0x2BFF,
            in 0x1F000..0x1FAFF, in 0xD800..0xDFFF -> out.append(' ')
            else -> out.appendCodePoint(cp)
        }
    }
    val plain = hashtags.replace(out, " ")
    return spaces.replace(faces.replace(plain, " "), " ").trim()
}

internal fun cleanSpeechLines(raw: String) =
    breaks.splitToSequence(raw).map { cleanLine(it) }.filter { it.isNotBlank() }.joinToString("\n")
