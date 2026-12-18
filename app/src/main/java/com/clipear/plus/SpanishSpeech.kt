package com.clipear.plus

import kotlinx.coroutines.*
import okhttp3.*
import org.json.JSONArray
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException

private val commonSpanish = Regex("""(?i)\b(el|la|de|en|es|al|un|se|lo|su|mejor|son|como|esto|está|noches|hoy|aquí|hay|más|sin|sobre|todo|hola|gracias|buenos|buenas|qué|cómo|estás|estoy|este|esta|los|las|una|que|para|por|del|con|muy|tienes|cuando|desde|también|pero|porque)\b""")
private val commonEnglish = Regex("""(?i)\b(i|am|an|at|by|younger|they|their|our|all|please|thank|today|love|people|time|day|night|news|new|breaking|happy|birthday|welcome|back|read|more|not|do|does|would|should|could|has|had|were|about|out|there|these|here|hello|thanks|good|morning|world|the|you|your|are|is|this|that|we|my|with|for|and|have|how|what|why|where|when|from|to|it|in|of|can|will|was|be|on)\b""")

internal fun speechLanguage(text: String): String? {
    val es = commonSpanish.findAll(text).count()
    val en = commonEnglish.findAll(text).count()
    return when {
        es >= 2 && es > en -> "es"
        en > es * 1.5 && (en >= 2 || text.trim().none { it.isWhitespace() }) -> "en"
        else -> null
    }
}

private val http by lazy {
    OkHttpClient.Builder().callTimeout(5, TimeUnit.SECONDS)
        .followRedirects(false).retryOnConnectionFailure(false).build()
}

internal fun translatedSegments(body: String): String {
    val parts = JSONArray(body).getJSONArray(0)
    return (0 until parts.length()).joinToString("") { i ->
        val part = parts.getJSONArray(i)
        if (part.isNull(0)) "" else part.getString(0)
    }.also { require(it.isNotBlank()) }
}

private suspend fun fetchTranslation(text: String): String = suspendCancellableCoroutine { cont ->
    val url = HttpUrl.Builder().scheme("https").host("translate.googleapis.com")
        .addPathSegments("translate_a/single").addQueryParameter("client", "gtx")
        .addQueryParameter("sl", "en").addQueryParameter("tl", "es")
        .addQueryParameter("dt", "t").addQueryParameter("q", text).build()
    val call = http.newCall(Request.Builder().url(url).build())
    cont.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: java.io.IOException) = cont.resumeWithException(e)
        override fun onResponse(call: Call, response: Response) {
            val result = runCatching {
                response.use {
                    check(it.isSuccessful)
                    translatedSegments(requireNotNull(it.body).string())
                }
            }
            cont.resumeWith(result)
        }
    })
}

internal suspend fun spanishSpeech(text: String, fetch: suspend (String) -> String = ::fetchTranslation): String {
    val clean = cleanSpeechLines(text)
    if (speechLanguage(clean) != "en") return clean
    return try {
        val result = withTimeoutOrNull(12000L) {
            speechChunks(clean).map { fetch(it) }.joinToString(" ")
        } ?: return clean
        cleanSpeechLines(result)
    } catch (e: Exception) {
        currentCoroutineContext().ensureActive()
        clean
    }
}

