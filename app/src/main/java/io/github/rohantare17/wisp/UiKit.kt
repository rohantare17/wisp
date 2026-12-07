package io.github.rohantare17.wisp

import android.Manifest
import android.annotation.SuppressLint
import android.app.StatusBarManager
import android.appwidget.AppWidgetManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.Icon
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.NestedScrollView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.color.DynamicColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.slider.Slider
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.min
import io.github.rohantare17.wisp.MainActivity.*
import io.github.rohantare17.wisp.MainActivity.Companion.EXTRA_START_MONITOR
import io.github.rohantare17.wisp.MainActivity.Companion.REQ_LOCATION
import io.github.rohantare17.wisp.MainActivity.Companion.REQ_LOCATION_TRIP
import io.github.rohantare17.wisp.MainActivity.Companion.REQ_LOCATION_PARK
import io.github.rohantare17.wisp.MainActivity.Companion.REQ_AUDIO
import io.github.rohantare17.wisp.MainActivity.Companion.REQ_LOCATION_CONVO
import io.github.rohantare17.wisp.MainActivity.Companion.WATCH_COUNT

// Part of MainActivity, split out by screen (docs/ARCHITECTURE.md). State lives in MainActivity.


internal fun MainActivity.bg(color: Int, radiusDp: Int, stroke: Int? = null): android.graphics.drawable.GradientDrawable =
    android.graphics.drawable.GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radiusDp).toFloat()
        if (stroke != null) setStroke(dp(2), stroke)
    }

internal fun MainActivity.text(s: CharSequence, sp: Float, color: Int = Color.WHITE, font: String? = null, bold: Boolean = false): TextView =
    TextView(this).apply {
        text = s; textSize = sp; setTextColor(color)
        if (font != null || bold) typeface = android.graphics.Typeface.create(font ?: "sans-serif", if (bold) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
    }

internal fun MainActivity.vbox(gapDp: Int = 0): LinearLayout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; if (gapDp > 0) { showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE; dividerDrawable = android.graphics.drawable.GradientDrawable().apply { setSize(1, dp(gapDp)) } } }

internal fun MainActivity.lp(w: Int = LinearLayout.LayoutParams.MATCH_PARENT, h: Int = LinearLayout.LayoutParams.WRAP_CONTENT, weight: Float = 0f, top: Int = 0) =
    LinearLayout.LayoutParams(w, h, weight).also { it.topMargin = dp(top) }

internal fun MainActivity.pillButton(label: String, filled: Boolean, fill: Int, ink: Int, onClick: () -> Unit): MaterialButton =
    MaterialButton(this).apply {
        text = label
        isAllCaps = false
        textSize = 14f
        minHeight = dp(48)
        insetTop = 0; insetBottom = 0
        cornerRadius = dp(999)
        // One line always: shrink the text a little instead of wrapping and clipping the outline.
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
        setPadding(dp(12), 0, dp(12), 0)
        androidx.core.widget.TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(this, 11, 14, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
        if (filled) {
            backgroundTintList = android.content.res.ColorStateList.valueOf(fill); setTextColor(ink)
        } else {
            backgroundTintList = android.content.res.ColorStateList.valueOf(Color.TRANSPARENT); setTextColor(fill)
            strokeColor = android.content.res.ColorStateList.valueOf(fill); strokeWidth = dp(2)
        }
        setOnClickListener { haptic(it, light = true); onClick() }
    }

// ---------- tiles ----------

internal fun MainActivity.heroTile(label: String, big: String, title: String, sub: String, actions: List<Pair<String, () -> Unit>>): View {
    val c = vbox(8)
    c.background = bg(NEON, 26)
    c.setPadding(dp(18), dp(16), dp(18), dp(16))
    c.addView(text(label.uppercase(), 12f, INK, bold = true))
    c.addView(text(big, 36f, INK, "sans-serif-black"))
    c.addView(text(title, 16f, INK, bold = true))
    if (sub.isNotBlank()) c.addView(text(sub, 13f, INK))
    if (actions.isNotEmpty()) {
        val row = LinearLayout(this)
        actions.forEachIndexed { n, (l, a) ->
            row.addView(pillButton(l, n == 0, if (n == 0) INK else INK, if (n == 0) NEON else INK, a),
                LinearLayout.LayoutParams(0, dp(48), 1f).also { if (n > 0) it.marginStart = dp(8) })
        }
        c.addView(row, lp(top = 4))
    }
    return c
}

internal fun MainActivity.cardTile(label: String, accent: Int, big: String?, sub: String, onClick: (() -> Unit)? = null, actions: List<Pair<String, () -> Unit>> = emptyList()): LinearLayout {
    val c = vbox(5)
    c.background = bg(SURF, 22)
    c.setPadding(dp(14), dp(14), dp(14), dp(14))
    c.addView(text(label, 12f, accent, bold = true))
    if (big != null) c.addView(text(big, 24f, Color.WHITE, "sans-serif-black"))
    c.addView(text(sub, 13f, MUTED))
    actions.forEach { (l, a) -> c.addView(pillButton(l, false, accent, accent, a), lp(top = 6)) }
    if (onClick != null) { c.isClickable = true; c.isFocusable = true; c.setOnClickListener { haptic(it, light = true); onClick() } }
    return c
}

internal fun MainActivity.tileRow(vararg tiles: View): View {
    val row = LinearLayout(this)
    tiles.forEachIndexed { n, t -> row.addView(t, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).also { if (n > 0) it.marginStart = dp(10) }) }
    return row
}

internal fun MainActivity.gaugeTile(needPct: Double, havePct: Double, car: Car): View {
    val c = vbox(10)
    c.background = bg(SURF, 26)
    c.setPadding(dp(18), dp(16), dp(18), dp(16))
    val ok = havePct >= needPct
    c.addView(text("BATTERY NEEDED · ${car.name}", 12f, if (ok) NEON else AMBER, bold = true))
    c.addView(text(String.format(Locale.US, "%.0f%%  ", needPct), 36f, Color.WHITE, "sans-serif-black").also {
        it.append(android.text.SpannableString(String.format(Locale.US, "you have %.0f%%", havePct)).apply {
            setSpan(android.text.style.AbsoluteSizeSpan(15, true), 0, length, 0)
            setSpan(android.text.style.ForegroundColorSpan(MUTED), 0, length, 0)
        })
    })
    val bar = LinearLayout(this)
    bar.background = bg(BG, 7)
    bar.clipToOutline = true
    val have = havePct.coerceIn(0.0, 100.0)
    val need = needPct.coerceIn(0.0, 100.0)
    fun seg(color: Int, w: Double) = View(this).apply { background = bg(color, 7) }.also { bar.addView(it, LinearLayout.LayoutParams(0, dp(14), w.toFloat().coerceAtLeast(0.001f))) }
    if (ok) { seg(NEON, need); seg(Color.parseColor("#1E7A4A"), have - need); seg(BG, 100 - have) }
    else { seg(NEON, have); seg(AMBER, need - have); seg(BG, 100 - need) }
    c.addView(bar, lp(h = dp(14)))
    c.addView(text(if (ok) String.format(Locale.US, "%.0f%% to spare", have - need) else String.format(Locale.US, "Short by %.0f%% · about %.0f kWh", need - have, (need - have) / 100 * car.usableKwh), 13f, MUTED))
    return c
}

// ---------- motion and haptics ----------

internal fun MainActivity.haptic(v: View, light: Boolean = false) {
    val c = when {
        light -> android.view.HapticFeedbackConstants.CLOCK_TICK
        Build.VERSION.SDK_INT >= 30 -> android.view.HapticFeedbackConstants.CONFIRM
        else -> android.view.HapticFeedbackConstants.KEYBOARD_TAP
    }
    v.performHapticFeedback(c)
}

internal fun MainActivity.animateIn(container: LinearLayout) {
    container.layoutAnimation = android.view.animation.AnimationUtils.loadLayoutAnimation(this, R.anim.list_enter)
    container.scheduleLayoutAnimation()
}

internal fun MainActivity.renderDots() {
    heroDots.removeAllViews()
    val n = heroAdapter.itemCount
    if (n <= 1) return
    for (i in 0 until n) {
        val d = View(this)
        val active = i == heroPager.currentItem
        val lp = LinearLayout.LayoutParams(if (active) dp(20) else dp(8), dp(8))
        lp.marginStart = dp(3); lp.marginEnd = dp(3)
        d.layoutParams = lp
        d.setBackgroundResource(R.drawable.bg_pill)
        d.backgroundTintList = android.content.res.ColorStateList.valueOf(
            if (active) 0xFFC6FF3D.toInt() else 0xFF3A3E47.toInt()
        )
        heroDots.addView(d)
    }
}

internal fun MainActivity.navigate(lat: Double, lon: Double, name: String) {
    try {
        startActivity(Notifier.navigateIntent(lat, lon, name))
    } catch (_: ActivityNotFoundException) {
        toast("No maps app found")
    }
}

internal fun MainActivity.hideKeyboard() {
    getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(query.windowToken, 0)
}

internal fun MainActivity.toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

internal fun MainActivity.setupEdgeToEdge() {
    WindowCompat.setDecorFitsSystemWindows(window, false)
    @Suppress("DEPRECATION")
    window.statusBarColor = Color.TRANSPARENT
    @Suppress("DEPRECATION")
    window.navigationBarColor = Color.TRANSPARENT
    val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
        Configuration.UI_MODE_NIGHT_YES
    WindowCompat.getInsetsController(window, window.decorView).apply {
        // The app is always dark, so use light status/navigation bar icons.
        isAppearanceLightStatusBars = false
        isAppearanceLightNavigationBars = false
    }
}

internal fun MainActivity.applyInsets() {
    val tabs = findViewById<View>(R.id.tabs)
    ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root)) { _, insets ->
        val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
        tabs.setPadding(bars.left, bars.top, bars.right, 0)
        winTop = bars.top
        winBottom = bars.bottom
        applyConvoInsets()
        swipe.setProgressViewOffset(false, 0, dp(48))
        insets
    }
    listOf(R.id.home_scroll, R.id.find_scroll, R.id.park_scroll, R.id.trip_scroll, R.id.cost_scroll).forEach {
        findViewById<NestedScrollView>(it).clipToPadding = false
    }
}

internal fun MainActivity.dp(v: Int) = (v * resources.displayMetrics.density).toInt()
