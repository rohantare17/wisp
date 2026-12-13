package io.github.rohantare17.wisp.app.sun

import java.time.Month
import java.time.YearMonth
import kotlin.math.max
import kotlin.math.min

/**
 * The season outlook for when the next days are grey (docs/SUN.md): what using your own sun is worth per month,
 * from the EU's long-term solar averages (PVGIS) for your place. Pure logic.
 *
 * Per month: production minus what the home uses anyway while the panels produce = surplus; you can only gain on
 * the part your shiftable loads can absorb. That gives "up to about": a ceiling, honestly labelled.
 */
object SunSeason {
    /** Hours a day the panels produce something in the Netherlands, January to December (rough). */
    private val PRODUCING_HOURS = doubleArrayOf(8.0, 10.0, 12.0, 13.5, 15.0, 16.0, 16.0, 14.5, 12.5, 11.0, 9.0, 7.5)

    /** Energy a home can move to sunny hours in a month, per load: 8 car charges, daily hot water, ~17 runs. */
    private fun shiftableKwh(l: Load) = when (l) { Load.CAR -> 160.0; Load.HEAT -> 60.0; Load.APPLIANCES -> 30.0 }

    /** Below this a month isn't "sun season". */
    const val SEASON_EUR = 10.0

    /** [kwh]: production that month; breaks ties when several months reach the same ceiling. */
    data class MonthValue(val month: Month, val eur: Double, val kwh: Double)

    data class Outlook(val months: List<MonthValue>) {
        val best get() = months.maxWith(compareBy<MonthValue>({ it.eur }, { it.kwh }))
        /** The first month from [from] onwards (wrapping into next year) that is sun season, or null if none is. */
        fun seasonStart(from: Month): Month? = (0 until 12).map { from.plus(it.toLong()) }.firstOrNull { m -> months[m.ordinal].eur >= SEASON_EUR }
        fun inSeason(m: Month) = months[m.ordinal].eur >= SEASON_EUR
    }

    /** [monthlyKwh]: PVGIS production per month (January first) for [Assumptions.peakKw]. */
    fun outlook(monthlyKwh: List<Double>, loads: Set<Load>, a: Assumptions = Assumptions(), year: Int = 2027): Outlook {
        require(monthlyKwh.size == 12) { "need 12 months" }
        val shiftable = loads.sumOf(::shiftableKwh)
        return Outlook(Month.entries.map { m ->
            val days = YearMonth.of(year, m).lengthOfMonth()
            val surplus = max(0.0, monthlyKwh[m.ordinal] - a.baseLoadKw * PRODUCING_HOURS[m.ordinal] * days)
            MonthValue(m, Math.round(min(surplus, shiftable) * a.valuePerKwh).toDouble(), monthlyKwh[m.ordinal])   // whole euros: it's an outlook
        })
    }
}
