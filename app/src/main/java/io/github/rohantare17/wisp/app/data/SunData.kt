package io.github.rohantare17.wisp.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import io.github.rohantare17.wisp.Geo
import io.github.rohantare17.wisp.Http
import io.github.rohantare17.wisp.app.sun.Facing
import io.github.rohantare17.wisp.app.sun.Load
import io.github.rohantare17.wisp.app.sun.SunDay
import io.github.rohantare17.wisp.app.sun.SunHour
import io.github.rohantare17.wisp.app.sun.SunNudges
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONObject
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt

// ---------- What the Energy tab needs ----------

/** Your home's sun setup. Only a rough place (about 1 km) is kept: enough for the weather, never your address. */
data class SunSetup(
    val placeLabel: String,
    val lat: Double,
    val lon: Double,
    val facing: Facing = Facing.UNSURE,
    val loads: Set<Load> = setOf(Load.CAR, Load.HEAT, Load.APPLIANCES),
    /** The app to open for each load (package name), picked by you. */
    val apps: Map<Load, String> = emptyMap(),
)

interface SunForecastRepository {
    /** Today and the next two days, hour by hour. */
    suspend fun forecast(lat: Double, lon: Double, facing: Facing): Outcome<List<SunDay>>
}

interface SunSettingsRepository {
    val setup: Flow<SunSetup?>
    suspend fun save(setup: SunSetup)
    /** Loads you ticked as done, as "2026-12-13:CAR=5.4". */
    val done: Flow<Set<String>>
    suspend fun setDone(date: LocalDate, load: Load, saving: Double, done: Boolean)
    suspend fun log(): SunNudges.Log
    suspend fun updateLog(change: (SunNudges.Log) -> SunNudges.Log)
    /** Finds a city or 4-digit postcode. */
    suspend fun findPlace(q: String): Outcome<Triple<String, Double, Double>?>
}

// ---------- Open-Meteo: free, no key ----------

@Singleton
class SunForecastRepositoryImpl @Inject constructor(@ApplicationContext private val ctx: Context) : SunForecastRepository {
    override suspend fun forecast(lat: Double, lon: Double, facing: Facing) = io {
        val url = String.format(
            Locale.US,
            "https://api.open-meteo.com/v1/forecast?latitude=%.2f&longitude=%.2f&timezone=auto&forecast_days=3" +
                "&hourly=global_tilted_irradiance,cloud_cover&daily=sunrise,sunset&tilt=%d&azimuth=%d",
            lat, lon, facing.tilt, facing.azimuth,
        )
        SunForecastParser.parse(Http.getCached(ctx, url, maxAgeMs = 60 * 60_000L, staleOkMs = 6 * 60 * 60_000L))
    }
}

object SunForecastParser {
    /** Open-Meteo's answer → days. Irradiance is the mean of the hour *before* each time stamp, so it moves back an hour. */
    fun parse(json: String): List<SunDay> {
        val o = JSONObject(json)
        val h = o.getJSONObject("hourly")
        val times = h.getJSONArray("time")
        val gti = h.getJSONArray("global_tilted_irradiance")
        val cloud = h.getJSONArray("cloud_cover")
        val byDate = LinkedHashMap<LocalDate, MutableList<SunHour>>()
        for (i in 0 until times.length()) {
            val end = LocalDateTime.parse(times.getString(i))
            val start = end.minusHours(1)
            val w = gti.optDouble(i).takeIf { !it.isNaN() } ?: 0.0
            val c = cloud.optDouble(i).takeIf { !it.isNaN() }?.roundToInt() ?: 0
            byDate.getOrPut(start.toLocalDate()) { ArrayList() } += SunHour(start.toLocalTime(), w, c)
        }
        val d = o.getJSONObject("daily")
        val days = d.getJSONArray("time")
        return (0 until days.length()).mapNotNull { i ->
            val date = LocalDate.parse(days.getString(i))
            val hours = byDate[date]?.sortedBy { it.time } ?: return@mapNotNull null
            if (hours.size < 20) return@mapNotNull null   // the last day ends an hour early: fine, it's night
            SunDay(date, LocalDateTime.parse(d.getJSONArray("sunrise").getString(i)).toLocalTime(),
                LocalDateTime.parse(d.getJSONArray("sunset").getString(i)).toLocalTime(), hours)
        }
    }
}

// ---------- Settings and the nudge log, in DataStore ----------

private val Context.sunStore: DataStore<Preferences> by preferencesDataStore("sun")

@Singleton
class SunSettingsRepositoryImpl @Inject constructor(@ApplicationContext private val ctx: Context) : SunSettingsRepository {
    private val store get() = ctx.sunStore

    override val setup: Flow<SunSetup?> = ctx.sunStore.data.map { p ->
        val place = p[PLACE] ?: return@map null
        val (label, lat, lon) = place.split('|').takeIf { it.size == 3 } ?: return@map null
        SunSetup(
            placeLabel = label, lat = lat.toDoubleOrNull() ?: return@map null, lon = lon.toDoubleOrNull() ?: return@map null,
            facing = Facing.entries.firstOrNull { it.name == p[FACING] } ?: Facing.UNSURE,
            loads = p[LOADS]?.mapNotNull { n -> Load.entries.firstOrNull { it.name == n } }?.toSet() ?: Load.entries.toSet(),
            apps = p[APPS].orEmpty().mapNotNull { e ->
                val (k, v) = e.split('=').takeIf { it.size == 2 } ?: return@mapNotNull null
                Load.entries.firstOrNull { it.name == k }?.let { it to v }
            }.toMap(),
        )
    }

    override suspend fun save(setup: SunSetup) {
        store.edit { p ->
            // About 1 km: enough for the weather, not enough to find a house.
            p[PLACE] = String.format(Locale.US, "%s|%.2f|%.2f", setup.placeLabel.replace("|", " "), setup.lat, setup.lon)
            p[FACING] = setup.facing.name
            p[LOADS] = setup.loads.map { it.name }.toSet()
            p[APPS] = setup.apps.map { (k, v) -> "${k.name}=$v" }.toSet()
        }
    }

    override val done: Flow<Set<String>> = ctx.sunStore.data.map { it[DONE].orEmpty() }

    override suspend fun setDone(date: LocalDate, load: Load, saving: Double, done: Boolean) {
        store.edit { p ->
            val key = "$date:${load.name}"
            val keep = p[DONE].orEmpty().filterNot { it.startsWith("$key=") || it.substringBefore(':') < date.minusDays(14).toString() }
            p[DONE] = if (done) keep.toSet() + "$key=$saving" else keep.toSet()
        }
    }

    override suspend fun log(): SunNudges.Log = store.data.first().let { p ->
        SunNudges.Log(
            eveningSent = p[EVENING].date(), morningSent = p[MORNING].date(), nowSent = p[NOW].date(),
            snoozed = p[SNOOZED].date(), plannedFor = p[PLANNED_FOR].date(), plannedWindow = p[PLANNED_WINDOW],
        )
    }

    override suspend fun updateLog(change: (SunNudges.Log) -> SunNudges.Log) {
        val n = change(log())
        store.edit { p ->
            p.put(EVENING, n.eveningSent); p.put(MORNING, n.morningSent); p.put(NOW, n.nowSent)
            p.put(SNOOZED, n.snoozed); p.put(PLANNED_FOR, n.plannedFor)
            if (n.plannedWindow == null) p.remove(PLANNED_WINDOW) else p[PLANNED_WINDOW] = n.plannedWindow
        }
    }

    override suspend fun findPlace(q: String) = io {
        Geo.searchAddress(q.trim()).firstOrNull()?.let { Triple(it.name, it.lat, it.lon) }
    }

    private fun String?.date() = this?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    private fun androidx.datastore.preferences.core.MutablePreferences.put(k: Preferences.Key<String>, d: LocalDate?) {
        if (d == null) remove(k) else this[k] = d.toString()
    }

    private companion object {
        val PLACE = stringPreferencesKey("place")
        val FACING = stringPreferencesKey("facing")
        val LOADS = stringSetPreferencesKey("loads")
        val APPS = stringSetPreferencesKey("apps")
        val DONE = stringSetPreferencesKey("done")
        val EVENING = stringPreferencesKey("evening_sent")
        val MORNING = stringPreferencesKey("morning_sent")
        val NOW = stringPreferencesKey("now_sent")
        val SNOOZED = stringPreferencesKey("snoozed")
        val PLANNED_FOR = stringPreferencesKey("planned_for")
        val PLANNED_WINDOW = stringPreferencesKey("planned_window")
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class SunModule {
    @Binds abstract fun forecast(impl: SunForecastRepositoryImpl): SunForecastRepository
    @Binds abstract fun settings(impl: SunSettingsRepositoryImpl): SunSettingsRepository

    companion object {
        @Provides fun clock(): Clock = Clock.systemDefaultZone()
    }
}
