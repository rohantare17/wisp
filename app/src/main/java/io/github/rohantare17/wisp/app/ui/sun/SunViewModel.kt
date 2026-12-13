package io.github.rohantare17.wisp.app.ui.sun

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.rohantare17.wisp.app.data.Outcome
import io.github.rohantare17.wisp.app.data.SunForecastRepository
import io.github.rohantare17.wisp.app.data.SunSettingsRepository
import io.github.rohantare17.wisp.app.data.SunSetup
import io.github.rohantare17.wisp.app.sun.DayVerdict
import io.github.rohantare17.wisp.app.sun.Load
import io.github.rohantare17.wisp.app.sun.PlannedLoad
import io.github.rohantare17.wisp.app.sun.SunDevices
import io.github.rohantare17.wisp.app.sun.SunNudges
import io.github.rohantare17.wisp.app.sun.SunPlanner
import io.github.rohantare17.wisp.app.sun.SunSeason
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.Month
import java.time.format.TextStyle
import java.util.Locale
import javax.inject.Inject

/** One load on screen: what to do, the app that does it, and whether you ticked it. */
data class LoadUi(val planned: PlannedLoad, val appLabel: String?, val done: Boolean)

data class SunDayUi(val label: String, val verdict: DayVerdict, val loads: List<LoadUi>)

/** Everything the Energy tab and the plan screen show. */
data class SunUiState(
    val loading: Boolean = true,
    val needsSetup: Boolean = false,
    val error: String? = null,
    val place: String = "",
    val days: List<SunDayUi> = emptyList(),
    val selected: Int = 0,
    /** Saved this week from loads you ticked. */
    val weekSaved: Double = 0.0,
    val plannedTomorrow: Boolean = false,
    /** Hours since midnight now, to put the sun where it is (today only). */
    val nowHour: Double = 12.0,
    val message: String? = null,
    /** What your own sun is worth per month here; shown when none of the next days is worth it. */
    val season: SunSeason.Outlook? = null,
    val month: Month = Month.JANUARY,
) {
    val day get() = days.getOrNull(selected)
    val tomorrow get() = days.getOrNull(1)
    val tomorrowWorthIt get() = tomorrow?.verdict?.let(SunNudges::worthIt) == true
    val showSeason get() = season != null && days.isNotEmpty() && days.none { SunNudges.worthIt(it.verdict) }
}

@HiltViewModel
class SunViewModel @Inject constructor(
    private val forecast: SunForecastRepository,
    private val settings: SunSettingsRepository,
    private val devices: SunDevices,
    private val clock: Clock,
) : ViewModel() {

    private val _state = MutableStateFlow(SunUiState())
    val state: StateFlow<SunUiState> = _state.asStateFlow()

    private var setup: SunSetup? = null
    private var setupRead = false
    private var verdicts: List<DayVerdict> = emptyList()
    private var done: Set<String> = emptySet()
    private var load: Job? = null

    init {
        viewModelScope.launch {
            combine(settings.setup, settings.done) { s, d -> s to d }.collect { (s, d) ->
                done = d
                if (!setupRead || s != setup) { setupRead = true; setup = s; if (s == null) showSetup() else refresh() } else derive()
            }
        }
    }

    fun select(i: Int) { _state.update { it.copy(selected = i.coerceIn(0, (it.days.size - 1).coerceAtLeast(0))) } }
    fun dismissMessage() = _state.update { it.copy(message = null) }

    fun refresh() {
        val s = setup ?: return
        load?.cancel()
        _state.update { it.copy(loading = true, error = null, needsSetup = false, place = s.placeLabel, month = LocalDate.now(clock).month) }
        viewModelScope.launch {
            // Optional extra: if PVGIS can't be reached, the season card simply doesn't show.
            val months = (forecast.monthly(s.lat, s.lon, s.facing) as? Outcome.Ok)?.value
            _state.update { it.copy(season = months?.let { m -> SunSeason.outlook(m, s.loads) }) }
        }
        load = viewModelScope.launch {
            when (val r = forecast.forecast(s.lat, s.lon, s.facing)) {
                is Outcome.Failed -> _state.update { it.copy(loading = false, error = "Couldn't get the sun forecast. Try again in a minute.") }
                is Outcome.Ok -> {
                    val today = LocalDate.now(clock)
                    verdicts = r.value.filter { !it.date.isBefore(today) }.take(7).map { SunPlanner.verdict(it, s.loads) }
                    devices.startChecks()
                    _state.update { it.copy(loading = false) }
                    derive()
                }
            }
        }
    }

    fun toggleDone(date: LocalDate, p: PlannedLoad) = viewModelScope.launch {
        settings.setDone(date, p.load, p.saving, !isDone(date, p.load))
    }

    fun openApp(load: Load) {
        val pkg = setup?.apps?.get(load)
        if (pkg == null || !devices.open(pkg)) _state.update { it.copy(message = "Pick the app for ${load.label.lowercase()} in Energy setup.") }
    }

    /** "Plan it": a reminder at the start of each load tomorrow, and the morning check knows what you planned. */
    fun planTomorrow() {
        val v = _state.value.tomorrow?.verdict ?: return
        devices.planReminders(v, LocalDateTime.now(clock))
        viewModelScope.launch {
            settings.updateLog { it.copy(plannedFor = v.day.date, plannedWindow = SunNudges.windowText(v)) }
            _state.update { it.copy(plannedTomorrow = true) }
        }
    }

    fun unplanTomorrow() {
        devices.cancelReminders()
        viewModelScope.launch {
            settings.updateLog { it.copy(plannedFor = null, plannedWindow = null) }
            _state.update { it.copy(plannedTomorrow = false) }
        }
    }

    private fun showSetup() { verdicts = emptyList(); _state.update { SunUiState(loading = false, needsSetup = true) } }

    private fun derive() {
        val s = setup ?: return
        val today = LocalDate.now(clock)
        val now = LocalDateTime.now(clock)
        val weekAgo = today.minusDays(6).toString()
        val week = done.filter { it.substringBefore(':') >= weekAgo }.sumOf { it.substringAfter('=').toDoubleOrNull() ?: 0.0 }
        val days = verdicts.map { v ->
            SunDayUi(dayLabel(v.day.date, today), v, v.loads.map { p ->
                LoadUi(p, s.apps[p.load]?.let(devices::appLabel), isDone(v.day.date, p.load))
            })
        }
        viewModelScope.launch {
            val planned = settings.log().plannedFor == today.plusDays(1)
            _state.update {
                it.copy(days = days, weekSaved = SunPlanner.roundCents(week), plannedTomorrow = planned,
                    nowHour = now.hour + now.minute / 60.0, selected = it.selected.coerceAtMost((days.size - 1).coerceAtLeast(0)))
            }
        }
    }

    /** Ticks are stored as "2026-12-13:CAR=5.4". */
    private fun isDone(date: LocalDate, load: Load) = done.any { it.startsWith("$date:${load.name}=") }

    private fun dayLabel(d: LocalDate, today: LocalDate) = when (d) {
        today -> "Today"
        today.plusDays(1) -> "Tomorrow"
        else -> d.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)
    }
}
