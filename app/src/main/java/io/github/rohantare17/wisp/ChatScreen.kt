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


internal fun MainActivity.isConvo() = Store.prefs(this).getString("ui_mode", "conversational") == "conversational"

internal fun MainActivity.setConvo(on: Boolean) {
    Store.prefs(this).edit().putString("ui_mode", if (on) "conversational" else "traditional").apply()
    applyMode()
}

internal fun MainActivity.applyMode() {
    if (!convoRootReady || settingsOpen) return
    val on = isConvo()
    convoRoot.visibility = if (on) View.VISIBLE else View.GONE
    findViewById<View>(R.id.tabs).visibility = if (on) View.GONE else View.VISIBLE
    nav.visibility = if (on) View.GONE else View.VISIBLE
    if (on) renderConvoStatus()
}

internal fun MainActivity.buildConvo() {
    val root = findViewById<LinearLayout>(R.id.root)
    convoRoot = FrameLayout(this)
    convoRoot.setBackgroundColor(BG)
    root.addView(convoRoot, 0, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
    if (pal.id != "indigo") {
        convoRoot.addView(AmbientView(this, pal, lights = pal.id == "winter"), FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        findViewById<FrameLayout>(R.id.tabs).addView(AmbientView(this, pal, false, subtle = true), 0,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
    }

    convoScroll = NestedScrollView(this)
    convoScroll.clipToPadding = false
    convoRoot.addView(convoScroll, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
    val col = vbox()
    col.setPadding(dp(18), dp(if (pal.id == "winter") 40 else 16), dp(18), dp(120))
    convoScroll.addView(col)

    // Header: greeting + switch to traditional
    val head = LinearLayout(this)
    head.gravity = android.view.Gravity.CENTER_VERTICAL
    val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
    val who = Store.userName(this).let { if (it.isBlank()) "" else ", $it" }
    head.addView(text(greeting(), 14f, MUTED), lp(0, weight = 1f))
    val trad = pillButton("Traditional", false, MUTED, MUTED) { setConvo(false) }
    trad.textSize = 13f
    trad.minHeight = dp(40)
    head.addView(trad, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40)))
    head.addView(gearButton(), LinearLayout.LayoutParams(dp(44), dp(44)).also { it.marginStart = dp(4) })
    col.addView(head)

    convoIntro = vbox(14)
    convoIntro.addView(text("What do you\nneed right now?", 34f, Color.WHITE, "sans-serif-black"), lp(top = 10))
    convoStatus = text("", 14f)
    convoStatus.background = bg(SURF, 999)
    convoStatus.setPadding(dp(14), dp(8), dp(14), dp(8))
    convoStatus.setOnClickListener { Store.mainFav(this)?.let { favDialog(it) } }
    convoIntro.addView(convoStatus, lp(LinearLayout.LayoutParams.WRAP_CONTENT))
    convoIntro.addView(text("TRY ASKING", 12f, MUTED), lp(top = 8))
    convoIntro.addView(followUps(listOf(
        "Cheapest charger near me",
        "Park near Winkelcentrum Woensel for 1 hour",
        "Will I make it to Amsterdam and back with 60%?",
        "Eat while I charge",
        "Things to do while I charge",
        "How long to charge to 80%?",
    )))
    convoIntro.addView(text("Hold nothing: tap the mic, speak English or Dutch, and pause when you're done.", 13f, MUTED), lp(top = 6))
    col.addView(convoIntro)

    convoThread = vbox(14)
    col.addView(convoThread, lp(top = 8))

    // Bottom ask bar
    val bar = LinearLayout(this)
    bar.gravity = android.view.Gravity.CENTER_VERTICAL
    bar.setBackgroundColor(BG)
    bar.setPadding(dp(14), dp(10), dp(14), dp(14))
    val box = LinearLayout(this)
    box.gravity = android.view.Gravity.CENTER_VERTICAL
    box.background = bg(SURF, 28)
    box.setPadding(dp(18), 0, dp(4), 0)
    convoInput = EditText(this)
    convoInput.hint = "Ask about charging, parking, trips…"
    convoInput.setHintTextColor(MUTED)
    convoInput.setTextColor(Color.WHITE)
    convoInput.textSize = 15f
    convoInput.background = null
    convoInput.isSingleLine = true
    convoInput.imeOptions = EditorInfo.IME_ACTION_SEND
    convoInput.setOnEditorActionListener { _, id, _ ->
        if (id == EditorInfo.IME_ACTION_SEND || id == EditorInfo.IME_ACTION_DONE) { sendConvo(); true } else false
    }
    box.addView(convoInput, LinearLayout.LayoutParams(0, dp(56), 1f))
    val send = ImageButton(this)
    send.setImageResource(R.drawable.ic_navigation)
    send.contentDescription = "Ask"
    send.background = bg(VIOLET, 999)
    send.setColorFilter(Color.WHITE)
    send.setOnClickListener { sendConvo() }
    box.addView(send, LinearLayout.LayoutParams(dp(46), dp(46)))
    bar.addView(box, LinearLayout.LayoutParams(0, dp(58), 1f))
    val mic = ImageButton(this)
    mic.setImageResource(R.drawable.ic_mic)
    mic.contentDescription = "Talk"
    mic.background = bg(NEON, 999)
    mic.setColorFilter(INK)
    mic.setOnClickListener {
        haptic(it)
        listen("What do you need?") { said -> convoAsk(said) }
    }
    bar.addView(mic, LinearLayout.LayoutParams(dp(64), dp(64)).also { it.marginStart = dp(10) })
    convoRoot.addView(bar, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, android.view.Gravity.BOTTOM))
    convoBottomBar = bar

    // Switch to conversational from the traditional Home header
    // Traditional Home header: title on its own line, actions in a row below it (no squeezed title).
    (refreshBtn.parent as? LinearLayout)?.let { header ->
        val ask = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle)
        ask.text = "Ask"
        ask.isAllCaps = false
        ask.setIconResource(R.drawable.ic_mic)
        ask.setOnClickListener { setConvo(true) }
        header.removeView(refreshBtn)
        val row = LinearLayout(this)
        row.gravity = android.view.Gravity.CENTER_VERTICAL
        row.addView(ask, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).also { it.marginEnd = dp(8) })
        row.addView(refreshBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        row.addView(gearButton(), LinearLayout.LayoutParams(dp(44), dp(44)))
        val home = header.parent as LinearLayout
        home.addView(row, home.indexOfChild(header) + 1, lp(top = 6))
    }
    buildSettings()
    applyConvoInsets()
    applyMode()
}

internal fun MainActivity.applyConvoInsets() {
    if (!convoRootReady) return
    convoRoot.setPadding(0, winTop, 0, 0)
    convoBottomBar?.setPadding(dp(14), dp(10), dp(14), dp(14) + winBottom)
    convoScroll.setPadding(0, 0, 0, winBottom)
    if (settingsRootReady) settingsRoot.setPadding(0, winTop, 0, winBottom)
}

internal fun MainActivity.renderConvoStatus() {
    if (!convoStatusReady) return
    val main = Store.mainFav(this)
    if (main == null) { convoStatus.visibility = View.GONE; return }
    val s = Store.status(this, main.id)
    val t = Tariffs.lookupIfLoaded(main.tariffIds, main.powerKw)
    convoStatus.visibility = View.VISIBLE
    val dot = when { s == null || s.available < 0 -> "⚪"; s.available > 0 -> "🟢"; else -> "🟣" }
    convoStatus.text = "$dot ${main.name} · ${UiText.short(s)}" + (t?.let { " · " + UiText.price(it) } ?: "")
}

internal fun MainActivity.sendConvo() {
    val q = convoInput.text?.toString()?.trim().orEmpty()
    if (q.isEmpty()) return
    convoInput.setText("")
    getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(convoInput.windowToken, 0)
    convoAsk(q)
}

internal fun MainActivity.followUps(list: List<String>): View {
    val g = ChipGroup(this)
    g.chipSpacingVertical = dp(6)
    list.forEach { q ->
        val c = Chip(this)
        c.text = q
        c.setOnClickListener { haptic(it, light = true); convoAsk(q) }
        g.addView(c)
    }
    return g
}

internal fun MainActivity.convoAsk(q: String) {
    convoIntro.visibility = View.GONE
    // Read the question in the light of the previous one (for 30 minutes).
    val now = System.currentTimeMillis()
    val fresh = now - lastAskAt < 30 * 60_000L
    lastAskAt = now
    // A typed answer to "Which … do you mean?" ("de burger Eindhoven") answers that question, not a new one.
    val pend = pendingWhich; pendingWhich = null
    val res = if (pend != null && fresh && AskRules.isBarePlace(q)) AskRules.Resolved(pend.copy(place = q.trim(), raw = q))
        else AskRules.resolve(if (fresh) lastIntent else null, if (fresh) lastPlace?.name?.takeIf { it != "you" } else null, AskRules.parse(q))
    val i = res.intent ?: run {
        val ex = Exchange(q)
        convoThread.addView(ex.box)
        convoScroll.post { convoScroll.smoothScrollTo(0, convoThread.top + ex.box.top - dp(8)) }
        ex.answer(android.text.TextUtils.htmlEncode(res.message ?: "Could you say a bit more?"))
        ex.add(followUps(res.suggestions))
        return
    }
    if (i.type != "help") lastIntent = i
    understood(i)?.let { pendingNote = it }
    val scene = when (i.type) {
        "parking" -> SceneView.Kind.PARK
        "charger", "explore", "charging_time", "session" -> SceneView.Kind.CHARGE
        else -> SceneView.Kind.DRIVE
    }
    val ex = Exchange(q, scene)
    convoThread.addView(ex.box)
    pendingNote?.let { ex.note(it, q) }
    pendingNote = null
    convoScroll.post { convoScroll.smoothScrollTo(0, convoThread.top + ex.box.top - dp(8)) }
    // A second request in the same sentence ("…and the cheapest charger") gets its own answer below.
    if ("charger" in i.also) {
        val ex2 = Exchange("", SceneView.Kind.CHARGE, heading = "Park + charge: lowest total")
        convoThread.addView(ex2.box)
        convoParkCharge(i, ex2)
    }
    when (i.type) {
        "charger" -> convoCharger(i, ex)
        "explore" -> convoCharger(i, ex, explore = true)
        "parking" -> convoParking(i, ex)
        "trip" -> convoTrip(i, ex)
        "charging_time" -> convoChargeTime(i, ex)
        "session" -> convoSession(i, ex)
        "food" -> convoPlaces(i, ex, when (i.topic) { "coffee" -> Places.Mode.COFFEE; "shop" -> Places.Mode.SHOP; else -> Places.Mode.EAT })
        "do" -> convoPlaces(i, ex, Places.Mode.DO)
        else -> {
            ex.answer("I can find the <b>cheapest charger</b> or <b>parking</b>, check if you'll <b>make a trip</b>, find <b>food or things to do while you charge</b>, or tell you <b>how long charging takes</b>. I can't answer general questions yet. Try:")
            ex.add(followUps(listOf("Cheapest charger near me", "Indian restaurant near a free charger in Eindhoven", "Things to do while I charge", "Will I make it to Utrecht and back?")))
        }
    }
}

/** "Understood: parking + cheapest charger · near Amsterdam Zuid · Mon 7 Dec 09:00–18:00 (next working day)". */
internal fun MainActivity.understood(i: AskIntent): String? {
    if (i.type == "help") return null
    val what = (listOf(i.type) + i.also).joinToString(" + ") { t ->
        when (t) {
            "parking" -> if (i.free) "free parking" else "parking"
            "charger" -> if (i.fast) "fast charger" else "cheapest charger"
            "food" -> when (i.topic) { null -> "food"; "coffee" -> "coffee"; "shop" -> "shops"; else -> i.topic.replace('_', ' ') + " food" }
            "do" -> "things to do"; "trip" -> "trip check"; "charging_time" -> "charging time"; "session" -> "charging session"
            else -> "around a place"
        }
    }
    val where = when {
        i.type == "charging_time" || i.type == "session" -> null
        i.nearMe || i.place == null -> if (i.type == "trip") null else "near you"
        AskRules.isBackRef(i.place) -> "near " + (lastPlace?.name?.takeIf { it != "you" } ?: "the last place")
        i.type == "trip" -> "to " + i.place
        else -> "near " + i.place
    }
    val whenTxt = i.at?.let { ms ->
        val c = Calendar.getInstance().apply { timeInMillis = ms }
        val end = i.hours?.let { h -> (c.clone() as Calendar).apply { add(Calendar.MINUTE, (h * 60).toInt()) } }
        whenLabel(c) + (end?.let { String.format(Locale.US, "–%02d:%02d", it.get(Calendar.HOUR_OF_DAY), it.get(Calendar.MINUTE)) } ?: "")
    } ?: i.hours?.let { "for " + NlZones.dur((it * 60).toInt()) }
    val extra = listOfNotNull(
        i.battery?.let { "with $it%" }, if (i.roundTrip) "and back" else null, i.target?.let { "to $it%" },
        i.assumption?.let { "($it)" })
    return "Understood: " + listOfNotNull(what, where, whenTxt).plus(extra).joinToString(" · ") + " · tap to change"
}

/** "📍 Around: Stationsplein 1, Utrecht": always say where we searched. Tap to name another place. */
internal fun MainActivity.aroundLine(ex: Exchange, label: String, raw: String) {
    val t = text("📍 Around: $label · tap to change", 13f, MUTED)
    t.setPadding(dp(2), 0, dp(2), 0)
    t.setOnClickListener {
        val pre = raw.replace(Regex("""\b(near|bij|in|at)\s+.*$""", RegexOption.IGNORE_CASE), "").trim() + " near "
        convoInput.setText(pre); convoInput.setSelection(pre.length); convoInput.requestFocus()
        getSystemService(InputMethodManager::class.java)?.showSoftInput(convoInput, 0)
    }
    ex.add(t)
}

internal fun MainActivity.actionChips(list: List<Pair<String, () -> Unit>>): View {
    val g = ChipGroup(this)
    g.chipSpacingVertical = dp(6)
    list.forEach { (label, act) ->
        val c = Chip(this)
        c.text = label
        c.setOnClickListener { haptic(it, light = true); g.isEnabled = false; act() }
        g.addView(c)
    }
    return g
}

internal fun MainActivity.convoPlace(i: AskIntent, ex: Exchange, onPlace0: (Place) -> Unit) {
    val onPlace = { p: Place -> lastPlace = p; onPlace0(p) }
    val name = i.place
    if (AskRules.isBackRef(name)) {
        val p = lastPlace
        if (p == null) ex.answer("Which place do you mean? Try \"near Strijp-S\" or \"near me\".") else onPlace(p)
        return
    }
    AskRules.profileKey(name)?.let { key ->
        val p = Store.place(this, key)
        if (p == null) ex.answer("I don't know your $key yet. Add it in ⚙️ Settings → <b>You</b>.")
        else { aroundLine(ex, "your $key", i.raw); onPlace(Place(key, p.lat, p.lon)) }
        return
    }
    if (name != null) {
        ex.busy("Finding $name…")
        net.execute {
            val r = try { PlaceFinder.find(name) } catch (e: Exception) { null }
            ui.post {
                val enc = android.text.TextUtils.htmlEncode(name)
                val go = { c: PlaceFinder.Candidate ->
                    aroundLine(ex, c.label, i.raw)
                    onPlace(Place(c.label.substringBefore(","), c.lat, c.lon, c.kind))
                }
                when {
                    r == null -> ex.answer("I couldn't reach the map search. Please try again in a minute.")
                    r.best == null -> {
                        ex.answer("I couldn't find <b>$enc</b> on the open map. Save it once with its address and it works from then on.")
                        ex.add(actionChips(listOf("⭐ Save \"$name\" as my place" to { saveMyPlaceDialog(name) })))
                    }
                    r.sure -> go(r.best)
                    else -> {
                        // Not sure: ask instead of searching in the wrong place.
                        ex.answer("Which <b>$enc</b> do you mean?")
                        pendingWhich = i
                        ex.add(actionChips(r.choices.map { c -> c.label.split(", ").take(3).joinToString(", ") to { go(c) } } +
                            ("➕ None of these: save as my place" to { saveMyPlaceDialog(name) })))
                    }
                }
            }
        }
        return
    }
    if (!hasLocationPermission()) {
        pendingConvo = { convoPlace(i, ex, onPlace) }
        requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), REQ_LOCATION_CONVO)
        return
    }
    getLocation { loc ->
        if (loc != null) { aroundLine(ex, "you (your location)", i.raw); onPlace(Place("you", loc.latitude, loc.longitude)) }
        else {
            val m = Store.mainFav(this)
            if (m != null) onPlace(Place(m.name, m.lat, m.lon))
            else ex.answer("I couldn't get your location. Try naming a place, like \"near Woensel\".")
        }
    }
}

internal fun MainActivity.nearText(p: Place) = if (p.name == "you") "near you" else "near ${p.name}"
internal fun MainActivity.placeQ(p: Place) = if (p.name == "you") "me" else p.name
internal fun MainActivity.walkMins(m: Double): Int = Math.round(walkMin(m)).toInt().coerceAtLeast(1)

// ---------- answers ----------

internal fun MainActivity.convoCharger(i: AskIntent, ex: Exchange, explore: Boolean = false) {
    convoPlace(i, ex) { place ->
        val app = applicationContext
        ex.busy("Sniffing out chargers and their prices…")
        net.execute {
            if (!Tariffs.hasData(app)) Tariffs.download(app)
            val found = try {
                NdwApi.around(place.lat, place.lon, 1500.0)
                    .map { s -> Found(s, Geo.distanceM(place.lat, place.lon, s.lat, s.lon), Tariffs.lookup(app, s.tariffIds, s.powerKw)) }
                    .filter { it.distanceM <= 1500 }
            } catch (e: Exception) { null }
            ui.post {
                if (found == null) { ex.answer("I couldn't reach the charger data. Please try again in a minute."); return@post }
                val pool = found.filter { it.s.fast == i.fast }
                val kind = if (i.fast) "fast charger" else "charger"
                val price = { f: Found -> f.tariff?.effective(f.s.powerKw) ?: 99.0 }
                val free = pool.filter { it.s.available > 0 }
                val best = free.minWithOrNull(compareBy(price, { it.distanceM }))
                if (pool.isEmpty()) {
                    ex.answer("There are no ${kind}s within 1.5 km ${nearText(place)}.")
                    ex.add(followUps(listOf(if (i.fast) "Cheapest charger near ${placeQ(place)}" else "Fast chargers near ${placeQ(place)}", "Park near ${placeQ(place)} for 2 hours")))
                    return@post
                }
                results = found; searchCenter = place
                if (best == null) {
                    val cheapest = pool.minWith(compareBy(price, { it.distanceM }))
                    val top = pool.sortedWith(compareBy(price, { it.distanceM })).take(3)
                    ex.answer("All ${pool.size} ${kind}s ${nearText(place)} are <b>busy right now</b>. I can tell you the moment one frees up.")
                    ex.add(heroTile("Cheapest when free", UiText.priceShort(cheapest.tariff) + "/kWh", cheapest.s.address,
                        "${Geo.format(cheapest.distanceM)} · ${UiText.power(cheapest.s.powerKw)}",
                        listOf("Alert me" to { startWatching(top.map { it.s }, "${top.size} cheapest ${nearText(place)}"); toast("🔔 I'll notify you when one is free") },
                            "Navigate" to { navigate(cheapest.s.lat, cheapest.s.lon, cheapest.s.address) })))
                } else {
                    val t = UiText.priceShort(best.tariff)
                    ex.answer((if (explore) "Around <b>${android.text.TextUtils.htmlEncode(place.name)}</b>: the " else "The ") +
                        "cheapest free $kind is on <b>${android.text.TextUtils.htmlEncode(best.s.address)}</b>: <b>$t/kWh</b>, ${walkMins(est(best.distanceM))} min walk, ${best.s.available} of ${best.s.total} free.")
                    ex.add(heroTile("Cheapest free", "$t/kWh", best.s.address,
                        listOfNotNull(Geo.format(best.distanceM), "${best.s.available} of ${best.s.total} free", UiText.power(best.s.powerKw).ifBlank { null },
                            chargeTimeText(best.s.powerKw, best.s.fast, short = true)).joinToString(" · "),
                        listOf("Navigate" to { navigate(best.s.lat, best.s.lon, best.s.address) },
                            "I'm charging here" to { startSessionDialog(best.s.address, best.s.lat, best.s.lon, best.s.powerKw, best.s.fast, best.tariff) })))
                    val closest = free.minBy { it.distanceM }
                    val next = free.filter { it !== best }.minWithOrNull(compareBy(price, { it.distanceM }))
                    val minis = ArrayList<View>()
                    if (closest !== best) minis.add(cardTile("Closest", CYAN, if (closest.tariff == null) "No price" else UiText.priceShort(closest.tariff), "${closest.s.address} · ${Geo.format(closest.distanceM)}",
                        { navigate(closest.s.lat, closest.s.lon, closest.s.address) }))
                    if (next != null && next !== closest) minis.add(cardTile("Next cheapest", AMBER, UiText.priceShort(next.tariff), "${next.s.address} · ${Geo.format(next.distanceM)}",
                        { navigate(next.s.lat, next.s.lon, next.s.address) }))
                    if (minis.isNotEmpty()) ex.add(tileRow(*minis.toTypedArray()))
                    val top3 = pool.sortedWith(compareBy(price, { it.distanceM })).take(3)
                    ex.add(cardTile("Not leaving yet?", NEON, null, "I'll notify you if any of the 3 cheapest are free when you're ready.", null,
                        listOf("Watch the 3 cheapest" to { startWatching(top3.map { it.s }, "${top3.size} cheapest ${nearText(place)}"); toast("🔔 Watching") })))
                }
                if ((i.hours ?: 0.0) >= 4) ex.add(cardTile("Staying ${NlZones.dur(((i.hours ?: 0.0) * 60).toInt())}?", CYAN, null,
                    "A regular 11 kW charger is plenty: your car is full long before you leave. Some operators add idle fees once charging is done, so check the price details.", null))
                ex.add(followUps(listOf(
                    "Eat while I charge near ${placeQ(place)}",
                    "Things to do near ${placeQ(place)}",
                    "Park near ${placeQ(place)} for 2 hours",
                    if (i.fast) "Cheapest charger near ${placeQ(place)}" else "Fast chargers near ${placeQ(place)}",
                )))
            }
        }
    }
}

/**
 * The USP: parking for your stay at each charger's spot + charging for what you can take on,
 * ranked by the total. Every part says where its price comes from.
 */
internal fun MainActivity.convoParkCharge(i: AskIntent, ex: Exchange) {
    // Every charging verdict depends on your battery: ask once (pre-filled with last time), then answer.
    if (i.battery == null) {
        val last = batteryNow().toInt()
        ex.answer("🔋 What's your battery now?")
        ex.add(actionChips((listOf("Same as last time ($last%)" to last) + listOf(20, 40, 60, 80).map { "$it%" to it }).map { (label, v) ->
            label to { setBatteryNow(v.toDouble()); convoParkCharge(i.copy(battery = v), ex) }
        }))
        return
    }
    i.battery?.let { setBatteryNow(it.toDouble()) }
    val hk = (i.hours ?: 2.0).coerceIn(0.25, 24.0)
    val hLabel = if (hk == 10.0 && i.at == null) "the day" else NlZones.dur((hk * 60).toInt())
    val startCal = i.at?.let { ms -> Calendar.getInstance().apply { timeInMillis = ms } }
    val car = currentCar() ?: Cars.list[0]
    val from = batteryNow()
    val to = (i.target ?: 80).toDouble()
    val need = ((to - from) / 100.0 * car.usableKwh).coerceAtLeast(ParkCharge.MIN_KWH)
    val radius = 800.0
    val run = { p: Place ->
        if (!inNl(p)) { ex.answer("Parking + charging totals work in the Netherlands for now (official parking data)."); Unit }
        else {
            val app = applicationContext
            ex.busy("Reading the street signs, then the chargers…")
            net.execute {
                val plan = Planner.make(app, Planner.Request(p.lat, p.lon, hk, startCal, car, from, to, radius))
                val opts = if (plan.chargersFailed) null else plan.options
                val home = plan.home
                val homeLabel = plan.homeLabel
                val parkOnly = plan.parkOnly
                val bat = plan.battery
                ui.post {
                    if (opts == null) { ex.answer("I couldn't reach the charger data. Please try again in a minute."); return@post }
                    plan.officialFailed?.let { ex.answer("⚠ The official parking register didn't answer, so parking prices below may be missing or wrong. Check your VPN or connection, or download your cities in Settings → Offline cities.") }
                    val ranked = ParkCharge.rank(opts, home ?: 0.35)
                    if (ranked.isEmpty()) {
                        val unknown = opts.count { it.total == null }
                        ex.answer("I found ${opts.size} chargers within ${Geo.format(radius)} ${nearText(p)}, but " +
                            (if (unknown > 0) "$unknown have no published parking or charging price, so I can't give an honest total." else "none allow parking for $hLabel."))
                        return@post
                    }
                    // Cheapest · Balanced · Least walking: re-rank the same options, no new search.
                    val box = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
                    fun html(h: String) = text(android.text.Html.fromHtml(h, android.text.Html.FROM_HTML_MODE_COMPACT), 17f).apply { setLineSpacing(0f, 1.25f) }
                    fun line(o: ParkCharge.Option) = "Parking ${ParkCharge.money(o.parkCost!!)} (${o.parkWhere}) + charging ${ParkCharge.money(o.chargeCost!!)} " +
                        String.format(Locale.US, "(%.0f kWh at %s)", o.kwh, UiText.priceShort(o.tariff))
                    fun render(mode: ParkCharge.Mode) {
                        box.removeAllViews()
                        val list = ParkCharge.rank(opts, home ?: 0.35, mode)
                        val b = list[0]
                        // The verdict first: charge here, or just park and charge at home?
                        val v = home?.let { ParkCharge.verdict(b, parkOnly?.first ?: 0.0, it, bat) }
                        if (v != null) {
                            val homeTxt = "${ParkCharge.money(v.home)}/kWh at $homeLabel"
                            box.addView(html(if (v.charge)
                                "✅ <b>Charge here.</b> Charging adds ${ParkCharge.money(v.extraPerKwh)}/kWh on top of the parking you'd pay anyway — about the same as $homeTxt."
                            else
                                "❌ <b>Don't charge here.</b> Charging adds ${ParkCharge.money(v.extraPerKwh)}/kWh including the extra parking — $homeTxt is cheaper." +
                                    (parkOnly?.let { (c, w) -> " Just park: <b>${android.text.TextUtils.htmlEncode(w)}</b>, ${if (c == 0.0) "free" else ParkCharge.money(c)} for $hLabel." } ?: "")), lp(top = 10))
                        } else if (home == null) {
                            box.addView(text("Tip: set what you pay at home (⚙️ Settings → You) and I'll tell you whether charging here is worth it.", 12f, MUTED), lp(top = 10))
                        }
                        val what = when (mode) { ParkCharge.Mode.CHEAPEST -> "the cheapest"; ParkCharge.Mode.BALANCED -> "the best balance of price and walking"; ParkCharge.Mode.LEAST_WALK -> "the shortest walk" }
                        box.addView(html("For $hLabel ${nearText(p)}, $what is <b>${android.text.TextUtils.htmlEncode(b.station.address)}</b>: " +
                            "<b>${ParkCharge.money(b.total!!)}</b> — ${line(b)}, ${walkMins(b.walkM)} min walk." +
                            String.format(Locale.US, "<br><small>That's %s per kWh including parking. Parking: %s. %s.</small>",
                                ParkCharge.money(b.perKwhAll ?: 0.0), b.parkNote, if (b.tariff?.estimate == true) "Charging price is an estimate: set your card in ⚙️ Settings" else "Charging: ${b.tariff?.card?.let { "your $it card" } ?: "published price"}")), lp(top = 10))
                        box.addView(heroTile("${mode.label} · $hLabel", ParkCharge.money(b.total!!), b.station.address,
                            listOf(line(b), "${b.station.available} of ${b.station.total} free now · ${walkMins(b.walkM)} min walk").joinToString("\n"),
                            listOf("Navigate" to { navigate(b.station.lat, b.station.lon, b.station.address) })), lp(top = 12))
                        val more = list.drop(1).filter { it.station.address != b.station.address }.distinctBy { it.station.address }.take(2)
                        if (more.isNotEmpty()) box.addView(tileRow(*more.map { o ->
                            val label = when {
                                o.total!! < b.total!! - 0.005 -> "€" + String.format(Locale.US, "%.2f", b.total!! - o.total!!) + " cheaper"
                                walkMins(o.walkM) < walkMins(b.walkM) -> "${walkMins(b.walkM) - walkMins(o.walkM)} min less walking"
                                else -> "Next best"
                            }
                            cardTile(label, CYAN, ParkCharge.money(o.total!!),
                                "${o.station.address} · ${walkMins(o.walkM)} min walk\nParking ${ParkCharge.money(o.parkCost!!)} + charging ${ParkCharge.money(o.chargeCost!!)}",
                                { navigate(o.station.lat, o.station.lon, o.station.address) })
                        }.toTypedArray()), lp(top = 12))
                    }
                    val saved = Store.prefs(act).getString("pcMode", "BALANCED") ?: "BALANCED"
                    val startMode = ParkCharge.Mode.values().firstOrNull { it.name == saved } ?: ParkCharge.Mode.BALANCED
                    val modes = ChipGroup(act).apply { isSingleSelection = true; isSelectionRequired = true }
                    ParkCharge.Mode.values().forEach { m ->
                        modes.addView(Chip(act).apply {
                            text = m.label; isCheckable = true; isChecked = m == startMode
                            setOnCheckedChangeListener { v, on ->
                                if (on) { haptic(v, light = true); Store.prefs(act).edit().putString("pcMode", m.name).apply(); render(m) }
                            }
                        })
                    }
                    ex.add(modes)
                    ex.add(box)
                    render(startMode)
                    ex.add(text(plan.sourceLine(), 12f, MUTED))
                    val skipped = opts.size - ranked.size
                    if (skipped > 0) ex.add(text("$skipped other chargers left out: no published price, or parking not allowed for $hLabel.", 12f, MUTED))
                    ex.add(actionChips(listOf("📝 Add what you see here" to {
                        addTipDialog(p.lat, p.lon, if (p.name == "you") "your location" else p.name) { convoAsk(i.raw) }
                    })))
                }
            }
            Unit
        }
    }
    convoPlace(i, ex) { run(it) }
}

internal fun MainActivity.convoParking(i: AskIntent, ex: Exchange) {
    val hk = (i.hours ?: 2.0).coerceIn(0.25, 24.0)
    val hLabel = if (hk == 10.0 && i.at == null) "the day" else NlZones.dur((hk * 60).toInt())
    val hourOpts = (parkHourOptions + hk).distinct()
    val startCal = i.at?.let { ms -> Calendar.getInstance().apply { timeInMillis = ms } }
    val whenTxt = startCal?.let {
        val end = (it.clone() as Calendar).apply { add(Calendar.MINUTE, (hk * 60).toInt()) }
        whenLabel(it) + String.format(Locale.US, "–%02d:%02d", end.get(Calendar.HOUR_OF_DAY), end.get(Calendar.MINUTE))
    }
    val radius = if (i.free) 2000.0 else 1000.0
    convoPlace(i, ex) { place ->
        val app = applicationContext
        val nl = inNl(place)
        ex.busy("Reading the street signs and walking it out…")
        net.execute {
            val gJob = net.submit<List<NlParking.Garage>> { if (nl) try { NlParking.near(app, place.lat, place.lon, radius, hourOpts, startCal) } catch (e: Exception) { emptyList() } else emptyList() }
            val zJob = net.submit<List<NlZones.Zone>> { if (nl) try { NlZones.near(app, place.lat, place.lon, radius, hourOpts, startCal) } catch (e: Exception) { emptyList() } else emptyList() }
            // Probably-free spots in parallel with the rest (they check the register themselves); at most 8 s extra wait.
            val fJob = net.submit<List<FreeSpots.Spot>> { if (nl) try { FreeSpots.near(app, place.lat, place.lon) } catch (e: Exception) { emptyList() } else emptyList() }
            val spots = try { Parking.near(app, place.lat, place.lon, radius) } catch (e: Exception) { emptyList() }
            val g = try { gJob.get() } catch (e: Exception) { emptyList() }
            val z = try { zJob.get() } catch (e: Exception) { emptyList() }
            val fs = if (NlZones.lastError != null) emptyList() else try { fJob.get(8, java.util.concurrent.TimeUnit.SECONDS) } catch (e: Exception) { emptyList() }
            Walking.prefetch(place.lat, place.lon, g.map { it.lat to it.lon } + z.map { it.lat to it.lon } + spots.map { it.lat to it.lon } + fs.map { it.lat to it.lon })
            ui.post {
                parkSpots = spots; nlGarages = g; nlZones = z; freeSpots = fs; parkCenter = place
                setParkStart(startCal)
                val rows = parkRows(hk).filter { it.cost != null && it.liveFull != true }
                if (rows.isEmpty()) {
                    ex.answer("I couldn't find parking with a known price within ${Geo.format(radius)} ${nearText(place)}.")
                    ex.add(followUps(listOf("Park near ${placeQ(place)} for $hLabel".replace("for an hour", "for 1 hour"), "Cheapest charger near ${placeQ(place)}")))
                    return@post
                }
                // Same trust filter and pick rule as the Go screen (6 Dec: chat picked the Holiday Inn's own yard,
                // an unnamed "free car park" on the map, because it ranked every row with its own formula).
                val trusted = rows.filter { trustedRow(it) }.ifEmpty { rows }
                val pk = Picks.choose(trusted, rows, { it.cost }, { it.cost }, { walkMin(it.walkM) }, walkValuePerMin())
                val freeRows = trusted.filter { it.cost == 0.0 }
                if (i.free && freeRows.isEmpty()) {
                    val c = pk.cheapest!!
                    ex.answer("<b>Nothing is free</b> for $hLabel within ${Geo.format(radius)} ${nearText(place)}, based on official tariffs and OpenStreetMap. " +
                        "The cheapest is <b>${android.text.TextUtils.htmlEncode(c.name)}</b> at <b>${UiText.money(c.cost ?: 0.0)}</b>, ${walkMins(c.walkM)} min walk.")
                }
                val best = if (i.free && freeRows.isNotEmpty()) freeRows.minBy { it.walkM } else pk.best!!
                val cheapest = pk.cheapest!!
                val closest = pk.closest!!
                val cost = best.cost ?: 0.0
                val price = if (cost == 0.0) "free" else UiText.money(cost)
                val isDisc = best.details.any { it.contains("parking disc") }
                if (!(i.free && freeRows.isEmpty())) ex.answer((whenTxt?.let { "<b>${it.replaceFirstChar { c -> c.uppercase() }}</b>: p" } ?: "P") + "ark at <b>${android.text.TextUtils.htmlEncode(best.name)}</b>: <b>$price</b> for $hLabel" +
                    (if (isDisc && best.details.any { it.startsWith("disc needed") }) " with a <b>parking disc</b>" else "") +
                    ", ${walkMins(best.walkM)} min walk" +
                    (best.live?.let { ", ${android.text.TextUtils.htmlEncode(it.replace("🟢 ", "").lowercase(Locale.ROOT))}" } ?: "") +
                    (if (cost == 0.0 && best.details.any { it.startsWith("free ") }) " (outside paid hours ${whenWord()})" else "") + "." +
                    (best.rules?.let { "<br><small>${android.text.TextUtils.htmlEncode(it)}</small>" } ?: ""))
                ex.add(heroTile((if (i.free && freeRows.isNotEmpty()) "Free for $hLabel" else "Best balance") + (whenTxt?.let { " · $it" } ?: ""), if (cost == 0.0) "Free" else UiText.money(cost), best.name,
                    listOfNotNull(best.priceText, best.live, "${walkMins(best.walkM)} min walk").joinToString(" · ") + "\n" + confidenceTag(best.confidence),
                    listOf("Navigate" to { navigate(best.lat, best.lon, best.name) },
                        "See all" to { setConvo(false); parkHours.check(when { hk <= 1.5 -> R.id.h1; hk <= 3 -> R.id.h2; hk <= 6 -> R.id.h4; else -> R.id.h24 }); setGoMode("park"); renderPark() })))
                val minis = ArrayList<View>()
                if (cheapest !== best) minis.add(cardTile("Cheaper", CYAN, if (cheapest.cost == 0.0) "Free" else UiText.money(cheapest.cost ?: 0.0),
                    "${cheapest.name} · ${walkMins(cheapest.walkM)} min walk", { navigate(cheapest.lat, cheapest.lon, cheapest.name) }))
                if (closest !== best && closest !== cheapest) minis.add(cardTile("Closest", AMBER, if (closest.cost == 0.0) "Free" else UiText.money(closest.cost ?: 0.0),
                    "${closest.name} · ${Geo.format(closest.distanceM)}", { navigate(closest.lat, closest.lon, closest.name) }))
                if (minis.isNotEmpty()) ex.add(tileRow(*minis.toTypedArray()))
                // ⚡ Charge while you park? Verdict against home.
                val slot = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
                ex.add(slot)
                chargeHereVerdict(best.lat, best.lon, cost, hk, startCal, z, g) { v -> slot.addView(v) }
                run {
                    run {
                        ex.add(followUps(listOf(
                            "Park and charge near ${placeQ(place)} for ${if (hk == 10.0) "the whole day" else NlZones.dur((hk * 60).toInt())}",
                            "Park near ${placeQ(place)} for ${if (hk >= 4) "1 hour" else "4 hours"}",
                            if (i.free) "Park near ${placeQ(place)} for 30 minutes" else "Free parking near ${placeQ(place)} for 30 minutes",
                            "Park near ${placeQ(place)} all day",
                            "Cheapest charger near ${placeQ(place)}",
                        )))
                        ex.add(actionChips(listOf("📝 Add what you see here" to {
                            addTipDialog(place.lat, place.lon, if (place.name == "you") "your location" else place.name) { convoAsk(i.raw) }
                        })))
                    }
                }
            }
        }
    }
}

internal fun MainActivity.convoTrip(i: AskIntent, ex: Exchange) {
    val dest = i.place
    if (dest == null) {
        ex.answer("Where are you going? For example:")
        ex.add(followUps(listOf("Will I make it to Amsterdam and back?", "Will I make it to Utrecht with 40%?")))
        return
    }
    fun origin(cb: (Place) -> Unit) {
        val m = Store.mainFav(this)
        val fallback = if (m != null) Place(m.name, m.lat, m.lon) else Place("Utrecht", 52.0907, 5.1214)
        if (hasLocationPermission()) getLocation { loc -> cb(if (loc != null) Place("you", loc.latitude, loc.longitude) else fallback) } else cb(fallback)
    }
    val prev = lastPlace
    var alts: List<String> = emptyList()
    origin { from ->
        ex.busy("Planning the route and charging stops…")
        net.execute {
            try {
                val to = (if (AskRules.isBackRef(dest)) prev else null)
                    ?: AskRules.profileKey(dest)?.let { k -> Store.place(this, k)?.let { Place(k, it.lat, it.lon) } }
                    ?: PlaceFinder.find(dest).let { r ->
                        alts = r.choices.filter { it !== r.best }.map { it.label }.take(if (r.sure) 1 else 3)
                        r.best?.toPlace()
                    } ?: throw IllegalStateException()
                lastPlace = Place(to.name.substringBefore(","), to.lat, to.lon)
                val route = Routing.route(from, to)
                val temp = Weather.currentTempC(from.lat, from.lon)
                ui.post {
                    val car = currentCar() ?: Cars.list[0]
                    val have = (i.battery ?: sliderFrom.value.toInt()).toDouble()
                    val reserve = if (tripBufferReady) tripBuffer.value.toDouble() else 10.0
                    val est = RangeModel.estimate(car, route, i.roundTrip, temp ?: 15.0, 1.0)
                    val need = est.pctUsed + reserve
                    val left = have - est.pctUsed
                    val ok = left >= reserve
                    val km = route.distanceKm * if (i.roundTrip) 2 else 1
                    val name = to.name.substringBefore(",")
                    val back = if (i.roundTrip) "get home" else "arrive"
                    val tempTxt = temp?.let { String.format(Locale.US, " at %.0f°C", it) } ?: ""
                    if (ok) ex.answer(String.format(Locale.US, "<b>Yes.</b> You'll %s with about <b>%.0f%%</b>. The %s is about %.0f km and uses around %.0f%%%s.",
                        back, left, if (i.roundTrip) "round trip" else "drive", km, est.pctUsed, tempTxt))
                    else ex.answer(String.format(Locale.US, "<b>Not on %.0f%%.</b> The %s is about %.0f km and needs around <b>%.0f%%</b>%s, keeping %.0f%% spare.",
                        have, if (i.roundTrip) "round trip" else "drive", km, need, tempTxt, reserve))
                    ex.add(text("To " + to.name, 13f, MUTED))
                    ex.add(gaugeTile(need, have, car))
                    ex.add(tileRow(
                        cardTile("Distance", MUTED, String.format(Locale.US, "%.0f km", km), if (i.roundTrip) "round trip" else "one way"),
                        cardTile("Weather", MUTED, temp?.let { String.format(Locale.US, "%.0f°C", it) } ?: "–", if (est.tempPct > 0) "−${est.tempPct}% range" else "no cold penalty"),
                        cardTile("Drive", MUTED, UiText.duration(route.durationH), if (i.roundTrip) "each way" else "one way"),
                    ))
                    val m = Store.mainFav(this)
                    if (!ok && m != null) {
                        val target = (Math.ceil((need + 5) / 5) * 5).coerceAtMost(100.0)
                        if (need <= 100) {
                            val h = ChargeSession.estimateHours(car, m.powerKw, m.fast, have, target)
                            val t = Tariffs.lookupIfLoaded(m.tariffIds, m.powerKw)
                            val kwh = (target - have) / 100 * car.usableKwh / 0.9
                            val st = Store.status(this, m.id)
                            ex.add(heroTile("Charge at ${m.name} first", "to ${target.toInt()}%",
                                UiText.duration(h) + (t?.let { " · ~" + UiText.money(kwh * it.perKwh + it.startFee) } ?: ""),
                                UiText.short(st) + (t?.let { " · " + UiText.price(it) } ?: ""),
                                listOf("Start charging" to { sliderTo.value = snap(target.toFloat()); startSessionDialog(m.name, m.lat, m.lon, m.powerKw, m.fast, t) },
                                    "Alert when free" to { if (!Store.isWatched(this, m.id)) toggleWatch(m); toast("🔔 I'll tell you when ${m.name} is free") })))
                        } else {
                            val ex2 = Exchange("", SceneView.Kind.DRIVE, heading = "Charging stops to $name")
                            convoThread.addView(ex2.box)
                            planStops(ex2, car, route, have, reserve, temp ?: 15.0, 1.0, i.roundTrip)
                        }
                    }
                    ex.add(tileRow(
                        cardTile("At $name", CYAN, null, "Cheapest parking", { convoAsk("Park near $name for 2 hours") }),
                        cardTile("At $name", NEON, null, "Chargers there", { convoAsk("Cheapest charger near $name") }),
                    ))
                    ex.add(followUps(alts.map { "Will I make it to ${it.substringBefore(",").trim()}, ${it.substringAfterLast(",").trim()}${if (i.roundTrip) " and back" else ""} with ${have.toInt()}%?" } + listOfNotNull(
                        if (i.roundTrip) "Will I make it to $name with ${have.toInt()}%?" else "Will I make it to $name and back with ${have.toInt()}%?",
                        "Will I make it to $name${if (i.roundTrip) " and back" else ""} with ${(have + 20).coerceAtMost(100.0).toInt()}%?",
                    )))
                }
            } catch (e: Exception) {
                ui.post { ex.answer("I couldn't plan a route to <b>${android.text.TextUtils.htmlEncode(dest)}</b>. Check the name or your connection.") }
            }
        }
    }
}

internal fun MainActivity.convoChargeTime(i: AskIntent, ex: Exchange) {
    val car = currentCar() ?: Cars.list[0]
    val m = Store.mainFav(this)
    val from = (i.battery ?: if (sliderFromReady) sliderFrom.value.toInt() else 30).toDouble()
    var to = (i.target ?: sliderTo.value.toInt()).toDouble()
    if (to <= from) to = Math.min(100.0, Math.max(80.0, from + 10))
    val power = m?.powerKw ?: 11.0
    val h = ChargeSession.estimateHours(car, power, m?.fast ?: false, from, to)
    val t = m?.let { Tariffs.lookupIfLoaded(it.tariffIds, it.powerKw) }
    val kwh = (to - from) / 100 * car.usableKwh / 0.9
    val where = m?.name ?: "an 11 kW charger"
    val cost = t?.let { UiText.money(kwh * it.perKwh + it.startFee) }
    ex.answer(String.format(Locale.US, "From %.0f%% to %.0f%% at <b>%s</b> takes about <b>%s</b>%s.", from, to,
        android.text.TextUtils.htmlEncode(where), UiText.duration(h), cost?.let { " and costs about <b>$it</b>" } ?: ""))
    ex.add(heroTile("${car.name} · ${UiText.power(power)}", UiText.duration(h),
        String.format(Locale.US, "%.0f → %.0f%% · %.1f kWh", from, to, kwh), cost?.let { "about $it incl. ~10% losses" } ?: "",
        if (m != null) listOf("Start charging" to { sliderFrom.value = snap(from.toFloat()); sliderTo.value = snap(to.toFloat()); startSessionDialog(m.name, m.lat, m.lon, m.powerKw, m.fast, t) }) else emptyList()))
    ex.add(followUps(listOf("How long to charge to 100%?", "How long from 20% to 80%?", "Cheapest charger near me")))
}

internal fun MainActivity.convoPlaces(i: AskIntent, ex: Exchange, mode: Places.Mode) {
    val session = ChargeSession.get(this)
    val useSession = i.place == null && session != null
    val go = { center: Place ->
        val app = applicationContext
        val cuisine = i.topic?.takeIf { mode == Places.Mode.EAT && it != "coffee" && it != "shop" }
        val asked = i.radiusM
        val radius0 = asked ?: when (mode) { Places.Mode.COFFEE -> 600.0; Places.Mode.EAT -> 800.0; Places.Mode.SHOP -> 1000.0; Places.Mode.DO -> 2000.0 }
        ex.busy("Looking around…")
        net.execute {
            // A specific cuisine: search only that cuisine, and widen step by step until something turns up.
            var radius = radius0
            var pois: List<Poi>? = null
            val steps = if (cuisine != null && asked == null) listOf(radius0, 2000.0, 5000.0, 10_000.0) else listOf(radius0)
            for (r0 in steps) {
                radius = r0
                pois = try { Places.near(app, center.lat, center.lon, r0, mode, cuisine) } catch (e: Exception) { pois }
                if (!pois.isNullOrEmpty()) break
            }
            val chJob = net.submit<List<Found>> {
                if (useSession) emptyList() else try {
                    NdwApi.around(center.lat, center.lon, Math.min(radius, 5000.0) + 400).filter { !it.fast && it.available > 0 }
                        .map { s -> Found(s, Geo.distanceM(center.lat, center.lon, s.lat, s.lon), Tariffs.lookup(app, s.tariffIds, s.powerKw)) }
                } catch (e: Exception) { emptyList() }
            }
            val chargers = try { chJob.get() } catch (e: Exception) { emptyList() }
            val widened = if (radius > radius0) radius else null
            ui.post { showPlaces(i, ex, mode, center, pois, chargers, if (useSession) session else null, widened) }
        }
    }
    if (useSession) go(Place(session!!.name, session.lat, session.lon)) else convoPlace(i, ex) { go(it) }
}

internal fun MainActivity.showPlaces(i: AskIntent, ex: Exchange, mode: Places.Mode, center: Place, all: List<Poi>?, chargers: List<Found>,
                       session: ChargeSession.Session?, widened: Double? = null) {
    if (all == null) {
        ex.answer("I couldn't reach the map data right now. Please try again in a minute.")
        ex.add(text("Reason: ${Overpass.friendly()}.", 12f, MUTED))
        return
    }
    val cuisine = i.topic?.takeIf { it != "coffee" && it != "shop" }
    var list = all
    var note = ""
    if (cuisine != null && mode == Places.Mode.EAT) {
        val m = all.filter { Places.matchesCuisine(it, cuisine.replace('_', ' ')) }
        if (m.isNotEmpty()) list = m else note = " I found no ${cuisine.replace('_', ' ')} places, so here's the rest."
    }
    if (widened != null && cuisine != null) {
        note = " (Nothing ${cuisine.replace('_', ' ')} closer, so I searched up to ${Geo.format(widened)}.)"
    }
    val what = when (mode) {
        Places.Mode.COFFEE -> "coffee"; Places.Mode.SHOP -> "shops"; Places.Mode.DO -> "things to do"
        Places.Mode.EAT -> cuisine?.let { "${it.replace('_', ' ')} food" } ?: "places to eat"
    }
    if (list.isEmpty()) {
        ex.answer("I couldn't find $what ${nearText(center)}.")
        ex.add(followUps(listOf("Things to do near ${placeQ(center)}", "Places to eat near ${placeQ(center)}")))
        return
    }
    val stayH = i.hours ?: if (mode == Places.Mode.DO) 1.5 else if (mode == Places.Mode.EAT) 1.0 else 0.5
    val car = currentCar() ?: Cars.list[0]
    fun gainPct(powerKw: Double, fast: Boolean) =
        if (fast) 0.0 else (Math.min(powerKw, car.acKw) * 0.9 * stayH / car.usableKwh * 100).coerceAtMost(100.0)
    fun chargerFor(p: Poi): Pair<Found, Double>? = chargers
        .map { it to Geo.distanceM(p.lat, p.lon, it.s.lat, it.s.lon) }
        .filter { it.second <= 400 }
        .minWithOrNull(compareBy({ it.first.tariff?.effective(it.first.s.powerKw) ?: 99.0 }, { it.second }))
    val atCal = i.at?.let { ms -> Calendar.getInstance().apply { timeInMillis = ms } }
    fun stateOf(p: Poi) = if (atCal == null) p.openState else Hours.state(p.hours, atCal)
    val openRank = { p: Poi -> when (stateOf(p).open) { true -> 0; null -> 1; false -> 2 } }
    // No cuisine asked: your favourite cuisines first (from onboarding).
    val favs = if (mode == Places.Mode.EAT && cuisine == null) Store.cuisines(this) else emptyList()
    val loved = { p: Poi -> favs.any { Places.matchesCuisine(p, it.replace('_', ' ')) } }
    val ranked = list.sortedWith(compareBy<Poi>(openRank, { if (loved(it)) 0 else 1 },
        { if (session != null || chargerFor(it) != null) 0 else 1 }, { it.distanceM }))
    val best = ranked.first()
    val bestCh = if (session == null) chargerFor(best) else null
    val st = stateOf(best)
    val esc = { s: String -> android.text.TextUtils.htmlEncode(s) }
    val kind = listOfNotNull(best.detail ?: best.kind).joinToString()
    val verb = when (mode) { Places.Mode.DO -> "visit"; Places.Mode.COFFEE -> "grab a coffee at"; Places.Mode.SHOP -> "pop into"; else -> "eat at" }
    val head = StringBuilder()
    if (session != null) {
        val left = (session.eta - System.currentTimeMillis()) / 3_600_000.0
        head.append(if (left > 0) "Your car is ready around <b>${UiText.time(session.eta)}</b>, so you have ${UiText.duration(left)}. " else "Your car should be ready. ")
        head.append("You could $verb <b>${esc(best.name)}</b> ($kind, ${walkMins(est(best.distanceM))} min walk, ${st.text}).")
    } else if (bestCh != null) {
        head.append("${verb.replaceFirstChar { it.uppercase() }} <b>${esc(best.name)}</b> ($kind, ${st.text}) and charge ${walkMins(est(bestCh.second))} min away on ")
        head.append("<b>${esc(bestCh.first.s.address)}</b> at <b>${UiText.priceShort(bestCh.first.tariff)}/kWh</b>")
        val g = gainPct(bestCh.first.s.powerKw, bestCh.first.s.fast)
        if (g >= 1) head.append(String.format(Locale.US, ": about <b>+%.0f%%</b> in %s", g, UiText.duration(stayH)))
        head.append(".")
    } else {
        head.append("${verb.replaceFirstChar { it.uppercase() }} <b>${esc(best.name)}</b> ($kind, ${walkMins(est(best.distanceM))} min walk, ${st.text}).")
        if (chargers.isEmpty() && session == null) head.append(" No free charger close to it right now.")
    }
    if (favs.isNotEmpty() && loved(best)) head.append(" It's one of your favourite cuisines.")
    else if (favs.isNotEmpty() && ranked.none(loved)) head.append(" None of your favourite cuisines nearby right now.")
    head.append(note)
    ex.answer(head.toString())

    val label = when (mode) {
        Places.Mode.DO -> if (session != null) "While you charge" else "Do while you charge"
        Places.Mode.COFFEE -> "Coffee while you charge"; Places.Mode.SHOP -> "Shop while you charge"
        else -> "Eat while you charge"
    }
    val sub = listOfNotNull(kind, st.text, "${walkMins(est(best.distanceM))} min walk").joinToString(" · ")
    val actions = ArrayList<Pair<String, () -> Unit>>()
    if (bestCh != null) {
        val c = bestCh.first
        actions.add("Go charge there" to { navigate(c.s.lat, c.s.lon, c.s.address) })
        actions.add("I'm charging here" to { startSessionDialog(c.s.address, c.s.lat, c.s.lon, c.s.powerKw, c.s.fast, c.tariff) })
    } else {
        actions.add("Walk there" to { navigate(best.lat, best.lon, best.name) })
        best.website?.let { w -> actions.add("Website" to { try { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(if (w.startsWith("http")) w else "https://$w"))) } catch (_: Exception) {} }) }
    }
    ex.add(heroTile(label, best.name, sub,
        bestCh?.let { (c, d) -> "⚡ ${c.s.address} · ${Geo.format(d)} from it · ${UiText.priceShort(c.tariff)}/kWh · ${c.s.available} free" } ?: "",
        actions))

    val more = ranked.drop(1).take(4)
    more.chunked(2).forEach { pair ->
        ex.add(tileRow(*pair.map { p ->
            val ps = stateOf(p)
            val ch = if (session == null) chargerFor(p) else null
            cardTile(p.detail ?: p.kind, if (ps.open == true) NEON else if (ps.open == false) AMBER else CYAN, null,
                "${p.name}\n${ps.text} · ${walkMins(est(p.distanceM))} min walk" + (ch?.let { "\n⚡ ${UiText.priceShort(it.first.tariff)} · ${Geo.format(it.second)}" } ?: ""),
                { navigate(p.lat, p.lon, p.name) })
        }.toTypedArray()))
    }
    ex.add(text("Places from OpenStreetMap: no ratings or prices. Check hours before you go.", 12f, MUTED))
    val q = placeQ(center)
    ex.add(followUps(listOfNotNull(
        if (mode != Places.Mode.DO) "Things to do near $q" else "Places to eat near $q",
        if (mode != Places.Mode.COFFEE) "Coffee near $q" else "Supermarket near $q",
        if (cuisine == null && mode == Places.Mode.EAT) "${(Store.cuisines(this).firstOrNull() ?: "indian").replace('_', ' ').replaceFirstChar { it.uppercase() }} food near $q" else null,
        if (session == null) "Park near $q for 2 hours" else null,
    )))
}

internal fun MainActivity.convoSession(i: AskIntent, ex: Exchange) {
    i.battery?.let { sliderFrom.value = snap(it.toFloat()).coerceAtMost(95f) }
    i.target?.let { sliderTo.value = snap(it.toFloat()).coerceAtLeast(5f) }
    val m = Store.mainFav(this)
    ex.answer("Let's track your charge. Confirm your battery and target, and I'll notify you when it's done.")
    if (m != null) startSessionDialog(m.name, m.lat, m.lon, m.powerKw, m.fast, Tariffs.lookupIfLoaded(m.tariffIds, m.powerKw))
    else pickChargerForSession()
}
