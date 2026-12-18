package com.clipear.plus

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.*
import com.google.android.material.button.MaterialButton
import com.google.android.material.slider.Slider
import kotlin.math.roundToInt

private val colors = linkedMapOf(
    "#563494" to "Morado", "#184CAA" to "Azul", "#006877" to "Cian",
    "#12633D" to "Verde", "#A44000" to "Naranja", "#AD2438" to "Rojo", "#201F2C" to "Gris oscuro"
)
private const val COLOR = "bubble_color_hex"
private const val OPACITY = "bubble_opacity"
private const val SIZE = "bubble_size"

internal data class BubbleStyle(val hex: String = "#563494", val opacity: Int = 95, val size: Int = 100) {
    companion object {
        fun read(context: Context): BubbleStyle {
            val prefs = Prefs.sp(context)
            val defaults = BubbleStyle()
            return BubbleStyle(prefs.getString(COLOR, null)?.takeIf { it in colors } ?: defaults.hex,
                prefs.getInt(OPACITY, defaults.opacity).coerceIn(20, 100),
                prefs.getInt(SIZE, defaults.size).coerceIn(70, 140))
        }
    }

    fun paint(panel: LinearLayout, buttons: List<ImageButton>, px: Float) {
        val color = Color.parseColor(hex)
        val pad = (6 * px).toInt()
        panel.alpha = opacity / 100f
        panel.setPadding(pad, pad, pad, pad)
        panel.background = GradientDrawable().apply {
            cornerRadius = 30 * px
            setColor(color)
            setStroke(maxOf(1, px.roundToInt()), 0x66FFFFFF)
        }
        buttons.forEachIndexed { index, button ->
            val side = (48 * px).toInt()
            button.layoutParams = LinearLayout.LayoutParams(side, side)
            button.scaleType = ImageView.ScaleType.FIT_CENTER
            val inset = (12 * px).toInt()
            button.setPadding(inset, inset, inset, inset)
            button.setColorFilter(if (index == 0) color else Color.WHITE)
            if (index == 0) button.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.WHITE)
            }
        }
    }
}

internal fun setupBubbleCard(card: LinearLayout) {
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
    val row = LinearLayout(ctx)
    card.addView(row, -1, dp(52))
    val swatches = colors.map { (hex, name) ->
        ImageView(ctx).apply {
            contentDescription = name
            setPadding(dp(2), dp(6), dp(2), dp(6))
            row.addView(this, LinearLayout.LayoutParams(0, -1, 1f))
        }
    }
    fun render(save: Boolean = true) {
        if (save) Prefs.sp(ctx).edit().putString(COLOR, style.hex)
            .putInt(OPACITY, style.opacity).putInt(SIZE, style.size).apply()
        val limit = if (card.width > 0) (card.width - card.paddingLeft - card.paddingRight) / 156f else density * 1.4f
        style.paint(preview, icons, minOf(limit, density * style.size / 100f))
        colors.keys.forEachIndexed { i, hex ->
            val active = hex == style.hex
            swatches[i].isSelected = active
            swatches[i].setImageDrawable(GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setSize(dp(38), dp(38))
                setColor(Color.parseColor(hex))
                setStroke(dp(if (active) 4 else 1), if (active) 0xFFD1BFFF.toInt() else 0x55888888)
            })
        }
    }
    swatches.forEachIndexed { i, view ->
        view.setOnClickListener { style = style.copy(hex = colors.keys.elementAt(i)); render() }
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
    val opacity = control("Opacidad", 20, 100, style.opacity) { style = style.copy(opacity = it) }
    val size = control("Tamaño", 70, 140, style.size) { style = style.copy(size = it) }
    card.addView(MaterialButton(ctx, null, com.google.android.material.R.attr.materialButtonTextStyle).apply {
        text = "Restablecer"
        isAllCaps = false
        setOnClickListener {
            style = BubbleStyle()
            opacity.value = style.opacity.toFloat()
            size.value = style.size.toFloat()
            render()
        }
    }, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.END })
    card.addOnLayoutChangeListener { _, l, _, r, _, oldL, _, oldR, _ ->
        if (r - l != oldR - oldL) render(false)
    }
    render(false)
}
