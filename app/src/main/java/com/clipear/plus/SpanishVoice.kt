package com.clipear.plus

internal data class SpanishVoice(val name: String, val label: String)

private val speakers = linkedMapOf(
    "es-us-x-esd" to "Luis (EE. UU.",
    "es-us-x-esf" to "Mateo (EE. UU.",
    "es-es-x-eed" to "Carlos (España",
    "es-es-x-eef" to "Pablo (España"
)

internal fun systemVoices(installed: Collection<String>): List<SpanishVoice> {
    val names = installed.associateBy { it.lowercase() }
    return listOf("local" to "Local", "network" to "Online").flatMap { (suffix, mode) ->
        speakers.mapNotNull { (prefix, speaker) ->
            val id = names["$prefix-$suffix"] ?: return@mapNotNull null
            SpanishVoice(id, "$speaker · $mode)")
        }
    }
}

internal fun List<SpanishVoice>.preferred(saved: String) =
    firstOrNull { it.name.equals(saved, ignoreCase = true) } ?: firstOrNull()

internal fun systemSpeechRate(rate: Float) = (rate * 0.85f).coerceAtLeast(0.5f)
