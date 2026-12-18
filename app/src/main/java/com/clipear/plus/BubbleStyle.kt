package com.clipear.plus

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.view.Gravity
import android.view.View
import android.widget.*
import com.google.android.material.button.MaterialButton
import com.google.android.material.slider.Slider
import kotlin.math.roundToInt

internal const val BUTTON_DP = 48
internal const val SCREEN_DP = 54
internal const val STOP_GAP_DP = (SCREEN_DP - BUTTON_DP) / 2
internal const val CAPSULE_HEIGHT_DP = SCREEN_DP + 12

internal const val BUBBLE_COLUMNS = 4
internal val bubbleColors = linkedMapOf(
    "#252728" to "Gris oscuro carbón",
    "#000000" to "Negro",
    "#FFFFFF" to "Blanco",
    "#FF0000" to "Rojo puro",
    "#FF4D00" to "Naranja rojizo",
    "#FF9900" to "Naranja",
    "#FFFF00" to "Amarillo",
    "#00FF00" to "Verde puro",
    "#00FFFF" to "Cian brillante",
    "#00A6FF" to "Azul cielo",
    "#0055FF" to "Azul real",
    "#0000FF" to "Azul puro",
    "#4B00FF" to "Índigo / Violeta",
    "#9900FF" to "Morado neón",
    "#FF00FF" to "Magenta",
    "#FF0099" to "Rosa fucsia"
)

internal fun bubbleInk(rgb: Int): Int {
    fun linear(channel: Int): Double {
        val value = (channel and 255) / 255.0
        return if (value <= 0.04045) value / 12.92 else Math.pow((value + 0.055) / 1.055, 2.4)
    }
    val luminance = 0.2126 * linear(rgb shr 16) + 0.7152 * linear(rgb shr 8) + 0.0722 * linear(rgb)
    val darkContrast = (luminance + 0.05) / (linear(17) + 0.05)
    val whiteContrast = 1.05 / (luminance + 0.05)
    return if (darkContrast >= whiteContrast) 0xFF111111.toInt() else Color.WHITE
}
private const val COLOR = "bubble_color_hex"
private const val OPACITY = "bubble_opacity"
private const val SIZE = "bubble_size"

internal data class BubbleStyle(val hex: String = "#252728", val opacity: Int = 95, val size: Int = 100) {
    companion object {
        fun resolveColor(saved: String?): String = when (saved) {
            "#B2FF00", "#4DFF00", "#00E64D", "#00FFA6" -> "#00FF00"
            else -> saved?.takeIf { it in bubbleColors } ?: BubbleStyle().hex
        }

        fun read(context: Context): BubbleStyle {
            val prefs = Prefs.sp(context)
            val defaults = BubbleStyle()
            val saved = prefs.getString(COLOR, null)
            val color = resolveColor(saved)
            if (saved != null && saved != color) prefs.edit().putString(COLOR, color).apply()
            return BubbleStyle(color,
                prefs.getInt(OPACITY, defaults.opacity).coerceIn(20, 100),
                prefs.getInt(SIZE, defaults.size).coerceIn(70, 140))
        }
    }

    val ink get() = bubbleInk(Color.parseColor(hex))

    fun paint(panel: LinearLayout, buttons: List<ImageButton>, px: Float, stop: ImageButton? = null) {
        val color = Color.parseColor(hex)
        val pad = (6 * px).toInt()
        panel.alpha = opacity / 100f
        panel.setPadding(pad, pad, pad, pad)
        panel.background = GradientDrawable().apply {
            cornerRadius = CAPSULE_HEIGHT_DP * px / 2
            setColor(color)
            setStroke(maxOf(1, px.roundToInt()), (ink and 0xFFFFFF) or 0x44000000)
        }
        buttons.forEachIndexed { index, button ->
            val side = ((if (index == 1) SCREEN_DP else BUTTON_DP) * px).toInt()
            button.layoutParams = LinearLayout.LayoutParams(side, side).apply {
                // Mantener 51 dp entre centros también cuando aparece Detener.
                if (button === stop) marginEnd = (STOP_GAP_DP * px).toInt()
            }
            button.scaleType = ImageView.ScaleType.FIT_CENTER
            val insetDp = when {
                index == 0 -> 14 // Play y Pausa de 20 dp
                index == 1 -> 11 // Leer pantalla de 32 dp
                button === stop -> 11 // Detener de 26 dp
                else -> 12 // Cerrar de 24 dp
            }
            val inset = (insetDp * px).roundToInt()
            button.setColorFilter(ink)
            if (index == 0) button.background = InsetDrawable(GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.TRANSPARENT)
                setStroke(maxOf(1, (2 * px).roundToInt()), ink)
            }, (5 * px).roundToInt())
            button.setPadding(inset, inset, inset, inset)
        }
    }
}

internal fun setupBubbleCard(card: LinearLayout, onChange: (BubbleStyle) -> Unit) {
    val ctx = card.context
    val density = ctx.resources.displayMetrics.density
    fun dp(value: Int) = (value * density).roundToInt()
    var style = BubbleStyle.read(ctx)
    val preview = LinearLayout(ctx).apply {
        gravity = Gravity.CENTER_VERTICAL
        contentDescription = "Vista previa de la burbuja"
    }
    val icons = listOf(android.R.drawable.ic_media_play, R.drawable.ic_read_screen,
        android.R.drawable.ic_menu_close_clear_cancel).map { icon ->
        ImageButton(ctx).apply {
            setImageResource(icon)
            setBackgroundColor(0)
            isClickable = false
            isFocusable = false
            preview.addView(this)
        }
    }
    card.addView(FrameLayout(ctx).apply {
        addView(preview, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
    }, -1, dp(108))
    fun label(title: String) = TextView(ctx).apply { text = title; textSize = 15f }
    card.addView(label("Color de la burbuja"))
    val swatches = bubbleColors.values.chunked(BUBBLE_COLUMNS).flatMap { names ->
        val row = LinearLayout(ctx)
        card.addView(row, -1, dp(48))
        names.map { name ->
            ImageView(ctx).apply {
                contentDescription = name
                setPadding(dp(2), dp(4), dp(2), dp(4))
                row.addView(this, LinearLayout.LayoutParams(0, -1, 1f))
            }
        }
    }
    fun render(save: Boolean = true) {
        if (save) Prefs.sp(ctx).edit().putString(COLOR, style.hex)
            .putInt(OPACITY, style.opacity).putInt(SIZE, style.size).apply()
        if (save) onChange(style)
        val limit = if (card.width > 0) (card.width - card.paddingLeft - card.paddingRight) / (12f + 2 * BUTTON_DP + SCREEN_DP) else density * 1.4f
        style.paint(preview, icons, minOf(limit, density * style.size / 100f))
        bubbleColors.keys.forEachIndexed { i, hex ->
            val active = hex == style.hex
            swatches[i].isSelected = active
            swatches[i].setImageDrawable(GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setSize(dp(38), dp(38))
                setColor(Color.parseColor(hex))
                setStroke(dp(if (active) 4 else 1), if (active) style.ink else 0x88888888.toInt())
            })
        }
    }
    swatches.forEachIndexed { i, view ->
        view.setOnClickListener { style = style.copy(hex = bubbleColors.keys.elementAt(i)); render() }
    }
    fun control(title: String, low: Int, high: Int, initial: Int, change: (Int) -> Unit): Slider {
        val percent = label("$initial%")
        card.addView(LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(label(title), LinearLayout.LayoutParams(0, -2, 1f))
            addView(percent)
        })
        return Slider(ctx).apply {
            contentDescription = title
            valueFrom = low.toFloat()
            valueTo = high.toFloat()
            stepSize = 1f
            value = initial.toFloat()
            isTickVisible = false
            setLabelFormatter { "${it.toInt()}%" }
            addOnChangeListener { _, number, user ->
                percent.text = "${number.toInt()}%"
                if (user) { change(number.toInt()); render() }
            }
            card.addView(this)
        }
    }
    card.addView(Space(ctx), -1, dp(12))
    val opacity = control("Opacidad", 20, 100, style.opacity) { style = style.copy(opacity = it) }
    val size = control("Tamaño", 70, 140, style.size) { style = style.copy(size = it) }
    val reset = card.findViewById<MaterialButton>(R.id.reset_bubble)
    card.removeView(reset)
    card.addView(reset)
    reset.setOnClickListener {
        style = BubbleStyle()
        opacity.value = style.opacity.toFloat()
        size.value = style.size.toFloat()
        render()
    }
    card.addOnLayoutChangeListener { _, l, _, r, _, oldL, _, oldR, _ ->
        if (r - l != oldR - oldL) render(false)
    }
    render(false)
}
