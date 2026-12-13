package io.github.rohantare17.wisp.app.sun

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * When Wisp may speak up (docs/SUN.md). Pure rules, so they're tested without a phone:
 *
 * - **Evening plan**, 20:00 the evening before, only if tomorrow saves at least [SunPlanner.MIN_SAVING].
 * - **Morning update**, only if you planned today and the window moved.
 * - **Use your sun now**, about 15 minutes before the window, only if nothing is planned and you didn't say "Not today".
 * - A dark day sends nothing. Each kind at most once a day.
 */
object SunNudges {
    const val EVENING_HOUR = 20
    const val MORNING_HOUR = 7
    const val NOW_LEAD_MIN = 15L

    /** What has already happened, as stored on the phone. */
    data class Log(
        val eveningSent: LocalDate? = null,
        val morningSent: LocalDate? = null,
        val nowSent: LocalDate? = null,
        val snoozed: LocalDate? = null,
        /** The day you pressed "Plan it" for, and the window it was planned with ("11:00–15:00"). */
        val plannedFor: LocalDate? = null,
        val plannedWindow: String? = null,
    )

    sealed interface Nudge {
        val date: LocalDate
        data class EveningPlan(override val date: LocalDate, val verdict: DayVerdict) : Nudge
        data class MorningUpdate(override val date: LocalDate, val verdict: DayVerdict) : Nudge
        data class UseItNow(override val date: LocalDate, val verdict: DayVerdict) : Nudge
    }

    /** The one nudge to send at [now], or null. [today] and [tomorrow] are the latest verdicts. */
    fun decide(now: LocalDateTime, today: DayVerdict?, tomorrow: DayVerdict?, log: Log): Nudge? {
        val date = now.toLocalDate()
        if (now.hour == EVENING_HOUR && log.eveningSent != date && tomorrow != null && worthIt(tomorrow))
            return Nudge.EveningPlan(date.plusDays(1), tomorrow)
        if (today == null) return null
        if (now.hour == MORNING_HOUR && log.morningSent != date && log.plannedFor == date && worthIt(today) &&
            log.plannedWindow != windowText(today))
            return Nudge.MorningUpdate(date, today)
        val start = today.window?.start ?: return null
        val nudgeAt = start.minusMinutes(NOW_LEAD_MIN)
        val t = now.toLocalTime()
        if (worthIt(today) && t >= nudgeAt && t < start && log.nowSent != date && log.snoozed != date && log.plannedFor != date)
            return Nudge.UseItNow(date, today)
        return null
    }

    fun worthIt(v: DayVerdict) = v.strength != Strength.DARK && v.total >= SunPlanner.MIN_SAVING

    fun windowText(v: DayVerdict): String? = v.window?.let { "${hhmm(it.start)}–${hhmm(it.endInclusive)}" }

    fun hhmm(t: LocalTime): String = "%02d:%02d".format(t.hour, t.minute)
}
