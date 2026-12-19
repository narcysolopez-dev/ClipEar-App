package com.clipear.plus

import java.text.Normalizer
import java.util.Locale

private val accents = Regex("""\p{M}+""")
private val words = Regex("""\p{L}[\p{L}\p{M}]*""")
private val separator = Regex("""[\r\n·•|]+""")
private val time = Regex("""(?:ayer|hoy|yesterday|just now|ahora|(?:hace )?\d+\s*(?:s|min|h|d|m|segundos?|horas?|minutos?|dias?|semanas?|hours?|minutes?|days?)(?: ago)?)""")
private val inlineAuthor = Regex("""(?iu)^[\p{L}\p{M}\d_@'-]+(?: +[\p{L}\p{M}\d_@'-]+){0,5} +(?:hace +)?\d+ *(?:min|h|d)\.?$""")
private val profile = Regex("""(?:abrir (?:la )?historia|historia (?:no )?vista|ver historia|foto (?:del?|de el) perfil|open story|(?:unseen|seen) story|profile (?:photo|picture)|avatar|icono|icon|boton|button|menu de opciones|mas opciones)\b.*""")
private val sponsor = Regex("""(?:publicidad pagada por|pagado por|paid partnership|sponsored by)\b.*""")
private val labels = setOf("califica esta traduccion", "rate this translation", "ver original",
    "publicidad", "patrocinado", "sponsored", "me gusta", "comentar", "compartir", "seguir",
    "siguiendo", "mas informacion", "ver mas", "ver menos", "ocultar", "mostrar mas",
    "responder", "mostrar mas comentarios", "like", "comment", "share", "follow", "following",
    "see more", "show more", "see original", "publico", "public", "more options")
private val trailingAction = Regex("""(?iu)(?:\s+|…+\s*|\.{3}\s*)(?:ver m[aá]s|mostrar m[aá]s|ver original|califica esta traducci[oó]n|rate this translation|see more)\s*$""")

private fun key(text: String) = accents.replace(
    Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD), ""
).trim(' ', '.', ',', ':', '…')

private fun headerCue(k: String) = time.matches(k) || k == "seguir" || k == "siguiendo" ||
    k == "follow" || k == "following" || k == "patrocinado" || k == "sponsored" ||
    k == "publicidad" || sponsor.matches(k)

private fun looksLikeName(text: String) = text.length <= 64 &&
    text.none { it in ".,:;¡!¿?" } && words.findAll(text).take(7).count() in 1..6

private fun fragments(raw: String) = separator.splitToSequence(raw).map { it.trim() }
    .filter { it.isNotEmpty() }.toList()

internal fun screenBody(raw: String): String {
    // Conservar el párrafo de origen sin convertir viñetas internas en puntos.
    val lines = raw.lineSequence().flatMapIndexed { index, line ->
        fragments(line).asSequence().map { index to it }
    }.toList()
    val keys = lines.map { key(it.second) }
    var lastParagraph = -1
    return lines.mapIndexedNotNull { i, (paragraph, line) ->
        val k = keys[i]
        if (inlineAuthor.matches(line) || k.isBlank() || k in labels || time.matches(k) || profile.matches(k) || sponsor.matches(k))
            return@mapIndexedNotNull null
        if (looksLikeName(line) && keys.getOrNull(i + 1)?.let(::headerCue) == true)
            return@mapIndexedNotNull null
        val prefix = when (lastParagraph) {
            -1 -> ""
            paragraph -> " "
            else -> "\n"
        }
        lastParagraph = paragraph
        prefix + trailingAction.replace(line, "")
    }.joinToString("")
}

internal data class ScreenNode(val text: String, val description: String = "", val image: Boolean = false)

internal fun readableBlock(value: CharSequence?): String {
    val text = cleanTextForSpeech(value?.toString().orEmpty(), fromScreen = true)
    return text.takeIf { it.count(Char::isLetter) >= 6 }.orEmpty()
}

internal fun bestScreenText(nodes: List<ScreenNode>): String {
    val hints = nodes.map { node ->
        key(fragments(node.text.ifBlank { node.description }).firstOrNull().orEmpty())
    }
    var best = ""
    var bestScore = 0
    nodes.forEachIndexed { i, node ->
        val raw = node.text.trim()
        val next = hints.getOrNull(if (hints.getOrNull(i + 1) == "") i + 2 else i + 1)
        val previous = hints.getOrNull(i - 1)
        val name = raw.ifBlank { node.description.trim() }
        if (looksLikeName(name) && (next?.let(::headerCue) == true ||
                (next != null && profile.matches(next) && next.endsWith(" " + key(name))) ||
                (previous != null && profile.matches(previous) && previous.endsWith(" " + key(name)))))
            return@forEachIndexed

        val direct = readableBlock(raw)
        val block = direct.ifBlank { readableBlock(node.description) }
        if (block.isEmpty()) return@forEachIndexed
        val count = words.findAll(block).count()
        // Una descripción solo compite si contiene prosa suficiente.
        if (direct.isEmpty() && count < (if (node.image) 12 else 8)) return@forEachIndexed
        val score = count * (if (direct.isEmpty()) 2 else 3)
        if (score > bestScore || (score == bestScore && block.length > best.length)) {
            best = block
            bestScore = score
        }
    }
    return best
}
