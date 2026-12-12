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

class MainActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_START_MONITOR = "start_monitor"
        internal const val REQ_LOCATION = 7
        internal const val REQ_LOCATION_TRIP = 8
        internal const val REQ_LOCATION_PARK = 9
        internal const val REQ_AUDIO = 11
        internal const val REQ_LOCATION_CONVO = 12
        internal const val WATCH_COUNT = 3
    }

    /** A search result: station + distance from the search centre + its price. */
    data class Found(val s: Station, val distanceM: Double, val tariff: Tariff?)

    internal val io = Executors.newSingleThreadExecutor()
    internal val net = Executors.newFixedThreadPool(4)
    internal val ui = Handler(Looper.getMainLooper())

    // Home
    internal lateinit var swipe: SwipeRefreshLayout
    internal lateinit var refreshBtn: MaterialButton
    internal lateinit var refreshed: TextView
    internal lateinit var errorText: TextView
    internal lateinit var progress: LinearProgressIndicator
    internal lateinit var heroPager: androidx.viewpager2.widget.ViewPager2
    internal lateinit var heroDots: LinearLayout
    internal val heroAdapter = HeroAdapter()
    internal lateinit var sessionCard: MaterialCardView
    internal lateinit var sessionTitle: TextView
    internal lateinit var sessionPct: TextView
    internal lateinit var sessionProgress: LinearProgressIndicator
    internal var chargingView: ChargingView? = null
    internal lateinit var sessionSub: TextView
    internal lateinit var sessionStart: MaterialButton
    internal var lastOngoingUpdate = 0L
    internal lateinit var treeEmoji: TextView
    internal lateinit var treeTitle: TextView
    internal lateinit var treeSub: TextView
    internal lateinit var treeProgress: LinearProgressIndicator
    internal lateinit var treeBadges: TextView
    internal lateinit var watchCard: MaterialCardView
    internal lateinit var watchText: TextView
    internal lateinit var favList: LinearLayout
    internal lateinit var favEmpty: TextView
    internal lateinit var always: MaterialSwitch
    internal lateinit var priceInfo: TextView

    // Find
    internal lateinit var query: TextInputEditText
    internal lateinit var radiusGroup: ChipGroup
    internal lateinit var chipFree: Chip
    internal lateinit var chipFast: Chip
    internal lateinit var findProgress: LinearProgressIndicator
    internal lateinit var findStatus: TextView
    internal lateinit var findResults: LinearLayout
    internal lateinit var watchCheapest: MaterialButton

    // Cost
    internal lateinit var car: MaterialAutoCompleteTextView
    internal lateinit var customLayout: TextInputLayout
    internal lateinit var customKwh: TextInputEditText
    internal lateinit var fromLabel: TextView
    internal lateinit var toLabel: TextView
    internal lateinit var sliderFrom: Slider
    internal lateinit var sliderTo: Slider
    internal lateinit var costSummary: TextView
    internal lateinit var costResults: LinearLayout

    // Trip
    internal lateinit var tripCar: TextView
    internal lateinit var tripFrom: TextInputEditText
    internal lateinit var tripTo: TextInputEditText
    internal lateinit var tripPctLabel: TextView
    internal lateinit var tripPct: Slider
    internal lateinit var tripRound: MaterialSwitch
    internal lateinit var tripStyle: ChipGroup
    internal lateinit var tripTempLabel: TextView
    internal lateinit var tripTemp: Slider
    internal lateinit var tripBufferLabel: TextView
    internal lateinit var tripBuffer: Slider
    internal lateinit var tripProgress: LinearProgressIndicator
    internal lateinit var tripStatus: TextView
    internal lateinit var tripResult: MaterialCardView
    internal lateinit var tripVerdict: TextView
    internal lateinit var tripVerdictSub: TextView
    internal lateinit var tripDetails: MaterialCardView
    internal lateinit var tripAdvice: TextView
    internal lateinit var tripBreakdown: TextView
    internal var tripRoute: Route? = null
    internal var tripDest: Place? = null
    internal var tripTempAuto: Double? = null

    // Park
    internal lateinit var parkQuery: TextInputEditText
    internal lateinit var parkHours: ChipGroup
    internal lateinit var parkRadius: ChipGroup
    internal lateinit var parkFreeOnly: Chip
    internal lateinit var parkProgress: LinearProgressIndicator
    internal lateinit var parkStatus: TextView
    internal lateinit var parkResults: LinearLayout
    internal var parkSpots: List<ParkingSpot> = emptyList()
    internal var nlGarages: List<NlParking.Garage> = emptyList()
    internal var nlZones: List<NlZones.Zone> = emptyList()
    /** "Probably free" street parking near the current search (BGT parking surfaces outside every regulated area). */
    internal var freeSpots: List<FreeSpots.Spot> = emptyList()
    internal val parkHourOptions = listOf(1.0, 2.0, 4.0, 10.0)

    internal var parkCenter: Place? = null
    /** Set when the official register didn't answer: no plan, and a plain warning instead of "free". */
    internal var officialFailed: String? = null
    internal var garagesFailed = false
    internal lateinit var parkBalance: Slider
    internal lateinit var parkBalanceLabel: TextView
    internal lateinit var parkPicks: LinearLayout
    internal lateinit var parkAllLabel: TextView
    /** Go's New view (walk ladder), made once; see GoLadder.kt. */
    internal var ladderCompose: androidx.compose.ui.platform.ComposeView? = null
    internal val ladderInput = androidx.compose.runtime.mutableStateOf<LadderInput?>(null)

    internal lateinit var nav: BottomNavigationView

    // Voice input: which field the spoken text goes to.
    internal var voiceTarget: ((String) -> Unit)? = null
    // ---------- My local tips: tell it, or photograph the sign ----------
    internal var signPhoto: android.net.Uri? = null
    internal var onSignText: ((String?) -> Unit)? = null
    internal val signCamera = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val uri = signPhoto
        val cb = onSignText
        onSignText = null
        if (!ok || uri == null) { cb?.invoke(null); return@registerForActivityResult }
        try {
            val img = com.google.mlkit.vision.common.InputImage.fromFilePath(this, uri)
            com.google.mlkit.vision.text.TextRecognition.getClient(com.google.mlkit.vision.text.latin.TextRecognizerOptions.DEFAULT_OPTIONS)
                .process(img)
                .addOnSuccessListener { r -> cb?.invoke(r.text) }
                .addOnFailureListener { cb?.invoke(null) }
                .addOnCompleteListener { try { java.io.File(cacheDir, "signs/sign.jpg").delete() } catch (_: Exception) { } }
        } catch (e: Exception) { cb?.invoke(null) }
    }

    internal val voiceLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val text = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (res.resultCode == RESULT_OK && !text.isNullOrBlank()) voiceTarget?.invoke(text)
        voiceTarget = null
    }

    internal var pendingVoice: Pair<String, (String) -> Unit>? = null

    @Volatile internal var refreshing = false
    internal var results: List<Found> = emptyList()
    internal var searchCenter: Place? = null

    internal val ticker = object : Runnable {
        override fun run() {
            renderTimes()
            ui.postDelayed(this, 15_000L)
        }
    }

    internal val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        runOnUiThread { renderHome() }
    }

    // =====================================================================

    internal lateinit var pal: Palette
    internal var recolorPending = false

    override fun onCreate(savedInstanceState: Bundle?) {
        pal = Palette.current(this)
        setTheme(pal.styleRes)
        super.onCreate(savedInstanceState)
        setupEdgeToEdge()
        setContentView(R.layout.activity_main)
        // Layouts are drawn in Indigo; other themes swap colours, also for views added later.
        if (pal.id != "indigo") {
            val root = findViewById<View>(R.id.root)
            window.decorView.setBackgroundColor(pal.bg)
            root.viewTreeObserver.addOnGlobalLayoutListener {
                if (!recolorPending) {
                    recolorPending = true
                    ui.post { recolorPending = false; pal.recolor(root) }
                }
            }
        }

        Store.ensureDefaults(this)
        Notifier.ensureChannel(this)
        Scheduler.ensurePeriodic(this)

        bindHome()
        bindFind()
        bindCost()
        bindTrip()
        bindPark()
        addGoToggle(R.id.find_scroll)   // only on the charger list (reached from Home), to get back to Go

        nav = findViewById(R.id.nav)
        if (pal.id != "indigo") nav.setBackgroundColor(pal.bg)
        Geo.bias = Store.place(this, "home") ?: Store.mainFav(this)?.let { Place(it.name, it.lat, it.lon) }
        PlaceFinder.bias = Geo.bias
        PlaceFinder.myPlaces = Store.myPlaces(this)
        Tariffs.overrides = Store.priceOverrides(this)
        Tariffs.card = ChargeCards.byId(Store.chargeCard(this))
        nav.setOnItemSelectedListener { item ->
            showTab(item.itemId)
            true
        }

        applyInsets()
        buildConvo()
        ViewCompat.requestApplyInsets(findViewById(R.id.root))

        if (!Store.onboarded(this)) {
            startActivity(Intent(this, OnboardingActivity::class.java))
        } else if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }

        if (intent?.getBooleanExtra(EXTRA_START_MONITOR, false) == true) MonitorService.startMain(this)

        // Pre-warm parking data: national garage list + the area around your main charger (cached on the phone).
        val warmCtx = applicationContext
        net.execute {
            try { NlParking.warm(warmCtx) } catch (_: Exception) { }
            Store.mainFav(warmCtx)?.let { m ->
                try { Parking.near(warmCtx, m.lat, m.lon, 1000.0) } catch (_: Exception) { }
                if (m.lat in 50.7..53.6 && m.lon in 3.2..7.3) {
                    try { NlParking.near(warmCtx, m.lat, m.lon, 1000.0, parkHourOptions) } catch (_: Exception) { }
                }
            }
        }

        // Load (or first-time download) prices in the background, then redraw with prices.
        val app = applicationContext
        io.execute {
            if (!Tariffs.hasData(app)) Tariffs.download(app) else Tariffs.load(app)
            ui.post { renderHome(); renderCost() }
        }
    }

    override fun onResume() {
        super.onResume()
        homeTitle?.text = greeting()
        // Coming back from onboarding / profile edit: rebuild with the new name, car, places and theme.
        if (Store.prefs(this).getBoolean("profileChanged", false)) {
            Store.prefs(this).edit().putBoolean("profileChanged", false).apply()
            if (Palette.current(this).id != pal.id || ::convoRoot.isInitialized) { recreate(); return }
        }
        Store.prefs(this).registerOnSharedPreferenceChangeListener(prefsListener)
        renderHome()
        ui.post(ticker)
        refreshHome()
    }

    override fun onPause() {
        Store.prefs(this).unregisterOnSharedPreferenceChangeListener(prefsListener)
        ui.removeCallbacks(ticker)
        super.onPause()
    }

    internal fun showTab(id: Int) {
        findViewById<View>(R.id.swipe).visibility = if (id == R.id.nav_home) View.VISIBLE else View.GONE
        findViewById<View>(R.id.fab).visibility = if (id == R.id.nav_home) View.VISIBLE else View.GONE
        // "Go" = parking and charging for one destination; the switch at the top picks the list.
        findViewById<View>(R.id.find_scroll).visibility = if (id == R.id.nav_park && goMode == "chargers") View.VISIBLE else View.GONE
        findViewById<View>(R.id.park_scroll).visibility = if (id == R.id.nav_park && goMode == "park") View.VISIBLE else View.GONE
        findViewById<View>(R.id.trip_scroll).visibility = if (id == R.id.nav_trip) View.VISIBLE else View.GONE
        findViewById<View>(R.id.cost_scroll).visibility = if (id == R.id.nav_cost) View.VISIBLE else View.GONE
        when (id) {
            R.id.nav_home -> renderHome()
            R.id.nav_park -> if (goMode == "chargers") renderFind() else renderPark()
            R.id.nav_trip -> renderTrip()
            R.id.nav_cost -> renderCost()
        }
    }

    // ---------- Go: one destination, parking and chargers ----------
    internal var goMode = "park"
    internal val goToggles = ArrayList<com.google.android.material.button.MaterialButtonToggleGroup>()
    internal var goSyncing = false
    internal var homeTitle: TextView? = null

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_LOCATION_CONVO) {
            val p = pendingConvo
            pendingConvo = null
            if (grantResults.any { it == PackageManager.PERMISSION_GRANTED }) p?.invoke()
            else if (p != null) toast("No location access. Name a place instead, like \"near Woensel\".")
            return
        }
        if (requestCode == REQ_AUDIO) {
            val pending = pendingVoice
            pendingVoice = null
            if (grantResults.any { it == PackageManager.PERMISSION_GRANTED } && pending != null) listenWhisper(pending.first, pending.second)
            else if (pending != null) googleListen(pending.first, pending.second)
            return
        }
        if (requestCode == REQ_LOCATION_PARK) {
            if (grantResults.any { it == PackageManager.PERMISSION_GRANTED }) parkHere()
            else parkStatus.text = "Location permission is needed for Here. You can still type a destination."
            return
        }
        if (requestCode == REQ_LOCATION_TRIP) {
            if (grantResults.any { it == PackageManager.PERMISSION_GRANTED }) checkTrip()
            else tripStatus.text = "Location permission is needed when From is empty. Or type a starting place."
            return
        }
        if (requestCode == REQ_LOCATION) {
            if (grantResults.any { it == PackageManager.PERMISSION_GRANTED }) nearMe()
            else findStatus.text = "Location permission is needed for Near me. You can still search by name."
        }
    }

    // =====================================================================
    // PARK
    // =====================================================================

    /** When you'll arrive (null = now). Prices, paid hours and blue-zone rules use it. */
    internal var parkStart: Calendar? = null
    internal var parkWhenChip: Chip? = null

    // ---------- Live "what we're checking" list ----------
    internal lateinit var checks: LinearLayout
    internal val checkAnims = HashMap<Int, android.animation.ObjectAnimator>()
    internal val CHECK_STEPS = listOf(
        "📍" to "Finding the place", "🛣️" to "Street parking zones (RDW)", "🏢" to "Garages and car parks",
        "🚶" to "Real walking routes", "⚡" to "Chargers and prices (NDW)", "🌡️" to "Weather and your battery")
    internal var checksDone = HashSet<Int>()

    // ---------- Go, simplified: one box, three small chips, one answer ----------
    internal var parkWhenGroup: ChipGroup? = null
    internal var goChipWhen: Chip? = null
    internal var goChipHours: Chip? = null
    internal var goChipBattery: Chip? = null
    internal var parkShowAll = false
    internal var goRadiusReset = false

    // ---------- charging stops ----------

    internal var tripPlanBox: LinearLayout? = null
    internal var tripPlanKey: String? = null

    internal class Cand(val id: String, val name: String, val powerKw: Double, val fast: Boolean, val tariff: Tariff?, val status: Status?)

    // =====================================================================
    // Conversational mode: ask anything, get a short answer and tiles.
    // =====================================================================

    internal val INK get() = pal.onPrimary
    internal val NEON get() = pal.primary
    internal val SURF get() = pal.surface
    internal val BG get() = pal.bg
    internal val MUTED get() = pal.muted
    internal val VIOLET get() = pal.accent
    internal val CYAN get() = pal.accent2
    internal val AMBER get() = pal.accent3

    internal lateinit var convoRoot: FrameLayout
    internal lateinit var convoScroll: NestedScrollView
    internal lateinit var convoIntro: LinearLayout
    internal lateinit var convoThread: LinearLayout
    internal lateinit var convoInput: EditText
    internal lateinit var convoStatus: TextView
    internal var convoBottomBar: View? = null
    internal var pendingConvo: (() -> Unit)? = null
    internal var winTop = 0
    internal var winBottom = 0

    // ---------- Settings ----------

    internal lateinit var settingsRoot: FrameLayout
    internal var settingsOpen = false
    internal val settingsBack = object : androidx.activity.OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = closeSettings()
    }

    /** One question and its answer in the thread. */
    internal inner class Exchange(question: String, kind: SceneView.Kind = SceneView.Kind.DRIVE, heading: String? = null) {
        val box = vbox(12)
        // Thinking animation (option B: a tiny EV drives to a charger and sparks) with a line saying what's being checked.
        private val progress = RoadTripView(this@MainActivity, pal)
        private val busyText = text("Understanding your question…", 13f, MUTED)
        private val busyBox = vbox(0).apply { addView(progress); addView(busyText) }

        /** Show the animation again (at the bottom of this answer) while a slow step runs. */
        fun busy(msg: String) {
            busyText.text = msg
            (busyBox.parent as? android.view.ViewGroup)?.removeView(busyBox)
            box.addView(busyBox)
            progress.running = true; progress.visibility = View.VISIBLE; progress.invalidate()
        }

        /** Small line under the question: what the app understood, tap to rephrase. */
        fun note(s: String, raw: String) {
            val t = text(s, 13f, MUTED)
            t.setPadding(dp(2), 0, dp(2), 0)
            t.setOnClickListener {
                convoInput.setText(raw); convoInput.setSelection(raw.length); convoInput.requestFocus()
                getSystemService(InputMethodManager::class.java)?.showSoftInput(convoInput, 0)
            }
            box.addView(t, 1)
        }

        init {
            if (heading != null) {
                box.addView(text(heading, 15f, NEON, bold = true))
                box.addView(busyBox)
            } else initBubble(question)
        }

        private fun initBubble(question: String) {
            val bubble = text(question, 15f)
            bubble.background = bg(VIOLET, 22)
            bubble.setPadding(dp(16), dp(12), dp(16), dp(12))
            val wrap = LinearLayout(this@MainActivity)
            wrap.gravity = android.view.Gravity.END
            wrap.addView(bubble, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).also { it.marginStart = dp(48) })
            box.addView(wrap)
            box.addView(busyBox)
        }

        fun answer(html: String) {
            stopScene()
            val t = text(android.text.Html.fromHtml(html, android.text.Html.FROM_HTML_MODE_COMPACT), 17f)
            t.setLineSpacing(0f, 1.25f)
            add(t)
        }

        private fun stopScene() {
            progress.running = false
            (busyBox.parent as? android.view.ViewGroup)?.removeView(busyBox)
        }

        fun add(v: View) {
            stopScene()
            box.addView(v)
            v.alpha = 0f; v.translationY = dp(16).toFloat()
            v.animate().alpha(1f).translationY(0f).setStartDelay(110L * (box.childCount - 2).coerceIn(0, 4)).setDuration(380).start()
        }
    }

    // ---------- where ----------

    /** A named place, or the phone's location (else the main charger). */
    /** The place the last answer was about, for follow-ups like "Indian near that" or "park there". */
    @Volatile internal var lastPlace: Place? = null
    internal var pendingNote: String? = null
    internal var lastIntent: AskIntent? = null
    /** The question waiting on "Which … do you mean?": a typed place name answers it. */
    internal var pendingWhich: AskIntent? = null
    internal var lastAskAt = 0L

    /** The Go screen's plan (from [Planner]) and the search it belongs to. */
    internal class GoPlan(val key: String, val plan: Planner.Plan) {
        val opts get() = plan.options
        val bat get() = plan.battery
        val home get() = plan.home
        val homeLabel get() = plan.homeLabel
    }
    internal var goPlanCache: GoPlan? = null
    internal var goPlanLoading: String? = null

    /** Charger plans as rows in the same list as parking: one list for the whole visit. */
    internal val GENERIC_PARK = ParkOptions.GENERIC_PARK

    // ---------- Right now: live cards on Home ----------

    internal class NowCard(val value: TextView, val sub: TextView)
    internal val nowCards = HashMap<String, NowCard>()
    internal var nowLoadedAt = 0L
    internal var nowLoading = false
    internal var nowTempC: Double? = null

    /** One big status card per favourite. Animates colour changes and pulses when a charger frees up. */
    inner class HeroAdapter : androidx.recyclerview.widget.RecyclerView.Adapter<HeroVH>() {
        private var items: List<Fav?> = listOf(null)
        private val lastColor = HashMap<String, Int>()


        fun submit(list: List<Fav>) {
            items = if (list.isEmpty()) listOf(null) else list
            @Suppress("NotifyDataSetChanged")
            notifyDataSetChanged()
        }

        fun refreshTimes() {
            @Suppress("NotifyDataSetChanged")
            notifyDataSetChanged()
        }

        override fun getItemCount() = items.size

        override fun onCreateViewHolder(parent: android.view.ViewGroup, viewType: Int): HeroVH =
            HeroVH(LayoutInflater.from(parent.context).inflate(R.layout.item_hero, parent, false))

        override fun onBindViewHolder(h: HeroVH, position: Int) {
            val f = items[position]
            val s = f?.let { Store.status(this@MainActivity, it.id) }
            val t = f?.let { Tariffs.lookupIfLoaded(it.tariffIds, it.powerKw) }
            val bg = UiText.heroColor(s)
            val ink = UiText.heroText(s)

            // Smoothly animate to the new colour; pulse + buzz when it turns free.
            val key = f?.id ?: "empty"
            val prev = lastColor[key]
            if (prev != null && prev != bg) {
                android.animation.ValueAnimator.ofArgb(prev, bg).apply {
                    duration = 450
                    addUpdateListener { h.card.setCardBackgroundColor(it.animatedValue as Int) }
                    start()
                }
                if (s != null && s.available > 0) {
                    h.card.animate().scaleX(1.04f).scaleY(1.04f).setDuration(160).withEndAction {
                        h.card.animate().scaleX(1f).scaleY(1f).setDuration(220).start()
                    }.start()
                    haptic(h.card)
                }
            } else {
                h.card.setCardBackgroundColor(bg)
            }
            lastColor[key] = bg

            listOf(h.name, h.title, h.sub, h.price, h.source, h.live).forEach { it.setTextColor(ink) }
            h.icon.setColorFilter(ink)

            if (f == null) {
                h.name.text = "No chargers yet"
                h.title.text = "Add a favourite"
                h.sub.text = "Use Find to search and save chargers"
                h.price.text = ""
                h.source.text = ""
                h.sockets.removeAllViews()
                h.live.visibility = View.GONE
                h.card.setOnClickListener { showChargers() }
                h.card.setOnLongClickListener(null)
                return
            }

            val isMain = f.id == Store.mainId(this@MainActivity)
            h.name.text = if (isMain) "${f.name}  ·  MAIN" else f.name
            h.title.text = UiText.headline(s)
            h.sub.text = when {
                s == null || s.available < 0 -> "Pull down to refresh"
                UiText.isStale(s) -> "${s.available} of ${s.total} free · may be outdated"
                else -> "${s.available} of ${s.total} free · ${UiText.power(f.powerKw)}"
            }
            h.price.text = if (t == null) "" else UiText.price(t)
            h.source.text = if (s != null && s.sourceUpdated > 0)
                "Last change ${UiText.time(s.sourceUpdated)} (${UiText.ago(s.sourceUpdated)})" else ""

            h.sockets.removeAllViews()
            if (s != null && s.available >= 0) {
                for (i in 0 until min(s.total, 8)) {
                    val dot = View(this@MainActivity)
                    val lp = LinearLayout.LayoutParams(dp(14), dp(14))
                    lp.marginEnd = dp(8)
                    dot.layoutParams = lp
                    dot.setBackgroundResource(if (i < s.available) R.drawable.dot_free else R.drawable.dot_busy)
                    dot.backgroundTintList = android.content.res.ColorStateList.valueOf(ink)
                    h.sockets.addView(dot)
                }
            }

            // "LIVE" badge breathes while this charger is being monitored.
            val watched = Store.isWatched(this@MainActivity, f.id)
            h.live.visibility = if (watched) View.VISIBLE else View.GONE
            if (watched && h.pulse == null) {
                h.pulse = android.animation.ObjectAnimator.ofFloat(h.live, View.ALPHA, 1f, 0.35f).apply {
                    duration = 900
                    repeatMode = android.animation.ValueAnimator.REVERSE
                    repeatCount = android.animation.ValueAnimator.INFINITE
                    start()
                }
            } else if (!watched) {
                h.pulse?.cancel(); h.pulse = null; h.live.alpha = 1f
            }

            h.card.setOnClickListener { favDialog(f) }
            h.card.setOnLongClickListener {
                haptic(it)
                toggleWatch(f)
                true
            }
        }
    }

    // For the screen files (extension functions can't see `::x.isInitialized` or `this@MainActivity`).
    internal val act: MainActivity get() = this
    internal val checksReady: Boolean get() = this::checks.isInitialized
    internal val convoRootReady: Boolean get() = this::convoRoot.isInitialized
    internal val convoStatusReady: Boolean get() = this::convoStatus.isInitialized
    internal val costResultsReady: Boolean get() = this::costResults.isInitialized
    internal val customKwhReady: Boolean get() = this::customKwh.isInitialized
    internal val favListReady: Boolean get() = this::favList.isInitialized
    internal val findResultsReady: Boolean get() = this::findResults.isInitialized
    internal val heroPagerReady: Boolean get() = this::heroPager.isInitialized
    internal val parkQueryReady: Boolean get() = this::parkQuery.isInitialized
    internal val parkResultsReady: Boolean get() = this::parkResults.isInitialized
    internal val queryReady: Boolean get() = this::query.isInitialized
    internal val refreshedReady: Boolean get() = this::refreshed.isInitialized
    internal val sessionCardReady: Boolean get() = this::sessionCard.isInitialized
    internal val settingsRootReady: Boolean get() = this::settingsRoot.isInitialized
    internal val sliderFromReady: Boolean get() = this::sliderFrom.isInitialized
    internal val tripBufferReady: Boolean get() = this::tripBuffer.isInitialized
    internal val tripResultReady: Boolean get() = this::tripResult.isInitialized
    internal val tripToReady: Boolean get() = this::tripTo.isInitialized
}

/** View holder for one swipeable charger card. */
class HeroVH(v: View) : androidx.recyclerview.widget.RecyclerView.ViewHolder(v) {
    val card: MaterialCardView = v.findViewById(R.id.hero)
    val icon: android.widget.ImageView = v.findViewById(R.id.hero_icon)
    val name: TextView = v.findViewById(R.id.hero_name)
    val live: TextView = v.findViewById(R.id.live_badge)
    val title: TextView = v.findViewById(R.id.hero_title)
    val sub: TextView = v.findViewById(R.id.hero_sub)
    val sockets: LinearLayout = v.findViewById(R.id.sockets)
    val price: TextView = v.findViewById(R.id.hero_price)
    val source: TextView = v.findViewById(R.id.source_time)
    var pulse: android.animation.ObjectAnimator? = null
}
