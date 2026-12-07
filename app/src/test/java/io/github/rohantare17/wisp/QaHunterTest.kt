package io.github.rohantare17.wisp

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.Calendar
import java.util.Locale
import kotlin.random.Random

/**
 * QA agent, part 1: the corner-case hunter (LIVE=1, every build).
 *
 * Picks random points on the map in six cities, at the times that break things (just before and at the start and
 * end of paid hours, late evening, Sunday), for short to all-day stays, and runs the app's own engine on live data.
 * Every result is checked against rules the engine may never break. The seed is in the report, so any finding can
 * be replayed exactly (QA_SEED=…).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class QaHunterTest {

    private class Finding(val rule: String, val where: String, val detail: String, val blocking: Boolean)

    // Rough boxes (lat0, lat1, lon0, lon1) around city centres, where paid parking is dense.
    private val cities = linkedMapOf(
        "Eindhoven" to doubleArrayOf(51.425, 51.455, 5.455, 5.500), "Amsterdam" to doubleArrayOf(52.340, 52.385, 4.860, 4.930),
        "Amstelveen" to doubleArrayOf(52.295, 52.310, 4.850, 4.880), "Utrecht" to doubleArrayOf(52.080, 52.100, 5.100, 5.135),
        "Den Haag" to doubleArrayOf(52.070, 52.090, 4.290, 4.330), "Rotterdam" to doubleArrayOf(51.910, 51.930, 4.460, 4.500))
    private val times = listOf("Tue 08:59", "Tue 09:00", "Wed 12:00", "Thu 17:59", "Thu 18:00", "Fri 20:59", "Fri 21:00", "Sat 23:30", "Sun 10:00")
    private val durations = listOf(0.5, 1.0, 2.0, 4.0, 10.5)

    private fun at(label: String): Calendar {
        val days = mapOf("Mon" to Calendar.MONDAY, "Tue" to Calendar.TUESDAY, "Wed" to Calendar.WEDNESDAY, "Thu" to Calendar.THURSDAY,
            "Fri" to Calendar.FRIDAY, "Sat" to Calendar.SATURDAY, "Sun" to Calendar.SUNDAY)
        val (d, t) = label.split(" ")
        return Calendar.getInstance().apply {
            add(Calendar.DAY_OF_MONTH, 1)
            while (get(Calendar.DAY_OF_WEEK) != days.getValue(d)) add(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, t.substringBefore(":").toInt()); set(Calendar.MINUTE, t.substringAfter(":").toInt())
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
    }

    @Test fun hunt() {
        assumeTrue(System.getenv("LIVE") == "1")
        val ctx = RuntimeEnvironment.getApplication()
        val seed = System.getenv("QA_SEED")?.toLongOrNull() ?: System.getenv("GITHUB_RUN_NUMBER")?.toLongOrNull() ?: System.currentTimeMillis()
        val rnd = Random(seed)
        val n = System.getenv("QA_POINTS")?.toIntOrNull() ?: 24
        val findings = ArrayList<Finding>()
        var checks = 0
        var plans = 0
        var freeFound = 0
        fun check(ok: Boolean, rule: String, where: String, detail: () -> String, blocking: Boolean = true) {
            checks++
            if (!ok) findings.add(Finding(rule, where, detail(), blocking))
        }

        repeat(n) { k ->
            val (city, b) = cities.entries.elementAt(k % cities.size).toPair()
            val lat = b[0] + rnd.nextDouble() * (b[1] - b[0])
            val lon = b[2] + rnd.nextDouble() * (b[3] - b[2])
            val tl = times[rnd.nextInt(times.size)]
            val start = at(tl)
            val where = String.format(Locale.US, "%s %.5f,%.5f · %s", city, lat, lon, tl)

            // ---- Street zones: prices must behave.
            val zones = try { NlZones.near(ctx, lat, lon, 500.0, durations, start) } catch (e: Exception) { null }
            if (zones == null || NlZones.lastError != null) {
                findings.add(Finding("data", where, "official zones didn't load: ${NlZones.lastError}", false)); return@repeat
            }
            for (z in zones) {
                val c = durations.map { z.costFor[it] }
                check(c.all { it == null || it >= 0.0 }, "Z1 price never negative", where, { "zone ${z.areaId}: $c" })
                for (i in 1 until c.size) {
                    val a = c[i - 1]; val bb = c[i]
                    if (a != null && bb != null) check(bb >= a - 0.01, "Z2 staying longer never costs less", where,
                        { "zone ${z.areaId}: ${durations[i - 1]} h = ${ParkCharge.money(a)}, ${durations[i]} h = ${ParkCharge.money(bb)}" })
                }
            }

            // ---- Probably-free spots (every third point): never inside a paid or blue zone.
            if (k % 3 == 0) {
                val free = try { FreeSpots.near(ctx, lat, lon) } catch (e: Exception) { emptyList() }
                for (f in free) {
                    val inZone = zones.firstOrNull { (it.kind == "paid" || it.kind == "disc") && NlZones.containsAny(it.rings, f.lat, f.lon) }
                    check(inZone == null, "F1 'probably free' is never inside a paid or blue zone", where,
                        { "${f.street} ${"%.5f,%.5f".format(f.lat, f.lon)} lies in zone ${inZone?.areaId}" })
                }
                if (free.isEmpty() && FreeSpots.lastNote?.startsWith("register") == true)
                    findings.add(Finding("data", where, "free spots skipped: ${FreeSpots.lastNote}", false))
                freeFound += free.size
            }

            // ---- Walking: a real route is never shorter than the straight line.
            Walking.prefetch(lat, lon, zones.map { it.lat to it.lon }, setOrigin = false)
            for (z in zones) {
                val straight = Geo.distanceM(lat, lon, z.lat, z.lon)
                val r = Walking.routed(lat, lon, z.lat, z.lon) ?: continue
                if (straight > 150) check(r >= straight * 0.85, "W1 walk ≥ straight line", where,
                    { "zone ${z.areaId}: routed ${r.toInt()} m vs straight ${straight.toInt()} m" }, blocking = false)
            }

            // ---- Picks on real zones: same price → shorter walk; Cheapest = lowest price.
            for (h in listOf(2.0, 10.5)) {
                val rows = zones.filter { it.costFor[h] != null }
                if (rows.size < 2) continue
                fun walk(z: NlZones.Zone) = Walking.meters(lat, lon, z.lat, z.lon, z.distanceM) / 83.3
                val pk = Picks.choose(rows, rows, { it.costFor[h] }, { it.costFor[h] }, { walk(it) }, 0.0)
                val minPrice = rows.minOf { it.costFor[h]!! }
                val best = pk.best!!
                check(Math.round(best.costFor[h]!! * 100) == Math.round(minPrice * 100), "P1 Cheapest picks the lowest price", where,
                    { "$h h: picked ${best.areaId} ${ParkCharge.money(best.costFor[h]!!)}, lowest ${ParkCharge.money(minPrice)}" })
                val sameMin = rows.filter { Math.round(it.costFor[h]!! * 100) == Math.round(minPrice * 100) }.minOf { walk(it) }
                check(walk(best) <= sameMin + 0.01, "P2 same price → shorter walk", where,
                    { "$h h: picked ${best.areaId} at ${walk(best).toInt()} min, ${sameMin.toInt()} min available for the same price" })
            }

            // ---- The planner (every second point, 2 h, battery 40%): charging, verdict, trust, modes.
            if (k % 2 == 0) {
                val plan = try { Planner.make(ctx, Planner.Request(lat, lon, 2.0, start, Cars.list[0], 40.0, zones = zones)) } catch (e: Exception) { null }
                if (plan == null) { findings.add(Finding("data", where, "planner threw", true)); return@repeat }
                plans++
                if (plan.officialFailed != null) check(plan.sources.first().trust == Trust.ESTIMATE, "T1 failed data is never called official", where, { plan.sourceLine() })
                for (o in plan.options) {
                    check(!(o.parkCost != null && o.parkCost < 0.005 && o.parkNote.contains("assumed paid")), "R1 words match the price", where,
                        { "${o.station.address}: \"${o.parkNote}\" at ${ParkCharge.money(o.parkCost ?: 0.0)}" })
                    val t = o.tariff ?: continue
                    val cc = o.chargeCost ?: continue
                    check(cc >= o.kwh * t.perKwh - 0.01, "C1 charging never below the published price", where,
                        { "${o.station.address}: ${ParkCharge.money(cc)} for ${"%.1f".format(o.kwh)} kWh at ${ParkCharge.money(t.perKwh)}/kWh" })
                }
                val d = plan.decide(ParkCharge.Mode.BALANCED)
                val o = d.option; val v = d.verdict
                if (o != null && v != null && o.chargeCost != null)
                    check(v.extra >= o.chargeCost - 0.01, "C2 a parking saving never makes charging look cheaper", where,
                        { "${o.station.address}: verdict ${ParkCharge.money(v.extra)} < charging ${ParkCharge.money(o.chargeCost)}" })
                val cheap = plan.ranked(ParkCharge.Mode.CHEAPEST).firstOrNull { it.total != null }
                val bal = plan.ranked(ParkCharge.Mode.BALANCED).firstOrNull { it.total != null }
                if (cheap != null && bal != null)
                    check(cheap.total!! <= bal.total!! + 0.01, "D1 Cheapest never costs more than Balanced", where,
                        { "cheapest ${ParkCharge.money(cheap.total!!)} (${cheap.station.address}) > balanced ${ParkCharge.money(bal.total!!)} (${bal.station.address})" })
            }
        }

        // ---- Forced outage: the register "doesn't answer". The plan must say so and never call itself official.
        run {
            val where = "Eindhoven centre · simulated RDW outage"
            NlZones.failForTest = true
            val plan = try { Planner.make(ctx, Planner.Request(51.4381, 5.4794, 2.0, at("Wed 12:00"), Cars.list[0], 40.0)) } catch (e: Exception) { null }
            NlZones.failForTest = false
            check(plan != null, "T0 an outage never crashes the planner", where, { "planner threw" })
            if (plan != null) {
                check(plan.officialFailed != null, "T2 an outage is reported", where, { "officialFailed was null" })
                check(plan.sources.first().trust == Trust.ESTIMATE, "T1 failed data is never called official", where, { plan.sourceLine() })
                check(plan.options.none { it.parkNote.contains("official zone tariff") }, "T3 no official prices during an outage", where,
                    { plan.options.first { it.parkNote.contains("official zone tariff") }.parkNote })
            }
        }

        val blocking = findings.filter { it.blocking }
        val sb = StringBuilder("## QA hunter\n\nSeed $seed · $n random points · $plans plans · $checks checks · " +
            "$freeFound probably-free spots · ${blocking.size} rule breaks · ${findings.size - blocking.size} data notes. Replay: `QA_SEED=$seed`.\n\n")
        if (findings.isEmpty()) sb.append("No findings.\n")
        else {
            sb.append("| | Rule | Where | Detail |\n|---|---|---|---|\n")
            findings.sortedBy { !it.blocking }.take(60).forEach {
                sb.append("| ${if (it.blocking) "FAIL" else "WARN"} | ${it.rule} | ${it.where} | ${it.detail.replace("|", "/")} |\n")
            }
        }
        File("build/live-qa.md").writeText(sb.toString())
        println(sb)
        assertTrue("QA hunter found ${blocking.size} rule breaks: see live-qa.md", blocking.isEmpty())
    }
}
