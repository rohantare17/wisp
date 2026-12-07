package io.github.rohantare17.wisp

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.Chip

/** One app theme. Layouts are drawn in Indigo; other themes recolor them at runtime. */
data class Palette(
    val id: String,
    val name: String,
    val styleRes: Int,
    val bg: Int,
    val surface: Int,
    val outline: Int,
    val primary: Int,      // hero tiles, main buttons
    val onPrimary: Int,
    val accent: Int,       // violet-ish: busy, user bubbles
    val accent2: Int,      // cyan-ish: info
    val accent3: Int,      // amber-ish: warnings, charge flow
    val text: Int,
    val muted: Int,
) {
    fun onPrimaryOn(onFill: Boolean) = if (onFill) onPrimary else text

    companion object {
        private fun c(hex: Long) = hex.toInt()

        val INDIGO = Palette("indigo", "Indigo Play", R.style.Theme_Wisp,
            c(0xFF1E1F38), c(0xFF2C2E50), c(0xFF3A3C64), c(0xFF2CF58C), c(0xFF0E1E14),
            c(0xFF7B4DFF), c(0xFF00D2FF), c(0xFFFFC24B), c(0xFFFFFFFF), c(0xFFA9ABCC))

        val AURORA = Palette("aurora", "Aurora", R.style.Theme_Wisp_Aurora,
            c(0xFF05070F), c(0xFF151B2E), c(0xFF283250), c(0xFF5EF2C4), c(0xFF04221A),
            c(0xFF8B5CF6), c(0xFF4FA3FF), c(0xFFFFC870), c(0xFFF2F6FF), c(0xFFA9B6D3))

        val WINTER = Palette("winter", "Winter Lights", R.style.Theme_Wisp_Winter,
            c(0xFF0E2A21), c(0xFF183D30), c(0xFF2E5747), c(0xFFFFF4E2), c(0xFF0E2A21),
            c(0xFFC8283A), c(0xFF5FD39A), c(0xFFF2C14E), c(0xFFFFF4E2), c(0xFFC4DACE))

        val ALL = listOf(INDIGO, AURORA, WINTER)

        fun current(c: Context): Palette {
            val id = Store.prefs(c).getString("theme", "indigo")
            return ALL.firstOrNull { it.id == id } ?: INDIGO
        }

        fun set(c: Context, id: String) = Store.prefs(c).edit().putString("theme", id).apply()
    }

    /** Indigo colours used in layouts and code -> this theme's colours. */
    private val map: Map<Int, Int> by lazy {
        if (id == "indigo") emptyMap() else mapOf(
            INDIGO.bg to bg, c(0xFF18192E) to bg, c(0xFF232542) to surface,
            INDIGO.surface to surface, c(0xFF34365A) to outline, INDIGO.outline to outline, c(0xFF3C3E66) to outline,
            INDIGO.primary to primary, INDIGO.onPrimary to onPrimary,
            INDIGO.accent to accent, INDIGO.accent2 to accent2,
            INDIGO.muted to muted, c(0xFF05222B) to onPrimary, c(0xFF1F4A3A) to surface,
        )
    }

    private fun m(col: Int): Int? = map[col]

    /** Walk a view tree and swap Indigo colours for this theme's. Safe to run repeatedly. */
    fun recolor(v: View) {
        if (map.isEmpty()) return
        when (val b = v.background) {
            is ColorDrawable -> m(b.color)?.let { v.setBackgroundColor(it) }
            is GradientDrawable -> b.color?.defaultColor?.let { col -> m(col)?.let { b.setColor(it) } }
        }
        if (v is MaterialCardView) {
            m(v.cardBackgroundColor.defaultColor)?.let { v.setCardBackgroundColor(it) }
            v.strokeColorStateList?.defaultColor?.let { col -> m(col)?.let { v.setStrokeColor(ColorStateList.valueOf(it)) } }
        }
        if (v is MaterialButton) {
            v.backgroundTintList?.defaultColor?.let { col -> m(col)?.let { v.backgroundTintList = ColorStateList.valueOf(it) } }
            v.strokeColor?.defaultColor?.let { col -> m(col)?.let { v.strokeColor = ColorStateList.valueOf(it) } }
            v.iconTint?.defaultColor?.let { col -> m(col)?.let { v.iconTint = ColorStateList.valueOf(it) } }
        }
        if (v is TextView) {
            val tc = v.currentTextColor
            (m(tc) ?: if (tc == INDIGO.text && text != INDIGO.text && v !is Chip) text else null)?.let { v.setTextColor(it) }
        }
        if (v is ImageView) v.imageTintList?.defaultColor?.let { col -> m(col)?.let { v.imageTintList = ColorStateList.valueOf(it) } }
        if (v is ViewGroup) for (i in 0 until v.childCount) recolor(v.getChildAt(i))
    }
}
