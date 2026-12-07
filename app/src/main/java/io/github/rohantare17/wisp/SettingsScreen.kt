package io.github.rohantare17.wisp

import io.github.rohantare17.wisp.app.AppActivity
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


internal fun MainActivity.gearButton(): ImageButton = ImageButton(this).apply {
    setImageResource(R.drawable.ic_settings)
    contentDescription = "Settings"
    background = bg(SURF, 999)
    setColorFilter(pal.text)
    setOnClickListener { haptic(it, light = true); openSettings() }
}

internal fun MainActivity.openSettings() {
    settingsOpen = true
    settingsBack.isEnabled = true
    settingsRoot.visibility = View.VISIBLE
    convoRoot.visibility = View.GONE
    findViewById<View>(R.id.tabs).visibility = View.GONE
    nav.visibility = View.GONE
    settingsRoot.alpha = 0f
    settingsRoot.animate().alpha(1f).setDuration(260).start()
    renderVoiceInfo()
}

internal fun MainActivity.closeSettings() {
    settingsOpen = false
    settingsBack.isEnabled = false
    settingsRoot.visibility = View.GONE
    applyMode()
    renderHome()
}

internal fun MainActivity.themeCard(t: Palette): View {
    val selected = t.id == pal.id
    val card = MaterialCardView(this)
    card.radius = dp(22).toFloat()
    card.cardElevation = 0f
    card.setCardBackgroundColor(t.bg)
    card.strokeWidth = dp(if (selected) 3 else 1)
    card.strokeColor = if (selected) t.primary else t.outline
    val box = vbox(8)
    box.setPadding(dp(12), dp(12), dp(12), dp(12))
    val tile = vbox()
    tile.background = bg(t.primary, 14)
    tile.setPadding(dp(10), dp(8), dp(10), dp(8))
    tile.addView(text("€0.35", 18f, t.onPrimary, "sans-serif-black"))
    tile.addView(text("2 free", 11f, t.onPrimary))
    box.addView(tile)
    val dots = LinearLayout(this)
    listOf(t.accent, t.accent2, t.accent3).forEach { col ->
        dots.addView(View(this).apply { background = bg(col, 999) }, LinearLayout.LayoutParams(dp(14), dp(14)).also { it.marginEnd = dp(5) })
    }
    box.addView(dots)
    box.addView(text(t.name, 13f, t.text, bold = true))
    box.addView(text(if (selected) "In use" else "Tap to use", 11f, t.muted))
    card.addView(box)
    card.contentDescription = "${t.name} theme" + if (selected) ", in use" else ""
    card.setOnClickListener {
        if (t.id == pal.id) return@setOnClickListener
        haptic(it)
        Palette.set(this, t.id)
        Store.prefs(this).edit().putBoolean("reopen_settings", true).apply()
        recreate()
    }
    return card
}

// ---------- Settings → Offline cities ----------
internal fun MainActivity.cityStatus(city: Store.OfflineCity): String {
    Store.cityInfo(this, city.gm)?.let { (t, n) ->
        val age = System.currentTimeMillis() - t
        val f = java.text.SimpleDateFormat(if (age < Http.DAY) "HH:mm" else "d MMM HH:mm", Locale.US).format(java.util.Date(t))
        return (if (age < 2 * Http.DAY) "✓ Updated " else "🕓 Updated ") + (if (age < Http.DAY) "today $f" else f) + " · $n zones"
    }
    if (NlZones.hasBundled(this, city.gm)) return "🕓 Packed with the app" + (NlZones.bundledDate(this)?.let { ", $it" } ?: "")
    return "⚠ Not downloaded yet"
}

internal fun MainActivity.cacheSizeText(): String {
    val dir = java.io.File(cacheDir, "http")
    val mb = (listOf(dir, java.io.File(cacheDir, "bgt")).sumOf { d -> d.listFiles()?.sumOf { it.length() } ?: 0L }) / 1_048_576.0
    return String.format(Locale.US, "Saved data: %.1f MB", mb)
}

internal fun MainActivity.offlineCitiesCard(): View {
    val card = vbox(8)
    card.background = bg(SURF, 22)
    card.setPadding(dp(16), dp(14), dp(16), dp(14))
    val rows = vbox(2)
    val statusViews = HashMap<String, TextView>()
    fun render() {
        rows.removeAllViews(); statusViews.clear()
        val list = Store.offlineCities(this)
        list.forEachIndexed { idx, city ->
            val row = LinearLayout(this).apply { gravity = android.view.Gravity.CENTER_VERTICAL }
            val cb = com.google.android.material.checkbox.MaterialCheckBox(this)
            cb.isChecked = city.on
            cb.setOnCheckedChangeListener { _, on ->
                val l = Store.offlineCities(this).toMutableList(); l[idx] = l[idx].copy(on = on); Store.saveOfflineCities(this, l)
            }
            val texts = vbox()
            texts.addView(text(city.name, 16f, Color.WHITE, bold = true))
            val st = text(cityStatus(city), 12f, MUTED); texts.addView(st); statusViews[city.gm] = st
            row.addView(cb); row.addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            val del = text("✕", 16f, MUTED).apply { setPadding(dp(12), dp(8), dp(4), dp(8)); contentDescription = "Remove ${city.name}" }
            del.setOnClickListener { Store.saveOfflineCities(this, Store.offlineCities(this).filterIndexed { i, _ -> i != idx }); render() }
            row.addView(del)
            rows.addView(row)
        }
    }
    render()
    card.addView(rows)

    val add = text("+ Add a city", 14f, NEON).apply { setPadding(dp(4), dp(8), dp(4), dp(8)) }
    add.setOnClickListener {
        val input = EditText(this).apply { hint = "e.g. Rotterdam"; setSingleLine() }
        val box = FrameLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(input) }
        MaterialAlertDialogBuilder(this).setTitle("Add a city").setView(box)
            .setPositiveButton("Add") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isEmpty()) return@setPositiveButton
                toast("Looking up $name…")
                io.execute {
                    val found = try { PlaceFinder.find("$name Netherlands").best } catch (e: Exception) { null }
                    val gm = found?.let { try { NlZones.municipality(applicationContext, it.lat, it.lon) } catch (e: Exception) { null } }
                    ui.post {
                        if (found == null || gm == null) { toast("Couldn't find $name in the Netherlands"); return@post }
                        val l = Store.offlineCities(this)
                        if (l.any { it.gm == gm }) { toast("$name is already in your list"); return@post }
                        Store.saveOfflineCities(this, l + Store.OfflineCity(name.replaceFirstChar { it.uppercase() }, gm, found.lat, found.lon, true))
                        render(); toast("Added. Tap Download now to get it today.")
                    }
                }
            }.setNegativeButton("Cancel", null).show()
    }
    card.addView(add)

    val progress = LinearProgressIndicator(this).apply { isIndeterminate = false; max = 100; visibility = View.GONE }
    val size = text(cacheSizeText(), 12f, MUTED)
    val dl = pillButton("Download now", true, NEON, INK) {}
    dl.setOnClickListener {
        val cities = Store.offlineCities(this).filter { it.on }
        if (cities.isEmpty()) { toast("Tick at least one city"); return@setOnClickListener }
        dl.isEnabled = false; progress.visibility = View.VISIBLE; progress.setProgressCompat(3, true)
        cities.forEach { statusViews[it.gm]?.text = "Waiting…" }
        io.execute {
            var ok = 0
            cities.forEachIndexed { i, city ->
                ui.post { statusViews[city.gm]?.text = "Downloading…" }
                val res = try { Store.setCityInfo(applicationContext, city.gm, NlZones.download(applicationContext, city.gm, force = true)); null } catch (e: Exception) { e.message ?: "failed" }
                if (res == null) { ui.post { statusViews[city.gm]?.text = "Free street parking…" }; FreeSpots.prefetch(applicationContext, city.lat, city.lon, 1000.0) }
                if (res == null) ok++
                ui.post {
                    statusViews[city.gm]?.text = if (res == null) cityStatus(city) else "⚠ $res. Check your VPN or connection."
                    progress.setProgressCompat((i + 1) * 100 / cities.size, true)
                }
            }
            ui.post {
                dl.isEnabled = true; progress.visibility = View.GONE; size.text = cacheSizeText()
                toast(if (ok == cities.size) "All ${cities.size} cities are on your phone" else "$ok of ${cities.size} downloaded")
            }
        }
    }
    card.addView(dl, lp(top = 4))
    card.addView(progress)

    card.addView(text("Update automatically", 13f, MUTED, bold = true), lp(top = 6))
    val auto = ChipGroup(this).apply { isSingleSelection = true; isSelectionRequired = true }
    listOf("wifi" to "Daily on Wi-Fi", "any" to "Daily, any network", "off" to "Off").forEach { (id, label) ->
        val c = Chip(this).apply { isCheckable = true; text = label; isChecked = Store.cityAuto(act) == id }
        c.setOnClickListener {
            Store.prefs(this).edit().putString("cityAuto", id).apply()
            Scheduler.cities(this, androidx.work.ExistingPeriodicWorkPolicy.REPLACE)
        }
        auto.addView(c)
    }
    card.addView(auto)

    val sizeRow = LinearLayout(this).apply { gravity = android.view.Gravity.CENTER_VERTICAL }
    sizeRow.addView(size, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
    val clear = text("Clear", 13f, NEON).apply { setPadding(dp(12), dp(8), dp(4), dp(8)) }
    clear.setOnClickListener {
        listOf("http", "bgt").forEach { d -> java.io.File(cacheDir, d).listFiles()?.forEach { it.delete() } }
        Store.offlineCities(this).forEach { Store.prefs(this).edit().remove("cityInfo_${it.gm}").apply() }
        size.text = cacheSizeText(); render(); toast("Saved data cleared")
    }
    sizeRow.addView(clear)
    card.addView(sizeRow, lp(top = 4))
    return card
}

internal fun MainActivity.profileCard(): View {
    val card = vbox(6)
    card.background = bg(SURF, 22)
    card.setPadding(dp(18), dp(16), dp(18), dp(16))
    val name = Store.userName(this).ifBlank { "Add your name" }
    card.addView(text(name, 22f, Color.WHITE, "sans-serif-black"))
    val car = currentCar()
    fun line(label: String, value: String) = text(android.text.Html.fromHtml("<b>$label</b>  $value", android.text.Html.FROM_HTML_MODE_COMPACT), 14f, MUTED)
    card.addView(line("Car", car?.let { String.format(Locale.US, "%s · %.1f kWh · %.0f kW AC", it.name, it.usableKwh, it.acKw) } ?: "not set"))
    card.addView(line("Home", Store.place(this, "home")?.name ?: "not set"))
    card.addView(line("Work", Store.place(this, "work")?.name ?: "not set"))
    card.addView(line("Main charger", Store.mainFav(this)?.name ?: "not set"))
    card.addView(line("Charge card", ChargeCards.ALL.firstOrNull { it.id == Store.chargeCard(this) }?.let { "${it.name} · ${it.note}" } ?: "not set"))
    card.addView(line("Food", Store.cuisines(this).joinToString(", ") { it.replaceFirstChar { c -> c.uppercase() } }.ifBlank { "not set" }))
    card.addView(pillButton("Edit profile", true, NEON, INK) { startActivity(Intent(this, OnboardingActivity::class.java)) }, lp(top = 8))
    return card
}

internal fun MainActivity.section(title: String, sub: String? = null): View {
    val v = vbox(2)
    v.addView(text(title, 18f, Color.WHITE, "sans-serif-black"))
    if (sub != null) v.addView(text(sub, 13f, MUTED))
    v.layoutParams = lp(top = 24)
    return v
}

internal fun MainActivity.buildSettings() {
    val root = findViewById<LinearLayout>(R.id.root)
    settingsRoot = FrameLayout(this)
    settingsRoot.setBackgroundColor(BG)
    settingsRoot.visibility = View.GONE
    root.addView(settingsRoot, 0, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
    if (pal.id != "indigo") settingsRoot.addView(AmbientView(this, pal, false), FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
    val scroll = NestedScrollView(this)
    settingsRoot.addView(scroll, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
    val col = vbox()
    col.setPadding(dp(16), dp(8), dp(16), dp(40))
    scroll.addView(col)

    val head = LinearLayout(this)
    head.gravity = android.view.Gravity.CENTER_VERTICAL
    val back = ImageButton(this)
    back.setImageResource(R.drawable.ic_back)
    back.background = null
    back.contentDescription = "Back"
    back.setColorFilter(pal.text)
    back.setOnClickListener { closeSettings() }
    head.addView(back, LinearLayout.LayoutParams(dp(48), dp(48)))
    head.addView(text("Settings", 28f, Color.WHITE, "sans-serif-black"), lp(0, weight = 1f).also { it.marginStart = dp(4) })
    col.addView(head)

    col.addView(section("You"))
    col.addView(profileCard(), lp(top = 10))

    col.addView(section("Theme", "Changes colours, animations and the background."))
    val row = LinearLayout(this)
    Palette.ALL.forEachIndexed { n, t ->
        row.addView(themeCard(t), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).also { if (n > 0) it.marginStart = dp(10) })
    }
    col.addView(row, lp(top = 10))

    col.addView(section("Home screen", "What the app opens with. You can switch any time."))
    val modes = ChipGroup(this)
    modes.isSingleSelection = true
    modes.isSelectionRequired = true
    listOf("conversational" to "Conversational (ask anything)", "traditional" to "Traditional (tabs)").forEach { (id, label) ->
        val c = Chip(this).apply { isCheckable = true; isCheckedIconVisible = true }
        c.text = label
        c.isChecked = Store.prefs(this).getString("ui_mode", "conversational") == id
        c.setOnClickListener { Store.prefs(this).edit().putString("ui_mode", id).apply() }
        modes.addView(c)
    }
    col.addView(modes, lp(top = 8))

    // The new Compose app, growing screen by screen (docs/REVAMP.md).
    col.addView(section("Try the new app (preview)", "The rebuilt app in modern Android (Compose). Screens are added one by one; the current app stays until it does everything."))
    col.addView(pillButton("Open the new app", true, NEON, INK) {
        startActivity(android.content.Intent(this, AppActivity::class.java))
    }, lp(top = 10))

    col.addView(section("About Wisp", "Wisely parked. Free, no account, no ads. Every answer is built on open data:"))
    col.addView(text(ABOUT_CREDITS, 13f, MUTED).apply { setLineSpacing(0f, 1.25f); setTextIsSelectable(true) }, lp(top = 6))

    col.addView(section("Offline cities", "Parking rules and prices kept on your phone: searches answer instantly, and still work when RDW can't be reached."))
    col.addView(offlineCitiesCard(), lp(top = 10))

    // Move the existing settings (background check, prices, voice, tile and widget) here from Home.
    val card = findViewById<View>(R.id.always).let { var v: View = it; while (v !is MaterialCardView) v = v.parent as View; v }
    val home = card.parent as LinearLayout
    val idx = home.indexOfChild(card)
    val moving = (idx - 1 until home.childCount).map { home.getChildAt(it) }
    moving.forEach { home.removeView(it) }
    col.addView(section("Charging, data and voice"))
    moving.drop(1).forEach { v ->
        (v.layoutParams as? LinearLayout.LayoutParams)?.let { it.topMargin = Math.max(it.topMargin, dp(10)) }
        col.addView(v)
    }
    onBackPressedDispatcher.addCallback(this, settingsBack)
    if (Store.prefs(this).getBoolean("reopen_settings", false)) {
        Store.prefs(this).edit().remove("reopen_settings").apply()
        ui.post { openSettings() }
    }
}


/** Credits for every data source and open model the app uses (licences ask for it, and it's fair). */
internal const val ABOUT_CREDITS =
    "• Parking zones, tariffs and garages: RDW, Nationaal Parkeer Register (open data)\n" +
    "• Chargers, live availability and tariffs: NDW (Nationaal Dataportaal Wegverkeer, open data)\n" +
    "• Car parks, places to eat, walking routes and maps: © OpenStreetMap contributors (ODbL), via Overpass, Photon, Nominatim and the FOSSGIS OSRM router\n" +
    "• Parking spaces on streets: PDOK, Basisregistratie Grootschalige Topografie (BGT, CC BY 4.0); place search: PDOK Locatieserver\n" +
    "• Weather: Open-Meteo\n" +
    "• Voice: OpenAI Whisper (open model, runs offline on your phone) via whisper.cpp\n\n" +
    "Prices and rules can change: always check the signs on site."
