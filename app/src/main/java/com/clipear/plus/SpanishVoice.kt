package com.clipear.plus

internal data class SpanishVoice(
    val name: String, val tag: String, val network: Boolean,
    val quality: Int, val latency: Int
) {
    val label get() = "$tag (${if (network) "Online" else "Local / Offline"}) — $name"
    val us get() = tag == "es-US" || tag.startsWith("es-US-")
}

internal fun List<SpanishVoice>.prioritized() = sortedWith(
    compareBy<SpanishVoice> { it.network }.thenByDescending { it.us }
        .thenBy { it.tag }.thenByDescending { it.quality }.thenBy { it.latency }.thenBy { it.name }
)

internal fun List<SpanishVoice>.candidates(saved: String): List<SpanishVoice> {
    val local = filter { !it.network }.sortedWith(
        compareByDescending<SpanishVoice> { it.us }.thenByDescending { it.quality }.thenBy { it.latency }
    )
    return (filter { it.name == saved } + local).distinctBy { it.name }
}
