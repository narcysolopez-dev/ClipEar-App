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

    val DEFAULT_APPS = setOf("com.facebook.katana", "com.facebook.lite")

    private fun sp(c: Context): SharedPreferences =
        c.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun isEnabled(c: Context) = sp(c).getBoolean(K_ENABLED, true)
    fun setEnabled(c: Context, v: Boolean) = sp(c).edit().putBoolean(K_ENABLED, v).apply()

    fun apps(c: Context): MutableSet<String> =
        HashSet(sp(c).getStringSet(K_APPS, DEFAULT_APPS) ?: DEFAULT_APPS)

    fun isAppEnabled(c: Context, pkg: String) = apps(c).contains(pkg)

    fun setAppEnabled(c: Context, pkg: String, on: Boolean) {
        val s = apps(c)
        if (on) s.add(pkg) else s.remove(pkg)
        sp(c).edit().putStringSet(K_APPS, s).apply()
    }

    fun auto(c: Context) = sp(c).getBoolean("auto", false)
    fun pinned(c: Context) = sp(c).getBoolean("pinned", false)
    fun option(c: Context, key: String, value: Boolean) = sp(c).edit().putBoolean(key, value).apply()
    fun hasVoice(c: Context) = sp(c).contains(K_VOICE)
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
