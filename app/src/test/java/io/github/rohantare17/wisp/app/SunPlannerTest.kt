package io.github.rohantare17.wisp.app

import io.github.rohantare17.wisp.app.sun.Load
import io.github.rohantare17.wisp.app.sun.Strength
import io.github.rohantare17.wisp.app.sun.SunDay
import io.github.rohantare17.wisp.app.sun.SunHour
import io.github.rohantare17.wisp.app.sun.SunNudges
import io.github.rohantare17.wisp.app.sun.SunPlanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.exp
import kotlin.math.pow

/** Builds days with a bell-shaped sun around 13:00. */
object SunDays {
    fun day(peakWm2: Double, cloud: Int = 10, date: LocalDate = LocalDate.of(2027, 6, 5), widthH: Double = 2.6) = SunDay(
        date, LocalTime.of(5, 30), LocalTime.of(22, 0),
        (0 until 24).map { h -> SunHour(LocalTime.of(h, 0), peakWm2 * exp(-((h + 0.5 - 13.0) / widthH).pow(2)), cloud) },
    )
    val strong get() = day(800.0)
    val cloudy get() = day(520.0, cloud = 70, widthH = 1.4)
    val dark get() = day(90.0, cloud = 100)
}

class SunPlannerTest {
    private val all = Load.entries.toSet()

    @Test fun strong_day_has_a_wide_window_and_the_car_saves_most() {
        val v = SunPlanner.verdict(SunDays.strong, all)
        assertEquals(Strength.STRONG, v.strength)
        val w = v.window!!
        assertTrue("window starts by noon: $w", w.start <= LocalTime.NOON)
        assertTrue("window lasts 3h+: $w", w.endInclusive.hour - w.start.hour >= 3)
        assertEquals(Load.CAR, v.loads.first().load)
        assertTrue(v.loads.zipWithNext().all { (a, b) -> a.saving >= b.saving })
        assertTrue("worth a notification", SunNudges.worthIt(v))
    }

    @Test fun fixed_loads_sit_inside_the_window() {
        val v = SunPlanner.verdict(SunDays.strong, all)
        val w = v.window!!
        v.loads.forEach { assertTrue("${it.load} ${it.from}–${it.to} in $w", it.from >= w.start && it.to <= w.endInclusive) }
    }

    @Test fun cloudy_day_is_short_and_smaller() {
        val strong = SunPlanner.verdict(SunDays.strong, all)
        val v = SunPlanner.verdict(SunDays.cloudy, all)
        assertEquals(Strength.CLOUDY, v.strength)
        assertTrue(v.cloudy)
        assertTrue(v.total < strong.total)
        assertTrue(v.total >= SunPlanner.MIN_SAVING)
    }

    @Test fun dark_day_says_skip() {
        val v = SunPlanner.verdict(SunDays.dark, all)
        assertEquals(Strength.DARK, v.strength)
        assertNull(v.window)
        assertTrue(v.loads.isEmpty())
    }

    @Test fun only_the_loads_you_can_shift() {
        val v = SunPlanner.verdict(SunDays.strong, setOf(Load.APPLIANCES))
        assertEquals(listOf(Load.APPLIANCES), v.loads.map { it.load })
    }

    @Test fun savings_are_rounded_to_ten_cents() {
        SunPlanner.verdict(SunDays.strong, all).loads.forEach {
            assertEquals(it.saving, Math.round(it.saving * 10) / 10.0, 1e-9)
        }
    }

    @Test fun no_surplus_no_window() {
        assertNull(SunPlanner.bestWindow(listOf(0.0, 0.5, 0.9, 0.4), 1.0))
        assertEquals(1..3, SunPlanner.bestWindow(listOf(0.2, 1.2, 2.0, 1.1, 0.3), 1.0))
    }
}
