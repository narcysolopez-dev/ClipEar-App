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
    private var keys = listOf("")
    private var ready = false
    private var starting = false
    private var populating = true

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

        findViewById<Button>(R.id.btn_overlay).setOnClickListener {
            val action = Settings.ACTION_MANAGE_OVERLAY_PERMISSION
            try {
                startActivity(Intent(action, android.net.Uri.parse("package:$packageName")))
            } catch (_: android.content.ActivityNotFoundException) {
                runCatching { startActivity(Intent(action)) }.onFailure {
                    Toast.makeText(this, "Activa Mostrar sobre otras apps en Ajustes.", Toast.LENGTH_LONG).show()
                }
            }
        }
        findViewById<Switch>(R.id.auto_read).apply {
            isChecked = Prefs.auto(this@MainActivity)
            setOnCheckedChangeListener { _, on -> Prefs.option(this@MainActivity, "auto", on) }
        }
        findViewById<Switch>(R.id.pinned).apply {
            isChecked = Prefs.pinned(this@MainActivity)
            setOnCheckedChangeListener { _, on -> Prefs.option(this@MainActivity, "pinned", on) }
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
                if (populating || pos !in keys.indices) return
                Prefs.setVoice(this@MainActivity, keys[pos])
            }

            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        // Lista mínima hasta que el motor TTS esté listo.
        spinner.adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_item, listOf(getString(R.string.voice_default))
        )

        findViewById<Button>(R.id.btn_read_clip).setOnClickListener {
            startActivity(Intent(this, ClipReaderActivity::class.java).putExtra("manual", true))
        }
        loadApps()
    }

    override fun onResume() {
        super.onResume()
        if (!starting) {
            if (ready && tts?.defaultEngine == engine) populate()
            else connect()
        }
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
        findViewById<Button>(R.id.btn_overlay).text = if (Settings.canDrawOverlays(this))
            "BURBUJA FLOTANTE: ACTIVADA ✓" else "BURBUJA FLOTANTE: ACTIVAR"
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

    private var engine: String? = null

    private fun connect() {
        starting = true
        ready = false
        populating = true
        tts?.shutdown()
        tts = TextToSpeech(applicationContext, this)
    }

    override fun onInit(status: Int) {
        android.os.Handler(mainLooper).post {
            if (isDestroyed || isFinishing) return@post
            starting = false
            ready = status == TextToSpeech.SUCCESS
            if (ready) {
                engine = tts?.defaultEngine
                populate()
            } else {
                Toast.makeText(this, "Revisa el motor de síntesis de voz en Ajustes y pulsa Probar voz.", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun populate() {
        val t = tts ?: return
        val list = t.voices.orEmpty().sortedWith(compareBy<Voice>(
            { it.locale.language != "es" }, { it.pending() }, { it.isNetworkConnectionRequired },
            { it.locale.displayName }, { it.name }))
        val options = arrayListOf<Pair<String, String>>()
        val spanish = mutableSetOf<String>()
        for (v in list) if (v.locale.language == "es") spanish.add(v.name)
        for (v in list) {
            val extra = when {
                v.pending() -> " (requiere descarga)"
                v.isNetworkConnectionRequired -> " (Internet)"
                else -> ""
            }
            options.add(v.name to "${v.locale.displayName} — ${v.name}$extra")
        }
        if (list.none { it.locale.language == "es" && !it.pending() }) {
            val langs = t.availableLanguages.orEmpty().ifEmpty {
                listOf(Locale("es"), Locale.getDefault()).filter { t.isLanguageAvailable(it) >= 0 }.toSet()
            }
            for (lang in langs.sortedBy { it.displayName }) {
                if (lang.language == "es") spanish.add("lang:" + lang.toLanguageTag())
                if (list.isNotEmpty() && lang.language != "es") continue
                options.add("lang:" + lang.toLanguageTag() to lang.displayName)
            }
            if (options.isEmpty()) Toast.makeText(this, "Instala datos de voz en los ajustes de síntesis de Android.", Toast.LENGTH_LONG).show()
        }
        options.sortBy { it.first !in spanish }
        options.add(spanish.size.coerceAtMost(options.size), "" to getString(R.string.voice_default))
        if (!Prefs.hasVoice(this)) {
            val first = list.firstOrNull { it.locale.language == "es" && !it.pending() }?.name
                ?: spanish.firstOrNull { it.startsWith("lang:") } ?: spanish.firstOrNull()
            if (first != null) Prefs.setVoice(this, first)
        }
        populating = true
        keys = options.map { it.first }
        spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, options.map { it.second }).also {
            it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        spinner.setSelection(keys.indexOf(Prefs.voice(this)).let { if (it < 0) keys.indexOf("") else it }, false)
        spinner.post { populating = false }
    }

    private fun testVoice() {
        if (!ready) {
            if (!starting) connect()
            Toast.makeText(this, "Iniciando el motor de voz…", Toast.LENGTH_SHORT).show()
            return
        }
        val t = tts ?: return
        t.configureVoice(this)
        if (t.speak(getString(R.string.test_text), TextToSpeech.QUEUE_FLUSH, null, "test") == TextToSpeech.ERROR)
            Toast.makeText(this, R.string.tts_error, Toast.LENGTH_LONG).show()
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
