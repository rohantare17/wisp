package io.github.rohantare17.wisp.app.data

import android.content.Context
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import io.github.rohantare17.wisp.Car
import io.github.rohantare17.wisp.Cars
import io.github.rohantare17.wisp.FreeSpots
import io.github.rohantare17.wisp.NlParking
import io.github.rohantare17.wisp.NlZones
import io.github.rohantare17.wisp.Overpass
import io.github.rohantare17.wisp.ParkCharge
import io.github.rohantare17.wisp.Parking
import io.github.rohantare17.wisp.ParkingSpot
import io.github.rohantare17.wisp.Place
import io.github.rohantare17.wisp.PlaceFinder
import io.github.rohantare17.wisp.Planner
import io.github.rohantare17.wisp.Store
import io.github.rohantare17.wisp.Walking
import java.util.Calendar
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Result of a call that can fail: the value, or a plain reason. Failure is a value the screen must handle,
 * never an exception and never a silent empty list (docs/ARCHITECTURE.md: "a failure gives a warning, never a plan").
 */
sealed interface Outcome<out T> {
    data class Ok<T>(val value: T) : Outcome<T>
    data class Failed(val reason: String) : Outcome<Nothing>
}

fun <T> Outcome<T>.valueOr(fallback: T): T = (this as? Outcome.Ok)?.value ?: fallback

/** Runs [block] on the IO dispatcher and turns any exception into [Outcome.Failed]. */
suspend fun <T> io(block: () -> T): Outcome<T> = withContext(Dispatchers.IO) {
    try { Outcome.Ok(block()) } catch (e: Exception) { Outcome.Failed(e.message?.take(80) ?: e.javaClass.simpleName) }
}

// ---------- Interfaces: what the screens need, so tests can hand in fakes ----------

interface PlaceRepository {
    suspend fun find(what: String, typed: String): Outcome<PlaceFinder.Result>
}

interface ParkingRepository {
    /** Street zones from the official register (RDW), with whether it answered and whether it was a saved copy. */
    suspend fun zones(at: Place, radiusM: Double, start: Calendar?): NlZones.Result
    /** Official garages with tariffs and live free spaces (RDW/SPDP). Tries twice. */
    suspend fun garages(at: Place, radiusM: Double, start: Calendar?): Outcome<List<NlParking.Garage>>
    /** Car parks from OpenStreetMap. */
    suspend fun carParks(at: Place, radiusM: Double): Outcome<List<ParkingSpot>>
    /** Probably-free street parking (BGT surfaces outside every regulated area). */
    suspend fun freeSpots(at: Place): Outcome<List<FreeSpots.Spot>>
    /** Real walking routes to every point; false when the router didn't answer (straight-line estimates then). */
    suspend fun walking(from: Place, to: List<Pair<Double, Double>>, setOrigin: Boolean = true): Boolean
}

interface PlanRepository {
    suspend fun plan(req: Planner.Request, progress: (Planner.Step, String) -> Unit): Planner.Plan
}

/** Your own settings, shared with the old app so both agree while they live side by side. */
interface SettingsRepository {
    fun battery(): Int
    fun setBattery(pct: Int)
    fun car(): Car
    fun mode(): ParkCharge.Mode
    fun rememberCity(at: Place)
}

// ---------- Implementations over the existing, tested data code ----------

@Singleton
class PlaceRepositoryImpl @Inject constructor(@ApplicationContext private val ctx: Context) : PlaceRepository {
    override suspend fun find(what: String, typed: String) = io {
        if (PlaceFinder.myPlaces.isEmpty()) PlaceFinder.myPlaces = Store.myPlaces(ctx)
        PlaceFinder.findForGo(what, typed)
    }
}

@Singleton
class ParkingRepositoryImpl @Inject constructor(@ApplicationContext private val ctx: Context) : ParkingRepository {
    override suspend fun zones(at: Place, radiusM: Double, start: Calendar?): NlZones.Result = withContext(Dispatchers.IO) {
        try { NlZones.nearResult(ctx, at.lat, at.lon, radiusM, HOURS, start) }
        catch (e: Exception) { NlZones.Result(emptyList(), e.message ?: "no answer", stale = false, reached = false) }
    }

    override suspend fun garages(at: Place, radiusM: Double, start: Calendar?): Outcome<List<NlParking.Garage>> {
        val first = io { NlParking.near(ctx, at.lat, at.lon, radiusM, HOURS, start) }
        if (first is Outcome.Ok) return first
        delay(1500)
        return io { NlParking.near(ctx, at.lat, at.lon, radiusM, HOURS, start) }
    }

    override suspend fun carParks(at: Place, radiusM: Double): Outcome<List<ParkingSpot>> =
        when (val r = io { Parking.near(ctx, at.lat, at.lon, radiusM) }) {
            is Outcome.Ok -> r
            is Outcome.Failed -> Outcome.Failed(Overpass.friendly())
        }

    override suspend fun freeSpots(at: Place): Outcome<List<FreeSpots.Spot>> = io {
        val spots = FreeSpots.near(ctx, at.lat, at.lon)
        if (spots.isEmpty() && FreeSpots.lastNote?.contains("unavailable") == true) throw java.io.IOException(FreeSpots.lastNote)
        spots
    }

    override suspend fun walking(from: Place, to: List<Pair<Double, Double>>, setOrigin: Boolean): Boolean = withContext(Dispatchers.IO) {
        try { Walking.prefetch(from.lat, from.lon, to, setOrigin); Walking.lastError == null } catch (e: Exception) { false }
    }

    companion object { val HOURS = listOf(1.0, 2.0, 4.0, 10.0) }
}

@Singleton
class PlanRepositoryImpl @Inject constructor(@ApplicationContext private val ctx: Context) : PlanRepository {
    override suspend fun plan(req: Planner.Request, progress: (Planner.Step, String) -> Unit): Planner.Plan =
        withContext(Dispatchers.IO) { Planner.make(ctx, req, progress) }
}

@Singleton
class SettingsRepositoryImpl @Inject constructor(@ApplicationContext private val ctx: Context) : SettingsRepository {
    override fun battery() = Store.prefs(ctx).getFloat("batteryNow", 40f).toInt()
    override fun setBattery(pct: Int) { Store.prefs(ctx).edit().putFloat("batteryNow", pct.toFloat()).apply() }
    override fun car(): Car {
        val i = Store.carIndex(ctx)
        val base = if (i < Cars.list.size) Cars.list[i] else {
            val kwh = Store.customKwh(ctx).replace(',', '.').toDoubleOrNull() ?: Store.carKwh(ctx).toDouble()
            if (kwh <= 0) Cars.list[0] else Car(Store.otherCarName(ctx).ifBlank { "Your car" }, kwh, 11.0, 100.0)
        }
        val kwh = Store.carKwh(ctx); val ac = Store.carAcKw(ctx)
        return base.copy(usableKwh = if (kwh > 0) kwh.toDouble() else base.usableKwh, acKw = if (ac > 0) ac.toDouble() else base.acKw)
    }
    override fun mode() = ParkCharge.Mode.entries.firstOrNull { it.name == Store.prefs(ctx).getString("pcMode", "BALANCED") } ?: ParkCharge.Mode.BALANCED
    override fun rememberCity(at: Place) { Store.addRecentCity(ctx, at.lat, at.lon) }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class DataModule {
    @Binds abstract fun places(impl: PlaceRepositoryImpl): PlaceRepository
    @Binds abstract fun parking(impl: ParkingRepositoryImpl): ParkingRepository
    @Binds abstract fun plans(impl: PlanRepositoryImpl): PlanRepository
    @Binds abstract fun settings(impl: SettingsRepositoryImpl): SettingsRepository
}
