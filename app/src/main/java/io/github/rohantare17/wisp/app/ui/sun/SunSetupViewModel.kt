package io.github.rohantare17.wisp.app.ui.sun

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.rohantare17.wisp.app.data.Outcome
import io.github.rohantare17.wisp.app.data.SunSettingsRepository
import io.github.rohantare17.wisp.app.data.SunSetup
import io.github.rohantare17.wisp.app.sun.Facing
import io.github.rohantare17.wisp.app.sun.Load
import io.github.rohantare17.wisp.app.sun.PhoneApp
import io.github.rohantare17.wisp.app.sun.SunDevices
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SunSetupUiState(
    val query: String = "",
    /** The place we found for what you typed: label, lat, lon. */
    val found: Triple<String, Double, Double>? = null,
    val searching: Boolean = false,
    val error: String? = null,
    val facing: Facing = Facing.UNSURE,
    val loads: Set<Load> = setOf(Load.CAR, Load.HEAT, Load.APPLIANCES),
    val apps: Map<Load, PhoneApp> = emptyMap(),
    /** Shown while you pick the app for this load. */
    val picking: Load? = null,
    val phoneApps: List<PhoneApp> = emptyList(),
    val saved: Boolean = false,
) {
    val canSave get() = found != null && loads.isNotEmpty()
}

/** What the setup screen can ask for. */
interface SunSetupActions {
    fun setQuery(q: String)
    fun setFacing(f: Facing)
    fun toggleLoad(l: Load)
    fun search()
    fun pickAppFor(l: Load?)
    fun chooseApp(app: PhoneApp?)
    fun save()
}

/** One-minute setup: no account, no address, no bill. A rough place, the way the panels face, what you can shift. */
@HiltViewModel
class SunSetupViewModel @Inject constructor(
    private val settings: SunSettingsRepository,
    private val devices: SunDevices,
) : ViewModel(), SunSetupActions {
    private val _state = MutableStateFlow(SunSetupUiState())
    val state: StateFlow<SunSetupUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            val s = settings.setup.first() ?: return@launch
            _state.update {
                it.copy(query = s.placeLabel, found = Triple(s.placeLabel, s.lat, s.lon), facing = s.facing, loads = s.loads,
                    apps = s.apps.mapNotNull { (load, pkg) -> devices.appLabel(pkg)?.let { l -> load to PhoneApp(pkg, l) } }.toMap())
            }
        }
    }

    override fun setQuery(q: String) { _state.update { it.copy(query = q, found = null, error = null) } }
    override fun setFacing(f: Facing) { _state.update { it.copy(facing = f) } }
    override fun toggleLoad(l: Load) { _state.update { it.copy(loads = if (l in it.loads) it.loads - l else it.loads + l) } }

    override fun search() {
        val q = _state.value.query.trim()
        if (q.length < 2) { _state.update { it.copy(error = "Type a city or the 4 digits of your postcode.") }; return }
        _state.update { it.copy(searching = true, error = null) }
        viewModelScope.launch {
            val r = settings.findPlace(q)
            val place = (r as? Outcome.Ok)?.value
            _state.update {
                when {
                    r is Outcome.Failed -> it.copy(searching = false, error = "Couldn't reach the place search. Try again.")
                    place == null -> it.copy(searching = false, error = "Couldn't find \"$q\". Try a city name.")
                    else -> it.copy(searching = false, found = place)
                }
            }
        }
    }

    override fun pickAppFor(l: Load?) {
        _state.update { it.copy(picking = l, phoneApps = if (l != null && it.phoneApps.isEmpty()) devices.launchableApps() else it.phoneApps) }
    }
    override fun chooseApp(app: PhoneApp?) {
        _state.update { s ->
            val l = s.picking ?: return@update s
            s.copy(picking = null, apps = if (app == null) s.apps - l else s.apps + (l to app))
        }
    }

    override fun save() {
        val s = _state.value
        val (label, lat, lon) = s.found ?: run { search(); return }
        viewModelScope.launch {
            settings.save(SunSetup(label, lat, lon, s.facing, s.loads, s.apps.mapValues { it.value.packageName }))
            _state.update { it.copy(saved = true) }
        }
    }
}
