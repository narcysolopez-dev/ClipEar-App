package com.clipear.plus

import android.app.Activity
import android.os.Bundle
import android.view.ViewGroup.LayoutParams.*
import android.widget.*
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.card.MaterialCardView
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.color.MaterialColors
import kotlinx.coroutines.*

class AllowedAppsActivity : Activity() {
    private val scope = MainScope()
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val bar = MaterialToolbar(this).apply {
            setTitle(R.string.section_apps)
            setNavigationIcon(androidx.appcompat.R.drawable.abc_ic_ab_back_material)
            navigationContentDescription = "Volver a Inicio"
            setNavigationOnClickListener { finish() }
        }
        fun count() {
            bar.subtitle = getString(R.string.active_count, Prefs.apps(this).size, Prefs.catalog.size)
        }
        count()
        root.addView(bar, MATCH_PARENT, WRAP_CONTENT)
        val scroll = ScrollView(this).apply { setPadding(dp(14), dp(8), dp(14), dp(16)) }
        root.addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        val card = MaterialCardView(this).apply {
            radius = dp(22).toFloat()
            strokeWidth = 0
            cardElevation = 0f
            setCardBackgroundColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorSurface))
        }
        scroll.addView(card, MATCH_PARENT, WRAP_CONTENT)
        val rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        card.addView(rows, MATCH_PARENT, WRAP_CONTENT)
        setContentView(root)
        val enabled = Prefs.apps(this)
        for ((pkg, name) in Prefs.catalog) {
            val row = MaterialSwitch(this).apply {
                text = name
                textSize = 16f
                isChecked = pkg in enabled
                minimumHeight = dp(62)
                setPadding(dp(16), dp(6), dp(16), dp(6))
                compoundDrawablePadding = dp(12)
                setOnCheckedChangeListener { _, checked ->
                    Prefs.setAppEnabled(this@AllowedAppsActivity, pkg, checked)
                    count()
                }
            }
            rows.addView(row, MATCH_PARENT, WRAP_CONTENT)
            scope.launch {
                val icon = withContext(Dispatchers.IO) {
                    Prefs.packages(this@AllowedAppsActivity, pkg).lines().firstNotNullOfOrNull {
                        runCatching { packageManager.getApplicationIcon(it) }.getOrNull()
                    }
                }
                if (icon != null) {
                    icon.setBounds(0, 0, dp(34), dp(34))
                    row.setCompoundDrawablesRelative(icon, null, null, null)
                } else row.setPaddingRelative(dp(62), dp(6), dp(16), dp(6))
            }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
