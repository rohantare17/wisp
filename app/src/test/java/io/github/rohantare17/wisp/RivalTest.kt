package io.github.rohantare17.wisp

import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.Calendar
import java.util.Locale

/**
 * Side by side with a rival charging assistant: the same questions, our answer on LIVE data, written to
 * app/build/live-rival.md. Informational (never blocks a release): the rival's answers are screenshots
 * pasted into docs/RIVAL.md by hand.
 *
 * Each row shows the rival-style answer (cheapest kWh price nearby) and what we add: parking while you
 * charge, the verdict against your home price, your battery, food near the charger.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RivalTest {

    private data class Case(val q: String, val where: String, val lat: Double, val lon: Double,
                            val dow: Int, val hh: Int, val hours: Double, val battery: Double, val food: Boolean = false)

    private val cases = listOf(
        Case("Where is the cheapest charger near Strijp-S?", "Strijp-S, Eindhoven", 51.4485, 5.4565, Calendar.SATURDAY, 12, 2.0, 40.0),
        Case("Where can I eat while I charge near Strijp-S?", "Strijp-S, Eindhoven", 51.4485, 5.4565, Calendar.SATURDAY, 12, 2.0, 40.0, food = true),
        Case("Cheapest way to park and charge at the Zuidas for 3 hours?", "WTC, Amsterdam Zuidas", 52.3423, 4.8733, Calendar.TUESDAY, 10, 3.0, 35.0),
        Case("Is charging near Utrecht Centraal worth it compared with home?", "Utrecht Centraal", 52.0894, 5.1101, Calendar.WEDNESDAY, 9, 8.0, 30.0),
        Case("Where can I park for free near Stratumseind tonight at 21:00?", "Stratumseind, Eindhoven", 51.4366, 5.4819, Calendar.FRIDAY, 21, 2.0, 60.0, food = true),
        Case("I'm at 70%. Do I even need to charge near Rotterdam Centraal?", "Rotterdam Centraal", 51.9249, 4.4690, Calendar.THURSDAY, 14, 2.0, 70.0),
        Case("Park and charge for the day near Den Bosch station?", "'s-Hertogenbosch station", 51.6906, 5.2938, Calendar.MONDAY, 8, 9.0, 25.0),
        Case("Dinner near Vrijthof, charge while I eat?", "Vrijthof, Maastricht", 50.8487, 5.6889, Calendar.SATURDAY, 19, 2.0, 30.0, food = true),
    )

    private fun money(v: Double) = String.format(Locale.US, "€%.2f", v)
    private fun cell(s: String) = s.replace("|", "/").replace("\n", " ")

    @Test fun same_questions_as_the_rival() {
        assumeTrue("live test: set LIVE=1", System.getenv("LIVE") == "1")
        val ctx = RuntimeEnvironment.getApplication()
        Tariffs.download(ctx)
        val car = Car("Test car (60 kWh, 11 kW AC)", 60.0, 11.0, 100.0)
        val out = StringBuilder("## Side by side: the same questions as a rival assistant\n\n")
        out.append("Our answers on live data. Home price: the app's default (€${Planner.DEFAULT_HOME}/kWh) because no home price is set in the test.\n\n")
        out.append("| # | Question | Cheapest kWh nearby (rival-style) | Our answer | What we add |\n|---|---|---|---|---|\n")

        cases.forEachIndexed { n, c ->
            val cal = Calendar.getInstance().apply {
                while (get(Calendar.DAY_OF_WEEK) != c.dow) add(Calendar.DAY_OF_YEAR, 1)
                set(Calendar.HOUR_OF_DAY, c.hh); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0)
                if (timeInMillis < System.currentTimeMillis()) add(Calendar.DAY_OF_YEAR, 7)
            }
            // Rival-style: the cheapest published kWh price within 500 m, nothing else.
            val stations = try { NdwApi.around(c.lat, c.lon, 500.0).filter { Geo.distanceM(c.lat, c.lon, it.lat, it.lon) <= 500 } } catch (e: Exception) { emptyList() }
            val cheapest = stations.mapNotNull { s -> Tariffs.lookup(ctx, s.tariffIds, s.powerKw)?.let { s to it } }
                .minByOrNull { it.second.perKwh + it.second.startFee / 20.0 }
            val rival = cheapest?.let { (s, t) ->
                "${s.address} · ${money(t.perKwh)}/kWh" + (if (t.startFee > 0) " + ${money(t.startFee)} start" else "") + " · ${Geo.away(Geo.distanceM(c.lat, c.lon, s.lat, s.lon))}"
            } ?: "no priced charger within 500 m"

            // Ours: the whole visit.
            val plan = try { Planner.make(ctx, Planner.Request(c.lat, c.lon, c.hours, cal, car, c.battery)) } catch (e: Exception) { null }
            val ours: String
            val adds = ArrayList<String>()
            if (plan == null) ours = "planner error"
            else {
                val d = plan.decide(ParkCharge.Mode.BALANCED)
                val o = d.option; val v = d.verdict
                val park = plan.parkOnly?.let { (cost, where) -> "park at $where for ${if (cost == 0.0) "free" else money(cost)}" } ?: "no parking price known"
                ours = when {
                    plan.officialFailed != null -> "⚠ official parking data didn't load: no plan (${plan.officialFailed})"
                    d.charge && o != null -> "Charge at ${o.station.address}: +${String.format(Locale.US, "%.0f", o.kwh)} kWh for ${money(o.chargeCost ?: 0.0)}, parking there ${money(o.parkCost ?: 0.0)} (${o.parkWhere}), total ${money(o.total ?: 0.0)}" +
                        (v?.let { " · ${if (it.vsHome > 0.05) "${money(it.vsHome)} more than home" else if (it.vsHome < -0.05) "${money(-it.vsHome)} cheaper than home" else "same as home"}" } ?: "")
                    d.must && o == null -> "You need to charge but no priced charger nearby; $park"
                    else -> "Don't charge here: $park" + (v?.let { vv ->
                        val extraPark = ((o?.parkCost ?: 0.0) - vv.parkOnly).coerceAtLeast(0.0)
                        "; charging at ${o?.station?.address} would cost ${money(vv.vsHome)} more than home" +
                            " (kWh ${money(o?.chargeCost ?: 0.0)}" + (if (extraPark > 0.005) " + extra parking ${money(extraPark)} at the charger (${o?.parkWhere})" else "") +
                            " vs home ${money((o?.kwh ?: 0.0) * vv.home)})"
                    } ?: "") +
                        if (plan.battery.need == ParkCharge.Need.NO_NEED) " · battery is fine (${c.battery.toInt()}%)" else ""
                }
                adds.add("parking cost")
                adds.add("verdict vs home")
                adds.add("battery ${c.battery.toInt()}% → home ${String.format(Locale.US, "%.0f", plan.battery.homeNeedPct)}% needed")
                if (cheapest != null && o != null && o.station.address != cheapest.first.address) adds.add("cheapest kWh isn't the cheapest visit")
            }
            var foodTxt = ""
            if (c.food) {
                val at = plan?.decide(ParkCharge.Mode.BALANCED)?.option?.station?.let { it.lat to it.lon } ?: (c.lat to c.lon)
                val food = try { Places.near(ctx, at.first, at.second, 400.0, Places.Mode.EAT) } catch (e: Exception) { emptyList() }
                val open = food.sortedBy { it.distanceM }.take(3)
                foodTxt = if (open.isEmpty()) " · food: none found within 400 m" else
                    " · eat: " + open.joinToString(", ") { "${it.name} (${it.kind}, ${it.distanceM.toInt()} m, ${it.openState.text})" }
                adds.add("food near the charger")
            }
            out.append("| ${n + 1} | ${cell(c.q)} | ${cell(rival)} | ${cell(ours + foodTxt)} | ${cell(adds.joinToString(", "))} |\n")
            Thread.sleep(1500)   // be polite to the free servers
        }
        File("build").mkdirs()
        File("build/live-rival.md").writeText(out.toString())
        println(out)
    }
}
