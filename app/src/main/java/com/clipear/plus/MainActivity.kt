package com.clipear.plus

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.util.Locale

class MainActivity : Activity(), TextToSpeech.OnInitListener {

    private var tts: TextToSpeech? = null
    private var voices: List<Voice> = emptyList()
    private var populating = false

    private lateinit var btnA11y: Button
    private lateinit var btnNotif: Button
    private lateinit var spinner: Spinner
    private lateinit var seekSpeed: SeekBar
    private lateinit var seekPitch: SeekBar
    private lateinit var labelSpeed: TextView
    private lateinit var labelPitch: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val sw = findViewById<Switch>(R.id.switch_enabled)
        sw.isChecked = Prefs.isEnabled(this)
        sw.setOnCheckedChangeListener { _, on -> Prefs.setEnabled(this, on) }

        btnA11y = findViewById(R.id.btn_accessibility)
        btnA11y.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        btnNotif = findViewById(R.id.btn_notifications)
        btnNotif.setOnClickListener {
            if (Build.VERSION.SDK_INT >= 33) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
            }
        }

        spinner = findViewById(R.id.spinner_voice)
        seekSpeed = findViewById(R.id.seek_speed)
        seekPitch = findViewById(R.id.seek_pitch)
        labelSpeed = findViewById(R.id.label_speed)
        labelPitch = findViewById(R.id.label_pitch)

        seekSpeed.progress = Prefs.valueToProgress(Prefs.rate(this))
        seekPitch.progress = Prefs.valueToProgress(Prefs.pitch(this))
        updateLabels()
        seekSpeed.setOnSeekBarChangeListener(seekListener { p ->
            Prefs.setRate(this, Prefs.progressToValue(p)); updateLabels()
        })
        seekPitch.setOnSeekBarChangeListener(seekListener { p ->
            Prefs.setPitch(this, Prefs.progressToValue(p)); updateLabels()
        })

        findViewById<Button>(R.id.btn_test).setOnClickListener { testVoice() }

        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                if (populating) return
                Prefs.setVoice(this@MainActivity, if (pos == 0) "" else voices[pos - 1].name)
            }

            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        // Lista mínima hasta que el motor TTS esté listo.
        spinner.adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_item, listOf(getString(R.string.voice_default))
        )

        tts = TextToSpeech(this, this)
        loadApps()
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    override fun onDestroy() {
        tts?.shutdown()
        tts = null
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, res: IntArray) {
        super.onRequestPermissionsResult(code, perms, res)
        refreshStatus()
    }

    // ---- Permisos ----

    private fun refreshStatus() {
        val a11y = isAccessibilityOn()
        btnA11y.setText(if (a11y) R.string.a11y_on else R.string.a11y_off)
        val notif = Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        btnNotif.setText(if (notif) R.string.notif_on else R.string.notif_off)
        btnNotif.isEnabled = !notif
    }

    private fun isAccessibilityOn(): Boolean {
        val s = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            ?: return false
        val me = ComponentName(this, ClipAccessibilityService::class.java)
        return s.split(':').any { ComponentName.unflattenFromString(it) == me }
    }

    // ---- Apps permitidas ----

    private fun loadApps() {
        Thread {
            val pm = packageManager
            val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val apps = pm.queryIntentActivities(launcher, 0)
                .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
                .filter { it.first != packageName }
                .distinctBy { it.first }
                .sortedBy { it.second.lowercase(Locale.getDefault()) }
            val enabled = Prefs.apps(this)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                val box = findViewById<LinearLayout>(R.id.apps_container)
                box.removeAllViews()
                for ((pkg, label) in apps) {
                    val row = Switch(this)
                    row.text = label
                    row.minimumHeight = (48 * resources.displayMetrics.density).toInt()
                    row.isChecked = pkg in enabled
                    row.setOnCheckedChangeListener { _, on -> Prefs.setAppEnabled(this, pkg, on) }
                    box.addView(row)
                }
            }
        }.start()
    }

    // ---- Voz ----

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) {
            Toast.makeText(this, R.string.tts_error, Toast.LENGTH_SHORT).show()
            return
        }
        val list = (tts?.voices ?: emptySet())
            .filter { !it.features.contains("notInstalled") }
            .sortedWith(
                compareBy<Voice>({ it.locale.language != "es" }, { it.locale.displayName }, { it.name })
            )
        voices = list
        val labels = ArrayList<String>()
        labels.add(getString(R.string.voice_default))
        list.forEach { labels.add("${it.locale.displayName} — ${it.name}") }

        populating = true
        spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, labels).also {
            it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        val saved = Prefs.voice(this)
        val pos = list.indexOfFirst { it.name == saved } + 1 // 0 = predeterminada
        spinner.setSelection(pos, false)
        spinner.post { populating = false }
    }

    private fun testVoice() {
        val t = tts ?: return
        t.setSpeechRate(Prefs.rate(this))
        t.setPitch(Prefs.pitch(this))
        val name = Prefs.voice(this)
        val v = voices.firstOrNull { it.name == name }
        if (v != null) {
            t.voice = v
        } else if (t.setLanguage(Locale.getDefault()) < TextToSpeech.LANG_AVAILABLE) {
            t.setLanguage(Locale("es"))
        }
        t.speak(getString(R.string.test_text), TextToSpeech.QUEUE_FLUSH, null, "test")
    }

    private fun updateLabels() {
        labelSpeed.text = getString(R.string.speed_label, fmt(Prefs.progressToValue(seekSpeed.progress)))
        labelPitch.text = getString(R.string.pitch_label, fmt(Prefs.progressToValue(seekPitch.progress)))
    }

    private fun fmt(v: Float) = String.format(Locale.US, "%.2f", v)

    private fun seekListener(onChange: (Int) -> Unit) = object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
            if (fromUser) onChange(p)
        }

        override fun onStartTrackingTouch(s: SeekBar?) {}
        override fun onStopTrackingTouch(s: SeekBar?) {}
    }
}
