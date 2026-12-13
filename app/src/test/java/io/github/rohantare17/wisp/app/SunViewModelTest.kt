package io.github.rohantare17.wisp.app

import io.github.rohantare17.wisp.app.data.Outcome
import io.github.rohantare17.wisp.app.data.SunForecastRepository
import io.github.rohantare17.wisp.app.data.SunSettingsRepository
import io.github.rohantare17.wisp.app.data.SunSetup
import io.github.rohantare17.wisp.app.sun.DayVerdict
import io.github.rohantare17.wisp.app.sun.Facing
import io.github.rohantare17.wisp.app.sun.Load
import io.github.rohantare17.wisp.app.sun.PhoneApp
import io.github.rohantare17.wisp.app.sun.Strength
import io.github.rohantare17.wisp.app.sun.SunDay
import io.github.rohantare17.wisp.app.sun.SunDevices
import io.github.rohantare17.wisp.app.sun.SunNudges
import io.github.rohantare17.wisp.app.ui.sun.SunViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset

/** The Energy tab's ViewModel with fakes: no network, no phone. */
@OptIn(ExperimentalCoroutinesApi::class)
class SunViewModelTest {
    private val today = LocalDate.of(2027, 6, 5)
    private val clock = Clock.fixed(today.atTime(9, 0).toInstant(ZoneOffset.UTC), ZoneOffset.UTC)
    private val home = SunSetup("Eindhoven", 51.44, 5.48, Facing.SOUTH, Load.entries.toSet(), mapOf(Load.CAR to "com.example.car"))

    class FakeForecast(var days: List<SunDay>) : SunForecastRepository {
        var fail = false
        override suspend fun forecast(lat: Double, lon: Double, facing: Facing) = if (fail) Outcome.Failed("down") else Outcome.Ok(days)
        // Eindhoven-like averages for 4 kWp: almost nothing in winter, plenty in summer.
        override suspend fun monthly(lat: Double, lon: Double, facing: Facing): Outcome<List<Double>> =
            Outcome.Ok(listOf(110.0, 180.0, 320.0, 450.0, 520.0, 520.0, 520.0, 460.0, 350.0, 240.0, 130.0, 90.0))
    }

    class FakeSettings(setup: SunSetup?) : SunSettingsRepository {
        override val setup = MutableStateFlow(setup)
        override val done = MutableStateFlow(emptySet<String>())
        var log = SunNudges.Log()
        override suspend fun save(setup: SunSetup) { this.setup.value = setup }
        override suspend fun setDone(date: LocalDate, load: Load, saving: Double, done: Boolean) {
            val key = "$date:${load.name}"
            this.done.value = this.done.value.filterNot { it.startsWith(key) }.toSet() + if (done) setOf("$key=$saving") else emptySet()
        }
        override suspend fun log() = log
        override suspend fun updateLog(change: (SunNudges.Log) -> SunNudges.Log) { log = change(log) }
        override suspend fun findPlace(q: String): Outcome<Triple<String, Double, Double>?> = Outcome.Ok(null)
    }

    class FakeDevices : SunDevices {
        val opened = ArrayList<String>(); var planned: DayVerdict? = null; var checks = 0
        override fun launchableApps() = listOf(PhoneApp("com.example.car", "Car app"))
        override fun open(packageName: String): Boolean { opened += packageName; return true }
        override fun appLabel(packageName: String) = "Car app"
        override fun startChecks() { checks++ }
        override fun planReminders(verdict: DayVerdict, now: LocalDateTime) { planned = verdict }
        override fun cancelReminders() { planned = null }
    }

    private val days = listOf(
        SunDays.day(520.0, cloud = 70, date = today, widthH = 1.4),
        SunDays.day(800.0, date = today.plusDays(1)),
        SunDays.day(90.0, cloud = 100, date = today.plusDays(2)),
    )

    @Before fun setUp() = Dispatchers.setMain(StandardTestDispatcher())
    @After fun tearDown() = Dispatchers.resetMain()

    @Test fun no_setup_asks_for_it() = runTest {
        val vm = SunViewModel(FakeForecast(days), FakeSettings(null), FakeDevices(), clock)
        advanceUntilIdle()
        assertTrue(vm.state.value.needsSetup)
    }

    @Test fun three_days_with_their_verdicts() = runTest {
        val devices = FakeDevices()
        val vm = SunViewModel(FakeForecast(days), FakeSettings(home), devices, clock)
        advanceUntilIdle()
        val s = vm.state.value
        assertEquals(listOf("Today", "Tomorrow", "Mon"), s.days.map { it.label })   // up to 7, as many as the forecast has
        assertEquals(listOf(Strength.CLOUDY, Strength.STRONG, Strength.DARK), s.days.map { it.verdict.strength })
        assertTrue(s.tomorrowWorthIt)
        assertEquals("Car app", s.days[1].loads.first { it.planned.load == Load.CAR }.appLabel)
        assertEquals(1, devices.checks)
    }

    @Test fun tick_counts_toward_the_week() = runTest {
        val vm = SunViewModel(FakeForecast(days), FakeSettings(home), FakeDevices(), clock)
        advanceUntilIdle()
        val p = vm.state.value.days[0].loads.first().planned
        vm.toggleDone(today, p); advanceUntilIdle()
        assertTrue(vm.state.value.days[0].loads.first().done)
        assertEquals(p.saving, vm.state.value.weekSaved, 1e-9)
    }

    @Test fun plan_it_sets_reminders_and_remembers_the_window() = runTest {
        val settings = FakeSettings(home); val devices = FakeDevices()
        val vm = SunViewModel(FakeForecast(days), settings, devices, clock)
        advanceUntilIdle()
        vm.planTomorrow(); advanceUntilIdle()
        assertNotNull(devices.planned)
        assertEquals(today.plusDays(1), settings.log.plannedFor)
        assertTrue(vm.state.value.plannedTomorrow)
        vm.unplanTomorrow(); advanceUntilIdle()
        assertFalse(vm.state.value.plannedTomorrow)
    }

    @Test fun all_grey_shows_the_season() = runTest {
        val grey = (0L until 7L).map { SunDays.day(90.0, cloud = 100, date = today.plusDays(it)) }
        val vm = SunViewModel(FakeForecast(grey), FakeSettings(home), FakeDevices(), clock)
        advanceUntilIdle()
        assertEquals(7, vm.state.value.days.size)
        assertTrue(vm.state.value.showSeason)
        // Not when a good day is coming.
        val vm2 = SunViewModel(FakeForecast(days), FakeSettings(home), FakeDevices(), clock)
        advanceUntilIdle()
        assertFalse(vm2.state.value.showSeason)
    }

    @Test fun forecast_down_says_so() = runTest {
        val f = FakeForecast(days).apply { fail = true }
        val vm = SunViewModel(f, FakeSettings(home), FakeDevices(), clock)
        advanceUntilIdle()
        assertNotNull(vm.state.value.error)
    }

    @Test fun open_app_without_one_picked_explains() = runTest {
        val devices = FakeDevices()
        val vm = SunViewModel(FakeForecast(days), FakeSettings(home), devices, clock)
        advanceUntilIdle()
        vm.openApp(Load.CAR); vm.openApp(Load.HEAT)
        assertEquals(listOf("com.example.car"), devices.opened)
        assertNotNull(vm.state.value.message)
    }
}
