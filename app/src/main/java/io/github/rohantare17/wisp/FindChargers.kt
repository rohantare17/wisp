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
// FIND
// =====================================================================

internal fun MainActivity.bindFind() {
    query = findViewById(R.id.query)
    radiusGroup = findViewById(R.id.radius_group)
    chipFree = findViewById(R.id.chip_free)
    chipFast = findViewById(R.id.chip_fast)
    findProgress = findViewById(R.id.find_progress)
    findStatus = findViewById(R.id.find_status)
    findResults = findViewById(R.id.find_results)
    watchCheapest = findViewById(R.id.watch_cheapest)

    query.setOnEditorActionListener { _, actionId, _ ->
        if (actionId == EditorInfo.IME_ACTION_SEARCH) { searchByName(); true } else false
    }
    findViewById<TextInputLayout>(R.id.query_layout).setEndIconOnClickListener { searchByName() }
    findViewById<TextInputLayout>(R.id.query_layout).setStartIconOnLongClickListener { toggleVoiceLang() }
    findViewById<TextInputLayout>(R.id.query_layout).setStartIconOnClickListener {
        listen("Where do you want to charge?") { text ->
            query.setText(text)
            searchByName()
        }
    }
    findViewById<MaterialButton>(R.id.near_me).setOnClickListener { nearMe() }
    radiusGroup.setOnCheckedStateChangeListener { _, _ ->
        searchCenter?.let { runSearch(it) }
    }
    chipFree.setOnCheckedChangeListener { _, _ -> renderFind() }
    chipFast.setOnCheckedChangeListener { _, _ -> renderFind() }
    watchCheapest.setOnClickListener { haptic(it); watchCheapest() }
}

internal fun MainActivity.radiusM(): Double = when (radiusGroup.checkedChipId) {
    R.id.r500 -> 500.0
    R.id.r2000 -> 2000.0
    else -> 1000.0
}

internal fun MainActivity.searchByName() {
    val q = query.text?.toString()?.trim().orEmpty()
    if (q.isEmpty()) {
        findStatus.text = "Type a city, street or postcode first."
        return
    }
    hideKeyboard()
    findProgress.visibility = View.VISIBLE
    findStatus.text = "Looking up \"$q\"…"
    io.execute {
        val places = try { Geo.search(q) } catch (e: Exception) { null }
        ui.post {
            when {
                places == null -> { findProgress.visibility = View.INVISIBLE; findStatus.text = "Couldn't search right now. Check your connection." }
                places.isEmpty() -> { findProgress.visibility = View.INVISIBLE; findStatus.text = "No place found for \"$q\"." }
                else -> runSearch(places[0])
            }
        }
    }
}

internal fun MainActivity.nearMe() {
    hideKeyboard()
    val fine = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    val coarse = checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    if (!fine && !coarse) {
        requestPermissions(
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
            REQ_LOCATION
        )
        return
    }
    findProgress.visibility = View.VISIBLE
    findStatus.text = "Getting your location…"
    getLocation { loc ->
        if (loc == null) {
            findProgress.visibility = View.INVISIBLE
            findStatus.text = "Couldn't get your location. Turn on location, or search by name."
        } else {
            runSearch(Place("you", loc.latitude, loc.longitude))
        }
    }
}

@SuppressLint("MissingPermission")
internal fun MainActivity.getLocation(cb: (Location?) -> Unit) {
    val lm = getSystemService(LocationManager::class.java)
    fun lastKnown(): Location? = lm.getProviders(true)
        .mapNotNull { p -> try { lm.getLastKnownLocation(p) } catch (_: Exception) { null } }
        .maxByOrNull { it.time }
    try {
        if (Build.VERSION.SDK_INT >= 30) {
            val provider = when {
                Build.VERSION.SDK_INT >= 31 && lm.isProviderEnabled(LocationManager.FUSED_PROVIDER) -> LocationManager.FUSED_PROVIDER
                lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
                else -> LocationManager.GPS_PROVIDER
            }
            lm.getCurrentLocation(provider, null, mainExecutor) { loc -> cb(loc ?: lastKnown()) }
        } else {
            cb(lastKnown())
        }
    } catch (e: Exception) {
        cb(lastKnown())
    }
}

internal fun MainActivity.runSearch(center: Place) {
    searchCenter = center
    val radius = radiusM()
    val app = applicationContext
    findProgress.visibility = View.VISIBLE
    findStatus.text = "Finding chargers near ${center.name}…"
    io.execute {
        if (!Tariffs.hasData(app) || Tariffs.isStale(app)) {
            ui.post { findStatus.text = "Downloading today's price list (once a day)…" }
            Tariffs.download(app)
        }
        val found = try {
            NdwApi.around(center.lat, center.lon, radius)
                .map { s -> Found(s, Geo.distanceM(center.lat, center.lon, s.lat, s.lon), Tariffs.lookup(app, s.tariffIds, s.powerKw)) }
                .filter { it.distanceM <= radius }
        } catch (e: Exception) {
            null
        }
        ui.post {
            findProgress.visibility = View.INVISIBLE
            if (found == null) {
                findStatus.text = "Couldn't load chargers. Check your connection and try again."
            } else {
                results = found
                renderFind()
                animateIn(findResults)
            }
        }
    }
}

/** Several charge points at the same address and operator are shown as one row. */
internal fun MainActivity.merged(list: List<Found>): List<Found> = list
    .groupBy { it.s.address.trim().lowercase() + "|" + it.s.operator + "|" + it.s.fast }
    .values.map { g ->
        if (g.size == 1) g[0] else {
            val first = g[0]
            val best = g.mapNotNull { it.tariff }.minByOrNull { it.effective(first.s.powerKw) }
            Found(
                first.s.copy(
                    available = g.sumOf { it.s.available },
                    total = g.sumOf { it.s.total },
                    powerKw = g.maxOf { it.s.powerKw },
                    tariffIds = g.flatMap { it.s.tariffIds }.distinct(),
                ),
                g.minOf { it.distanceM },
                best,
            )
        }
    }

internal fun MainActivity.filtered(): List<Found> = merged(results)
    .filter { chipFast.isChecked || !it.s.fast }
    .filter { !chipFree.isChecked || it.s.available > 0 }
    .sortedWith(compareBy<Found>({ it.tariff?.effective(it.s.powerKw) ?: Double.MAX_VALUE }, { it.distanceM }))

internal fun MainActivity.renderFind() {
    if (!findResultsReady) return
    findResults.removeAllViews()
    val center = searchCenter
    if (center == null) {
        watchCheapest.visibility = View.GONE
        return
    }
    val list = filtered()
    val hiddenFast = if (chipFast.isChecked) 0 else results.count { it.s.fast }
    findStatus.text = buildString {
        append("${list.size} chargers near ${center.name} · cheapest first · distances are straight-line")
        if (hiddenFast > 0) append(" · $hiddenFast fast chargers hidden")
        if (!Tariffs.hasData(act)) append("\nPrices unavailable right now.")
    }
    watchCheapest.visibility = if (list.isEmpty()) View.GONE else View.VISIBLE
    watchCheapest.text = "Watch the ${min(WATCH_COUNT, list.size)} cheapest · alert when one is free"

    list.take(60).forEachIndexed { i, f ->
        val row = inflateRow(findResults)
        val fav = Store.isFav(this, f.s.id)
        fillRow(
            row,
            title = f.s.address,
            badge = if (i == 0 && f.tariff != null) "Cheapest" else null,
            subtitle = listOf(
                f.s.operator,
                UiText.power(f.s.powerKw) + if (f.s.fast) " fast" else "",
                Geo.away(f.distanceM),
                chargeTimeText(f.s.powerKw, f.s.fast) ?: "",
                UiText.extras(f.tariff)
            ).filter { it.isNotBlank() }.joinToString(" · "),
            price = UiText.priceShort(f.tariff),
            status = Status(f.s.available, f.s.total, System.currentTimeMillis(), f.s.sourceUpdated),
            actionIcon = if (fav) R.drawable.ic_star_filled else R.drawable.ic_star,
            actionDesc = "Save as favourite",
            onAction = { toggleFav(f.s) },
            onClick = { resultDialog(f) },
        )
    }
}

internal fun MainActivity.toggleFav(s: Station) {
    if (Store.isFav(this, s.id)) {
        Store.removeFav(this, s.id)
        toast("Removed from favourites")
    } else {
        Store.addFav(this, Fav.of(s))
        Store.putStation(this, s)
        toast("Saved to favourites")
    }
    Updater.pushUi(this)
    renderFind()
    renderHome()
}

internal fun MainActivity.resultDialog(f: Found) {
    val fav = Store.isFav(this, f.s.id)
    val items = arrayOf(
        "🧭  Navigate",
        "🔔  Watch this charger · alert when free",
        if (fav) "🗑️  Remove from favourites" else "⭐  Save to favourites",
        "🔌  I'm charging here now",
        "💶  " + priceLine(f.s.id, f.s.operator, f.tariff)
    )
    MaterialAlertDialogBuilder(this)
        .setTitle(f.s.address)
        .setItems(items) { _, which ->
            when (which) {
                0 -> navigate(f.s.lat, f.s.lon, f.s.address)
                1 -> startWatching(listOf(f.s), f.s.address)
                2 -> toggleFav(f.s)
                3 -> { startSessionDialog(f.s.address, f.s.lat, f.s.lon, f.s.powerKw, f.s.fast, f.tariff); nav.selectedItemId = R.id.nav_home }
                4 -> myPriceDialog(f.s.id, f.s.operator, f.tariff)
            }
        }
        .show()
}

internal fun MainActivity.watchCheapest() {
    val list = filtered()
    val withPrice = list.filter { it.tariff != null }
    val top = (if (withPrice.isNotEmpty()) withPrice else list).take(WATCH_COUNT).map { it.s }
    if (top.isEmpty()) return
    startWatching(top, "${top.size} cheapest near ${searchCenter?.name ?: "here"}")
}

internal fun MainActivity.startWatching(stations: List<Station>, label: String) {
    stations.forEach { Store.putStation(this, it) }
    Store.setWatch(this, stations.map { WatchItem.of(it) }, label)
    try {
        MonitorService.start(this)
        toast("Monitoring started. You'll get an alert when one is free.")
        goHome()
    } catch (e: Exception) {
        Store.setWatch(this, emptyList(), null)
        toast("Couldn't start monitoring: ${e.message}")
    }
}
