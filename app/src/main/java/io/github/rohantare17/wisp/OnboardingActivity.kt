package io.github.rohantare17.wisp

import android.Manifest
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.NestedScrollView
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.slider.Slider
import java.util.Locale
import java.util.concurrent.Executors

/**
 * First-run setup (and "Edit profile" later): name, car and battery, home/work and usual chargers, style.
 * Everything is stored on the phone only.
 */
class OnboardingActivity : AppCompatActivity() {
    private lateinit var pal: Palette
    private val ui = Handler(Looper.getMainLooper())
    private val net = Executors.newFixedThreadPool(3)
    private lateinit var content: FrameLayout
    private lateinit var dots: LinearLayout
    private lateinit var next: MaterialButton
    private lateinit var back: MaterialButton
    private var step = 0
    private val steps = 4

    // answers
    private var name = ""
    private var carIdx = 0
    private var otherName = ""
    private var kwh = 78f
    private var ac = 11f
    private var home: Place? = null
    private var work: Place? = null
    private val chosen = LinkedHashMap<String, Fav>()
    private var theme = "indigo"
    private var mode = "conversational"
    private val cuisines = LinkedHashSet<String>()
    private var card = ""
    private var homePrice = 0.0
    private var workFree = false

    private val CUISINE_CHOICES = listOf(
        "indian" to "Indian", "italian" to "Italian", "french" to "French", "mexican" to "Mexican", "chinese" to "Chinese",
        "japanese" to "Japanese", "sushi" to "Sushi", "thai" to "Thai", "vietnamese" to "Vietnamese", "indonesian" to "Indonesian",
        "surinamese" to "Surinamese", "turkish" to "Turkish", "greek" to "Greek", "lebanese" to "Lebanese", "spanish" to "Spanish",
        "pizza" to "Pizza", "burger" to "Burgers", "vegetarian" to "Vegetarian", "vegan" to "Vegan",
    )

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        pal = Palette.current(this)
        setTheme(pal.styleRes)
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        load()

        val root = FrameLayout(this)
        root.setBackgroundColor(pal.bg)
        if (pal.id != "indigo") root.addView(AmbientView(this, pal, pal.id == "winter"))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(col, FrameLayout.LayoutParams(-1, -1))

        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(20), dp(12), dp(12), 0) }
        dots = LinearLayout(this)
        top.addView(dots, LinearLayout.LayoutParams(0, -2, 1f))
        val skip = textButton().apply {
            text = if (Store.onboarded(this@OnboardingActivity)) "Close" else "Skip"
            setTextColor(pal.muted)
            setOnClickListener { finishSetup(save = Store.onboarded(this@OnboardingActivity).not()) }
        }
        top.addView(skip)
        col.addView(top)

        content = FrameLayout(this)
        col.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))

        val bar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(20), dp(8), dp(20), dp(20)) }
        back = textButton().apply {
            text = "Back"; setTextColor(pal.text)
            setOnClickListener { go(step - 1) }
        }
        next = MaterialButton(this).apply {
            textSize = 16f
            isAllCaps = false
            cornerRadius = dp(999)
            backgroundTintList = ColorStateList.valueOf(pal.primary)
            setTextColor(pal.onPrimary)
            setOnClickListener { go(step + 1) }
        }
        bar.addView(back)
        bar.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        bar.addView(next, LinearLayout.LayoutParams(dp(170), dp(56)))
        col.addView(bar)

        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            col.setPadding(0, b.top, 0, b.bottom)
            insets
        }
        setContentView(root)
        go(0, animate = false)
    }

    override fun onDestroy() { net.shutdownNow(); super.onDestroy() }

    private fun load() {
        name = Store.userName(this)
        carIdx = Store.carIndex(this)
        otherName = Store.otherCarName(this)
        val base = Cars.list.getOrNull(carIdx)
        kwh = Store.carKwh(this).takeIf { it > 0 } ?: base?.usableKwh?.toFloat() ?: (Store.customKwh(this).toFloatOrNull() ?: 60f)
        ac = Store.carAcKw(this).takeIf { it > 0 } ?: base?.acKw?.toFloat() ?: 11f
        home = Store.place(this, "home")
        work = Store.place(this, "work")
        Store.favs(this).forEach { chosen[it.id] = it }
        theme = pal.id
        mode = Store.prefs(this).getString("ui_mode", "conversational") ?: "conversational"
        cuisines.addAll(Store.cuisines(this))
        card = Store.chargeCard(this)
        homePrice = Store.homePrice(this)
        workFree = Store.workFreeParking(this)
    }

    // ---------- navigation ----------

    private fun go(to: Int, animate: Boolean = true) {
        hideKeyboard()
        if (to < 0) return
        if (to >= steps) { finishSetup(save = true); return }
        val forward = to >= step
        step = to
        val page = when (to) { 0 -> pageName(); 1 -> pageCar(); 2 -> pagePlaces(); else -> pageStyle() }
        val old = if (content.childCount > 0) content.getChildAt(0) else null
        content.addView(page)
        if (animate) {
            val dx = dp(60).toFloat() * if (forward) 1 else -1
            page.alpha = 0f; page.translationX = dx
            page.animate().alpha(1f).translationX(0f).setDuration(320).start()
            old?.animate()?.alpha(0f)?.translationX(-dx)?.setDuration(220)?.withEndAction { content.removeView(old) }?.start()
        } else old?.let { content.removeView(it) }
        back.visibility = if (to == 0) View.INVISIBLE else View.VISIBLE
        next.text = if (to == steps - 1) "Let's go" else "Next"
        dots.removeAllViews()
        for (i in 0 until steps) {
            val d = View(this)
            d.background = rounded(if (i <= to) pal.primary else pal.outline, 999)
            dots.addView(d, LinearLayout.LayoutParams(dp(if (i == to) 26 else 10), dp(10)).also { it.marginEnd = dp(6) })
        }
    }

    private fun finishSetup(save: Boolean) {
        if (save) {
            Store.setUserName(this, name)
            Store.setCarIndex(this, carIdx)
            if (carIdx >= Cars.list.size) { Store.setOtherCarName(this, otherName); Store.setCustomKwh(this, String.format(Locale.US, "%.1f", kwh)) }
            Store.setCarSpecs(this, kwh, ac)
            Store.setPlace(this, "home", home)
            Store.setPlace(this, "work", work)
            val favs = chosen.values.toList()
            if (favs.isNotEmpty()) {
                val existing = Store.favs(this).associateBy { it.id }
                Store.saveFavs(this, favs.map { existing[it.id] ?: it })
                if (Store.mainId(this) !in chosen.keys) Store.setMain(this, favs.first().id)
            }
            Store.prefs(this).edit().putString("ui_mode", mode).apply()
            Store.setCuisines(this, cuisines.toList())
            Store.setChargeCard(this, card)
            if (homePrice > 0) Store.setHomePrice(this, homePrice)
            Store.setWorkFreeParking(this, workFree)
            if (theme != pal.id) Palette.set(this, theme)
        }
        Store.setOnboarded(this)
        finish()
    }

    // ---------- small builders ----------

    private fun rounded(color: Int, r: Int, stroke: Int? = null) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(r).toFloat(); if (stroke != null) setStroke(dp(2), stroke)
    }

    private fun tv(s: CharSequence, sp: Float, color: Int = pal.text, bold: Boolean = false, black: Boolean = false) = TextView(this).apply {
        text = s; textSize = sp; setTextColor(color)
        if (black) typeface = Typeface.create("sans-serif-black", Typeface.NORMAL) else if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun page(title: String, sub: String, build: LinearLayout.() -> Unit): View {
        val scroll = NestedScrollView(this)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(16), dp(20), dp(24)) }
        col.addView(tv(title, 32f, black = true).apply { setLineSpacing(0f, 1.05f) })
        col.addView(tv(sub, 15f, pal.muted).apply { setPadding(0, dp(8), 0, dp(18)) })
        col.build()
        scroll.addView(col)
        return scroll
    }

    private fun field(hint: String, value: String, onChange: (String) -> Unit): EditText = EditText(this).apply {
        setText(value)
        this.hint = hint
        setHintTextColor(pal.muted)
        setTextColor(pal.text)
        textSize = 17f
        background = rounded(pal.surface, 18)
        setPadding(dp(18), dp(16), dp(18), dp(16))
        isSingleLine = true
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) = onChange(s?.toString().orEmpty())
        })
    }

    private fun pill(label: String, on: Boolean, click: () -> Unit) = MaterialButton(this).apply {
        text = label; isAllCaps = false; cornerRadius = dp(999); insetTop = 0; insetBottom = 0
        minHeight = dp(46)
        backgroundTintList = ColorStateList.valueOf(if (on) pal.primary else pal.surface)
        setTextColor(if (on) pal.onPrimary else pal.text)
        setOnClickListener { click() }
    }

    private fun textButton() = MaterialButton(this).apply {
        isAllCaps = false
        backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
        elevation = 0f; stateListAnimator = null
    }

    private fun lp(top: Int = 0) = LinearLayout.LayoutParams(-1, -2).also { it.topMargin = dp(top) }

    private fun hideKeyboard() {
        currentFocus?.let { getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(it.windowToken, 0) }
    }

    // ---------- step 1: name ----------

    private fun pageName() = page(if (Store.onboarded(this)) "Your profile" else "Hi! I'm your\nEV sidekick.",
        "I find cheap chargers, parking and food stops, and tell you if your battery will make it. First, what should I call you?") {
        addView(SceneView(this@OnboardingActivity, SceneView.Kind.DRIVE, pal), lp())
        addView(field("Your first name", name) { name = it }.apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            imeOptions = EditorInfo.IME_ACTION_NEXT
            setOnEditorActionListener { _, _, _ -> go(1); true }
        }, lp(16))
        addView(tv("Everything you enter stays on this phone.", 13f, pal.muted).apply { setPadding(dp(4), dp(10), 0, 0) })
    }

    // ---------- step 2: car ----------

    private fun pageCar(): View = page("Which car do you drive?", "This drives every range, charging-time and cost answer.") {
        val list = LinearLayout(this@OnboardingActivity).apply { orientation = LinearLayout.VERTICAL }
        val specs = LinearLayout(this@OnboardingActivity).apply { orientation = LinearLayout.VERTICAL }
        val otherField = field("Car make and model", otherName) { otherName = it }
        fun renderSpecs() {
            specs.removeAllViews()
            otherField.visibility = if (carIdx >= Cars.list.size) View.VISIBLE else View.GONE
            specs.addView(tv("Confirm your battery", 18f, black = true), lp(20))
            val label = tv("", 15f, pal.muted)
            fun upd() { label.text = String.format(Locale.US, "Usable capacity: %.1f kWh", kwh) }
            upd()
            specs.addView(label, lp(4))
            specs.addView(Slider(this@OnboardingActivity).apply {
                valueFrom = 20f; valueTo = 120f; stepSize = 0.5f
                value = (Math.round(kwh * 2) / 2f).coerceIn(20f, 120f)
                contentDescription = "Usable battery in kilowatt-hours"
                addOnChangeListener { _, v, _ -> kwh = v; upd() }
            })
            specs.addView(tv("Home/AC charging speed", 15f, pal.muted), lp(8))
            val row = LinearLayout(this@OnboardingActivity)
            listOf(7.4f, 11f, 22f).forEachIndexed { n, v ->
                row.addView(pill(if (v == 7.4f) "7.4 kW" else "${v.toInt()} kW", Math.abs(ac - v) < 0.1f) { ac = v; renderSpecs() },
                    LinearLayout.LayoutParams(0, dp(46), 1f).also { if (n > 0) it.marginStart = dp(8) })
            }
            specs.addView(row, lp(6))
            specs.addView(tv("Not sure? The pre-filled values match the car's spec sheet.", 12f, pal.muted), lp(10))
        }
        fun renderList(filter: String) {
            list.removeAllViews()
            val names = Cars.list.map { it.name } + Cars.OTHER
            val hits = Cars.search(filter)
            // Selected car first, then matches (all cars when not searching), then "Other".
            val shown = (listOf(carIdx).filter { filter.isBlank() || it in hits } + hits + Cars.list.size).distinct()
            if (filter.isNotBlank() && hits.isEmpty()) {
                list.addView(tv("No match for \"$filter\". Pick Other and type your car below.", 13f, pal.muted), lp(8))
            }
            shown.take(if (filter.isBlank()) names.size else 12).forEach { i ->
                val n = names[i]
                val sel = i == carIdx
                val card = MaterialCardView(this@OnboardingActivity).apply {
                    radius = dp(18).toFloat(); cardElevation = 0f
                    setCardBackgroundColor(if (sel) pal.primary else pal.surface)
                    strokeWidth = 0
                    isClickable = true; isFocusable = true
                }
                val inner = LinearLayout(this@OnboardingActivity).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(12), dp(16), dp(12)) }
                inner.addView(tv(n, 16f, if (sel) pal.onPrimary else pal.text, bold = true))
                Cars.list.getOrNull(i)?.let { c ->
                    inner.addView(tv(String.format(Locale.US, "%.0f kWh usable · %.0f kW AC · %.0f kW fast", c.usableKwh, c.acKw, c.dcKw), 13f, if (sel) pal.onPrimary else pal.muted))
                }
                card.addView(inner)
                card.setOnClickListener {
                    carIdx = i
                    Cars.list.getOrNull(i)?.let { c -> kwh = c.usableKwh.toFloat(); ac = c.acKw.toFloat() }
                    if (i >= Cars.list.size && otherName.isBlank() && filter.isNotBlank()) { otherName = filter.trim(); otherField.setText(otherName) }
                    renderList(filter); renderSpecs()
                }
                list.addView(card, lp(8))
            }
        }
        addView(field("Search ${Cars.list.size} cars, e.g. Ioniq", "") { renderList(it) }, lp())
        addView(list)
        addView(otherField, lp(10))
        addView(specs)
        renderList(""); renderSpecs()
    }

    // ---------- step 3: places and chargers ----------

    private fun pagePlaces(): View = page("Where do you usually charge?", "Then you can ask \"park near work tomorrow 9:00\" or \"cheapest charger near home\".") {
        val chargers = LinearLayout(this@OnboardingActivity).apply { orientation = LinearLayout.VERTICAL }
        fun loadChargers() {
            val around = listOfNotNull(home, work)
            chargers.removeAllViews()
            if (around.isEmpty()) {
                chosen.values.forEach { chargers.addView(chargerRow(it, null)) }
                return
            }
            chargers.addView(tv("Finding chargers near you…", 14f, pal.muted))
            val app = applicationContext
            net.execute {
                if (!Tariffs.hasData(app)) Tariffs.download(app)
                val found = around.flatMap { p ->
                    try {
                        NdwApi.around(p.lat, p.lon, 700.0).filter { !it.fast }
                            .map { Triple(it, Geo.distanceM(p.lat, p.lon, it.lat, it.lon), p.name) }
                    } catch (e: Exception) { emptyList() }
                }.distinctBy { it.first.id }
                    .sortedWith(compareBy({ Tariffs.lookup(app, it.first.tariffIds, it.first.powerKw)?.effective(it.first.powerKw) ?: 99.0 }, { it.second }))
                    .take(6)
                ui.post {
                    chargers.removeAllViews()
                    chosen.values.filter { f -> found.none { it.first.id == f.id } }.forEach { chargers.addView(chargerRow(it, null)) }
                    found.forEach { (s, d, near) ->
                        val t = Tariffs.lookupIfLoaded(s.tariffIds, s.powerKw)
                        chargers.addView(chargerRow(Fav.of(s), "${Geo.format(d)} from $near · ${UiText.price(t)} · ${s.available} of ${s.total} free"))
                    }
                    if (found.isEmpty()) chargers.addView(tv("No public chargers found within 700 m.", 14f, pal.muted))
                }
            }
        }
        addView(placeBlock("Home", "home", home) { home = it; loadChargers() })
        addView(placeBlock("Work", "work", work) { work = it; loadChargers() }, lp(14))
        addView(tv("How do you pay for charging?", 18f, black = true), lp(22))
        addView(tv("Your charge card decides the price, not the charger. I'll use its public rates.", 13f, pal.muted), lp(4))
        val cardNote = tv("", 13f, pal.primary)
        val cards = com.google.android.material.chip.ChipGroup(this@OnboardingActivity)
        cards.isSingleSelection = true
        ChargeCards.ALL.forEach { c ->
            val chip = com.google.android.material.chip.Chip(this@OnboardingActivity)
            chip.text = c.name
            chip.isCheckable = true
            chip.isChecked = c.id == card
            chip.setOnCheckedChangeListener { _, on -> if (on) { card = c.id; cardNote.text = c.note } else if (card == c.id) { card = ""; cardNote.text = "" } }
            cards.addView(chip)
        }
        ChargeCards.ALL.firstOrNull { it.id == card }?.let { cardNote.text = it.note }
        addView(cards, lp(8))
        addView(cardNote, lp(4))
        addView(tv("Chargers you use", 18f, black = true), lp(22))
        addView(tv("Tap to save. The first one is your main charger for alerts, the tile and the widget.", 13f, pal.muted), lp(4))
        addView(chargers, lp(8))
        loadChargers()

        // The yardstick: every "park + charge" answer says whether charging there beats this.
        addView(tv("What do you pay at home?", 18f, black = true), lp(22))
        addView(tv("Price per kWh where you usually charge (your own charger or a public one near home). " +
            "Every answer compares with it: \"charge here, it's like home\" or \"don't, home is cheaper\".", 13f, pal.muted), lp(4))
        val priceHint = tv("", 13f, pal.primary)
        val priceField = field("e.g. 0.30", if (homePrice > 0) String.format(Locale.US, "%.4f", homePrice).trimEnd('0').trimEnd('.') else "") {
            homePrice = it.replace(',', '.').replace("€", "").trim().toDoubleOrNull()?.takeIf { v -> v in 0.0..2.0 } ?: 0.0
        }
        priceField.inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
        addView(priceField, lp(8))
        addView(priceHint, lp(4))
        if (homePrice <= 0) {
            // Suggest the price of your main charger (with your card), e.g. €0.30.
            val main = chosen.values.firstOrNull { it.id == Store.mainId(this@OnboardingActivity) } ?: chosen.values.firstOrNull()
            if (main != null) {
                val app = applicationContext
                net.execute {
                    val t = try { Tariffs.lookup(app, main.tariffIds, main.powerKw) } catch (e: Exception) { null }
                    ui.post {
                        if (t != null && !t.estimate && homePrice <= 0) {
                            priceField.setText(String.format(Locale.US, "%.4f", t.perKwh).trimEnd('0').trimEnd('.'))
                            priceHint.text = "From ${main.name}'s published price. Change it if you pay something else."
                        }
                    }
                }
            }
        }
        addView(tv("Parking at work", 18f, black = true), lp(22))
        val workSwitch = com.google.android.material.materialswitch.MaterialSwitch(this@OnboardingActivity).apply {
            text = "I have free parking at work"
            isChecked = workFree
            setTextColor(pal.text)
            setOnCheckedChangeListener { _, on -> workFree = on }
        }
        addView(workSwitch, lp(4))
        addView(tv("Then charging near work only makes sense if it's about as cheap as home.", 13f, pal.muted), lp(2))
    }

    private fun chargerRow(f: Fav, sub: String?): View {
        val card = MaterialCardView(this).apply { radius = dp(16).toFloat(); cardElevation = 0f; strokeWidth = 0; isClickable = true }
        val inner = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), dp(12), dp(14), dp(12)) }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val check = tv("", 20f, bold = true)
        val title = tv(f.name, 15f, bold = true)
        texts.addView(title)
        val subTv = sub?.let { tv(it, 12f) }
        subTv?.let { texts.addView(it) }
        inner.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        inner.addView(check)
        card.addView(inner)
        fun paint() {
            val on = chosen.containsKey(f.id)
            card.setCardBackgroundColor(if (on) pal.primary else pal.surface)
            title.setTextColor(if (on) pal.onPrimary else pal.text)
            subTv?.setTextColor(if (on) pal.onPrimary else pal.muted)
            check.setTextColor(if (on) pal.onPrimary else pal.muted)
            check.text = if (on) "✓" else "+"
            card.contentDescription = f.name + if (on) ", saved" else ", not saved"
        }
        paint()
        card.setOnClickListener {
            if (chosen.remove(f.id) == null) chosen[f.id] = f
            paint()
            card.animate().scaleX(0.97f).scaleY(0.97f).setDuration(90).withEndAction { card.animate().scaleX(1f).scaleY(1f).setDuration(140).start() }.start()
        }
        return LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; addView(card, lp(8)) }
    }

    private fun placeBlock(label: String, key: String, initial: Place?, onSet: (Place?) -> Unit): View {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(tv(label, 15f, pal.muted, bold = true))
        val status = tv(initial?.name ?: "Not set", 14f, if (initial != null) pal.primary else pal.muted)
        var query = ""
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val input = field("Search an address or place", "") { query = it }
        row.addView(input, LinearLayout.LayoutParams(0, -2, 1f))
        val find = pill("Find", false) {
            hideKeyboard()
            if (query.isBlank()) return@pill
            status.text = "Searching…"; status.setTextColor(pal.muted)
            net.execute {
                val r = try { Geo.search(query).take(4) } catch (e: Exception) { null }
                ui.post {
                    when {
                        r == null -> status.text = "No connection. Try again."
                        r.isEmpty() -> status.text = "Nothing found for \"$query\"."
                        r.size == 1 -> set(r[0], key, status, onSet)
                        else -> androidx.appcompat.app.AlertDialog.Builder(this).setTitle("Which one?")
                            .setItems(r.map { it.name }.toTypedArray()) { _, w -> set(r[w], key, status, onSet) }.show()
                    }
                }
            }
        }
        row.addView(find, LinearLayout.LayoutParams(-2, dp(52)).also { it.marginStart = dp(8) })
        box.addView(row, lp(6))
        val links = LinearLayout(this)
        links.addView(textButton().apply {
            text = "Use my location"; isAllCaps = false; setTextColor(pal.accent2)
            setOnClickListener {
                if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED &&
                    checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 7)
                    status.text = "Allow location, then tap again."
                    return@setOnClickListener
                }
                status.text = "Getting your location…"
                locate { loc ->
                    if (loc == null) { status.text = "Couldn't get your location."; return@locate }
                    set(Place("Current location", loc.first, loc.second), key, status, onSet)
                }
            }
        })
        links.addView(textButton().apply {
            text = "Clear"; isAllCaps = false; setTextColor(pal.muted)
            setOnClickListener { status.text = "Not set"; status.setTextColor(pal.muted); onSet(null) }
        })
        box.addView(status, lp(6))
        box.addView(links)
        return box
    }

    private fun set(p: Place, key: String, status: TextView, onSet: (Place?) -> Unit) {
        val short = p.name.split(",").take(2).joinToString(",").trim()
        status.text = "✓ $short"
        status.setTextColor(pal.primary)
        onSet(Place(short, p.lat, p.lon))
    }

    @Suppress("MissingPermission")
    private fun locate(cb: (Pair<Double, Double>?) -> Unit) {
        val lm = getSystemService(LocationManager::class.java)
        fun last() = lm.getProviders(true).mapNotNull { try { lm.getLastKnownLocation(it) } catch (_: Exception) { null } }.maxByOrNull { it.time }
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                val prov = if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) LocationManager.NETWORK_PROVIDER else LocationManager.GPS_PROVIDER
                lm.getCurrentLocation(prov, null, mainExecutor) { l -> (l ?: last()).let { cb(it?.let { x -> x.latitude to x.longitude }) } }
            } else last().let { cb(it?.let { x -> x.latitude to x.longitude }) }
        } catch (e: Exception) { cb(null) }
    }

    // ---------- step 4: style and permissions ----------

    private fun pageStyle(): View = page(if (name.isNotBlank()) "Nice, $name.\nMake it yours." else "Make it yours.",
        "Pick a look and how the app opens. You can change both in Settings.") {
        addView(tv("What do you like to eat?", 18f, black = true))
        addView(tv("Pick as many as you like. \"Eat while I charge\" will show these first.", 13f, pal.muted), lp(4))
        val food = com.google.android.material.chip.ChipGroup(this@OnboardingActivity)
        CUISINE_CHOICES.forEach { (key, label) ->
            val chip = com.google.android.material.chip.Chip(this@OnboardingActivity)
            chip.text = label
            chip.isCheckable = true
            chip.isChecked = key in cuisines
            chip.setOnCheckedChangeListener { _, on -> if (on) cuisines.add(key) else cuisines.remove(key) }
            food.addView(chip)
        }
        addView(food, lp(8))
        addView(tv("Theme", 18f, black = true), lp(22))
        val themes = LinearLayout(this@OnboardingActivity)
        fun renderThemes() {
            themes.removeAllViews()
            Palette.ALL.forEachIndexed { n, t ->
                val sel = t.id == theme
                val card = MaterialCardView(this@OnboardingActivity).apply {
                    radius = dp(20).toFloat(); cardElevation = 0f
                    setCardBackgroundColor(t.bg); strokeWidth = dp(if (sel) 3 else 1); strokeColor = if (sel) t.primary else t.outline
                    isClickable = true
                    contentDescription = t.name + if (sel) ", selected" else ""
                }
                val inner = LinearLayout(this@OnboardingActivity).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), dp(10), dp(10), dp(10)) }
                inner.addView(View(this@OnboardingActivity).apply { background = rounded(t.primary, 10) }, LinearLayout.LayoutParams(-1, dp(36)))
                inner.addView(TextView(this@OnboardingActivity).apply { text = t.name; textSize = 13f; setTextColor(t.text); typeface = Typeface.DEFAULT_BOLD; setPadding(0, dp(8), 0, 0) })
                card.addView(inner)
                card.setOnClickListener { theme = t.id; renderThemes() }
                themes.addView(card, LinearLayout.LayoutParams(0, -2, 1f).also { if (n > 0) it.marginStart = dp(8) })
            }
        }
        renderThemes()
        addView(themes)
        addView(tv("Start screen", 18f, black = true), lp(22))
        val modes = LinearLayout(this@OnboardingActivity)
        fun renderModes() {
            modes.removeAllViews()
            listOf("conversational" to "Ask anything", "traditional" to "Tabs").forEachIndexed { n, (id, l) ->
                modes.addView(pill(l, mode == id) { mode = id; renderModes() }, LinearLayout.LayoutParams(0, dp(48), 1f).also { if (n > 0) it.marginStart = dp(8) })
            }
        }
        renderModes()
        addView(modes, lp(8))
        addView(tv("Permissions", 18f, black = true), lp(22))
        addView(tv("Location finds chargers and parking \"near me\". Notifications tell you when a charger is free or your car is charged.", 13f, pal.muted), lp(4))
        addView(pill("Allow location and notifications", false) {
            val perms = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= 33) perms.add(Manifest.permission.POST_NOTIFICATIONS)
            requestPermissions(perms.toTypedArray(), 8)
        }, lp(10))
    }
}
