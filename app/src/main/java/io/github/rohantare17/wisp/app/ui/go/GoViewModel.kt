package io.github.rohantare17.wisp.app.ui.go

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import io.github.rohantare17.wisp.AskRules
import io.github.rohantare17.wisp.FreeSpots
import io.github.rohantare17.wisp.NlParking
import io.github.rohantare17.wisp.NlZones
import io.github.rohantare17.wisp.ParkOptions
import io.github.rohantare17.wisp.ParkRow
import io.github.rohantare17.wisp.ParkingSpot
import io.github.rohantare17.wisp.Place
import io.github.rohantare17.wisp.PlaceFinder
import io.github.rohantare17.wisp.Planner
import io.github.rohantare17.wisp.app.data.Outcome
import io.github.rohantare17.wisp.app.data.ParkingRepository
import io.github.rohantare17.wisp.app.data.PlaceRepository
import io.github.rohantare17.wisp.app.data.PlanRepository
import io.github.rohantare17.wisp.app.data.SettingsRepository
import io.github.rohantare17.wisp.app.data.valueOr
import java.util.Calendar
import java.util.Locale
import javax.inject.Inject

enum class StepState { WAITING, ACTIVE, DONE, WARN }
data class CheckStep(val icon: String, val label: String, val state: StepState = StepState.WAITING, val note: String = "")

val CHECK_STEPS = listOf(
    "📍" to "Finding the place", "🛣️" to "Street parking zones (RDW)", "🏢" to "Garages and car parks",
    "🚶" to "Real walking routes", "⚡" to "Chargers and prices (NDW)", "🌡️" to "Weather and your battery",
)

/** Everything the Go screen shows. Derived from the inputs and the raw data in [GoViewModel]; never edited by the screen. */
data class GoUiState(
    val query: String = "",
    /** Visit start in millis, null = now. */
    val start: Long? = null,
    val hours: Double = 2.0,
    val battery: Int = 40,
    /** 0 = only price counts, 100 = least walking. */
    val balance: Float = 50f,
    val freeOnly: Boolean = false,
    val busy: Boolean = false,
    val steps: List<CheckStep> = emptyList(),
    val status: String? = null,
    /** Not sure which place you mean: the screen asks. Empty list = not found at all. */
    val choices: List<PlaceFinder.Candidate>? = null,
    val center: Place? = null,
    val picks: List<ParkOptions.Pick> = emptyList(),
    val others: List<ParkRow> = emptyList(),
    val best: ParkOptions.BestPlan? = null,
    val warnings: List<String> = emptyList(),
)

/**
 * Go: one box in, one answer out. Every search cancels the one before it, each step of the checklist is
 * updated as its data arrives, probably-free streets and the charging plan are added when ready.
 */
@HiltViewModel
class GoViewModel @Inject constructor(
    private val places: PlaceRepository,
    private val parking: ParkingRepository,
    private val plans: PlanRepository,
    private val settings: SettingsRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(GoUiState(battery = settings.battery()))
    val state: StateFlow<GoUiState> = _state.asStateFlow()

    // Raw data for the current place; the visible state is derived from it.
    private var garages: List<NlParking.Garage> = emptyList()
    private var spots: List<ParkingSpot> = emptyList()
    private var zones: List<NlZones.Zone> = emptyList()
    private var free: List<FreeSpots.Spot> = emptyList()
    private var plan: Planner.Plan? = null
    private var notes: List<String> = emptyList()
    private var search: Job? = null
    private var planJob: Job? = null

    fun setQuery(q: String) = _state.update { it.copy(query = q) }
    fun setBalance(v: Float) { _state.update { it.copy(balance = v) }; derive() }
    fun setFreeOnly(v: Boolean) { _state.update { it.copy(freeOnly = v) }; derive() }
    fun setHours(h: Double) { _state.update { it.copy(hours = h) }; derive(); replan() }
    fun setBattery(pct: Int) { settings.setBattery(pct); _state.update { it.copy(battery = pct) }; replan() }
    fun setStart(millis: Long?) { _state.update { it.copy(start = millis) }; _state.value.center?.let { go(it) } }
    fun dismissChoices() = _state.update { it.copy(choices = null) }

    /** Search what's in the box. "Indian Tapas Eindhoven Wednesday 18:00 for 2 hours, battery 40%" fills the chips too. */
    fun search() {
        val q = _state.value.query.trim()
        if (q.isEmpty()) { _state.update { it.copy(status = "Type or say where you're going.") }; return }
        val i = AskRules.parse(q)
        i.battery?.let { settings.setBattery(it) }
        _state.update { s ->
            s.copy(
                start = i.at ?: s.start,
                hours = i.hours?.let { h -> when { h <= 1.5 -> 1.0; h <= 3.0 -> 2.0; h <= 6.0 -> 4.0; else -> 10.0 } } ?: s.hours,
                battery = i.battery ?: s.battery,
                choices = null, busy = true, status = "Planning your visit: \"$q\"",
                steps = freshSteps().set(0, StepState.ACTIVE),
            )
        }
        val what = i.place?.takeIf { AskRules.profileKey(it) == null } ?: if (i.place == null) q else i.place!!
        search?.cancel(); planJob?.cancel()
        search = viewModelScope.launch {
            when (val r = places.find(what, q)) {
                is Outcome.Failed -> _state.update { it.copy(busy = false, steps = emptyList(), status = "Couldn't reach the place search. Try again in a minute.") }
                is Outcome.Ok -> {
                    val best = r.value.best
                    if (best != null && r.value.sure) run(Place(best.label, best.lat, best.lon, best.kind))
                    else _state.update { it.copy(busy = false, steps = emptyList(), choices = r.value.choices.take(4),
                        status = if (r.value.choices.isEmpty()) "I couldn't find \"$what\" on the open map." else "Which \"$what\" do you mean?") }
                }
            }
        }
    }

    /** The place is known (a pick from "Which one?", a saved place, or your location). */
    fun go(center: Place) {
        search?.cancel(); planJob?.cancel()
        _state.update { it.copy(choices = null, busy = true, steps = freshSteps()) }
        search = viewModelScope.launch { run(center) }
    }

    private suspend fun run(center: Place) {
        val nl = center.lat in 50.7..53.6 && center.lon in 3.2..7.3
        val start = _state.value.start?.let { ms -> Calendar.getInstance().apply { timeInMillis = ms } }
        if (nl) settings.rememberCity(center)
        garages = emptyList(); spots = emptyList(); zones = emptyList(); free = emptyList(); plan = null; notes = emptyList()
        step(0, StepState.DONE, center.name.substringBefore(",").take(28))
        step(1, StepState.ACTIVE); step(2, StepState.ACTIVE)
        _state.update { it.copy(center = center, status = "Checking parking near ${center.name.substringBefore(",")}…", picks = emptyList(), others = emptyList(), best = null, warnings = emptyList()) }

        var radius = 1000.0
        var zr: NlZones.Result
        var gr: Outcome<List<NlParking.Garage>>
        var sr: Outcome<List<ParkingSpot>>
        while (true) {
            val r = radius
            val got = coroutineScope {
                val z = async { if (nl) parking.zones(center, r, start) else NlZones.Result(emptyList(), null, false, false) }
                val g = async { if (nl) parking.garages(center, r, start) else Outcome.Ok(emptyList<NlParking.Garage>()) }
                val s = async { parking.carParks(center, r) }
                val zz = z.await()
                step(1, if (zz.error != null) StepState.WARN else StepState.DONE, when { !nl -> "outside NL"; zz.error != null -> "didn't load"; else -> "${zz.zones.size} zones" })
                Triple(zz, g.await(), s.await())
            }
            zr = got.first; gr = got.second; sr = got.third
            // Nothing within 1 km: look a bit wider by itself.
            if (radius < 2000 && zr.zones.isEmpty() && gr.valueOr(emptyList()).isEmpty() && sr.valueOr(emptyList()).isEmpty()) { radius = 2000.0; continue }
            break
        }
        val found = gr.valueOr(emptyList()).size + sr.valueOr(emptyList()).size
        step(2, if (sr is Outcome.Failed && found == 0) StepState.WARN else StepState.DONE, if (sr is Outcome.Failed && found == 0) "map servers busy" else "$found found")

        step(3, StepState.ACTIVE)
        val g = gr.valueOr(emptyList()); val s = sr.valueOr(emptyList())
        val routed = parking.walking(center, g.map { it.lat to it.lon } + zr.zones.map { it.lat to it.lon } + s.map { it.lat to it.lon })
        step(3, if (routed) StepState.DONE else StepState.WARN, if (routed) "real paths" else "≈ estimates")

        garages = g; spots = s; zones = zr.zones
        notes = buildList {
            if (zr.stale && zr.error == null) add("🕓 RDW couldn't be reached: using saved prices.")
            if (gr is Outcome.Failed && zr.error == null && nl) add("⚠ Official garage prices didn't load: garages may be missing or show community prices.")
            zr.error?.let { if (nl) add("⚠ The official parking register didn't answer ($it). These are community prices only and may be wrong. Check your VPN or connection, or download your cities in Settings → Offline cities.") }
        }
        val nothing = g.isEmpty() && s.isEmpty() && zr.zones.isEmpty()
        val status = when {
            nothing && nl && zr.reached && zr.error == null -> "No paid parking is registered near ${center.name.substringBefore(",")} in the official data, so parking there is most likely free (check the signs for a parking disc)."
            nothing && sr is Outcome.Failed -> "Couldn't load parking right now: ${(sr as Outcome.Failed).reason}. Try again in a minute."
            nothing -> "No car parks found near ${center.name.substringBefore(",")}."
            else -> null
        }
        _state.update { it.copy(status = status) }
        derive()

        // Probably-free streets: only when the official register answered (never "free" on missing data).
        if (nl && zr.error == null) viewModelScope.launch {
            val fs = parking.freeSpots(center).valueOr(emptyList())
            if (fs.isNotEmpty() && _state.value.center == center) {
                parking.walking(center, fs.map { it.lat to it.lon }, setOrigin = false)
                free = fs; derive()
            }
        }
        // The charging plan finishes the answer; never a plan on missing official data.
        if (nl && zr.error == null) replan() else { step(4, StepState.WARN, "skipped"); step(5, StepState.WARN, "skipped"); _state.update { it.copy(busy = false) } }
    }

    private fun replan() {
        val center = _state.value.center ?: return
        if (center.lat !in 50.7..53.6 || center.lon !in 3.2..7.3) return
        planJob?.cancel()
        val st = _state.value
        val req = Planner.Request(center.lat, center.lon, st.hours, st.start?.let { ms -> Calendar.getInstance().apply { timeInMillis = ms } },
            settings.car(), st.battery.toDouble(), zones = zones, garages = garages)
        step(4, StepState.ACTIVE); step(5, StepState.ACTIVE)
        planJob = viewModelScope.launch {
            val p = try {
                plans.plan(req) { s, note -> step(if (s == Planner.Step.CHARGERS) 4 else 5, if (note == "didn't load") StepState.WARN else StepState.DONE, note) }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }
            if (p == null) step(4, StepState.WARN, "didn't load")
            plan = p
            _state.update { it.copy(busy = false) }
            derive()
        }
    }

    /** Recompute what the screen shows from the raw data and the current inputs. Cheap: no network. */
    private fun derive() {
        val st = _state.value
        val center = st.center ?: return
        val future = st.start?.let { it - System.currentTimeMillis() > 30 * 60_000L } ?: false
        val rows = ParkOptions.build(ParkOptions.Input(st.hours, future, center, garages, spots, zones, free)).filter { !st.freeOnly || it.free }
        val picks = ParkOptions.picks(rows, st.balance)
        val bestRow = picks.firstOrNull { it.isBest }?.row
        val p = plan
        val bestPlan = if (p != null && bestRow != null && p.officialFailed == null)
            ParkOptions.bestPlan(p, bestRow, st.hours, whenText(st.start), settings.car(), settings.mode()) else null
        val planRows = if (p != null && bestRow != null) ParkOptions.planRows(p, center, bestRow.price ?: 0.0) else emptyList()
        _state.update { it.copy(picks = picks, others = ParkOptions.sorted(rows + planRows, st.balance), best = bestPlan, warnings = notes) }
    }

    private fun freshSteps() = CHECK_STEPS.map { (ic, l) -> CheckStep(ic, l) }
    private fun List<CheckStep>.set(i: Int, s: StepState, note: String = "") = mapIndexed { j, c -> if (j == i) c.copy(state = s, note = note) else c }
    private fun step(i: Int, s: StepState, note: String = "") = _state.update { st ->
        if (st.steps.isEmpty() || (s == StepState.ACTIVE && st.steps[i].state in setOf(StepState.DONE, StepState.WARN) && i < 4)) st
        else st.copy(steps = st.steps.set(i, s, note))
    }

    companion object {
        fun whenText(start: Long?): String {
            if (start == null || start - System.currentTimeMillis() <= 30 * 60_000L) return "now"
            val c = Calendar.getInstance().apply { timeInMillis = start }
            val today = Calendar.getInstance()
            val days = c.get(Calendar.DAY_OF_YEAR) - today.get(Calendar.DAY_OF_YEAR) + 365 * (c.get(Calendar.YEAR) - today.get(Calendar.YEAR))
            val day = when (days) { 0 -> "today"; 1 -> "tomorrow"; else -> c.getDisplayName(Calendar.DAY_OF_WEEK, Calendar.LONG, Locale.UK) ?: "" }
            return String.format(Locale.US, "%s %02d:%02d", day, c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE))
        }
    }
}
