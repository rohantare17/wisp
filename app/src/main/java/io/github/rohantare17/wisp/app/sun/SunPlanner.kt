package io.github.rohantare17.wisp.app.sun

import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * "Use your sun first" (docs/SUN.md). Pure logic, no Android: hourly sun forecast in, one verdict per day out.
 *
 * From 1 January 2027 power sent to the grid earns almost nothing, while power from the grid costs the full price.
 * Every kWh a home uses straight from its own panels is therefore worth about [Assumptions.valuePerKwh]. This
 * planner finds the hours with real surplus (production above what the home already uses) and puts the loads the
 * user can shift into them, biggest saving first.
 */

/** Which way the panels face. Changes the shape of the day: south peaks at noon, east-west is flatter and wider. */
enum class Facing(val label: String, val tilt: Int, val azimuth: Int) {
    SOUTH("South", 35, 0),
    EAST_WEST("East-West", 10, 0),
    UNSURE("Not sure", 30, 0),
}

/** The loads a home can move to sunny hours, with rough energy per run and how long a run takes. */
enum class Load(val label: String, val kwh: Double, val hours: Int, val hint: String) {
    CAR("Car", 20.0, 0, "Charge"),
    HEAT("Boiler / heat pump", 2.0, 1, "Heat water"),
    APPLIANCES("Appliances", 1.8, 2, "Run dishwasher and washer"),
}

/** Numbers for a typical Dutch home until the user personalises (shown as estimates in the UI). */
data class Assumptions(
    val peakKw: Double = 4.0,          // about 10 panels
    val performance: Double = 0.8,     // inverter, heat and dirt losses
    val baseLoadKw: Double = 0.35,     // fridge, router, standby: used anyway
    val buyPerKwh: Double = 0.28,
    val sellPerKwh: Double = 0.02,
    val windowMinKw: Double = 1.0,     // surplus that makes shifting worthwhile
) {
    val valuePerKwh get() = buyPerKwh - sellPerKwh
}

/** One hour of forecast: start time, sunlight on the panels (W/m²) and cloud cover (%). */
data class SunHour(val time: LocalTime, val wm2: Double, val cloudPct: Int)

data class SunDay(val date: LocalDate, val sunrise: LocalTime, val sunset: LocalTime, val hours: List<SunHour>)

enum class Strength { STRONG, CLOUDY, DARK }

/** A load placed in the day: when to run it and what it saves against running it in the evening. */
data class PlannedLoad(val load: Load, val from: LocalTime, val to: LocalTime, val kwhFromSun: Double, val saving: Double) {
    val id get() = load.name
}

data class DayVerdict(
    val day: SunDay,
    val strength: Strength,
    /** Best window, null on a dark day. */
    val window: ClosedRange<LocalTime>?,
    /** Shiftable loads placed in the window, biggest saving first. Empty on a dark day. */
    val loads: List<PlannedLoad>,
    /** 0..1: how high the sun climbs today compared with a bright summer noon (drives the arc's height). */
    val sunHeight: Double,
    val cloudy: Boolean,
) {
    val total get() = loads.sumOf { it.saving }
}

object SunPlanner {
    /** Below this a day is not worth a notification or a plan. */
    const val MIN_SAVING = 0.5
    private const val BRIGHT_WM2 = 800.0

    fun verdict(day: SunDay, loads: Set<Load>, a: Assumptions = Assumptions()): DayVerdict {
        val surplus = day.hours.map { max(0.0, a.peakKw * a.performance * it.wm2 / 1000.0 - a.baseLoadKw) }
        val peakWm2 = day.hours.maxOfOrNull { it.wm2 } ?: 0.0
        val daylight = day.hours.filter { it.time >= day.sunrise && it.time < day.sunset }
        val cloudy = daylight.isNotEmpty() && daylight.map { it.cloudPct }.average() >= 50
        val height = min(1.0, peakWm2 / BRIGHT_WM2)

        val window = bestWindow(surplus, a.windowMinKw)
        if (window == null) return DayVerdict(day, Strength.DARK, null, emptyList(), height, cloudy)

        val placed = place(day, surplus, window, loads, a).sortedByDescending { it.saving }
        val total = placed.sumOf { it.saving }
        val hours = window.last - window.first + 1
        val strength = when {
            hours >= 3 && total >= 1.0 -> Strength.STRONG
            total >= MIN_SAVING -> Strength.CLOUDY
            else -> Strength.DARK
        }
        val range = day.hours[window.first].time..day.hours[window.last].time.plusHours(1)
        return if (strength == Strength.DARK) DayVerdict(day, strength, null, emptyList(), height, cloudy)
        else DayVerdict(day, strength, range, placed, height, cloudy)
    }

    /** The longest run of hours with at least [minKw] surplus, around the sunniest hour. Null if there is none. */
    internal fun bestWindow(surplus: List<Double>, minKw: Double): IntRange? {
        val peak = surplus.indices.maxByOrNull { surplus[it] } ?: return null
        if (surplus[peak] < minKw) return null
        var from = peak; var to = peak
        while (from > 0 && surplus[from - 1] >= minKw) from--
        while (to < surplus.lastIndex && surplus[to + 1] >= minKw) to++
        return from..to
    }

    /**
     * Fixed loads first, each in the sunniest free hours of the window (so they get the most from the sun); the car
     * then soaks up whatever surplus is left across the whole window.
     */
    private fun place(day: SunDay, surplus: List<Double>, window: IntRange, loads: Set<Load>, a: Assumptions): List<PlannedLoad> {
        val left = surplus.toMutableList()
        val out = ArrayList<PlannedLoad>()
        for (load in loads.filter { it.hours > 0 }.sortedByDescending { it.kwh }) {
            val start = bestStart(left, window, load.hours) ?: continue
            val slot = start until start + load.hours
            val perHour = load.kwh / load.hours
            var fromSun = 0.0
            for (h in slot) { val used = min(perHour, left[h]); fromSun += used; left[h] -= used }
            out += planned(day, load, slot.first, slot.last, fromSun, a)
        }
        if (Load.CAR in loads) {
            val fromSun = min(Load.CAR.kwh, window.sumOf { left[it] })
            out += planned(day, Load.CAR, window.first, window.last, fromSun, a)
        }
        return out.filter { it.saving >= 0.05 }
    }

    private fun bestStart(left: List<Double>, window: IntRange, len: Int): Int? =
        (window.first..window.last - len + 1).maxByOrNull { s -> (s until s + len).sumOf { left[it] } }

    private fun planned(day: SunDay, load: Load, first: Int, last: Int, fromSun: Double, a: Assumptions) =
        PlannedLoad(load, day.hours[first].time, day.hours[last].time.plusHours(1), fromSun, roundCents(fromSun * a.valuePerKwh))

    /** Money to 10 cents: these are estimates, more digits would pretend a precision we don't have. */
    internal fun roundCents(eur: Double) = (eur * 10).roundToInt() / 10.0
}
