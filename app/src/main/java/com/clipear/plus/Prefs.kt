package com.clipear.plus

import android.content.Context
import android.content.SharedPreferences

/** Configuración en SharedPreferences nativo. */
object Prefs {
    private const val FILE = "clipear"
    const val K_SERVICE = "service_enabled"
    private const val K_ENABLED = "enabled"
    private const val K_APPS = "apps"
    private const val K_VOICE = "voice"
    private const val K_RATE = "rate"
    private const val K_PITCH = "pitch"

    private const val TELEGRAM = "org.telegram.messenger"
    private const val PLUS = "org.telegram.plus"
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

    internal fun sp(c: Context): SharedPreferences =
        c.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun serviceEnabled(c: Context) = sp(c).getBoolean(K_SERVICE, true)

    fun setServiceEnabled(c: Context, on: Boolean) {
        val edit = sp(c).edit().putBoolean(K_SERVICE, on)
        if (!on) edit.putBoolean(K_ENABLED, false)
        edit.apply()
    }

    fun isEnabled(c: Context) = serviceEnabled(c) && sp(c).getBoolean(K_ENABLED, true)
    fun setEnabled(c: Context, v: Boolean) =
        sp(c).edit().putBoolean(K_ENABLED, v && serviceEnabled(c)).apply()

    fun smsPackage(c: Context): String? =
        runCatching { android.provider.Telephony.Sms.getDefaultSmsPackage(c) }.getOrNull()
            ?.takeUnless { it.isBlank() || it in catalog || it == WEB || it == PLUS }

    fun packages(c: Context, key: String): String = when (key) {
        TELEGRAM -> "$TELEGRAM\n$WEB\n$PLUS"
        SMS -> smsPackage(c)?.let { "$SMS\n$it" } ?: SMS
        else -> key
    }

    // Normaliza la selección de v1.1 una sola vez. Un conjunto vacío es válido.
    fun apps(c: Context): Set<String> {
        val prefs = sp(c)
        val saved = prefs.getStringSet(K_APPS, null) ?: return DEFAULT_APPS
        if (prefs.getBoolean("catalog_v12", false)) return saved
        val selected = saved.intersect(catalog.keys).toMutableSet()
        if (WEB in saved || PLUS in saved) selected.add(TELEGRAM)
        smsPackage(c)?.let { if (it in saved) selected.add(SMS) }
        prefs.edit().putStringSet(K_APPS, selected).putBoolean("catalog_v12", true).apply()
        return selected
    }

    fun isAppEnabled(c: Context, pkg: String): Boolean {
        val selected = apps(c)
        return when {
            pkg in catalog -> pkg in selected
            pkg == WEB || pkg == PLUS -> TELEGRAM in selected
            else -> SMS in selected && pkg == smsPackage(c)
        }
    }

    fun setAppEnabled(c: Context, pkg: String, on: Boolean) {
        if (pkg !in catalog) return
        val selected = apps(c).toMutableSet()
        if (on) selected.add(pkg) else selected.remove(pkg)
        sp(c).edit().putStringSet(K_APPS, selected).putBoolean("catalog_v12", true).apply()
    }

    fun observe(c: Context, listener: SharedPreferences.OnSharedPreferenceChangeListener, start: Boolean) {
        if (start) sp(c).registerOnSharedPreferenceChangeListener(listener)
        else sp(c).unregisterOnSharedPreferenceChangeListener(listener)
    }
    fun option(c: Context, key: String, value: Boolean) = sp(c).edit().putBoolean(key, value).apply()
    const val EDGE = 0
    const val CAPCUT = 1
    const val LOCAL = 2
    const val KOKORO = 4 // El identificador 3 sigue retirado.
    fun kokoroVoice(c: Context) = sp(c).getString("kokoro_voice", null)
        ?.takeIf { it in Kokoro.voices } ?: Kokoro.voices.first()
    fun setKokoroVoice(c: Context, voice: String) = sp(c).edit().putString("kokoro_voice", voice).apply()
    fun online(c: Context) = engine(c) == EDGE
    internal fun supportedEngine(id: Int) = when (id) {
        EDGE, CAPCUT, LOCAL, KOKORO -> id
        else -> EDGE
    }

    fun engine(c: Context): Int {
        val prefs = sp(c)
        if (!prefs.contains("capcut_migrated")) {
            val edit = prefs.edit().remove("cloud_cipher").remove("cloud_list").remove("cloud_voice")
                .remove("api_cipher").remove("gemini_voice").remove("online").remove("auto")
            if (prefs.getInt("engine", EDGE) == CAPCUT) edit.putInt("engine", EDGE)
            edit.remove("studio_key").remove("studio_voice").putBoolean("capcut_migrated", true).apply()
            runCatching { java.security.KeyStore.getInstance("AndroidKeyStore").apply {
                load(null)
                deleteEntry("clipear.ai.studio")
            } }
        }
        val saved = prefs.getInt("engine", if (prefs.getBoolean("edge_online", true)) EDGE else LOCAL)
        val selected = supportedEngine(saved)
        if (saved != selected || prefs.contains("stream_voice")) {
            prefs.edit().putInt("engine", selected).remove("stream_voice").apply()
        }
        return selected
    }
    fun setEngine(c: Context, id: Int) = sp(c).edit().putInt("engine", supportedEngine(id)).apply()
    fun capcutVoice(c: Context) = sp(c).getString("capcut_voice", null)
        ?.takeIf { it in CapCutProtocol.voices } ?: CapCutProtocol.voices.first()
    fun setCapCutVoice(c: Context, voice: String) = sp(c).edit().putString("capcut_voice", voice).apply()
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
