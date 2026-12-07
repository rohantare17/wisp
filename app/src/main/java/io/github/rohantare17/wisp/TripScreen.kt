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
// TRIP
// =====================================================================

internal fun MainActivity.bindTrip() {
    tripCar = findViewById(R.id.trip_car)
    tripFrom = findViewById(R.id.trip_from)
    tripTo = findViewById(R.id.trip_to)
    tripPctLabel = findViewById(R.id.trip_pct_label)
    tripPct = findViewById(R.id.trip_pct)
    tripRound = findViewById(R.id.trip_round)
    tripStyle = findViewById(R.id.trip_style)
    tripTempLabel = findViewById(R.id.trip_temp_label)
    tripTemp = findViewById(R.id.trip_temp)
    tripBufferLabel = findViewById(R.id.trip_buffer_label)
    tripBuffer = findViewById(R.id.trip_buffer)
    tripProgress = findViewById(R.id.trip_progress)
    tripStatus = findViewById(R.id.trip_status)
    tripResult = findViewById(R.id.trip_result)
    tripVerdict = findViewById(R.id.trip_verdict)
    tripVerdictSub = findViewById(R.id.trip_verdict_sub)
    tripDetails = findViewById(R.id.trip_details)
    tripAdvice = findViewById(R.id.trip_advice)
    tripBreakdown = findViewById(R.id.trip_breakdown)

    tripFrom.setText(Store.tripFrom(this))
    tripTo.setText(Store.tripTo(this))
    tripPct.value = snap(Store.tripPct(this)).coerceIn(5f, 100f)
    tripBuffer.value = (Math.round(Store.tripBuffer(this) / 5f) * 5f).coerceIn(0f, 30f)
    tripRound.isChecked = Store.tripRound(this)

    // Any change to the inputs recalculates instantly (route is kept, no new network call).
    val onSlide = Slider.OnChangeListener { _, _, _ -> saveTrip(); renderTrip() }
    tripPct.addOnChangeListener(onSlide)
    tripBuffer.addOnChangeListener(onSlide)
    tripTemp.addOnChangeListener { _, _, fromUser ->
        if (fromUser) tripTempAuto = null
        renderTrip()
    }
    tripRound.setOnClickListener { saveTrip(); renderTrip() }
    tripStyle.setOnCheckedStateChangeListener { _, _ -> renderTrip() }
    tripTo.setOnEditorActionListener { _, actionId, _ ->
        if (actionId == EditorInfo.IME_ACTION_DONE) { checkTrip(); true } else false
    }
    findViewById<MaterialButton>(R.id.trip_check).setOnClickListener { checkTrip() }
    findViewById<TextInputLayout>(R.id.trip_to_layout).setEndIconOnLongClickListener { toggleVoiceLang() }
    findViewById<TextInputLayout>(R.id.trip_to_layout).setEndIconOnClickListener {
        listen("Where are you going?") { text ->
            tripTo.setText(text)
            checkTrip()
        }
    }
    findViewById<MaterialButton>(R.id.trip_park).setOnClickListener {
        val dest = tripDest ?: return@setOnClickListener
        setGoMode("park")
        parkQuery.setText(dest.name)
        runPark(dest)
    }
    findViewById<MaterialButton>(R.id.trip_find).setOnClickListener {
        val dest = tripDest ?: return@setOnClickListener
        showChargers()
        query.setText(dest.name)
        runSearch(dest)
    }
    renderTrip()
}

internal fun MainActivity.saveTrip() {
    Store.saveTrip(
        this, tripPct.value, tripBuffer.value, tripRound.isChecked,
        tripFrom.text?.toString().orEmpty(), tripTo.text?.toString().orEmpty()
    )
}

internal fun MainActivity.styleFactor(): Double = when (tripStyle.checkedChipId) {
    R.id.style_relaxed -> 0.93
    R.id.style_fast -> 1.10
    else -> 1.0
}

internal fun MainActivity.checkTrip() {
    val toText = tripTo.text?.toString()?.trim().orEmpty()
    val fromText = tripFrom.text?.toString()?.trim().orEmpty()
    if (toText.isEmpty()) { tripStatus.text = "Enter where you're going."; return }
    saveTrip()
    getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(tripTo.windowToken, 0)

    if (fromText.isEmpty()) {
        val fine = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) {
            requestPermissions(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                REQ_LOCATION_TRIP
            )
            return
        }
        tripProgress.visibility = View.VISIBLE
        tripStatus.text = "Getting your location…"
        getLocation { loc ->
            if (loc == null) {
                tripProgress.visibility = View.INVISIBLE
                tripStatus.text = "Couldn't get your location. Type a starting place instead."
            } else {
                planTrip(Place("your location", loc.latitude, loc.longitude), null, toText)
            }
        }
    } else {
        tripProgress.visibility = View.VISIBLE
        planTrip(null, fromText, toText)
    }
}

internal fun MainActivity.planTrip(fromPlace: Place?, fromText: String?, toText: String, toPlace: Place? = null) {
    tripStatus.text = "Planning route…"
    io.execute {
        try {
            val from = fromPlace ?: Geo.searchSmart(fromText!!).firstOrNull()
                ?: throw IllegalStateException("No place found for \"$fromText\".")
            val toList = if (toPlace != null) listOf(toPlace) else Geo.searchSmart(toText)
            val to = toList.firstOrNull()
                ?: throw IllegalStateException("No place found for \"$toText\".")
            val route = Routing.route(from, to)
            val temp = Weather.currentTempC(from.lat, from.lon)
            ui.post {
                tripProgress.visibility = View.INVISIBLE
                tripRoute = route
                tripDest = to
                tripTempAuto = temp
                if (temp != null) tripTemp.value = Math.round(temp).toFloat().coerceIn(-15f, 35f)
                tripStatus.text = "From ${from.name} to ${to.name}" + if (toList.size > 1) "\nNot this place? Tap here to choose." else ""
                tripStatus.setOnClickListener {
                    if (toList.size > 1) MaterialAlertDialogBuilder(this).setTitle("Which ${toText}?")
                        .setItems(toList.map { it.name }.toTypedArray()) { _, w ->
                            tripProgress.visibility = View.VISIBLE
                            planTrip(from, null, toText, toList[w])
                        }.show()
                }
                renderTrip()
            }
        } catch (e: Exception) {
            ui.post {
                tripProgress.visibility = View.INVISIBLE
                tripStatus.text = when (e) {
                    is IllegalStateException -> e.message
                    else -> "Couldn't plan the route. Check your connection and try again."
                }
            }
        }
    }
}

internal fun MainActivity.renderTrip() {
    if (!tripResultReady) return
    val c = currentCar()
    tripCar.text = if (c == null) "Choose your car in the Cost tab first." else "Car: ${c.name} · change it in the Cost tab"
    tripPctLabel.text = "Battery now: ${tripPct.value.toInt()}%"
    tripTempLabel.text = "Temperature: ${tripTemp.value.toInt()}°C" + if (tripTempAuto != null) " (live)" else ""
    tripBufferLabel.text = "Arrive with at least: ${tripBuffer.value.toInt()}%"

    val route = tripRoute
    if (route == null || c == null) {
        tripResult.visibility = View.GONE
        tripDetails.visibility = View.GONE
        return
    }

    val est = RangeModel.estimate(c, route, tripRound.isChecked, tripTemp.value.toDouble(), styleFactor())
    val now = tripPct.value.toDouble()
    val buffer = tripBuffer.value.toDouble()
    val arrive = now - est.pctUsed
    val km = route.distanceKm * if (tripRound.isChecked) 2 else 1
    val hours = route.durationH * if (tripRound.isChecked) 2 else 1
    val tripText = String.format(Locale.US, "%.0f km · %s", km, UiText.duration(hours))
    val where = if (tripRound.isChecked) "back home" else "at ${tripDest?.name ?: "your destination"}"

    val color: Int
    when {
        arrive >= buffer + 5 -> {
            color = 0xFF2CF58C.toInt()
            tripVerdict.text = "You'll make it 🎉"
            tripVerdictSub.text = String.format(Locale.US, "Arrive %s with about %.0f%% · %s", where, arrive, tripText)
        }
        arrive >= buffer -> {
            color = 0xFFFFD23F.toInt()
            tripVerdict.text = "Tight, but OK"
            tripVerdictSub.text = String.format(Locale.US, "Arrive %s with about %.0f%% · %s", where, arrive, tripText)
        }
        else -> {
            color = 0xFFFF5C7A.toInt()
            tripVerdict.text = "Not without charging 🔌"
            val need = est.pctUsed + buffer
            tripVerdictSub.text = if (need <= 100) String.format(
                Locale.US, "%s · needs about %.0f%% + %.0f%% buffer · you have %.0f%%",
                tripText, est.pctUsed, buffer, now
            ) else {
                // More than one battery: say how many stops, not "585%".
                val stops = Math.ceil((need - now) / 65.0).toInt().coerceAtLeast(1)
                String.format(Locale.US, "%s · uses about %.1f× your battery · about %d charging stop%s (15→80%%)",
                    tripText, est.pctUsed / 100.0, stops, if (stops == 1) "" else "s")
            }
        }
    }
    tripResult.setCardBackgroundColor(color)
    val tripInk = if (color == 0xFFFF5C7A.toInt()) 0xFFFFFFFF.toInt() else 0xFF0E0F12.toInt()
    tripVerdict.setTextColor(tripInk)
    tripVerdictSub.setTextColor(tripInk)
    tripResult.visibility = View.VISIBLE

    // Advice when it won't work
    val needed = est.pctUsed + buffer
    if (arrive < buffer) {
        tripAdvice.visibility = View.VISIBLE
        if (needed <= 100) {
            val target = (Math.ceil(needed / 5.0) * 5).coerceAtMost(100.0)
            val addKwh = (target - now) / 100.0 * c.usableKwh * 1.10
            val main = Store.mainFav(this)
            val t = main?.let { Tariffs.lookupIfLoaded(it.tariffIds, it.powerKw) }
            val costText = if (t != null && main != null)
                " · about ${UiText.money(addKwh * t.perKwh + t.startFee)} at ${main.name}" else ""
            tripAdvice.text = String.format(Locale.US, "Charge to %.0f%% before leaving (+%.1f kWh%s)", target, addKwh, costText)
        } else {
            tripAdvice.text = "Even a full battery isn't enough: you'll need charging stops on the way." +
                if (tripRound.isChecked) " (Planned one way; charge at your destination for the way back.)" else ""
            showPlanButton(c, route)
        }
    } else {
        tripAdvice.visibility = View.GONE
    }
    if (arrive >= buffer || est.pctUsed + buffer <= 100) tripPlanBox?.visibility = View.GONE

    tripBreakdown.text = buildString {
        append(String.format(Locale.US, "Base use %.0f kWh/100 km\n", est.baseKwhPer100))
        append(String.format(Locale.US, "%+d%% speed (route average %.0f km/h)\n", est.speedPct, route.avgKmh))
        append(String.format(Locale.US, "%+d%% temperature (%d°C)\n", est.tempPct, tripTemp.value.toInt()))
        if (est.stylePct != 0) append(String.format(Locale.US, "%+d%% driving style\n", est.stylePct))
        append(String.format(Locale.US, "= %.1f kWh · %.0f%% of your battery", est.energyKwh, est.pctUsed))
    }
    tripDetails.visibility = View.VISIBLE
    val kind = tripDest?.kind ?: ""
    if (kind == "country" || kind == "state" || kind == "region") {
        tripVerdictSub.append("\n\n${tripDest?.name} is a whole ${if (kind == "country") "country" else "region"}: I used its centre. Type a city (e.g. \"Innsbruck Austria\") for a real plan.")
    }
}

internal fun MainActivity.planBox(): LinearLayout {
    tripPlanBox?.let { return it }
    val parent = tripDetails.parent as LinearLayout
    val box = vbox(12)
    parent.addView(box, parent.indexOfChild(tripDetails) + 1, lp(top = 12))
    tripPlanBox = box
    return box
}

/** Trip tab: one button, so moving a slider doesn't fire a dozen map searches. */
internal fun MainActivity.showPlanButton(car: Car, route: Route) {
    val box = planBox()
    box.visibility = View.VISIBLE
    val key = "${tripDest?.name}|${tripPct.value}|${tripTemp.value}|${car.name}"
    if (key == tripPlanKey) return
    tripPlanKey = key
    box.removeAllViews()
    box.addView(pillButton("⚡ Plan my charging stops + food", true, NEON, INK) {
        box.removeAllViews()
        val ex = Exchange("", SceneView.Kind.DRIVE, heading = "Planning stops along the route…")
        box.addView(ex.box)
        planStops(ex, car, route, tripPct.value.toDouble(), tripBuffer.value.toDouble(), tripTemp.value.toDouble(), styleFactor(), tripRound.isChecked)
    }, lp(h = dp(56)))
}

internal fun MainActivity.planStops(ex: Exchange, car: Car, route: Route, startPct: Double, reserve: Double, tempC: Double, style: Double, round: Boolean) {
    val app = applicationContext
    val favs = Store.cuisines(this)
    net.execute {
        if (!Tariffs.hasData(app)) Tariffs.download(app)
        val plan = try { TripPlanner.plan(app, car, route, startPct, reserve, tempC, style, favs) } catch (e: Exception) { null }
        ui.post { renderPlan(ex, plan, round) }
    }
}

internal fun MainActivity.renderPlan(ex: Exchange, plan: TripPlanner.Plan?, round: Boolean) {
    if (plan == null) { ex.answer("I couldn't plan stops right now (map service busy). Try again in a minute."); return }
    val total = plan.driveH + plan.chargeH
    val depart = System.currentTimeMillis()
    fun clock(h: Double) = java.text.SimpleDateFormat("HH:mm", Locale.UK).format(java.util.Date(depart + (h * 3_600_000).toLong()))
    ex.answer(String.format(Locale.US, "<b>%d charging stop%s</b> for %.0f km. Driving %s + charging %s = <b>%s</b>%s. You arrive with about %.0f%%.",
        plan.stops.size, if (plan.stops.size == 1) "" else "s", plan.totalKm, UiText.duration(plan.driveH), UiText.duration(plan.chargeH),
        UiText.duration(total), plan.cost?.let { " · charging about <b>${UiText.money(it)}</b>" } ?: "", plan.arrivePct))
    plan.stops.forEachIndexed { n, st ->
        val food = st.food.joinToString("\n") { p -> "🍽 ${p.name} · ${p.detail ?: p.kind} · ${Geo.format(p.distanceM)}" }
        val price = st.tariff?.let { " · " + UiText.price(it) } ?: " · price not published"
        ex.add(cardTile(String.format(Locale.US, "Stop %d · km %.0f · around %s", n + 1, st.km, clock(st.etaH)), NEON,
            String.format(Locale.US, "%.0f kW", st.powerKw),
            "${st.name}${st.operator?.takeIf { !st.name.contains(it, true) }?.let { " ($it)" } ?: ""}$price\n" +
                String.format(Locale.US, "Arrive ~%.0f%% → charge to %.0f%% · %s", st.arrivePct, st.chargeToPct, UiText.duration(st.chargeH)) +
                (st.cost?.let { " · ~${UiText.money(it)}" } ?: "") +
                (if (food.isNotBlank()) "\n$food" else "\nNo food mapped right next to it"),
            null, listOf("Navigate to stop" to { navigate(st.lat, st.lon, st.name) })))
    }
    plan.unplannedAtKm?.let {
        ex.add(cardTile("Gap in the plan", AMBER, null, String.format(Locale.US,
            "I couldn't find a fast charger near km %.0f in the open data. Check a charging app for that stretch.", it)))
    }
    ex.add(text("Fast-charger prices abroad aren't in the open data. Times are estimates; charging slows above 80%." +
        if (round) " This plans the way there; charge at your destination for the way back." else "", 12f, MUTED))
}
