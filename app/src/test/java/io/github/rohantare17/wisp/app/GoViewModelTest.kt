package io.github.rohantare17.wisp.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import io.github.rohantare17.wisp.Car
import io.github.rohantare17.wisp.Cars
import io.github.rohantare17.wisp.FreeSpots
import io.github.rohantare17.wisp.NlParking
import io.github.rohantare17.wisp.NlZones
import io.github.rohantare17.wisp.ParkCharge
import io.github.rohantare17.wisp.ParkingSpot
import io.github.rohantare17.wisp.Place
import io.github.rohantare17.wisp.PlaceFinder
import io.github.rohantare17.wisp.Planner
import io.github.rohantare17.wisp.app.data.Outcome
import io.github.rohantare17.wisp.app.data.ParkingRepository
import io.github.rohantare17.wisp.app.data.PlaceRepository
import io.github.rohantare17.wisp.app.data.PlanRepository
import io.github.rohantare17.wisp.app.data.SettingsRepository
import io.github.rohantare17.wisp.app.ui.go.GoViewModel
import io.github.rohantare17.wisp.app.ui.go.StepState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Calendar

/** Go's ViewModel with fake data: no network, no Android. */
@OptIn(ExperimentalCoroutinesApi::class)
class GoViewModelTest {
    private val eindhoven = PlaceFinder.Candidate("Five Guys, Eindhoven", 51.4400, 5.4780, "restaurant", "test", 10.0, 1.0)
    private val lot = ParkingSpot("Mathildelaan garage", "Car park", 51.4405, 5.4785, true, "€2/hour", 2.0, null, 300, null, null, null, null, 80.0)
    private val freeLot = ParkingSpot("Free lot", "Car park", 51.4420, 5.4790, false, null, null, null, 40, null, null, null, null, 250.0)

    class FakePlaces(var result: Outcome<PlaceFinder.Result>) : PlaceRepository {
        var calls = 0
        override suspend fun find(what: String, typed: String): Outcome<PlaceFinder.Result> { calls++; return result }
    }
    class FakeParking(var zoneError: String? = null, var spots: List<ParkingSpot> = emptyList()) : ParkingRepository {
        override suspend fun zones(at: Place, radiusM: Double, start: Calendar?) = NlZones.Result(emptyList(), zoneError, false, zoneError == null)
        override suspend fun garages(at: Place, radiusM: Double, start: Calendar?): Outcome<List<NlParking.Garage>> = Outcome.Ok(emptyList())
        override suspend fun carParks(at: Place, radiusM: Double): Outcome<List<ParkingSpot>> = Outcome.Ok(spots)
        override suspend fun freeSpots(at: Place): Outcome<List<FreeSpots.Spot>> = Outcome.Ok(emptyList())
        override suspend fun walking(from: Place, to: List<Pair<Double, Double>>, setOrigin: Boolean) = false
    }
    class FakePlans : PlanRepository {
        var calls = 0
        override suspend fun plan(req: Planner.Request, progress: (Planner.Step, String) -> Unit): Planner.Plan { calls++; throw IllegalStateException("no chargers in tests") }
    }
    class FakeSettings : SettingsRepository {
        var bat = 40
        override fun battery() = bat
        override fun setBattery(pct: Int) { bat = pct }
        override fun car(): Car = Cars.list[0]
        override fun mode() = ParkCharge.Mode.BALANCED
        override fun rememberCity(at: Place) {}
    }

    @Before fun setUp() = Dispatchers.setMain(StandardTestDispatcher())
    @After fun tearDown() = Dispatchers.resetMain()

    @Test fun sure_place_runs_the_checklist_and_picks() = runTest {
        val places = FakePlaces(Outcome.Ok(PlaceFinder.Result(eindhoven, true, listOf(eindhoven), "test")))
        val plans = FakePlans()
        val vm = GoViewModel(places, FakeParking(spots = listOf(lot, freeLot)), plans, FakeSettings())
        vm.setQuery("Five Guys Eindhoven for 2 hours")
        vm.search()
        advanceUntilIdle()
        val s = vm.state.value
        assertEquals(2.0, s.hours, 0.0)
        assertEquals("Five Guys, Eindhoven", s.center?.name)
        assertEquals(StepState.DONE, s.steps[0].state)
        assertEquals(StepState.WARN, s.steps[3].state)          // router didn't answer: estimates, said so
        assertTrue(s.picks.isNotEmpty())
        assertEquals("Free lot", s.picks.first { it.isBest }.row.name)
        assertEquals(1, plans.calls)
        assertFalse(s.busy)
    }

    @Test fun unsure_place_asks_which_one() = runTest {
        val other = eindhoven.copy(label = "Five Guys, Utrecht", lat = 52.09, lon = 5.12)
        val vm = GoViewModel(FakePlaces(Outcome.Ok(PlaceFinder.Result(null, false, listOf(eindhoven, other), "two"))), FakeParking(), FakePlans(), FakeSettings())
        vm.setQuery("Five Guys"); vm.search(); advanceUntilIdle()
        assertEquals(2, vm.state.value.choices?.size)
        assertNull(vm.state.value.center)
    }

    @Test fun official_register_down_means_warning_and_no_plan() = runTest {
        val plans = FakePlans()
        val vm = GoViewModel(FakePlaces(Outcome.Ok(PlaceFinder.Result(eindhoven, true, listOf(eindhoven), "test"))),
            FakeParking(zoneError = "timeout", spots = listOf(lot)), plans, FakeSettings())
        vm.setQuery("Five Guys Eindhoven"); vm.search(); advanceUntilIdle()
        val s = vm.state.value
        assertEquals(StepState.WARN, s.steps[1].state)
        assertTrue(s.warnings.any { it.contains("didn't answer") })
        assertEquals(0, plans.calls)
        assertNull(s.best)
    }

    @Test fun place_search_down_says_so() = runTest {
        val vm = GoViewModel(FakePlaces(Outcome.Failed("offline")), FakeParking(), FakePlans(), FakeSettings())
        vm.setQuery("Five Guys"); vm.search(); advanceUntilIdle()
        assertTrue(vm.state.value.status!!.contains("Couldn't reach"))
        assertFalse(vm.state.value.busy)
    }
}
