package io.github.rohantare17.wisp.app

import io.github.rohantare17.wisp.app.sun.Load
import io.github.rohantare17.wisp.app.sun.SunNudges
import io.github.rohantare17.wisp.app.sun.SunNudges.Log
import io.github.rohantare17.wisp.app.sun.SunNudges.Nudge
import io.github.rohantare17.wisp.app.sun.SunPlanner
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

/** When Wisp may speak up: the rules in docs/SUN.md. */
class SunNudgesTest {
    private val today = LocalDate.of(2027, 6, 5)
    private fun v(day: io.github.rohantare17.wisp.app.sun.SunDay) = SunPlanner.verdict(day, Load.entries.toSet())
    private val strongToday get() = v(SunDays.strong)
    private val strongTomorrow get() = v(SunDays.day(800.0, date = today.plusDays(1)))
    private fun at(h: Int, m: Int = 0) = LocalDateTime.of(today, java.time.LocalTime.of(h, m))
    private fun nowTime() = strongToday.window!!.start.minusMinutes(10)

    @Test fun evening_plan_at_eight_once() {
        assertTrue(SunNudges.decide(at(20, 5), strongToday, strongTomorrow, Log()) is Nudge.EveningPlan)
        assertNull(SunNudges.decide(at(20, 40), strongToday, strongTomorrow, Log(eveningSent = today)))
        assertNull(SunNudges.decide(at(19, 50), null, strongTomorrow, Log()))
    }

    @Test fun dark_tomorrow_stays_silent() {
        assertNull(SunNudges.decide(at(20), null, v(SunDays.dark), Log()))
    }

    @Test fun use_it_now_just_before_the_window_unless_planned_or_snoozed() {
        val t = LocalDateTime.of(today, nowTime())
        assertTrue(SunNudges.decide(t, strongToday, null, Log()) is Nudge.UseItNow)
        assertNull(SunNudges.decide(t, strongToday, null, Log(nowSent = today)))
        assertNull(SunNudges.decide(t, strongToday, null, Log(snoozed = today)))
        assertNull(SunNudges.decide(t, strongToday, null, Log(plannedFor = today, plannedWindow = SunNudges.windowText(strongToday))))
        assertNull(SunNudges.decide(at(6), strongToday, null, Log()))
    }

    @Test fun morning_update_only_when_the_window_moved() {
        val same = Log(plannedFor = today, plannedWindow = SunNudges.windowText(strongToday))
        assertNull(SunNudges.decide(at(7, 10), strongToday, null, same))
        val moved = same.copy(plannedWindow = "12:00–14:00")
        assertTrue(SunNudges.decide(at(7, 10), strongToday, null, moved) is Nudge.MorningUpdate)
        assertNull(SunNudges.decide(at(7, 10), strongToday, null, moved.copy(morningSent = today)))
    }
}
