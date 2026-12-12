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


internal fun MainActivity.parkFuture() = parkStart?.let { it.timeInMillis - System.currentTimeMillis() > 30 * 60_000L } ?: false
internal fun MainActivity.whenWord() = if (parkFuture()) "at that time" else "right now"
internal fun MainActivity.whenLabel(c: Calendar): String {
    val today = Calendar.getInstance()
    val days = ((c.timeInMillis - today.apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0) }.timeInMillis) / 86_400_000L).toInt()
    val day = when (days) {
        0 -> "today"; 1 -> "tomorrow"
        else -> java.text.SimpleDateFormat("EEE d MMM", Locale.UK).format(c.time)
    }
    return day + " " + String.format(Locale.US, "%02d:%02d", c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE))
}

internal fun MainActivity.setParkStart(c: Calendar?) {
    parkStart = c
    refreshGoChips()
    parkWhenChip?.text = if (c == null) "Pick a time…" else "🕒 " + whenLabel(c)
    parkWhenChip?.isChecked = c != null
}

internal fun MainActivity.bindParkWhen() {
    val hoursGroup = parkHours
    val parent = hoursGroup.parent as? ViewGroup ?: return
    val group = ChipGroup(this)
    group.isSingleSelection = true
    group.isSelectionRequired = true
    val now = Chip(this).apply { isCheckable = true; isCheckedIconVisible = true }
    now.text = "Arriving now"
    now.isChecked = true
    val later = Chip(this).apply { isCheckable = true; isCheckedIconVisible = true }
    later.text = "Pick a time…"
    parkWhenChip = later
    now.setOnClickListener { setParkStart(null); now.isChecked = true; parkCenter?.let { runPark(it) } }
    later.setOnClickListener {
        now.isChecked = parkStart == null; later.isChecked = parkStart != null
        val base = parkStart ?: Calendar.getInstance()
        android.app.DatePickerDialog(this, { _, y, mo, d ->
            android.app.TimePickerDialog(this, { _, h, mi ->
                val c = Calendar.getInstance().apply { set(y, mo, d, h, mi, 0); set(Calendar.MILLISECOND, 0) }
                setParkStart(c)
                now.isChecked = false
                parkCenter?.let { runPark(it) }
            }, base.get(Calendar.HOUR_OF_DAY), base.get(Calendar.MINUTE), true).show()
        }, base.get(Calendar.YEAR), base.get(Calendar.MONTH), base.get(Calendar.DAY_OF_MONTH)).apply {
            datePicker.minDate = System.currentTimeMillis() - 60_000
        }.show()
    }
    group.addView(now); group.addView(later)
    parkWhenGroup = group
    parent.addView(group, parent.indexOfChild(hoursGroup), ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
}
internal fun MainActivity.checksOn() = checksReady && checks.visibility == View.VISIBLE

internal fun MainActivity.checksStart() {
    if (!checksReady) return
    checkAnims.values.forEach { it.cancel() }; checkAnims.clear(); checksDone.clear()
    checks.removeAllViews(); checks.animate().cancel(); checks.alpha = 1f
    CHECK_STEPS.forEach { (ic, label) ->
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL; setPadding(dp(2), dp(5), dp(2), dp(5)) }
        val icon = text(ic, 15f).apply { minWidth = dp(30) }
        val lab = text(label, 14f, 0x66FFFFFF)
        val note = text("", 12f, NEON)
        row.addView(icon); row.addView(lab, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)); row.addView(note)
        checks.addView(row)
    }
    checks.visibility = View.VISIBLE
    parkProgress.visibility = View.INVISIBLE
    parkProgress.isIndeterminate = false
    parkProgress.setProgressCompat(4, false)
    parkProgress.visibility = View.VISIBLE
}

/** state: "active" (pulsing), "done" (✓ + what we found), "warn" (⚠ + honest note). UI thread only. */
internal fun MainActivity.checkStep(i: Int, state: String, note: String = "") {
    if (!checksOn() || i >= checks.childCount) return
    val row = checks.getChildAt(i) as LinearLayout
    val icon = row.getChildAt(0) as TextView; val lab = row.getChildAt(1) as TextView; val n = row.getChildAt(2) as TextView
    checkAnims.remove(i)?.cancel(); row.alpha = 1f
    when (state) {
        "active" -> {
            if (i in checksDone) return
            lab.setTextColor(Color.WHITE)
            checkAnims[i] = android.animation.ObjectAnimator.ofFloat(row, "alpha", 1f, 0.35f).apply {
                duration = 600; repeatMode = android.animation.ValueAnimator.REVERSE; repeatCount = android.animation.ValueAnimator.INFINITE; start()
            }
        }
        "done", "warn" -> {
            checksDone.add(i)
            val c = if (state == "done") NEON else 0xFFFFC857.toInt()
            icon.text = if (state == "done") "✓" else "⚠"; icon.setTextColor(c)
            lab.setTextColor(0xB3FFFFFF.toInt()); n.setTextColor(c); n.text = note
        }
    }
    parkProgress.setProgressCompat(4 + checksDone.size * 96 / CHECK_STEPS.size, true)
}

internal fun MainActivity.checksEnd() {
    if (!checksReady) return
    checkAnims.values.forEach { it.cancel() }; checkAnims.clear()
    if (checks.visibility == View.VISIBLE) checks.animate().alpha(0f).setDuration(350).withEndAction { checks.visibility = View.GONE; checks.alpha = 1f }.start()
    parkProgress.visibility = View.INVISIBLE
    parkProgress.isIndeterminate = true
}

internal fun MainActivity.bindPark() {
    parkQuery = findViewById(R.id.park_query)
    parkHours = findViewById(R.id.park_hours)
    bindParkWhen()
    parkRadius = findViewById(R.id.park_radius)
    parkFreeOnly = findViewById(R.id.park_free_only)
    parkProgress = findViewById(R.id.park_progress)
    parkStatus = findViewById(R.id.park_status)
    (parkStatus.parent as? LinearLayout)?.let { parent ->
        // Live checklist: what we're checking right now, ticked off as each source answers.
        checks = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE; setPadding(0, dp(4), 0, dp(4)) }
        parent.addView(checks, parent.indexOfChild(parkStatus) + 1)
        // One quiet line: add a tip, and ⓘ for where the data comes from.
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
        val link = text("📝 Add a local tip", 13f, NEON)
        link.setPadding(dp(2), dp(6), dp(2), dp(6))
        link.setOnClickListener {
            val c = parkCenter
            if (c == null) toast("Search a destination first") else addTipDialog(c.lat, c.lon, if (c.name == "you") "your location" else c.name) { runPark(c) }
        }
        val info = text("Official: RDW parking zones and garages, NDW charger prices. Community: OpenStreetMap car parks and your own tips. " +
            "Walking times follow real OpenStreetMap paths; ≈ means an estimate. Always check the signs on site.", 12f, 0xB3FFFFFF.toInt())
        info.visibility = View.GONE
        info.setPadding(dp(2), 0, dp(2), dp(6))
        val i = text("ⓘ", 18f, 0xB3FFFFFF.toInt())
        i.setPadding(dp(12), dp(4), dp(8), dp(4))
        i.contentDescription = "Data sources"
        i.setOnClickListener { info.visibility = if (info.visibility == View.VISIBLE) View.GONE else View.VISIBLE }
        row.addView(link, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(i)
        parent.addView(row, parent.indexOfChild(checks) + 1)
        parent.addView(info, parent.indexOfChild(row) + 1)
    }
    parkResults = findViewById(R.id.park_results)

    val layout = findViewById<TextInputLayout>(R.id.park_query_layout)
    layout.setEndIconOnClickListener { parkByName() }
    layout.setStartIconOnLongClickListener { toggleVoiceLang() }
    layout.setStartIconOnClickListener {
        listen("Where are you going?") { text -> parkQuery.setText(text); parkByName() }
    }
    parkQuery.setOnEditorActionListener { _, actionId, _ ->
        if (actionId == EditorInfo.IME_ACTION_SEARCH) { parkByName(); true } else false
    }
    findViewById<MaterialButton>(R.id.park_near_me).setOnClickListener { parkHere() }
    parkHours.setOnCheckedStateChangeListener { _, _ -> renderPark() }
    parkRadius.setOnCheckedStateChangeListener { _, _ -> if (!goRadiusReset) parkCenter?.let { runPark(it) } }
    parkFreeOnly.setOnCheckedChangeListener { _, _ -> renderPark() }
    parkBalance = findViewById(R.id.park_balance)
    parkBalanceLabel = findViewById(R.id.park_balance_label)
    parkPicks = findViewById(R.id.park_picks)
    parkAllLabel = findViewById(R.id.park_all_label)
    parkBalance.value = (Math.round(Store.prefs(this).getFloat("parkBalance", 50f) / 5f) * 5f).coerceIn(0f, 100f)
    parkBalance.addOnChangeListener { _, v, _ ->
        Store.prefs(this).edit().putFloat("parkBalance", v).apply()
        renderPark()
    }
    renderBalanceLabel()
    simplifyGo()
}

internal fun MainActivity.simplifyGo() {
    val content = findViewById<ViewGroup>(R.id.park_scroll).getChildAt(0) as? LinearLayout ?: return
    for (k in 0 until content.childCount) {
        val v = content.getChildAt(k)
        if (v is TextView && (v.text.startsWith("Cheapest parking") || v.text.startsWith("Where are you going"))) v.visibility = View.GONE
    }
    // Kept as the app's state, but no longer on screen: chips and automatic distance replace them.
    parkHours.visibility = View.GONE
    parkWhenGroup?.visibility = View.GONE
    parkRadius.visibility = View.GONE
    parkBalance.visibility = View.GONE
    parkBalanceLabel.visibility = View.GONE
    parkFreeOnly.visibility = View.GONE
    fun hideRowWith(t: String) {
        fun walk(g: ViewGroup) { for (k in 0 until g.childCount) { val v = g.getChildAt(k)
            if (v is TextView && v.text.toString().contains(t)) (v.parent as? View)?.visibility = View.GONE
            else if (v is ViewGroup) walk(v) } }
        walk(content)
    }
    hideRowWith("💶 Cheapest")

    val row = ChipGroup(this).apply { chipSpacingHorizontal = dp(8) }
    fun chip(click: () -> Unit) = Chip(this).apply { setOnClickListener { haptic(it, light = true); click() } }
    goChipWhen = chip { pickGoWhen() }; goChipHours = chip { pickGoHours() }; goChipBattery = chip { pickGoBattery() }
    row.addView(goChipWhen); row.addView(goChipHours); row.addView(goChipBattery)
    val modes = ChipGroup(this).apply { isSingleSelection = true; isSelectionRequired = true; tag = "goModes" }
    val v0 = parkBalance.value
    listOf(ParkCharge.Mode.CHEAPEST to 0f, ParkCharge.Mode.BALANCED to 50f, ParkCharge.Mode.LEAST_WALK to 100f).forEach { (m, bal) ->
        modes.addView(Chip(this).apply {
            text = m.label; isCheckable = true
            isChecked = when (m) { ParkCharge.Mode.CHEAPEST -> v0 <= 10f; ParkCharge.Mode.LEAST_WALK -> v0 >= 90f; else -> v0 in 10.1f..89.9f }
            setOnCheckedChangeListener { _, on ->
                if (on) { Store.prefs(act).edit().putString("pcMode", m.name).apply(); parkBalance.value = bal }
            }
        })
    }
    val at = content.indexOfChild(parkHours)
    content.addView(row, at, lp(top = 10))
    content.addView(modes, at + 1, lp(top = 2))
    refreshGoChips()
}

internal fun MainActivity.refreshGoChips() {
    goChipWhen?.text = "📅 " + (parkStart?.let { whenLabel(it) } ?: "Now")
    goChipHours?.text = "⏱ " + parkHoursLabel()
    goChipBattery?.text = "🔋 ${batteryNow().toInt()}%"
}

internal fun MainActivity.pickGoWhen() {
    MaterialAlertDialogBuilder(this).setTitle("When do you arrive?")
        .setItems(arrayOf("Now", "Pick a day and time…")) { _, w ->
            if (w == 0) { setParkStart(null); parkCenter?.let { runPark(it) } } else parkWhenChip?.performClick()
        }.show()
}

internal fun MainActivity.pickGoHours() {
    val ids = listOf(R.id.h1, R.id.h2, R.id.h4, R.id.h24)
    MaterialAlertDialogBuilder(this).setTitle("How long do you stay?")
        .setSingleChoiceItems(arrayOf("1 hour", "2 hours", "4 hours", "All day"), ids.indexOf(parkHours.checkedChipId).coerceAtLeast(0)) { d, w ->
            parkHours.check(ids[w]); d.dismiss(); refreshGoChips()
        }.show()
}

internal fun MainActivity.pickGoBattery() {
    val label = TextView(this).apply { textSize = 16f; setTextColor(pal.text) }
    val s = Slider(this).apply { valueFrom = 0f; valueTo = 100f; stepSize = 5f; value = (Math.round(batteryNow() / 5) * 5).toFloat().coerceIn(0f, 100f) }
    fun upd() { label.text = "Battery now: ${s.value.toInt()}%  ·  charge to 80%" }
    upd(); s.addOnChangeListener { _, _, _ -> upd() }
    val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0); addView(label); addView(s) }
    MaterialAlertDialogBuilder(this).setTitle("🔋 Battery").setView(box)
        .setPositiveButton("OK") { _, _ -> setBatteryNow(s.value.toDouble()); refreshGoChips(); renderPark() }
        .setNegativeButton("Cancel", null).show()
}

internal fun MainActivity.parkHoursValue(): Double = when (parkHours.checkedChipId) {
    R.id.h1 -> 1.0
    R.id.h4 -> 4.0
    R.id.h24 -> 10.0   // "all day" = a long day out; day tariffs cap it
    else -> 2.0
}

internal fun MainActivity.parkHoursLabel(): String = when (parkHours.checkedChipId) {
    R.id.h1 -> "1 h"
    R.id.h4 -> "4 h"
    R.id.h24 -> "the day"
    else -> "2 h"
}

internal fun MainActivity.parkRadiusM(): Double = when (parkRadius.checkedChipId) {
    R.id.pr500 -> 500.0
    R.id.pr2000 -> 2000.0
    else -> 1000.0
}

internal fun MainActivity.parkByName() {
    val q = parkQuery.text?.toString()?.trim().orEmpty()
    parkShowAll = false
    if (parkRadius.checkedChipId != R.id.pr1000) { goRadiusReset = true; parkRadius.check(R.id.pr1000); goRadiusReset = false }
    if (q.isEmpty()) { parkStatus.text = "Type or say where you're going."; return }
    getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(parkQuery.windowToken, 0)
    checksStart(); checkStep(0, "active")
    parkStatus.text = "Planning your visit: \"$q\""
    // One box: "Indian Tapas Eindhoven Wednesday 18:00 for 2 hours, battery 40%" fills the chips too.
    val i = AskRules.parse(q)
    i.at?.let { setParkStart(Calendar.getInstance().apply { timeInMillis = it }) }
    i.hours?.let { h -> parkHours.check(when { h <= 1.5 -> R.id.h1; h <= 3.0 -> R.id.h2; h <= 6.0 -> R.id.h4; else -> R.id.h24 }) }
    i.battery?.let { setBatteryNow(it.toDouble()) }
    val what = i.place?.takeIf { AskRules.profileKey(it) == null } ?: if (i.place == null) q else i.place!!
    io.execute {
        val r = try { PlaceFinder.findForGo(what, q) } catch (e: Exception) { null }
        ui.post {
            when {
                r == null -> { checksEnd(); parkStatus.text = "Couldn't reach the place search. Try again in a minute." }
                r.best != null && r.sure -> { checkStep(0, "done", r.best.label.substringBefore(",").take(28)); runPark(Place(r.best.label, r.best.lat, r.best.lon, r.best.kind)) }
                else -> { checksEnd(); pickPlace(what, r.choices) }
            }
        }
    }
}

/** Not sure which place you mean: ask, and offer to save it as one of your places. Never guess silently. */
internal fun MainActivity.pickPlace(what: String, choices: List<PlaceFinder.Candidate>) {
    parkStatus.text = if (choices.isEmpty()) "I couldn't find \"$what\" on the open map." else "Which \"$what\" do you mean?"
    val labels = choices.take(4).map { it.label.split(", ").take(3).joinToString(", ") } + "➕ None of these: save it as my place"
    MaterialAlertDialogBuilder(this)
        .setTitle(if (choices.isEmpty()) "Not on the open map" else "Which one?")
        .setItems(labels.toTypedArray()) { _, idx ->
            if (idx < choices.take(4).size) { val c = choices[idx]; runPark(Place(c.label, c.lat, c.lon, c.kind)) }
            else saveMyPlaceDialog(what)
        }
        .setNegativeButton("Cancel", null)
        .show()
}

/** "Indian Tapas" isn't on the open map: give its address once, and the name works everywhere from now on. */
internal fun MainActivity.saveMyPlaceDialog(name0: String) {
    val pad = dp(20)
    val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, dp(8), pad, 0) }
    val name = EditText(this).apply { hint = "Name, e.g. Indian Tapas"; setText(name0.replace(Regex("""\s+(eindhoven|amsterdam|utrecht|rotterdam|den haag)$""", RegexOption.IGNORE_CASE), "").trim()) }
    val addr = EditText(this).apply { hint = "Address, e.g. Stratumsedijk 23A Eindhoven" }
    val status = TextView(this).apply { setTextColor(MUTED); textSize = 12f }
    box.addView(name); box.addView(addr, lp(top = 8)); box.addView(status, lp(top = 6))
    val d = MaterialAlertDialogBuilder(this).setTitle("⭐ Save as my place").setView(box)
        .setNegativeButton("Cancel", null).setPositiveButton("Save", null).show()
    d.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
        val n = name.text.toString().trim(); val a = addr.text.toString().trim()
        if (n.isEmpty() || a.isEmpty()) { status.text = "Give a name and an address."; return@setOnClickListener }
        status.text = "Looking up the address…"
        io.execute {
            val r = try { PlaceFinder.find(a) } catch (e: Exception) { null }
            ui.post {
                val b = r?.best
                if (b == null) { status.text = "I couldn't find that address. Try street + number + city."; return@post }
                Store.saveMyPlace(this, Place(n, b.lat, b.lon, "myplace"))
                d.dismiss()
                toast("Saved: \"$n\" now works everywhere.")
                runPark(Place("⭐ $n, ${b.label}", b.lat, b.lon, "myplace"))
            }
        }
    }
}

internal fun MainActivity.parkHere() {
    val fine = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    val coarse = checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    if (!fine && !coarse) {
        requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), REQ_LOCATION_PARK)
        return
    }
    parkProgress.visibility = View.VISIBLE
    parkStatus.text = "Getting your location…"
    getLocation { loc ->
        if (loc == null) {
            parkProgress.visibility = View.INVISIBLE
            parkStatus.text = "Couldn't get your location. Type a destination instead."
        } else runPark(Place("your location", loc.latitude, loc.longitude))
    }
}

internal fun MainActivity.inNl(p: Place) = p.lat in 50.7..53.6 && p.lon in 3.2..7.3

internal fun MainActivity.runPark(center: Place) {
    parkCenter = center
    val radius = parkRadiusM()
    val startCal = parkStart?.clone() as Calendar?
    val app = applicationContext
    if (!checksOn()) { checksStart(); checkStep(0, "done", center.name.substringBefore(",").take(28)) }
    if (inNl(center)) Store.addRecentCity(this, center.lat, center.lon)
    checkStep(1, "active"); checkStep(2, "active")
    parkStatus.text = if (parkStart != null) "Planning your visit to ${center.name} · ${whenLabel(parkStart!!)}"
        else if (inNl(center)) "Checking official garages and live free spaces near ${center.name}…"
        else "Finding parking near ${center.name}…"
    net.execute {
        // Official garages and OpenStreetMap in parallel.
        var garageErr: String? = null
        val nlJob = net.submit<List<NlParking.Garage>> {
            if (inNl(center)) try { NlParking.near(app, center.lat, center.lon, radius, parkHourOptions, startCal) } catch (e: Exception) {
                try { Thread.sleep(1500); NlParking.near(app, center.lat, center.lon, radius, parkHourOptions, startCal) } catch (e2: Exception) { garageErr = e2.message ?: "no answer"; emptyList() }
            }
            else emptyList()
        }
        val zoneJob = net.submit<List<NlZones.Zone>> {
            if (inNl(center)) try { NlZones.near(app, center.lat, center.lon, radius, parkHourOptions, startCal) } catch (e: Exception) { emptyList() }
            else emptyList()
        }
        val zones = try { zoneJob.get() } catch (e: Exception) { emptyList() }
        val zoneErr = if (inNl(center)) NlZones.lastError else null
        ui.post { if (zoneErr != null) checkStep(1, "warn", "didn't load") else checkStep(1, "done", if (!inNl(center)) "outside NL" else "${zones.size} zones") }
        val spots = try { Parking.near(app, center.lat, center.lon, radius) } catch (e: Exception) { null }
        val nl = try { nlJob.get() } catch (e: Exception) { emptyList() }
        val free = emptyList<FreeSpots.Spot>()   // probably-free spots arrive afterwards (below), so they never slow the list
        ui.post {
            if (spots == null && nl.isEmpty()) checkStep(2, "warn", "map servers busy")
            else checkStep(2, "done", "${nl.size + (spots?.size ?: 0)} found")
            checkStep(3, "active")
        }
        // Real walking routes to every candidate, in one or two requests.
        Walking.prefetch(center.lat, center.lon, nl.map { it.lat to it.lon } + zones.map { it.lat to it.lon } + (spots ?: emptyList()).map { it.lat to it.lon } + free.map { it.lat to it.lon })
        val routedOk = Walking.lastError == null
        ui.post {
            officialFailed = zoneErr?.let { "zones: $it" }
            garagesFailed = garageErr != null
            checkStep(3, if (routedOk) "done" else "warn", if (routedOk) "real paths" else "≈ estimates")
            // Nothing within 1 km: look a bit wider by itself (the distance chips are gone from the screen).
            if (spots.isNullOrEmpty() && nl.isEmpty() && zones.isEmpty() && parkRadius.checkedChipId != R.id.pr2000) {
                parkRadius.check(R.id.pr2000); return@post   // the radius listener searches again
            }
            // The official register answered but has no paid parking here: that is an answer, not an error.
            val officialReached = inNl(center) && NlZones.lastDebug.startsWith("municipality")
            if (spots == null && nl.isEmpty() && zones.isEmpty() && officialReached) {
                parkSpots = emptyList(); nlGarages = emptyList(); nlZones = emptyList(); freeSpots = free
                renderPark()
                parkStatus.text = "No paid parking is registered near ${center.name} in the official data, so parking there is most likely free " +
                    "(check the signs for a parking disc). Ordinary car parks from OpenStreetMap couldn't load: ${Overpass.friendly()}. Try again in a minute."
            } else if (spots == null && nl.isEmpty() && zones.isEmpty()) {
                parkStatus.text = "Couldn't load parking right now: ${Overpass.friendly()}. Try again in a minute."
            } else {
                parkSpots = spots ?: emptyList()
                nlGarages = nl
                nlZones = zones
                freeSpots = free
                renderPark()
                animateIn(parkResults)
                // Probably-free street parking: only when the official register answered (never "free" on missing
                // data), fetched after the list is on screen and added when ready (tiles are cached on the phone).
                if (inNl(center) && zoneErr == null) net.execute {
                    val fs = try { FreeSpots.near(app, center.lat, center.lon) } catch (e: Exception) { emptyList() }
                    if (fs.isNotEmpty()) {
                        Walking.prefetch(center.lat, center.lon, fs.map { it.lat to it.lon }, setOrigin = false)
                        ui.post { if (parkCenter == center) { freeSpots = fs; renderPark() } }
                    }
                }
            }
            // The plan (chargers, weather) finishes the list; nothing more to check otherwise.
            if (goPlanLoading == null) checksEnd()
        }
    }
}

/** € per minute of walking, from the Cheapest <-> Closest slider (0 = only price counts). */
internal fun MainActivity.walkValuePerMin(): Double {
    val x = parkBalance.value / 100.0
    return x * x * 0.5
}

internal fun MainActivity.renderBalanceLabel() {
    val v = walkValuePerMin()
    parkBalanceLabel.text = if (v < 0.005) "Only the price counts: walking is free for you."
        else String.format(Locale.US, "10 min of walking ≈ worth %s to you", UiText.money(v * 10))
}

/** Minutes for [m] metres of actual walking (5 km/h). Straight lines go through est() first. */
internal fun MainActivity.walkMin(m: Double) = m / 1000.0 / 5.0 * 60.0
internal fun MainActivity.est(straight: Double) = straight * Walking.DETOUR

/** Parking price + walking there and back, valued by the slider. Null if price unknown. */
internal fun MainActivity.realCost(p: ParkRow): Double? {
    val c = p.sortCost ?: if (p.free) 0.0 else p.cost ?: return null
    return c + 2 * walkMin(p.walkM) * walkValuePerMin()
}

internal fun MainActivity.renderPark() {
    if (!parkResultsReady) return
    refreshGoChips()
    renderBalanceLabel()
    parkResults.removeAllViews()
    parkPicks.removeAllViews()
    parkAllLabel.visibility = View.GONE
    val center = parkCenter ?: return
    val hours = parkHoursValue()
    val all = parkRows(hours).filter { !parkFreeOnly.isChecked || it.free }
    val usable = all.filter { it.liveFull != true }
    val known = usable.filter { realCost(it) != null }

    val official = all.count { it.official }
    val live = all.count { it.live != null && it.official }
    parkStatus.text = if (all.isEmpty()) "No car parks found near ${center.name}. Try a wider radius."
        else buildString {
            append("${all.size} car parks near ${center.name} for ${parkHoursLabel()}")
            if (official > 0) append(" · $official official, $live with live free spaces")
            if (NlZones.lastStale && officialFailed == null) append("\n🕓 RDW couldn't be reached: using saved prices" + (NlZones.bundledDate(act)?.let { " (packed $it)" } ?: "") + ".")
            if (garagesFailed && officialFailed == null) append("\n⚠ Official garage prices didn't load: garages may be missing or show community prices.")
            officialFailed?.let { append("\n⚠ The official parking register didn't answer ($it). These are community prices only and may be wrong. Check your VPN or connection, or download your cities in Settings → Offline cities.") }
        }

    // ---- New view: the walk ladder with the map (GoLadder.kt); Classic continues below
    if (renderLadder(center, all, hours)) return

    // ---- Three picks: best balance, cheapest, closest
    // Picks only from spots we can vouch for: official data, or a community spot with a name or a size,
    // open to everyone. An unnamed "free car park" on the map is often a petrol station or a shop's yard.
    val trusted = known.filter { trustedRow(it) }.ifEmpty { known }
    val pk = Picks.choose(trusted, usable, { it.sortCost ?: if (it.free) 0.0 else it.cost }, { if (it.free) 0.0 else it.cost },
        { walkMin(it.walkM) }, walkValuePerMin())
    val best = pk.best; val cheapest = pk.cheapest; val closest = pk.closest
    fun price(p: ParkRow) = if (p.free) 0.0 else p.cost
    fun walkTxt(p: ParkRow) = "${if (p.walkRouted) "" else "≈"}${Math.round(walkMin(p.walkM)).coerceAtLeast(1)} min walk"

    val picks = LinkedHashMap<ParkRow, MutableList<String>>()
    val bestLabel = when { parkBalance.value <= 10f -> "Cheapest"; parkBalance.value >= 90f -> "Least walking"; else -> "Best balance" }
    best?.let { picks.getOrPut(it) { mutableListOf() }.add(bestLabel) }
    cheapest?.let { val l = picks.getOrPut(it) { mutableListOf() }; if ("Cheapest" !in l) l.add("Cheapest") }
    closest?.let { val l = picks.getOrPut(it) { mutableListOf() }; if ("Closest" !in l) l.add("Closest") }

    picks.forEach { (p, labels) ->
        val row = inflateRow(parkPicks)
        val trade = when {
            best == null || p === best -> null
            labels.contains("Cheapest") -> {
                val save = (price(best) ?: 0.0) - (price(p) ?: 0.0)
                val extra = 2 * (walkMin(p.walkM) - walkMin(best.walkM))
                if (save > 0.005 && extra > 0.5)
                    String.format(Locale.US, "saves %s for %.0f extra min of walking", UiText.money(save), extra) else null
            }
            labels.contains("Closest") -> {
                val more = (price(p) ?: Double.NaN) - (price(best) ?: 0.0)
                val saved = 2 * (walkMin(best.walkM) - walkMin(p.walkM))
                when {
                    more.isNaN() -> "price unknown"
                    more > 0.005 && saved > 0.5 -> String.format(Locale.US, "costs %s more to save %.0f min of walking", UiText.money(more), saved)
                    else -> null
                }
            }
            else -> null
        }
        fillParkRow(row, p, labels.joinToString(" · "),
            listOfNotNull(walkTxt(p), p.live, trade).joinToString(" · "), hours)
        val card = row.findViewById<MaterialCardView>(R.id.card)
        if (p === best) {
            card.setCardBackgroundColor(0xFF2CF58C.toInt())
            listOf(R.id.title, R.id.subtitle, R.id.price).forEach { row.findViewById<TextView>(it).setTextColor(0xFF0E1E14.toInt()) }
            row.findViewById<TextView>(R.id.badge).apply { setBackgroundResource(R.drawable.pill_unknown); setTextColor(0xFF2CF58C.toInt()) }
        }
    }

    // ---- ⚡ Is there a charger at the best spot, and is it worth it against home?
    best?.let { b -> if (inNl(center) && officialFailed == null) goPlan(center, hours, b) }

    // ---- Full list: parking AND park-at-a-charger plans together, sorted by the chosen balance
    val planRows = goPlanRows(center, hours, best?.let { if (it.free) 0.0 else it.cost } ?: 0.0)
    val sorted = (all + planRows).sortedWith(compareBy<ParkRow>(
        { if (it.liveFull == true) 1 else 0 },
        { if (realCost(it) != null) 0 else if (it.paidUnknown) 1 else 2 },
        { realCost(it) ?: 0.0 },
        { it.walkM }
    ))
    if (sorted.isNotEmpty()) parkAllLabel.visibility = View.VISIBLE
    parkAllLabel.text = "Other options"
    sorted.take(if (parkShowAll) 60 else 2).forEach { p ->
        val row = inflateRow(parkResults)
        fillParkRow(row, p, p.live, (listOf(walkTxt(p)) + p.details.filter { !it.contains("walk") }).joinToString(" · "), hours)
    }
    if (!parkShowAll && sorted.size > 2) {
        val more = text("Show all ${sorted.size} options ▾", 14f, NEON)
        more.setPadding(dp(4), dp(10), dp(4), dp(10))
        more.setOnClickListener { parkShowAll = true; renderPark() }
        parkResults.addView(more)
    }
}

internal fun MainActivity.confidenceTag(c: String) = when {
    c.startsWith("Official") && !c.contains("not published") -> "✓ $c"
    c.startsWith("Official") || c.startsWith("Partly") -> "◐ $c"
    else -> "○ $c (may be outdated)"
}

internal fun MainActivity.fillParkRow(row: View, p: ParkRow, badge: String?, subtitle: String, hours: Double) {
    fillRow(
        row,
        title = p.name,
        badge = badge,
        subtitle = subtitle + "\n" + confidenceTag(p.confidence),
        price = p.priceText,
        status = null,
        actionIcon = R.drawable.ic_navigation,
        actionDesc = "Navigate",
        onAction = { navigate(p.lat, p.lon, p.name) },
        onClick = {
            MaterialAlertDialogBuilder(this)
                .setTitle("🅿️ ${p.name}")
                .setMessage(p.dialog)
                .setPositiveButton("Navigate") { _, _ -> navigate(p.lat, p.lon, p.name) }
                .setNegativeButton("Close", null)
                .show()
        },
    )
    val pill = row.findViewById<TextView>(R.id.status)
    when {
        p.free -> { pill.text = "Free"; pill.setBackgroundResource(R.drawable.pill_free); pill.setTextColor(0xFF0E1E14.toInt()) }
        p.pill != null -> { pill.text = p.pill; pill.setBackgroundResource(R.drawable.pill_best); pill.setTextColor(0xFF05222B.toInt()) }
        p.cost != null -> {
            pill.text = "~${UiText.money(p.cost)} for ${parkHoursLabel()}"
            pill.setBackgroundResource(R.drawable.pill_best); pill.setTextColor(0xFF05222B.toInt())
        }
        p.paidUnknown -> { pill.text = "Price unknown"; pill.setBackgroundResource(R.drawable.pill_busy); pill.setTextColor(0xFFE3DAFF.toInt()) }
        else -> { pill.text = "Fee unknown"; pill.setBackgroundResource(R.drawable.pill_unknown); pill.setTextColor(0xFFA9ABCC.toInt()) }
    }
    val b = row.findViewById<TextView>(R.id.badge)
    if (b.text.startsWith("🔴")) { b.setBackgroundResource(R.drawable.pill_busy); b.setTextColor(0xFFFFB3C0.toInt()) }
    else if (b.text.startsWith("🟢")) { b.setBackgroundResource(R.drawable.pill_free); b.setTextColor(0xFF0E1E14.toInt()) }
}

internal fun MainActivity.parkDialog(p: ParkingSpot) {
    val msg = buildString {
        append(p.kind)
        p.operator?.let { append(" · $it") }
        append("\n${Geo.away(p.distanceM)}")
        append("\n\nPrice: ")
        append(when {
            p.fee == false -> "free"
            p.chargeText != null -> p.chargeText
            p.fee == true -> "paid, price not mapped"
            else -> "unknown"
        })
        p.capacity?.let { append("\nSpaces: $it") }
        p.evSpaces?.let { append("\nEV charging spaces: $it") }
        p.openingHours?.let { append("\nOpening hours: $it") }
        if (p.access == "customers") append("\nFor customers only")
    }
    MaterialAlertDialogBuilder(this)
        .setTitle("🅿️ ${p.name}")
        .setMessage(msg)
        .setPositiveButton("Navigate") { _, _ -> navigate(p.lat, p.lon, p.name) }
        .setNegativeButton("Close", null)
        .show()
}

// ---------- Go: one best plan (park, and charge or not), transparent ----------

internal fun MainActivity.batteryNow(): Double = Store.prefs(this).getFloat("batteryNow", 40f).toDouble()
internal fun MainActivity.setBatteryNow(v: Double) = Store.prefs(this).edit().putFloat("batteryNow", v.toFloat()).apply()

internal fun MainActivity.goKey(center: Place, hours: Double) = String.format(Locale.US, "%.4f,%.4f|%.2f|%.0f|%s|%d",
    center.lat, center.lon, hours, batteryNow(), parkStart?.timeInMillis ?: 0L, nlZones.size + 1000 * nlGarages.size)

internal fun MainActivity.goPlan(center: Place, hours: Double, bestPark: ParkRow) {
    val key = goKey(center, hours)
    val cached = goPlanCache
    if (cached != null && cached.key == key) { parkPicks.addView(goPlanCard(cached, bestPark, center, hours), 0, lp(top = 4)); return }
    if (goPlanLoading == key) return
    goPlanLoading = key
    checkStep(4, "active"); checkStep(5, "active")
    val app = applicationContext
    val req = Planner.Request(center.lat, center.lon, hours, parkStart, currentCar() ?: Cars.list[0], batteryNow(),
        zones = nlZones, garages = nlGarages)
    net.execute {
        val plan = Planner.make(app, req) { step, note ->
            ui.post { checkStep(if (step == Planner.Step.CHARGERS) 4 else 5, if (note == "didn't load") "warn" else "done", note) }
        }
        ui.post {
            goPlanCache = GoPlan(key, plan)
            goPlanLoading = null
            checksEnd()
            if (parkCenter == center) renderPark()
        }
    }
}
internal fun MainActivity.trustedRow(p: ParkRow): Boolean = ParkOptions.trusted(p)

internal fun MainActivity.goPlanRows(center: Place, hours: Double, parkOnly: Double = 0.0): List<ParkRow> {
    val g = goPlanCache ?: return emptyList()
    if (g.key != goKey(center, hours)) return emptyList()
    return ParkOptions.planRows(g.plan, center, parkOnly)
}

internal fun MainActivity.pct(v: Double) = String.format(Locale.US, "%.0f%%", v)

/** ⭐ Best plan: park where, charge or not (and why), how you get home. Everything behind it under Details. */
internal fun MainActivity.goPlanCard(g: GoPlan, bestPark: ParkRow, center: Place, hours: Double): View {
    val mode = ParkCharge.Mode.values().firstOrNull { it.name == Store.prefs(this).getString("pcMode", "BALANCED") } ?: ParkCharge.Mode.BALANCED
    val bp = ParkOptions.bestPlan(g.plan, bestPark, hours, parkStart?.let { whenLabel(it) } ?: "now", currentCar() ?: Cars.list[0], mode)
    return heroTile(bp.label, bp.price, bp.title, (bp.lines + bp.sourceLine).joinToString("\n"),
        listOf("Navigate" to { navigate(bp.navLat, bp.navLon, bp.navName) },
            "Details" to { MaterialAlertDialogBuilder(this).setTitle("Why this plan").setMessage(bp.details).setPositiveButton("OK", null).show() }))
}


/**
 * Under every parking answer: is there a charger at the spot you'll park, and is charging there worth it
 * against home? Counts any extra parking if the charger is in a pricier zone than where you'd park anyway.
 */
internal fun MainActivity.chargeHereVerdict(parkLat: Double, parkLon: Double, parkCost: Double, hours: Double, start: Calendar?,
                              zones: List<NlZones.Zone>, garages: List<NlParking.Garage>, add: (View) -> Unit) {
    val app = applicationContext
    val car = currentCar() ?: Cars.list[0]
    net.execute {
        // Same planner as Go and chat: your battery, your home price, chargers within 300 m of where you park.
        val plan = Planner.make(app, Planner.Request(parkLat, parkLon, hours, start, car, batteryNow(), radiusM = 300.0,
            parkOnly = parkCost to "your parking", zones = zones, garages = garages))
        val st = if (plan.chargersFailed) null else plan.stations
        val opts = st?.let { plan.options }
        val homeLabel = plan.homeLabel
        val b = opts?.let { plan.ranked(ParkCharge.Mode.CHEAPEST).firstOrNull() }
        val v = b?.let { plan.verdict(it) }
        ui.post {
            val hl = NlZones.dur((hours * 60).toInt())
            val card = when {
                st == null -> null
                opts.isNullOrEmpty() -> cardTile("⚡ Charge while you park?", MUTED, null, "No public charger within 300 m of this parking.")
                b == null -> cardTile("⚡ Charge while you park?", MUTED, null,
                    "${opts!!.size} charger${if (opts.size == 1) "" else "s"} nearby, but no published price, so I can't say if it's worth it.")
                v == null -> cardTile("⚡ Charge while you park?", NEON, UiText.priceShort(b.tariff) + "/kWh",
                    "${b.station.address} · ${Geo.format(b.walkM)} from your parking · set your home price (⚙️ Settings → You) and I'll say if it's worth it",
                    { navigate(b.station.lat, b.station.lon, b.station.address) })
                v.charge -> {
                    val gain = (b.kwh / car.usableKwh * 100).coerceAtMost(100.0)
                    cardTile("⚡ ✅ Worth charging here", NEON, ParkCharge.money(v.extraPerKwh) + "/kWh",
                        String.format(Locale.US, "%s · %s from your parking · about the same as %s/kWh at %s · +%.0f%% in %s",
                            b.station.address, Geo.format(b.walkM), ParkCharge.money(v.home), homeLabel, gain, hl) +
                            (if (b.station.available == 0) " · all busy right now" else ""),
                        { navigate(b.station.lat, b.station.lon, b.station.address) })
                }
                else -> cardTile("⚡ ❌ Not worth charging here", AMBER, ParkCharge.money(v.extraPerKwh) + "/kWh",
                    "The best charger near your parking (${b.station.address}) adds ${ParkCharge.money(v.extraPerKwh)}/kWh" +
                        (if ((b.parkCost ?: 0.0) > parkCost + 0.005) " including the extra parking" else "") +
                        ". ${homeLabel.replaceFirstChar { it.uppercase() }} is ${ParkCharge.money(v.home)}/kWh: charge there.",
                    { navigate(b.station.lat, b.station.lon, b.station.address) })
            }
            card?.let(add)
        }
    }
}
