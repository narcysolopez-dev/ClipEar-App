package com.clipear.plus

import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.view.*
import android.view.WindowManager.LayoutParams
import android.widget.*

/** Solo estado de reproducción, en el hilo principal. No conserva texto. */
internal object Playback {
    var onTestError: ((String) -> Unit)? = null
    var onBubbleError: ((String) -> Unit)? = null
    fun report(message: String) {
        onTestError?.invoke(message)
        onBubbleError?.invoke(message)
    }
    var replace: ((String) -> Unit)? = null
    var stop: (() -> Unit)? = null
    var listener: ((Int) -> Unit)? = null
    var state = 0
        private set
    fun update(value: Int) {
        if (state == value) return
        state = value
        listener?.invoke(value)
    }
}

internal class Bubble(
    private val service: ClipAccessibilityService,
    private val read: (String, Boolean) -> Unit
) {
    private val wm = service.getSystemService(WindowManager::class.java)
    private fun dp(n: Int) = (n * service.resources.displayMetrics.density).toInt()
    private val params = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT,
        LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, LayoutParams.FLAG_NOT_FOCUSABLE,
        PixelFormat.TRANSLUCENT).apply {
        gravity = Gravity.TOP or Gravity.END
        x = dp(8)
        y = dp(180)
    }
    private val panel = LinearLayout(service).apply {
        background = GradientDrawable().apply {
            setColor(0xFF201F2C.toInt())
            cornerRadius = dp(28).toFloat()
            setStroke(dp(1), 0xFF635B79.toInt())
        }
        elevation = dp(5).toFloat()
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(6), dp(6), dp(6), dp(6))
    }
    private var source: String? = null
    private var shown = false
    private fun button(icon: Int, label: String, action: () -> Unit) = ImageButton(service).apply {
        setImageResource(icon)
        setColorFilter(-1)
        contentDescription = label
        setBackgroundColor(0)
        setOnClickListener { action() }
        panel.addView(this, dp(48), dp(48))
    }
    private val errorLabel = TextView(service).apply {
        visibility = View.GONE
        maxWidth = dp(154)
        textSize = 12f
        setTextColor(0xFFFFB4AB.toInt())
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        panel.addView(this)
    }
    private val clearError = Runnable { errorLabel.visibility = View.GONE }
    fun error(message: String) {
        if (!shown || panel.visibility != View.VISIBLE) return
        errorLabel.text = message
        errorLabel.visibility = View.VISIBLE
        panel.removeCallbacks(clearError)
        panel.postDelayed(clearError, 5000)
    }

    private val loading = ProgressBar(service, null, android.R.attr.progressBarStyleSmall).apply {
        contentDescription = "Preparando audio…"
        indeterminateTintList = android.content.res.ColorStateList.valueOf(0xFFCDBDFF.toInt())
        panel.addView(this, dp(32), dp(32))
    }
    private val play = button(android.R.drawable.ic_media_play, "Escuchar") {
        if (Playback.state == 0) source?.let { read(it, true) }
        else command(ReaderService.ACTION_TOGGLE)
    }
    private val stop = button(android.R.drawable.ic_delete, "Detener") {
        Playback.stop?.invoke()
    }
    private val close = button(android.R.drawable.ic_menu_close_clear_cancel, "Cerrar y detener") {
        service.dismissBubble()
        Playback.stop?.invoke()
        hide()
    }

    init {
        play.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(0xFFCDBDFF.toInt())
        }
        play.setColorFilter(0xFF29165E.toInt())
        stop.setColorFilter(0xFFFFA8B1.toInt())
        close.setColorFilter(0xFFD9D5E6.toInt())
        stop.setImageDrawable(GradientDrawable().apply {
            setSize(dp(17), dp(17))
            cornerRadius = dp(3).toFloat()
            setColor(-1)
        })
        stop.scaleType = ImageView.ScaleType.CENTER
        var x = 0f
        var y = 0f
        var left = 0
        var top = 0
        var moved = false
        val slop = ViewConfiguration.get(service).scaledTouchSlop
        val drag = View.OnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    x = event.rawX
                    y = event.rawY
                    left = params.x
                    top = params.y
                    moved = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - x).toInt()
                    val dy = (event.rawY - y).toInt()
                    if (kotlin.math.abs(dx) > slop || kotlin.math.abs(dy) > slop) moved = true
                    if (moved && shown) {
                        val screen = service.resources.displayMetrics
                        params.x = (left - dx).coerceIn(0, maxOf(0, screen.widthPixels - panel.width))
                        params.y = (top + dy).coerceIn(0, maxOf(0, screen.heightPixels - panel.height))
                        runCatching { wm.updateViewLayout(panel, params) }.onFailure { Toast.makeText(service, "No se pudo actualizar la burbuja.", Toast.LENGTH_SHORT).show() }
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) v.performClick()
                }
            }
            true
        }
        for (v in listOf(play, stop, close, panel)) v.setOnTouchListener(drag)
    }

    private fun command(action: String) {
        runCatching { service.startService(Intent(service, ReaderService::class.java).setAction(action)) }
            .onFailure { Toast.makeText(service, "No se pudo cambiar la reproducción.", Toast.LENGTH_SHORT).show() }
    }

    fun show(pkg: String) {
        source = pkg
        render(Playback.state)
        panel.visibility = View.VISIBLE
        if (shown) return
        params.type = LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        params.token = null
        shown = runCatching { wm.addView(panel, params) }.isSuccess
        if (!shown && Settings.canDrawOverlays(service)) {
            params.type = LayoutParams.TYPE_APPLICATION_OVERLAY
            params.token = null
            shown = runCatching { wm.addView(panel, params) }.isSuccess
        }
        if (!shown) Toast.makeText(service, "Revisa el permiso de ventanas flotantes.", Toast.LENGTH_SHORT).show()
    }

    // Mantiene la ventana y su posición sin interceptar toques en otras apps.
    private var capture: (() -> Unit)? = null
    private var holding = false
    private val releaseFocus = Runnable { cancelFocusRequest() }
    fun holdForCleanup() {
        if (capture == null) return
        holding = true
        panel.removeCallbacks(releaseFocus)
        panel.postDelayed(releaseFocus, ClipCleanup.DELAY + 10L)
    }
    private val checkFocus = Runnable { completeFocusRequest() }
    private fun completeFocusRequest() {
        val callback = capture ?: return
        val focused = panel.hasWindowFocus()
        val handled = try { focused && tryClipboard?.invoke() == true } finally { if (!holding) cancelFocusRequest() }
        if (!handled) callback()
    }
    private var tryClipboard: (() -> Boolean)? = null
    fun cancelFocusRequest() {
        if (capture == null) return
        holding = false
        panel.removeCallbacks(releaseFocus)
        capture = null
        tryClipboard = null
        panel.removeCallbacks(checkFocus)
        params.flags = LayoutParams.FLAG_NOT_FOCUSABLE
        if (shown) runCatching { wm.updateViewLayout(panel, params) }
            .onFailure { android.util.Log.w("ClipEar", "No se pudo restaurar el foco") }
    }

    fun requestClipboard(read: () -> Boolean, fallback: () -> Unit) {
        cancelFocusRequest()
        if (!shown || panel.visibility != View.VISIBLE) { fallback(); return }
        capture = fallback
        tryClipboard = read
        params.flags = LayoutParams.FLAG_NOT_TOUCH_MODAL or LayoutParams.FLAG_ALT_FOCUSABLE_IM
        try {
            wm.updateViewLayout(panel, params)
            panel.postDelayed(checkFocus, 100)
        } catch (_: RuntimeException) {
            cancelFocusRequest()
            fallback()
        }
    }

    fun conceal() {
        cancelFocusRequest()
        source = null
        panel.visibility = View.GONE
    }

    fun playback(state: Int) {
        if (shown) render(state)
    }

    private fun render(state: Int) {
        if (state != 0) errorLabel.visibility = View.GONE
        loading.visibility = if (state == 3) View.VISIBLE else View.GONE
        play.setImageResource(if (state == 1 || state == 3) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play)
        play.contentDescription = when (state) { 1, 3 -> "Pausar"; 2 -> "Reanudar"; else -> "Escuchar" }
        stop.visibility = if (state == 0) View.GONE else View.VISIBLE
    }

    fun hide() {
        cancelFocusRequest()
        source = null
        if (shown) runCatching { wm.removeViewImmediate(panel) }
        shown = false
    }
}
