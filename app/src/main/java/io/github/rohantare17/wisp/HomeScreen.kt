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


internal fun MainActivity.showChargers() = setGoMode("chargers")

/** Switch Parking ⇄ Chargers for the same destination (searched once, used by both lists). */
internal fun MainActivity.setGoMode(mode: String) {
    goMode = mode
    goSyncing = true
    goToggles.forEach { g -> g.check(g.getChildAt(if (mode == "park") 0 else 1).id) }
    goSyncing = false
    val pc = parkCenter; val sc = searchCenter
    if (mode == "chargers" && pc != null && (sc == null || Geo.distanceM(pc.lat, pc.lon, sc.lat, sc.lon) > 50)) runSearch(pc)
    if (mode == "park" && sc != null && (pc == null || Geo.distanceM(pc.lat, pc.lon, sc.lat, sc.lon) > 50)) runPark(sc)
    if (nav.selectedItemId != R.id.nav_park) nav.selectedItemId = R.id.nav_park else showTab(R.id.nav_park)
}

internal fun MainActivity.addGoToggle(scrollId: Int) {
    val content = (findViewById<android.view.ViewGroup>(scrollId).getChildAt(0) as? LinearLayout) ?: return
    val g = com.google.android.material.button.MaterialButtonToggleGroup(this).apply { isSingleSelection = true; isSelectionRequired = true }
    listOf("park" to "🅿️  Parking", "chargers" to "⚡  Chargers").forEach { (m, label) ->
        g.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            id = View.generateViewId(); text = label; isAllCaps = false; tag = m
            setTextColor(pal.text)
        }, LinearLayout.LayoutParams(0, dp(48), 1f))
    }
    g.check(g.getChildAt(if (goMode == "park") 0 else 1).id)
    g.addOnButtonCheckedListener { grp, checkedId, isChecked ->
        if (isChecked && !goSyncing) setGoMode(grp.findViewById<View>(checkedId).tag as String)
    }
    goToggles.add(g)
    content.addView(g, 0, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).also { it.bottomMargin = dp(12) })
}

internal fun MainActivity.goHome() {
    nav.selectedItemId = R.id.nav_home
}

// =====================================================================
// HOME
// =====================================================================

/** A warm, always positive hello: "Good evening, Rohan 👋". */
internal fun MainActivity.greeting(): String {
    val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
    val first = Store.userName(this).trim().substringBefore(" ")
    val hello = when (hour) { in 5..11 -> "Good morning"; in 12..17 -> "Good afternoon"; else -> "Good evening" }
    val wave = when (hour) { in 5..11 -> "☀️"; in 12..17 -> "👋"; else -> "✨" }
    return if (first.isBlank()) "$hello $wave" else "$hello, $first $wave"
}

/** Home header: the greeting, and the app's promise underneath: "Arrive smart!" */
internal fun MainActivity.brandHeader() {
    val root = findViewById<ViewGroup>(R.id.swipe)
    fun find(g: ViewGroup): TextView? {
        for (k in 0 until g.childCount) {
            val v = g.getChildAt(k)
            if (v is TextView && v.text.toString().startsWith("My chargers")) return v
            if (v is ViewGroup) find(v)?.let { return it }
        }
        return null
    }
    val title = find(root) ?: return
    homeTitle = title
    title.text = greeting()
    val parent = title.parent as? ViewGroup ?: return
    val tag = TextView(this).apply {
        text = "Arrive smart!"
        textSize = 18f
        setTextColor(NEON)
        setTypeface(typeface, android.graphics.Typeface.BOLD)
    }
    parent.addView(tag, parent.indexOfChild(title) + 1)
    // Cards refresh themselves (and pull down to refresh): no button or timestamp in the way.
    refreshBtn.visibility = View.GONE
    refreshed.visibility = View.GONE
}

internal fun MainActivity.bindHome() {
    swipe = findViewById(R.id.swipe)
    refreshBtn = findViewById(R.id.refresh)
    refreshed = findViewById(R.id.refreshed)
    errorText = findViewById(R.id.error)
    progress = findViewById(R.id.progress)
    sessionCard = findViewById(R.id.session_card)
    sessionTitle = findViewById(R.id.session_title)
    sessionPct = findViewById(R.id.session_pct)
    sessionProgress = findViewById(R.id.session_progress)
    chargingView = ChargingView(this, pal).also { cv ->
        val parent = sessionProgress.parent as ViewGroup
        parent.addView(cv, parent.indexOfChild(sessionProgress), ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        sessionProgress.visibility = View.GONE
    }
    sessionSub = findViewById(R.id.session_sub)
    sessionStart = findViewById(R.id.session_start)
    sessionStart.setOnClickListener { haptic(it); pickChargerForSession() }
    findViewById<View>(R.id.session_stop).setOnClickListener { haptic(it); stopSession() }
    findViewById<View>(R.id.session_nav).setOnClickListener {
        ChargeSession.get(this)?.let { s -> navigate(s.lat, s.lon, s.name) }
    }
    treeEmoji = findViewById(R.id.tree_emoji)
    treeTitle = findViewById(R.id.tree_title)
    treeSub = findViewById(R.id.tree_sub)
    treeProgress = findViewById(R.id.tree_progress)
    treeBadges = findViewById(R.id.tree_badges)
    findViewById<View>(R.id.tree_card).setOnClickListener { treeInfo() }
    findViewById<View>(R.id.log_charge).setOnClickListener { haptic(it); pickChargerToLog() }
    buildNowGrid()
    findViewById<MaterialButton>(R.id.voice_button).setOnClickListener { toggleVoiceModel() }
    renderVoiceInfo()
    if (Whisper.hasModel(this)) { val app = applicationContext; Thread { Whisper.warm(app) }.start() }
    findViewById<View>(R.id.fab).setOnClickListener { haptic(it); showChargers() }
    watchCard = findViewById(R.id.watch_card)
    watchText = findViewById(R.id.watch_text)
    favList = findViewById(R.id.fav_list)
    favEmpty = findViewById(R.id.fav_empty)
    always = findViewById(R.id.always)
    priceInfo = findViewById(R.id.price_info)

    swipe.setOnRefreshListener { refreshHome() }
    refreshBtn.setOnClickListener { refreshHome() }
    brandHeader()
    findViewById<MaterialButton>(R.id.watch_stop).setOnClickListener {
        MonitorService.stop(this)
        renderHome()
    }
    always.setOnClickListener { Store.setAlwaysNotify(this, always.isChecked) }

    findViewById<MaterialButton>(R.id.update_prices).setOnClickListener {
        priceInfo.text = "Downloading price list…"
        val app = applicationContext
        io.execute {
            val ok = Tariffs.download(app)
            ui.post {
                if (!ok) toast("Couldn't update prices: ${Tariffs.lastError}")
                renderHome()
                renderFind()
            }
        }
    }

    val addTile = findViewById<MaterialButton>(R.id.add_tile)
    addTile.setOnClickListener {
        if (Build.VERSION.SDK_INT >= 33) {
            getSystemService(StatusBarManager::class.java).requestAddTileService(
                ComponentName(this, ChargerTileService::class.java),
                getString(R.string.charger_name),
                Icon.createWithResource(this, R.drawable.ic_ev),
                mainExecutor
            ) { }
        } else {
            toast("Pull down Quick Settings → edit (pencil) → drag in the charger tile")
        }
    }
    findViewById<MaterialButton>(R.id.add_widget).setOnClickListener {
        val awm = getSystemService(AppWidgetManager::class.java)
        if (awm.isRequestPinAppWidgetSupported) {
            awm.requestPinAppWidget(ComponentName(this, ChargerWidget::class.java), null, null)
        } else {
            toast("Long-press your home screen → Widgets → Wisp")
        }
    }
}

internal fun MainActivity.refreshHome() {
    loadNow(force = swipe.isRefreshing)
    if (refreshing) return
    refreshing = true
    progress.visibility = View.VISIBLE
    val app = applicationContext
    io.execute {
        Updater.refreshTracked(app)
        ui.post {
            refreshing = false
            swipe.isRefreshing = false
            progress.visibility = View.INVISIBLE
            renderHome()
        }
    }
}

internal fun MainActivity.renderHome() {
    if (!favListReady) return
    renderNowStatic()
    renderConvoStatus()
    val main = Store.mainFav(this)
    val s = main?.let { Store.status(this, it.id) }
    val t = main?.let { Tariffs.lookupIfLoaded(it.tariffIds, it.powerKw) }

    renderTree()
    renderSession()

    // Monitoring banner
    val watch = Store.watch(this)
    watchCard.visibility = if (watch.isEmpty()) View.GONE else View.VISIBLE
    if (watch.isNotEmpty()) {
        val what = Store.watchLabel(this) ?: if (watch.size == 1) watch[0].name else "${watch.size} chargers"
        val free = watch.count { (Store.status(this, it.id)?.available ?: 0) > 0 }
        watchText.text = "Monitoring: $what\n$free free now · since ${UiText.time(Store.watchSince(this))} · checks every minute"
    }

    // Favourites as bright tiles, two per row, main charger first.
    val animateFavs = favList.childCount == 0
    favList.removeAllViews()
    val favs = Store.favs(this).sortedBy { if (it.id == Store.mainId(this)) 0 else 1 }
    favEmpty.visibility = if (favs.isEmpty()) View.VISIBLE else View.GONE
    val mainId = Store.mainId(this)
    favs.chunked(2).forEach { pair ->
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        lp.topMargin = dp(10)
        row.layoutParams = lp
        pair.forEachIndexed { i, f -> row.addView(makeTile(f, f.id == mainId, i == 0)) }
        if (pair.size == 1) {
            val filler = View(this)
            filler.layoutParams = LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = dp(5) }
            row.addView(filler)
        }
        favList.addView(row)
    }

    if (animateFavs) animateIn(favList)

    always.isChecked = Store.alwaysNotify(this)
    priceInfo.text = if (!Tariffs.hasData(this)) {
        "Not downloaded yet"
    } else {
        "${Tariffs.count()} prices · updated ${UiText.ago(Tariffs.updatedAt(this))}"
    }
    renderTimes()
}

internal fun MainActivity.renderTimes() {
    if (!refreshedReady) return
    val last = Store.lastRefresh(this)
    refreshed.text = if (last == 0L) "Last refreshed: never" else
        "Last refreshed ${UiText.time(last)} · ${UiText.ago(last)}"
    val err = Store.error(this)
    errorText.visibility = if (err != null) View.VISIBLE else View.GONE
    if (err != null) errorText.text = "Last attempt failed: $err"
    if (heroPagerReady) heroAdapter.refreshTimes()
    if (sessionCardReady) renderSession()
}

internal fun MainActivity.toggleWatch(f: Fav) {
    val w = Store.watch(this).toMutableList()
    if (w.any { it.id == f.id }) {
        w.removeAll { it.id == f.id }
        if (w.isEmpty()) MonitorService.stop(this) else Store.setWatch(this, w, null)
    } else {
        w.add(WatchItem.of(f))
        Store.setWatch(this, w, null)
        try {
            MonitorService.start(this)
            toast("You'll get an alert when ${f.name} is free")
        } catch (e: Exception) {
            toast("Couldn't start monitoring: ${e.message}")
        }
    }
    renderHome()
}

internal fun MainActivity.favDialog(f: Fav) {
    val watched = Store.isWatched(this, f.id)
    val items = arrayOf(
        "🔌  I'm charging here now",
        "⚡  Log a finished charge",
        if (watched) "🔕  Stop alert" else "🔔  Alert me when free",
        "🧭  Navigate",
        "🏠  Set as main (tile and widget)",
        "✏️  Rename",
        "🗑️  Remove from favourites",
        "💶  " + priceLine(f.id, f.operator, Tariffs.lookupIfLoaded(f.tariffIds, f.powerKw))
    )
    MaterialAlertDialogBuilder(this)
        .setTitle(f.name)
        .setItems(items) { _, which ->
            when (which) {
                0 -> startSessionDialog(f.name, f.lat, f.lon, f.powerKw, f.fast, Tariffs.lookupIfLoaded(f.tariffIds, f.powerKw))
                1 -> logChargeDialog(f)
                2 -> toggleWatch(f)
                3 -> navigate(f.lat, f.lon, f.name)
                4 -> { Store.setMain(this, f.id); Updater.pushUi(this); renderHome() }
                5 -> renameDialog(f)
                7 -> myPriceDialog(f.id, f.operator, Tariffs.lookupIfLoaded(f.tariffIds, f.powerKw))
                6 -> {
                    if (Store.isWatched(this, f.id)) toggleWatch(f)
                    Store.removeFav(this, f.id)
                    Updater.pushUi(this)
                    renderHome()
                }
            }
        }
        .show()
}

/** One line about where a price comes from, so a base tariff is never mistaken for what you pay. */
internal fun MainActivity.priceLine(stationId: String, operator: String, t: Tariff?): String = when {
    t == null -> "$operator · price not published · tap to enter what you pay"
    t.yours -> "$operator · your price ${UiText.money(t.perKwh)}/kWh" + (if (t.startFee > 0) " + ${UiText.money(t.startFee)}/session" else "") + " · tap to change"
    t.card != null -> "$operator · ${UiText.money(t.perKwh)}/kWh" + (if (t.startFee > 0) " + ${UiText.money(t.startFee)}/session" else "") + " with your ${t.card} card · tap if different"
    t.estimate -> "$operator only publishes a base tariff (not what drivers pay). ≈${UiText.money(t.perKwh)}/kWh + ${UiText.money(t.startFee)} start is a typical card price · set your card in ⚙️ Settings or tap to enter what you pay"
    t.base -> "$operator · ${UiText.money(t.perKwh)}/kWh is only the operator's base tariff · tap to enter what you pay"
    else -> "$operator · ${UiText.money(t.perKwh)}/kWh" + (if (t.startFee > 0) " + ${UiText.money(t.startFee)}/session" else "") + " published · tap if you pay a different price"
}

/** "I pay €0.53/kWh + €0.35 per session at Eneco": applies to every charger of that operator. */
internal fun MainActivity.myPriceDialog(stationId: String, operator: String, current: Tariff?) {
    val party = Tariffs.partyOf(stationId)
    if (party == null) { toast("Can't tell which operator this charger belongs to."); return }
    val box = LinearLayout(this)
    box.orientation = LinearLayout.VERTICAL
    box.setPadding(dp(24), dp(8), dp(24), 0)
    fun field(hint: String, v: Double?): EditText = EditText(this).apply {
        this.hint = hint
        inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
        if (v != null && v > 0) setText(String.format(Locale.US, "%.4f", v).trimEnd('0').trimEnd('.'))
    }
    val own = Tariffs.overrides[party]
    val kwh = field("Price per kWh, e.g. 0.5267", own?.perKwh)
    val fee = field("Per session (optional), e.g. 0.35", own?.startFee)
    box.addView(TextView(this).apply {
        text = "What you pay at $operator with your card or app (incl. VAT). Used for all $operator chargers."
        setPadding(0, 0, 0, dp(8))
    })
    box.addView(kwh); box.addView(fee)
    MaterialAlertDialogBuilder(this)
        .setTitle("Your price at $operator")
        .setView(box)
        .setPositiveButton("Save") { _, _ ->
            val p = kwh.text.toString().replace(',', '.').toDoubleOrNull()
            if (p == null || p <= 0 || p > 3) { toast("Enter a price per kWh, like 0.53"); return@setPositiveButton }
            val f0 = fee.text.toString().replace(',', '.').toDoubleOrNull() ?: 0.0
            Store.setPriceOverride(this, party, Tariff(p, f0, 0.0, yours = true))
            toast("Saved: ${UiText.money(p)}/kWh at $operator")
            renderHome(); renderFind(); renderCost()
        }
        .setNeutralButton(if (own != null) "Use published price" else "Cancel") { _, _ ->
            if (own != null) { Store.setPriceOverride(this, party, null); renderHome(); renderFind(); renderCost() }
        }
        .setNegativeButton(if (own != null) "Cancel" else null, null)
        .show()
}

internal fun MainActivity.renameDialog(f: Fav) {
    val input = EditText(this)
    input.setText(f.name)
    input.setSelection(input.text.length)
    val box = FrameLayout(this)
    box.setPadding(dp(24), dp(8), dp(24), 0)
    box.addView(input)
    MaterialAlertDialogBuilder(this)
        .setTitle("Name this charger")
        .setView(box)
        .setPositiveButton("Save") { _, _ ->
            val name = input.text.toString().trim()
            if (name.isNotEmpty()) {
                Store.renameFav(this, f.id, name)
                Updater.pushUi(this)
                renderHome()
            }
        }
        .setNegativeButton("Cancel", null)
        .show()
}

internal fun MainActivity.buildNowGrid() {
    val grid = findViewById<LinearLayout>(R.id.now_grid)
    grid.removeAllViews()
    nowCards.clear()
    val specs = listOf(
        Triple("charger", "⚡ Cheapest charger", "#2CF58C"),
        Triple("parking", "🅿️ Parking · 2 h", "#00D2FF"),
        Triple("range", "🛣️ Range today", "#FFC24B"),
        Triple("charge", "⏱ Charge time", "#B79BFF"),
    )
    specs.chunked(2).forEach { pair ->
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            .also { it.bottomMargin = dp(10) }
        pair.forEachIndexed { idx, (key, label, accent) ->
            val card = MaterialCardView(this)
            val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
            if (idx == 0) lp.marginEnd = dp(5) else lp.marginStart = dp(5)
            card.layoutParams = lp
            card.radius = dp(24).toFloat()
            card.cardElevation = 0f
            card.strokeWidth = 0
            card.setCardBackgroundColor(Color.parseColor("#2C2E50"))
            card.minimumHeight = dp(132)
            val box = LinearLayout(this)
            box.orientation = LinearLayout.VERTICAL
            box.setPadding(dp(16), dp(14), dp(16), dp(14))
            val l = TextView(this)
            l.text = label
            l.textSize = 13f
            l.typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            l.setTextColor(Color.parseColor(accent))
            val v = TextView(this)
            v.text = "…"
            v.textSize = 24f
            v.typeface = android.graphics.Typeface.create("sans-serif-black", android.graphics.Typeface.NORMAL)
            v.setTextColor(Color.WHITE)
            v.maxLines = 1
            v.ellipsize = android.text.TextUtils.TruncateAt.END
            v.setPadding(0, dp(8), 0, dp(2))
            val sub = TextView(this)
            sub.textSize = 13f
            sub.setTextColor(Color.parseColor("#A9ABCC"))
            sub.maxLines = 3
            sub.ellipsize = android.text.TextUtils.TruncateAt.END
            sub.text = "Loading…"
            box.addView(l); box.addView(v); box.addView(sub)
            card.addView(box)
            card.setOnClickListener { haptic(it, light = true); openNow(key) }
            nowCards[key] = NowCard(v, sub)
            row.addView(card)
        }
        grid.addView(row)
    }
}

internal fun MainActivity.hasLocationPermission() =
    checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

internal fun MainActivity.openNow(key: String) {
    when (key) {
        "charger" -> { showChargers(); nearMe() }
        "parking" -> {
            parkHours.check(R.id.h2)
            setGoMode("park")
            val main = Store.mainFav(this)
            if (hasLocationPermission() || main == null) parkHere()
            else runPark(Place(main.name, main.lat, main.lon))
        }
        "range" -> nav.selectedItemId = R.id.nav_trip
        "charge" -> nav.selectedItemId = R.id.nav_cost
    }
}

internal fun MainActivity.setNow(key: String, value: String, sub: String) {
    nowCards[key]?.let { it.value.text = value; it.sub.text = sub }
}

/** Range and charge time: calculated on the phone, instantly. */
internal fun MainActivity.renderNowStatic() {
    if (nowCards.isEmpty() || !sliderFromReady) return
    val car = currentCar() ?: Cars.list[0]
    val from = sliderFrom.value.toDouble()
    val to = sliderTo.value.toDouble()
    val temp = nowTempC
    val per100 = RangeModel.estimate(car, Route(100.0, 100.0 / 75.0), false, temp ?: 15.0, 1.0).pctUsed
    val km = ((from - 10.0).coerceAtLeast(0.0) / per100 * 100.0)
    setNow("range", String.format(Locale.US, "~%.0f km", km),
        String.format(Locale.US, "%s at %.0f%%%s · keeps 10%% spare", car.name, from,
            temp?.let { String.format(Locale.US, " · %.0f°C", it) } ?: ""))
    val main = Store.mainFav(this)
    if (main == null) {
        setNow("charge", "–", "Save a favourite charger to see charging time")
    } else if (to <= from) {
        setNow("charge", "Done", String.format(Locale.US, "Already at %.0f%%. Change the target in Cost.", from))
    } else {
        val h = ChargeSession.estimateHours(car, main.powerKw, main.fast, from, to)
        val t = Tariffs.lookupIfLoaded(main.tariffIds, main.powerKw)
        val kwh = (to - from) / 100.0 * car.usableKwh / 0.9
        setNow("charge", UiText.duration(h),
            String.format(Locale.US, "%.0f → %.0f%% at %s%s", from, to, main.name,
                t?.let { " · ~" + UiText.money(kwh * it.perKwh + it.startFee) } ?: ""))
    }
}

/** Cheapest free charger and cheapest garage: fetched in the background, at most every 5 minutes. */
internal fun MainActivity.loadNow(force: Boolean) {
    if (nowCards.isEmpty() || nowLoading) return
    if (!force && System.currentTimeMillis() - nowLoadedAt < 5 * 60_000L) return
    nowLoading = true
    val main = Store.mainFav(this)
    val fallback = if (main != null) Place(main.name, main.lat, main.lon) else Place("Utrecht", 52.0907, 5.1214)
    if (hasLocationPermission()) getLocation { loc ->
        fetchNow(if (loc != null) Place("you", loc.latitude, loc.longitude) else fallback)
    } else fetchNow(fallback)
}

internal fun MainActivity.fetchNow(at: Place) {
    val near = if (at.name == "you") "near you" else "near ${at.name}"
    nowSubLabel(near)
    val app = applicationContext
    net.execute {
        val garageJob = net.submit<List<NlParking.Garage>> {
            if (inNl(at)) try { NlParking.near(app, at.lat, at.lon, 1000.0, parkHourOptions) } catch (e: Exception) { emptyList() }
            else emptyList()
        }
        val temp = Weather.currentTempC(at.lat, at.lon)
        val chargers = try {
            NdwApi.around(at.lat, at.lon, 1000.0)
                .filter { !it.fast && it.available > 0 }
                .map { st -> Found(st, Geo.distanceM(at.lat, at.lon, st.lat, st.lon), Tariffs.lookup(app, st.tariffIds, st.powerKw)) }
                .filter { it.distanceM <= 1000 }
        } catch (e: Exception) { null }
        val garages = try { garageJob.get() } catch (e: Exception) { emptyList() }
        ui.post {
            nowLoading = false
            nowLoadedAt = System.currentTimeMillis()
            if (temp != null) nowTempC = temp
            renderNowStatic()
            when {
                chargers == null -> setNow("charger", "Offline", "Couldn't reach charger data. Pull down to retry.")
                chargers.isEmpty() -> setNow("charger", "All busy", "No free regular charger within 1 km $near")
                else -> {
                    val best = chargers.minWith(compareBy<Found>({ it.tariff?.effective(it.s.powerKw) ?: Double.MAX_VALUE }, { it.distanceM }))
                    setNow("charger", UiText.priceShort(best.tariff) + "/kWh",
                        "${best.s.address} · ${Geo.format(best.distanceM)} · ${best.s.available} free")
                }
            }
            val g = garages.filter { it.costFor[2.0] != null && it.full != true && it.open != false }
                .minWithOrNull(compareBy<NlParking.Garage>({ it.costFor[2.0] ?: Double.MAX_VALUE }, { it.distanceM }))
            if (g == null) setNow("parking", "Search", "No official garage prices within 1 km $near. Tap to see all options.")
            else {
                val c = g.costFor[2.0] ?: 0.0
                setNow("parking", if (c == 0.0) "Free" else UiText.money(c),
                    g.name.replace(Regex("""\s*\(.*?\)\s*$"""), "") + " · " + Geo.format(g.distanceM) +
                        (g.vacant?.let { " · 🟢 $it free" } ?: ""))
            }
        }
    }
}

internal fun MainActivity.nowSubLabel(near: String) {
    findViewById<TextView>(R.id.now_sub)?.text = "Live $near · tap a card for details"
}

// ---------- charging time and live session ----------

/** "⏱ 4 h 10 min to 80%" using the car and battery levels from the Cost tab. */
internal fun MainActivity.chargeTimeText(powerKw: Double, fast: Boolean, short: Boolean = false): String? {
    if (!sliderFromReady) return null
    val car = currentCar() ?: return null
    val from = sliderFrom.value.toDouble()
    val to = sliderTo.value.toDouble()
    if (to <= from) return null
    val h = ChargeSession.estimateHours(car, powerKw, fast, from, to)
    return if (short) "⏱ ${UiText.duration(h)}" else "⏱ ${UiText.duration(h)} to ${to.toInt()}%"
}

internal fun MainActivity.renderSession() {
    val s = ChargeSession.get(this)
    sessionCard.visibility = if (s == null) View.GONE else View.VISIBLE
    sessionStart.visibility = if (s == null) View.VISIBLE else View.GONE
    if (s == null) return
    val now = System.currentTimeMillis()
    val pct = s.pctAt(now)
    val done = now >= s.eta
    sessionTitle.text = "⚡ Charging at ${s.name}"
    sessionPct.text = String.format(Locale.US, "%.0f%%", pct)
    sessionProgress.setProgressCompat(pct.toInt().coerceIn(0, 100), true)
    chargingView?.pct = pct.toFloat()
    chargingView?.running = !done
    sessionSub.text = if (done) {
        String.format(Locale.US, "✅ Should be at %.0f%% now · +%.1f kWh · ~%s · move your car to avoid idle fees",
            s.targetPct, s.kwhAt(now), UiText.money(s.costAt(now)))
    } else {
        String.format(Locale.US, "Target %.0f%% · done ≈ %s (in %s)\n+%.1f kWh so far · ~%s so far",
            s.targetPct, UiText.time(s.eta), UiText.duration((s.eta - now) / 3_600_000.0), s.kwhAt(now), UiText.money(s.costAt(now)))
    }
    if (!done && now - lastOngoingUpdate > 60_000) {
        lastOngoingUpdate = now
        ChargeSession.showOngoing(this, s)
    }
}

/** From Home: pick which charger you're at. */
internal fun MainActivity.pickChargerForSession() {
    val favs = Store.favs(this).sortedBy { if (it.id == Store.mainId(this)) 0 else 1 }
    val labels = (favs.map { "🔌  ${it.name}" } + "📍  Another charger (11 kW)").toTypedArray()
    MaterialAlertDialogBuilder(this)
        .setTitle("Where are you charging?")
        .setItems(labels) { _, which ->
            if (which < favs.size) {
                val f = favs[which]
                startSessionDialog(f.name, f.lat, f.lon, f.powerKw, f.fast, Tariffs.lookupIfLoaded(f.tariffIds, f.powerKw))
            } else startSessionDialog("another charger", 0.0, 0.0, 11.0, false, null)
        }
        .show()
}

/** Ask current and target battery %, show the estimate live, then start. */
internal fun MainActivity.startSessionDialog(name: String, lat: Double, lon: Double, powerKw: Double, fast: Boolean, t: Tariff?) {
    val car = currentCar() ?: Cars.list[0]
    val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(8), dp(24), 0) }
    val nowLabel = TextView(this)
    val nowSlider = Slider(this).apply { valueFrom = 0f; valueTo = 95f; stepSize = 5f; value = snap(sliderFrom.value).coerceAtMost(95f) }
    val toLabel = TextView(this)
    val toSlider = Slider(this).apply { valueFrom = 5f; valueTo = 100f; stepSize = 5f; value = snap(sliderTo.value).coerceAtLeast(5f) }
    val est = TextView(this).apply { textSize = 16f; setPadding(0, dp(8), 0, 0) }
    fun update() {
        nowLabel.text = "Battery now: ${nowSlider.value.toInt()}%"
        toLabel.text = "Charge to: ${toSlider.value.toInt()}%"
        val from = nowSlider.value.toDouble(); val to = toSlider.value.toDouble()
        est.text = if (to <= from) "Set \"Charge to\" above your current level." else {
            val h = ChargeSession.estimateHours(car, powerKw, fast, from, to)
            val kwh = (to - from) / 100.0 * car.usableKwh / 0.9
            val cost = t?.let { kwh * it.perKwh + it.startFee + it.perHour * h }
            "⏱ ${UiText.duration(h)} · done ≈ ${UiText.time(System.currentTimeMillis() + (h * 3_600_000).toLong())}" +
                (cost?.let { "\n💶 about ${UiText.money(it)}" } ?: "") +
                "\n${car.name} at ${UiText.power(if (fast) min(powerKw, car.dcKw) else min(powerKw, car.acKw))}"
        }
    }
    nowSlider.addOnChangeListener { _, _, _ -> update() }
    toSlider.addOnChangeListener { _, _, _ -> update() }
    listOf(nowLabel, nowSlider, toLabel, toSlider, est).forEach { box.addView(it) }
    update()
    MaterialAlertDialogBuilder(this)
        .setTitle("🔌 Charging at $name")
        .setView(box)
        .setPositiveButton("Start") { _, _ ->
            if (toSlider.value <= nowSlider.value) return@setPositiveButton
            val s = ChargeSession.Session(
                name, lat, lon, if (powerKw > 0) powerKw else 11.0, fast,
                t?.perKwh ?: 0.0, t?.startFee ?: 0.0, t?.perHour ?: 0.0,
                System.currentTimeMillis(), nowSlider.value.toDouble(), toSlider.value.toDouble(),
                car.usableKwh, car.acKw, car.dcKw, car.whPerKm
            )
            ChargeSession.start(this, s)
            lastOngoingUpdate = System.currentTimeMillis()
            haptic(sessionStart)
            toast("Charging session started. You'll get a notification when it should be done.")
            renderHome()
        }
        .setNegativeButton("Cancel", null)
        .show()
}

internal fun MainActivity.stopSession() {
    val s = ChargeSession.stop(this) ?: return
    val now = System.currentTimeMillis()
    val kwh = s.kwhAt(now)
    if (kwh >= 0.5) {
        val car = Car("session", s.usableKwh, s.acKw, s.dcKw, s.whPerKm)
        val (km, co2) = Impact.forCharge(kwh, car)
        Store.addCharge(this, Store.Charge(now, kwh, km, co2, s.costAt(now), s.name, s.perKwh))
        toast(String.format(Locale.US, "Logged %.1f kWh · +%.1f kg CO₂ saved 🌱", kwh, co2))
    } else toast("Session stopped")
    renderHome()
}

// ---------- tiles, tree and charge log ----------

internal fun MainActivity.makeTile(f: Fav, isMain: Boolean, first: Boolean): View {
    val v = LayoutInflater.from(this).inflate(R.layout.item_tile, null, false)
    val lp = LinearLayout.LayoutParams(0, dp(136), 1f)
    if (first) lp.marginEnd = dp(5) else lp.marginStart = dp(5)
    v.layoutParams = lp
    val s = Store.status(this, f.id)
    val t = Tariffs.lookupIfLoaded(f.tariffIds, f.powerKw)
    val card = v as MaterialCardView
    card.setCardBackgroundColor(UiText.heroColor(s))
    val ink = UiText.heroText(s)
    val big = v.findViewById<TextView>(R.id.tile_big)
    val name = v.findViewById<TextView>(R.id.tile_name)
    val price = v.findViewById<TextView>(R.id.tile_price)
    v.findViewById<TextView>(R.id.tile_emoji).text = if (isMain) "🏠" else "🔌"
    v.findViewById<TextView>(R.id.tile_bell).visibility = if (Store.isWatched(this, f.id)) View.VISIBLE else View.GONE
    big.text = when {
        s == null || s.available < 0 -> "No data"
        s.available > 0 -> "${s.available} free"
        else -> "In use"
    }
    name.text = f.name
    price.text = listOfNotNull(t?.let { UiText.price(it) }, chargeTimeText(f.powerKw, f.fast, short = true)).joinToString(" · ")
    listOf(big, name, price).forEach { it.setTextColor(ink) }
    price.alpha = 0.8f
    card.setOnClickListener { favDialog(f) }
    card.setOnLongClickListener { haptic(it); toggleWatch(f); true }
    return v
}

internal fun MainActivity.renderTree() {
    val charges = Store.charges(this)
    val kg = charges.sumOf { it.co2Kg }
    val level = Impact.level(kg)
    treeEmoji.text = Impact.treeEmoji(level)
    treeTitle.text = "Your tree · level $level"
    val streak = Impact.streakWeeks(charges)
    treeSub.text = if (charges.isEmpty()) {
        "Charged your car? Tap Log a charge to grow your tree."
    } else {
        String.format(Locale.US, "%.0f kg CO₂ saved · %d charges%s", kg, charges.size,
            if (streak > 1) " · $streak-week streak" else "")
    }
    treeProgress.setProgressCompat(Impact.progressPct(kg), true)
    val badges = Impact.badges(charges)
    treeBadges.text = badges.joinToString("   ")
    treeBadges.visibility = if (badges.isEmpty()) View.GONE else View.VISIBLE
}

internal fun MainActivity.treeInfo() {
    val charges = Store.charges(this)
    val kg = charges.sumOf { it.co2Kg }
    val km = charges.sumOf { it.km }
    val spent = charges.sumOf { it.cost }
    val msg = String.format(
        Locale.US,
        "Charges logged: %d\nKilometres of driving: %.0f km\nCO₂ saved vs a petrol car: %.0f kg\nSpent on charging: %s\n\n" +
            "Your tree grows one level every %.0f kg of CO₂ saved.\n\n" +
            "How it's calculated: an average petrol car emits about 166 g CO₂/km (EU JRC); Dutch electricity was about 0.20 kg CO₂/kWh in 2024 (CBS). Estimates only.",
        charges.size, km, kg, UiText.money(spent), Impact.KG_PER_LEVEL
    )
    MaterialAlertDialogBuilder(this).setTitle("${Impact.treeEmoji(Impact.level(kg))}  Your impact").setMessage(msg)
        .setPositiveButton("Nice", null).show()
}

/** Step 1: where did you charge? Main charger first, plus "somewhere else". */
internal fun MainActivity.pickChargerToLog() {
    val favs = Store.favs(this).sortedBy { if (it.id == Store.mainId(this)) 0 else 1 }
    val other = Fav("other", "Another charger", "", 0.0, 0.0, "", 11.0, false, emptyList())
    val all = favs + other
    val labels = all.map { if (it.id == "other") "📍  Another charger" else "🔌  ${it.name}" }.toTypedArray()
    MaterialAlertDialogBuilder(this)
        .setTitle("Where did you charge?")
        .setItems(labels) { _, which -> logChargeDialog(all[which]) }
        .show()
}

internal fun MainActivity.logChargeDialog(f: Fav) {
    val car = currentCar() ?: Cars.list[0]
    val costEnergy = car.usableKwh * (sliderTo.value - sliderFrom.value).coerceAtLeast(0f) / 100.0 * 1.10
    val options = listOf(10.0, 20.0, 30.0, 40.0) + if (costEnergy > 1) listOf(costEnergy) else emptyList()
    val labels = options.mapIndexed { i, k ->
        if (i == 4) String.format(Locale.US, "%.0f kWh (%d%% → %d%%, from Cost tab)", k, sliderFrom.value.toInt(), sliderTo.value.toInt())
        else String.format(Locale.US, "%.0f kWh", k)
    }.toTypedArray()
    MaterialAlertDialogBuilder(this)
        .setTitle("⚡ How much did you charge?")
        .setItems(labels) { _, which ->
            val kwh = options[which]
            val t = Tariffs.lookupIfLoaded(f.tariffIds, f.powerKw)
            val (km, co2) = Impact.forCharge(kwh, car)
            val cost = if (t != null) kwh * t.perKwh + t.startFee else 0.0
            val before = Impact.level(Store.charges(this).sumOf { it.co2Kg })
            Store.addCharge(this, Store.Charge(System.currentTimeMillis(), kwh, km, co2, cost, f.name, t?.perKwh ?: 0.0))
            val after = Impact.level(Store.charges(this).sumOf { it.co2Kg })
            renderHome()
            haptic(treeEmoji)
            treeEmoji.animate().scaleX(1.35f).scaleY(1.35f).setDuration(180).withEndAction {
                treeEmoji.animate().scaleX(1f).scaleY(1f).setDuration(240).start()
            }.start()
            toast(
                if (after > before) String.format(Locale.US, "🎉 Your tree grew to level %d! +%.1f kg CO₂ saved", after, co2)
                else String.format(Locale.US, "🌱 +%.1f kg CO₂ saved · about %.0f km of clean driving", co2, km)
            )
        }
        .show()
}
