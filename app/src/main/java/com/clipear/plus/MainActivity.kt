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
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.SeekBar
import android.widget.Spinner
import com.google.android.material.materialswitch.MaterialSwitch as Switch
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
        setupBubbleCard(findViewById(R.id.bubble_card))

        val sw = findViewById<Switch>(R.id.switch_enabled)
        sw.isChecked = Prefs.isEnabled(this)
        fun status(on: Boolean) { sw.text = if (on) "Lector activado" else "Lector desactivado" }
        status(sw.isChecked)
        sw.setOnCheckedChangeListener { _, on -> Prefs.setEnabled(this, on); status(on) }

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
        spinner = findViewById(R.id.spinner_voice)
        setupEngines()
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
            syncVoice()
            startActivity(Intent(this, ClipReaderActivity::class.java).putExtra("manual", true))
        }
    }

    override fun onResume() {
        super.onResume()
        val test = findViewById<Button>(R.id.btn_test)
        Playback.onTestError = { reason ->
            test.text = reason
            test.postDelayed({ if (!isDestroyed && test.text.toString() == reason) test.setText(R.string.test_voice) }, 6000)
        }
        loadApps()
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
        val a11y = isAccessibilityOn()
        findViewById<Button>(R.id.btn_overlay).text = if (a11y || Settings.canDrawOverlays(this))
            "Burbuja flotante · Activada ✓" else "Burbuja flotante · Activar"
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
        findViewById<TextView>(R.id.apps_count).text =
            getString(R.string.active_count, Prefs.apps(this).size, Prefs.catalog.size)
        findViewById<View>(R.id.open_apps).setOnClickListener {
            startActivity(Intent(this, AllowedAppsActivity::class.java))
        }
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
                findViewById<TextView>(R.id.local_label).text = "Revisa el motor de voz del sistema en Ajustes."
            }
        }
    }

    private fun choices(view: Spinner, labels: List<String>, initial: Int, change: (Int) -> Unit) {
        view.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, labels).also {
            it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        view.setSelection(initial, false)
        view.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                if (pos in labels.indices) change(pos)
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
    }

    private fun setupEngines() {
        choices(findViewById(R.id.edge_voice), EdgeProtocol.labels,
            EdgeProtocol.voices.indexOf(Prefs.edgeVoice(this)).coerceAtLeast(0)) {
            Prefs.setEdgeVoice(this, EdgeProtocol.voices[it])
        }
        setupGemini()
        fun display(id: Int) {
            findViewById<View>(R.id.edge_panel).visibility = if (id == Prefs.EDGE) View.VISIBLE else View.GONE
            findViewById<View>(R.id.gemini_panel).visibility = if (id == Prefs.GEMINI) View.VISIBLE else View.GONE
            spinner.visibility = if (id == Prefs.LOCAL) View.VISIBLE else View.GONE
            findViewById<View>(R.id.local_label).visibility = spinner.visibility
        }
        display(Prefs.engine(this))
        choices(findViewById(R.id.motor), listOf("Microsoft Edge TTS (Online — sin API Key)",
            "Gemini TTS (Online — API Key de AI Studio)", "Voz del sistema (Offline — Español EE. UU.)"),
            Prefs.engine(this)) {
            Prefs.setEngine(this, it)
            display(it)
        }
    }

    private fun setupGemini() {
        val key = findViewById<android.widget.EditText>(R.id.studio_key)
        val action = findViewById<Button>(R.id.key_action)
        fun refresh() {
            val saved = Prefs.cipher(this) != null
            key.hint = if (saved) "Clave guardada ••••" else "Clave de AI Studio"
            action.text = if (saved && key.text.isBlank()) "Borrar" else "Guardar"
            action.isEnabled = saved || key.text.isNotBlank()
        }
        key.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) = refresh()
        })
        refresh()
        action.setOnClickListener {
            val value = key.text.toString().trim()
            try {
                Prefs.saveCipher(this, if (value.isEmpty()) null else GeminiKey.encrypt(value))
                key.text.clear()
                refresh()
                Toast.makeText(this, if (value.isEmpty()) "Clave eliminada" else "Clave guardada", Toast.LENGTH_SHORT).show()
            } catch (_: Exception) {
                Toast.makeText(this, "No se pudo proteger la clave.", Toast.LENGTH_LONG).show()
            }
        }
        choices(findViewById(R.id.gemini_voice), GeminiProtocol.labels,
            GeminiProtocol.voices.indexOf(Prefs.geminiVoice(this))) {
            Prefs.setGeminiVoice(this, GeminiProtocol.voices[it])
        }
    }

    private fun populate() {
        val list = tts?.offlineSpanish().orEmpty().filter { it.locale.country.equals("US", true) }
        populating = true
        keys = list.map { it.name }
        val labels = keys.ifEmpty { listOf("Instala una voz sin conexión de Español (EE. UU.).") }
        spinner.isEnabled = keys.isNotEmpty()
        spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, labels).also {
            it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        spinner.setSelection(keys.indexOf(Prefs.voice(this)).coerceAtLeast(0), false)
        spinner.post { populating = false }
    }

    private fun syncVoice() {
        GeminiProtocol.voices.getOrNull(findViewById<Spinner>(R.id.gemini_voice).selectedItemPosition)?.let {
            Prefs.setGeminiVoice(this, it)
        }
        val selected = findViewById<Spinner>(R.id.edge_voice).selectedItemPosition
        EdgeProtocol.voices.getOrNull(selected)?.let { Prefs.setEdgeVoice(this, it) }
    }

    override fun onPause() {
        Playback.onTestError = null
        syncVoice()
        super.onPause()
    }

    private fun testVoice() {
        findViewById<Button>(R.id.btn_test).setText(R.string.test_voice)
        syncVoice()
        startForegroundService(Intent(this, ReaderService::class.java)
            .setAction(ReaderService.ACTION_READ)
            .putExtra(ReaderService.EXTRA_TEXT, getString(R.string.test_text)))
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
