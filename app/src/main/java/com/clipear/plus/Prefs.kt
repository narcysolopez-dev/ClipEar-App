package com.clipear.plus

import android.content.Context
import android.content.SharedPreferences

/** Configuración en SharedPreferences nativo. */
object Prefs {
    private const val FILE = "clipear"
    private const val K_ENABLED = "enabled"
    private const val K_APPS = "apps"
    private const val K_VOICE = "voice"
    private const val K_RATE = "rate"
    private const val K_PITCH = "pitch"

    private const val TELEGRAM = "org.telegram.messenger"
    private const val WEB = "org.telegram.messenger.web"
    private const val SMS = "com.google.android.apps.messaging"
    val catalog = linkedMapOf(
        "com.facebook.katana" to "Facebook",
        "com.facebook.lite" to "Facebook Lite",
        "com.twitter.android" to "X",
        "org.telegram.messenger" to "Telegram",
        "com.google.android.keep" to "Notas de Keep",
        "com.google.android.apps.messaging" to "Mensajes",
        "com.instagram.android" to "Instagram",
        "com.android.chrome" to "Chrome",
        "com.google.android.gm" to "Gmail",
        "com.google.android.apps.bard" to "Gemini",
        "com.anthropic.claude" to "Claude",
        "com.openai.chatgpt" to "ChatGPT",
        "com.brave.browser" to "Brave",
        "com.sirma.mobile.bible.android" to "Biblia",
        "com.narcy.notesai" to "NotesAi"
    )

    private val DEFAULT_APPS = setOf("com.facebook.katana", "com.facebook.lite")

    private fun sp(c: Context): SharedPreferences =
        c.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun isEnabled(c: Context) = sp(c).getBoolean(K_ENABLED, true)
    fun setEnabled(c: Context, v: Boolean) = sp(c).edit().putBoolean(K_ENABLED, v).apply()

    fun smsPackage(c: Context): String? =
        runCatching { android.provider.Telephony.Sms.getDefaultSmsPackage(c) }.getOrNull()
            ?.takeUnless { it.isBlank() || it in catalog || it == WEB }

    fun packages(c: Context, key: String): String = when (key) {
        TELEGRAM -> "$TELEGRAM\n$WEB"
        SMS -> smsPackage(c)?.let { "$SMS\n$it" } ?: SMS
        else -> key
    }

    // Normaliza la selección de v1.1 una sola vez. Un conjunto vacío es válido.
    fun apps(c: Context): Set<String> {
        val prefs = sp(c)
        val saved = prefs.getStringSet(K_APPS, null) ?: return DEFAULT_APPS
        if (prefs.getBoolean("catalog_v12", false)) return saved
        val selected = saved.intersect(catalog.keys).toMutableSet()
        if (WEB in saved) selected.add(TELEGRAM)
        smsPackage(c)?.let { if (it in saved) selected.add(SMS) }
        prefs.edit().putStringSet(K_APPS, selected).putBoolean("catalog_v12", true).apply()
        return selected
    }

    fun isAppEnabled(c: Context, pkg: String): Boolean {
        val selected = apps(c)
        return when {
            pkg in catalog -> pkg in selected
            pkg == WEB -> TELEGRAM in selected
            else -> SMS in selected && pkg == smsPackage(c)
        }
    }

    fun setAppEnabled(c: Context, pkg: String, on: Boolean) {
        if (pkg !in catalog) return
        val selected = apps(c).toMutableSet()
        if (on) selected.add(pkg) else selected.remove(pkg)
        sp(c).edit().putStringSet(K_APPS, selected).putBoolean("catalog_v12", true).apply()
    }

    fun auto(c: Context) = sp(c).getBoolean("auto", true)
    fun observe(c: Context, listener: SharedPreferences.OnSharedPreferenceChangeListener, start: Boolean) {
        if (start) sp(c).registerOnSharedPreferenceChangeListener(listener)
        else sp(c).unregisterOnSharedPreferenceChangeListener(listener)
    }
    fun option(c: Context, key: String, value: Boolean) = sp(c).edit().putBoolean(key, value).apply()
    const val EDGE = 0
    const val GOOGLE = 1
    const val LOCAL = 2
    fun online(c: Context) = engine(c) == EDGE
    fun engine(c: Context): Int {
        val prefs = sp(c)
        if (prefs.contains("api_cipher") || prefs.contains("gemini_voice") || prefs.contains("online")) {
            prefs.edit().remove("api_cipher").remove("gemini_voice").remove("online").apply()
        }
        return prefs.getInt("engine", if (prefs.getBoolean("edge_online", true)) EDGE else LOCAL)
    }
    fun setEngine(c: Context, id: Int) = sp(c).edit().putInt("engine", id).apply()
    fun cipher(c: Context) = sp(c).getString("cloud_cipher", null)
    fun saveCipher(c: Context, value: String?) {
        val edit = sp(c).edit().putString("cloud_cipher", value)
        if (value == null) edit.remove("cloud_list").remove("cloud_voice")
        edit.apply()
    }
    fun googleList(c: Context): List<CloudVoice> {
        val data = sp(c).getString("cloud_list", null)
        return data?.lines()?.mapNotNull {
            val pair = it.split('|', limit = 2)
            if (pair.size == 2) CloudVoice(pair[0], pair[1]) else null
        }?.takeIf { it.isNotEmpty() } ?: CloudVoice.base
    }
    fun setGoogleList(c: Context, voices: List<CloudVoice>) = sp(c).edit()
        .putString("cloud_list", voices.joinToString("\n") { it.name + "|" + it.code }).apply()
    fun googleVoice(c: Context): CloudVoice {
        val name = sp(c).getString("cloud_voice", null)
        val voices = googleList(c)
        return voices.firstOrNull { it.name == name } ?: voices.first()
    }
    fun setGoogleVoice(c: Context, voice: CloudVoice) =
        sp(c).edit().putString("cloud_voice", voice.name).apply()
    fun edgeVoice(c: Context): String {
        val saved = sp(c).getString("edge_voice", null)
        val voice = EdgeProtocol.validVoice(saved)
        if (saved != voice) setEdgeVoice(c, voice)
        return voice
    }
    fun setEdgeVoice(c: Context, value: String) = sp(c).edit().putString("edge_voice", value).apply()
    fun voice(c: Context): String = sp(c).getString(K_VOICE, "") ?: ""
    fun setVoice(c: Context, name: String) = sp(c).edit().putString(K_VOICE, name).apply()

    fun rate(c: Context) = sp(c).getFloat(K_RATE, 1.0f)
    fun setRate(c: Context, v: Float) = sp(c).edit().putFloat(K_RATE, v).apply()

    fun pitch(c: Context) = sp(c).getFloat(K_PITCH, 1.0f)
    fun setPitch(c: Context, v: Float) = sp(c).edit().putFloat(K_PITCH, v).apply()

    /** SeekBar 0..30 <-> 0.5..2.0 */
    fun progressToValue(p: Int) = 0.5f + p * 0.05f
    fun valueToProgress(v: Float) = Math.round((v - 0.5f) / 0.05f).coerceIn(0, 30)
}
