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
        findViewById<View>(R.id.open_bubble).setOnClickListener {
            val builder = com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            val body = android.view.LayoutInflater.from(builder.context).inflate(R.layout.dialog_bubble, null)
            setupBubbleCard(body.findViewById(R.id.bubble_card), ::showBubbleSummary)
            builder.setTitle(R.string.bubble_settings).setView(body)
                .setPositiveButton(R.string.bubble_back, null).show()
        }

        val master = findViewById<Switch>(R.id.switch_service)
        master.isChecked = Prefs.serviceEnabled(this)
        master.setOnCheckedChangeListener { _, on ->
            if (Prefs.serviceEnabled(this) != on) {
                Prefs.setServiceEnabled(this, on)
                ClipAccessibilityService.syncControls(this)
                ClipEarTileService.requestRefresh(this)
            }
        }

        val sw = findViewById<Switch>(R.id.switch_enabled)
        sw.isChecked = Prefs.isEnabled(this)
        fun status(on: Boolean) { sw.text = if (on) "Lector activado" else "Lector desactivado" }
        status(sw.isChecked)
        sw.setOnCheckedChangeListener { _, on ->
            if (Prefs.isEnabled(this) != on) {
                Prefs.setEnabled(this, on)
                ClipAccessibilityService.syncControls(this)
            }
            status(on)
        }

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
            sw.isChecked = true
            if (!isAccessibilityOn()) startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            else ReaderService.ensureActive(this)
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
                saveSystemVoice(pos)
            }

            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        // Lista mínima hasta que el motor TTS esté listo.
        spinner.adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_item, listOf("Buscando voces…")
        )

        findViewById<Button>(R.id.btn_read_clip).setOnClickListener {
            syncVoice()
            startActivity(Intent(this, ClipReaderActivity::class.java).putExtra("manual", true))
        }
    }

    private fun showBubbleSummary(style: BubbleStyle) {
        findViewById<TextView>(R.id.bubble_summary).text =
            getString(R.string.bubble_summary, style.opacity, style.size)
        findViewById<View>(R.id.bubble_sample).background = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.OVAL
            setColor(android.graphics.Color.parseColor(style.hex))
            setStroke(resources.displayMetrics.density.toInt().coerceAtLeast(1), 0x77888888)
        }
    }

    private val readerSettings = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == Prefs.K_ENABLED || key == Prefs.K_SERVICE) syncReaderSwitch()
    }

    private fun syncReaderSwitch() {
        val active = Prefs.serviceEnabled(this)
        findViewById<Switch>(R.id.switch_service).isChecked = active
        findViewById<Switch>(R.id.switch_enabled).apply {
            isEnabled = active
            isChecked = Prefs.isEnabled(this@MainActivity)
        }
        findViewById<Button>(R.id.btn_overlay).isEnabled = active
        findViewById<Button>(R.id.btn_test).isEnabled = active
        findViewById<Button>(R.id.btn_read_clip).isEnabled = active
    }

    override fun onResume() {
        super.onResume()
        Prefs.observe(this, readerSettings, true)
        syncReaderSwitch()
        if (isAccessibilityOn()) ReaderService.ensureActive(this)
        showBubbleSummary(BubbleStyle.read(this))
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
        findViewById<Button>(R.id.btn_overlay).text = if (a11y)
            "Burbuja · Solo en apps permitidas" else "Burbuja flotante · Activar"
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
        setupCapCut()
        val engines = listOf(Prefs.EDGE, Prefs.CAPCUT, Prefs.LOCAL, Prefs.KOKORO)
        choices(findViewById(R.id.kokoro_voice), listOf("Alex · Español", "Santa · Español"),
            Kokoro.voices.indexOf(Prefs.kokoroVoice(this))) {
            Prefs.setKokoroVoice(this, Kokoro.voices[it])
        }
        fun display(id: Int) {
            findViewById<View>(R.id.edge_panel).visibility = if (id == Prefs.EDGE) View.VISIBLE else View.GONE
            findViewById<View>(R.id.capcut_panel).visibility = if (id == Prefs.CAPCUT) View.VISIBLE else View.GONE
            findViewById<View>(R.id.kokoro_panel).visibility = if (id == Prefs.KOKORO) View.VISIBLE else View.GONE
            spinner.visibility = if (id == Prefs.LOCAL) View.VISIBLE else View.GONE
            findViewById<View>(R.id.local_label).visibility = spinner.visibility
        }
        display(Prefs.engine(this))
        choices(findViewById(R.id.motor), listOf("Microsoft Edge TTS (Online — sin API Key)",
            "CapCut / TikTok TTS (Online — sin clave)", "Voz del sistema (Offline / Online)", "Kokoro TTS (Online — sin clave)"),
            engines.indexOf(Prefs.engine(this))) {
            Prefs.setEngine(this, engines[it])
            display(engines[it])
        }
    }

    private fun setupCapCut() {
        choices(findViewById(R.id.capcut_voice), CapCutProtocol.labels,
            CapCutProtocol.voices.indexOf(Prefs.capcutVoice(this))) {
            Prefs.setCapCutVoice(this, CapCutProtocol.voices[it])
        }
    }

    private fun saveSystemVoice(pos: Int) {
        val name = keys.getOrNull(pos) ?: return
        if (name == Prefs.voice(this)) return
        Prefs.setVoice(this, name)
        tts?.configureVoice(this)
    }

    private fun populate() {
        val system = tts ?: return
        val list = systemVoices(system.spanishVoices().keys)
        populating = true
        keys = list.map { it.name }
        val labels = list.map { it.label }.ifEmpty { listOf("Sin voces compatibles") }
        findViewById<TextView>(R.id.local_label).text = if (list.isEmpty())
            "Instala una voz masculina compatible de EE. UU. o España en los ajustes del sistema."
        else "Voces en español · Las voces Online requieren internet"
        spinner.isEnabled = list.isNotEmpty()
        system.configureVoice(this)
        spinner.adapter = ArrayAdapter(this, R.layout.system_voice_row, labels).also {
            it.setDropDownViewResource(R.layout.system_voice_row)
        }
        spinner.setSelection(keys.indexOf(Prefs.voice(this)).coerceAtLeast(0), false)
        spinner.post { populating = false }
    }

    private fun syncVoice() {
        if (ready && !populating && spinner.isEnabled) saveSystemVoice(spinner.selectedItemPosition)
        Kokoro.voices.getOrNull(findViewById<Spinner>(R.id.kokoro_voice).selectedItemPosition)?.let {
            Prefs.setKokoroVoice(this, it)
        }
        CapCutProtocol.voices.getOrNull(findViewById<Spinner>(R.id.capcut_voice).selectedItemPosition)?.let {
            Prefs.setCapCutVoice(this, it)
        }
        val selected = findViewById<Spinner>(R.id.edge_voice).selectedItemPosition
        EdgeProtocol.voices.getOrNull(selected)?.let { Prefs.setEdgeVoice(this, it) }
    }

    override fun onStop() {
        super.onStop()
        ClipAccessibilityService.restoreActiveWindow()
    }

    override fun onPause() {
        Playback.onTestError = null
        syncVoice()
        Prefs.observe(this, readerSettings, false)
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
