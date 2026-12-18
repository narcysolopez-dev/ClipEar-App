package com.clipear.plus

import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.*
import kotlinx.coroutines.tasks.await

private val commonSpanish = Regex("""(?i)\b(hola|gracias|buenos|buenas|qué|cómo|estás|estoy|este|esta|los|las|una|que|para|por|del|con|muy|tienes|cuando|desde|también|pero|porque)\b""")
private val commonEnglish = Regex("""(?i)\b(hello|thanks|good|morning|world|the|you|your|are|is|this|that|we|my|with|for|and|have|how|what|why|where|when|from|to|it|in|of|can|will|was|be|on)\b""")

internal fun speechLanguage(text: String): String? {
    val es = commonSpanish.findAll(text).count()
    val en = commonEnglish.findAll(text).count()
    return when {
        es >= 2 && en == 0 -> "es"
        en >= 2 && es == 0 -> "en"
        else -> null
    }
}

internal suspend fun spanishSpeech(text: String): String {
    val language = speechLanguage(text) ?: LanguageIdentification.getClient().use {
        it.identifyLanguage(text).await()
    }
    if (language != "en") return text
    val options = TranslatorOptions.Builder().setSourceLanguage(TranslateLanguage.ENGLISH)
        .setTargetLanguage(TranslateLanguage.SPANISH).build()
    return Translation.getClient(options).use { client ->
        client.downloadModelIfNeeded().await()
        val result = speechChunks(text).map { client.translate(it).await() }
        cleanSpeechLines(result.joinToString(" "))
    }
}
