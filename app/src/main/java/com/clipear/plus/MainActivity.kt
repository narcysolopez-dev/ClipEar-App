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
import android.widget.LinearLayout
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
        findViewById<Switch>(R.id.auto_read).apply {
            isChecked = Prefs.auto(this@MainActivity)
            setOnCheckedChangeListener { _, on -> Prefs.option(this@MainActivity, "auto", on) }
        }
        findViewById<Switch>(R.id.pinned).apply {
            isChecked = Prefs.pinned(this@MainActivity)
            setOnCheckedChangeListener { _, on -> Prefs.option(this@MainActivity, "pinned", on) }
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
            startActivity(Intent(this, ClipReaderActivity::class.java).putExtra("manual", true))
        }
    }

    override fun onResume() {
        super.onResume()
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
        findViewById<Button>(R.id.btn_overlay).text = if (Settings.canDrawOverlays(this))
            "Burbuja flotante · Activada ✓" else "Burbuja flotante · Activar"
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
        val box = findViewById<LinearLayout>(R.id.apps_container)
        box.removeAllViews()
        val enabled = Prefs.apps(this)
        for ((pkg, label) in Prefs.catalog) {
            val row = Switch(this)
            val title = android.text.SpannableString(label + "\n" + Prefs.packages(this, pkg))
            title.setSpan(android.text.style.RelativeSizeSpan(0.78f), label.length + 1,
                title.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            title.setSpan(android.text.style.ForegroundColorSpan(
                com.google.android.material.color.MaterialColors.getColor(row, com.google.android.material.R.attr.colorOnSurfaceVariant)
            ), label.length + 1, title.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            row.textSize = 16f
            row.switchPadding = (10 * resources.displayMetrics.density).toInt()
            row.text = title
            row.minimumHeight = (60 * resources.displayMetrics.density).toInt()
            row.isChecked = pkg in enabled
            row.setOnCheckedChangeListener { _, on -> Prefs.setAppEnabled(this, pkg, on) }
            box.addView(row)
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
                Toast.makeText(this, "Revisa el motor de síntesis de voz en Ajustes y pulsa Probar voz.", Toast.LENGTH_LONG).show()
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
        val field = findViewById<android.widget.EditText>(R.id.api_key)
        val save = findViewById<Button>(R.id.save_key)
        fun refresh() {
            val saved = Prefs.secret(this) != null
            field.hint = if (saved) "Clave guardada ••••" else "Gemini API Key"
            save.text = if (saved && field.text.isEmpty()) "Borrar" else "Guardar"
        }
        field.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) = refresh()
        })
        refresh()
        save.setOnClickListener {
            val value = field.text.toString().trim()
            if (value.isEmpty() && Prefs.secret(this) == null) return@setOnClickListener
            try {
                Prefs.saveSecret(this, if (value.isEmpty()) null else Gemini.encrypt(value))
                field.text.clear()
                refresh()
                Toast.makeText(this, if (value.isEmpty()) "Clave eliminada" else "Clave guardada", Toast.LENGTH_SHORT).show()
            } catch (_: Exception) {
                Toast.makeText(this, "No se pudo proteger la clave.", Toast.LENGTH_LONG).show()
            }
        }
        choices(findViewById(R.id.gemini_voice), Gemini.names,
            Gemini.names.indexOf(Prefs.gemini(this)).coerceAtLeast(0)) { Prefs.setGemini(this, Gemini.names[it]) }
        fun display(online: Boolean) {
            findViewById<View>(R.id.cloud).visibility = if (online) View.VISIBLE else View.GONE
            spinner.visibility = if (online) View.GONE else View.VISIBLE
            findViewById<View>(R.id.local_label).visibility = spinner.visibility
        }
        display(Prefs.online(this))
        choices(findViewById(R.id.motor), listOf("Voz del sistema (Offline, Español US)", "Voz Gemini (Online)"),
            if (Prefs.online(this)) 1 else 0) {
            Prefs.option(this, "online", it == 1)
            display(it == 1)
        }
    }

    private fun populate() {
        val list = tts?.offlineSpanish().orEmpty().filter { it.locale.country.equals("US", true) }
        populating = true
        keys = list.map { it.name }
        val labels = keys.ifEmpty { listOf("Sin voz es-US instalada. Se intentará otro español.") }
        spinner.isEnabled = keys.isNotEmpty()
        spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, labels).also {
            it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        spinner.setSelection(keys.indexOf(Prefs.voice(this)).coerceAtLeast(0), false)
        spinner.post { populating = false }
    }

    private fun testVoice() {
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
