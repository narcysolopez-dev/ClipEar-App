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
    var retry: (() -> Unit)? = null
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
    private val service: android.app.Service,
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
        elevation = dp(5).toFloat()
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(6), dp(6), dp(6), dp(6))
    }
    private var source: String? = null
    private var isBubbleAttached = false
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
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        panel.addView(this)
    }
    private val clearError = Runnable { errorLabel.visibility = View.GONE; refreshStyle() }
    fun error(message: String) {
        if (!isBubbleAttached || panel.visibility != View.VISIBLE) return
        errorLabel.text = message
        errorLabel.visibility = View.VISIBLE
        refreshStyle()
        panel.removeCallbacks(clearError)
        panel.postDelayed(clearError, 5000)
    }

    private val loading = ProgressBar(service, null, android.R.attr.progressBarStyleSmall).apply {
        contentDescription = "Preparando audio…"
        panel.addView(this, dp(32), dp(32))
    }
    private val play = button(android.R.drawable.ic_media_play, "Escuchar") {
        if (Playback.state == 0) Playback.retry?.invoke() ?: source?.let { read(it, true) }
        else command(ReaderService.ACTION_TOGGLE)
    }
    private val screenReader = button(R.drawable.ic_read_screen, "Leer pantalla") {
        if (service is ClipAccessibilityService) service.readScreen()
        else error("Activa Accesibilidad para leer pantalla")
    }.apply {
        tooltipText = "Leer pantalla"
    }
    private val stop = button(android.R.drawable.ic_delete, "Detener") {
        Playback.stop?.invoke()
    }
    private val close = button(android.R.drawable.ic_menu_close_clear_cancel, "Cerrar y detener") {
        if (service is ClipAccessibilityService) service.dismissBubble()
        conceal()
        Playback.stop?.invoke()
    }

    init {
        stop.setImageDrawable(GradientDrawable().apply {
            setSize(dp(17), dp(17))
            cornerRadius = dp(3).toFloat()
            setColor(-1)
        })
        refreshStyle()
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
                    if (moved && isBubbleAttached) {
                        val screen = service.resources.displayMetrics
                        params.x = (left - dx).coerceIn(0, maxOf(0, screen.widthPixels - panel.width))
                        params.y = (top + dy).coerceIn(0, maxOf(0, screen.heightPixels - panel.height))
                        updateLayout()
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) v.performClick()
                }
            }
            true
        }
        for (v in listOf(play, screenReader, stop, close, panel)) v.setOnTouchListener(drag)
    }

    fun refreshStyle() {
        val metrics = service.resources.displayMetrics
        val style = BubbleStyle.read(service)
        val width = metrics.widthPixels
        val extra = if (errorLabel.visibility == View.VISIBLE) minOf(dp(126), width / 3) else 0
        errorLabel.maxWidth = maxOf(1, extra)
        val buttons = listOf(play, screenReader, stop, close)
        val units = 12 + 48 * buttons.count { it.visibility != View.GONE } +
            if (loading.visibility == View.VISIBLE) 32 else 0
        val px = minOf(metrics.density * style.size / 100f, (width - extra - dp(4)).toFloat() / units)
        style.paint(panel, buttons, px)
        val side = (32 * px).toInt()
        loading.layoutParams = LinearLayout.LayoutParams(side, side)
        loading.indeterminateTintList = android.content.res.ColorStateList.valueOf(style.ink)
        errorLabel.setTextColor(style.ink)
        if (isBubbleAttached && panel.isAttachedToWindow) {
            params.x = params.x.coerceIn(0, maxOf(0, width - extra - (units * px).toInt() - dp(4)))
            params.y = params.y.coerceIn(0, maxOf(0, metrics.heightPixels - (60 * px).toInt()))
            updateLayout()
        }
    }

    private fun command(action: String) {
        runCatching { service.startService(Intent(service, ReaderService::class.java).setAction(action)) }
            .onFailure { Toast.makeText(service, "No se pudo cambiar la reproducción.", Toast.LENGTH_SHORT).show() }
    }

    private fun updateLayout() {
        try {
            wm.updateViewLayout(panel, params)
        } catch (e: RuntimeException) {
            android.util.Log.w("ClipEar", "Actualizar burbuja", e)
            isBubbleAttached = panel.parent != null || panel.isAttachedToWindow
        }
    }

    private fun attach(type: Int) {
        params.type = type
        params.token = null
        try {
            wm.addView(panel, params)
            isBubbleAttached = true
        } catch (e: RuntimeException) {
            isBubbleAttached = panel.parent != null || panel.isAttachedToWindow
            android.util.Log.w("ClipEar", "Adjuntar burbuja", e)
        }
    }

    fun show(pkg: String) {
        source = pkg
        render(Playback.state)
        panel.visibility = View.VISIBLE
        isBubbleAttached = panel.isAttachedToWindow || panel.parent != null
        if (isBubbleAttached) return
        if (service is ClipAccessibilityService) attach(LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
        if (!isBubbleAttached && Settings.canDrawOverlays(service)) attach(LayoutParams.TYPE_APPLICATION_OVERLAY)
    }

    fun conceal() {
        source = null
        panel.visibility = View.GONE
    }

    fun playback(state: Int) {
        if (isBubbleAttached) render(state)
    }

    private fun render(state: Int) {
        if (state != 0) errorLabel.visibility = View.GONE
        loading.visibility = if (state == 3) View.VISIBLE else View.GONE
        play.setImageResource(if (state == 1 || state == 3) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play)
        play.contentDescription = when (state) { 1, 3 -> "Pausar"; 2 -> "Reanudar"; else -> "Escuchar" }
        stop.visibility = if (state == 0) View.GONE else View.VISIBLE
        refreshStyle()
    }

    fun hide() {
        conceal()
        panel.removeCallbacks(clearError)
        try {
            if (isBubbleAttached || panel.parent != null) wm.removeViewImmediate(panel)
        } catch (e: RuntimeException) {
            android.util.Log.w("ClipEar", "Retirar burbuja", e)
        } finally {
            isBubbleAttached = panel.parent != null || panel.isAttachedToWindow
        }
    }
}
