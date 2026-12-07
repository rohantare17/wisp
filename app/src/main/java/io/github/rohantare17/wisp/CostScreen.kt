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


// =====================================================================
// COST
// =====================================================================

internal fun MainActivity.bindCost() {
    car = findViewById(R.id.car)
    customLayout = findViewById(R.id.custom_layout)
    customKwh = findViewById(R.id.custom_kwh)
    fromLabel = findViewById(R.id.from_label)
    toLabel = findViewById(R.id.to_label)
    sliderFrom = findViewById(R.id.slider_from)
    sliderTo = findViewById(R.id.slider_to)
    costSummary = findViewById(R.id.cost_summary)
    costResults = findViewById(R.id.cost_results)

    val names = Cars.names
    car.setAdapter(ArrayAdapter(this, android.R.layout.simple_list_item_1, names))
    val idx = Store.carIndex(this).coerceIn(0, names.size - 1)
    car.setText(names[idx], false)
    customLayout.visibility = if (idx >= Cars.list.size) View.VISIBLE else View.GONE
    car.setOnItemClickListener { _, _, position, _ ->
        Store.setCarIndex(this, position)
        Store.setCarSpecs(this, 0f, 0f)   // a different car: back to its own specs
        customLayout.visibility = if (position >= Cars.list.size) View.VISIBLE else View.GONE
        renderCost()
        renderTrip()
    }
    customKwh.setText(Store.customKwh(this))
    customKwh.addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        override fun afterTextChanged(s: Editable?) {
            Store.setCustomKwh(act, s?.toString().orEmpty())
            renderCost()
        }
    })

    sliderFrom.value = snap(Store.fromPct(this))
    sliderTo.value = snap(Store.toPct(this))
    val onSlide = Slider.OnChangeListener { _, _, _ ->
        Store.setPcts(this, sliderFrom.value, sliderTo.value)
        renderCost()
    }
    sliderFrom.addOnChangeListener(onSlide)
    sliderTo.addOnChangeListener(onSlide)
}

internal fun MainActivity.snap(v: Float): Float = (Math.round(v / 5f) * 5f).coerceIn(0f, 100f)

internal fun MainActivity.currentCar(): Car? {
    val i = Store.carIndex(this)
    val base = if (i < Cars.list.size) Cars.list[i] else {
        val kwh = (if (customKwhReady) customKwh.text?.toString() else Store.customKwh(this))
            ?.replace(',', '.')?.toDoubleOrNull() ?: Store.carKwh(this).toDouble()
        if (kwh <= 0) return null
        Car(Store.otherCarName(this).ifBlank { "Your car" }, kwh, 11.0, 100.0)
    }
    // Battery and AC speed as confirmed during onboarding.
    val kwh = Store.carKwh(this); val ac = Store.carAcKw(this)
    return base.copy(usableKwh = if (kwh > 0) kwh.toDouble() else base.usableKwh, acKw = if (ac > 0) ac.toDouble() else base.acKw)
}

internal fun MainActivity.renderCost() {
    if (!costResultsReady) return
    val from = sliderFrom.value
    val to = sliderTo.value
    fromLabel.text = "Battery now: ${from.toInt()}%"
    toLabel.text = "Charge to: ${to.toInt()}%"
    costResults.removeAllViews()

    val c = currentCar()
    if (c == null) { costSummary.text = "Enter your usable battery size."; return }
    if (to <= from) { costSummary.text = "Set \"Charge to\" above your current level."; return }

    val energy = c.usableKwh * (to - from) / 100.0 * 1.10
    costSummary.text = String.format(Locale.US, "%.1f kWh to buy (%.0f kWh battery)", energy, c.usableKwh)

    val cands = LinkedHashMap<String, Cand>()
    for (f in Store.favs(this)) {
        cands[f.id] = Cand(f.id, f.name, f.powerKw, f.fast, Tariffs.lookupIfLoaded(f.tariffIds, f.powerKw), Store.status(this, f.id))
    }
    for (f in filtered().take(10)) {
        if (!cands.containsKey(f.s.id)) {
            cands[f.s.id] = Cand(f.s.id, f.s.address, f.s.powerKw, f.s.fast, f.tariff,
                Status(f.s.available, f.s.total, System.currentTimeMillis(), f.s.sourceUpdated))
        }
    }

    val rows = cands.values.filter { it.tariff != null }.map { cand ->
        val t = cand.tariff!!
        val power = if (cand.powerKw > 0) cand.powerKw else 11.0
        val hours = if (cand.fast) energy / (min(power, c.dcKw) * 0.65) else energy / min(power, c.acKw)
        val cost = energy * t.perKwh + t.startFee + t.perHour * hours
        Triple(cand, cost, hours)
    }.sortedBy { it.second }

    if (rows.isEmpty()) {
        val p = TextView(this)
        p.text = if (Tariffs.hasData(this)) "Save favourites or search in Find to compare chargers here."
        else "Prices will appear once the price list has downloaded."
        p.setPadding(dp(4), dp(12), dp(4), 0)
        costResults.addView(p)
        return
    }

    rows.forEachIndexed { i, (cand, cost, hours) ->
        val row = inflateRow(costResults)
        fillRow(
            row,
            title = cand.name,
            badge = if (i == 0) "Cheapest" else null,
            subtitle = "${UiText.price(cand.tariff)} · ≈ ${UiText.duration(hours)}" +
                UiText.extras(cand.tariff).let { if (it.isBlank()) "" else " · $it" },
            price = UiText.money(cost),
            status = cand.status,
            actionIcon = null,
            actionDesc = null,
            onAction = null,
            onClick = null,
        )
    }
}

// =====================================================================
// Shared helpers
// =====================================================================

internal fun MainActivity.inflateRow(parent: LinearLayout): View =
    LayoutInflater.from(this).inflate(R.layout.item_station, parent, false).also { parent.addView(it) }

internal fun MainActivity.fillRow(
    row: View,
    title: String,
    badge: String?,
    subtitle: String,
    price: String,
    status: Status?,
    actionIcon: Int?,
    actionDesc: String?,
    onAction: (() -> Unit)?,
    onClick: (() -> Unit)?,
) {
    row.findViewById<TextView>(R.id.title).text = title
    val b = row.findViewById<TextView>(R.id.badge)
    b.visibility = if (badge == null) View.GONE else View.VISIBLE
    b.text = badge ?: ""
    row.findViewById<TextView>(R.id.subtitle).text = subtitle
    row.findViewById<TextView>(R.id.price).text = price

    val st = row.findViewById<TextView>(R.id.status)
    st.text = UiText.short(status)
    when {
        status == null || status.available < 0 -> { st.setBackgroundResource(R.drawable.pill_unknown); st.setTextColor(0xFFA9ABCC.toInt()) }
        status.available > 0 -> { st.setBackgroundResource(R.drawable.pill_free); st.setTextColor(0xFF0E1E14.toInt()) }
        else -> { st.setBackgroundResource(R.drawable.pill_busy); st.setTextColor(0xFFE3DAFF.toInt()) }
    }

    val a = row.findViewById<ImageButton>(R.id.action)
    if (actionIcon == null) {
        a.visibility = View.GONE
    } else {
        a.setImageResource(actionIcon)
        a.contentDescription = actionDesc
        a.setOnClickListener { haptic(it); onAction?.invoke() }
    }
    val card = row.findViewById<MaterialCardView>(R.id.card)
    if (onClick == null) card.isClickable = false else card.setOnClickListener { onClick() }
}
