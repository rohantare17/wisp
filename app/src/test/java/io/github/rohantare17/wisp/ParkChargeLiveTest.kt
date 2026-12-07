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

/**
 * Park + charge, lowest total, on LIVE data with the app's own code (Robolectric gives a real Context,
 * so tariffs and garages load exactly like on the phone). Blocks a release when the answer breaks a rule:
 *  - a ranked option must have a known parking AND charging price,
 *  - total = parking + charging,
 *  - parking assumed free (no paid zone) must say "check signs",
 *  - a charging estimate (base tariff, no card) must be marked as an estimate,
 *  - there must be an answer at places that certainly have chargers and paid parking.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ParkChargeLiveTest {

    private data class Case(val name: String, val lat: Double, val lon: Double, val dow: Int, val hh: Int, val mm: Int, val hours: Double)

    private val cases = listOf(
        // Rohan's real trip: workshop at the Acme office opposite Utrecht Centraal, Tue 08:30–19:00.
        Case("Utrecht Centraal (Acme office), Tue 08:30–19:00", 52.0894, 5.1101, Calendar.TUESDAY, 8, 30, 10.5),
        Case("Gelderlandplein, Wed 08:30, all day", 52.3322, 4.8779, Calendar.WEDNESDAY, 8, 30, 9.0),
        Case("Acme HQ, Mon 09:00, workday", 52.3379, 4.8730, Calendar.MONDAY, 9, 0, 9.0),
        Case("Utrecht centre, Sat 11:00, 3 h", 52.0907, 5.1214, Calendar.SATURDAY, 11, 0, 3.0),
        Case("Eindhoven Strijp-S, Fri 19:00, 2 h", 51.4485, 5.4565, Calendar.FRIDAY, 19, 0, 2.0),
        Case("Veldhoven centre, Sat 11:00, 2 h", 51.4186, 5.4036, Calendar.SATURDAY, 11, 0, 2.0),
    )

    @Test fun park_and_charge_on_live_data() {
        assumeTrue("live test: set LIVE=1", System.getenv("LIVE") == "1")
        val ctx = RuntimeEnvironment.getApplication()
        val tariffsOk = Tariffs.download(ctx)
        val car = Car("Test car (60 kWh, 11 kW AC)", 60.0, 11.0, 100.0)
        val need = 0.5 * car.usableKwh   // 30% -> 80%
        val out = StringBuilder("## Live Park + charge (lowest total)\n\n")
        out.append("Tariffs loaded: $tariffsOk (${Tariffs.count()} prices)${Tariffs.lastError?.let { " · $it" } ?: ""} · need ${need.toInt()} kWh, car charges at ${car.acKw.toInt()} kW\n\n")
        out.append("| | Place | Lowest total | Parking | Charging | Walk | Verdict vs Home €0.3256 | Checks |\n|---|---|---|---|---|---|---|---|\n")
        var fails = 0
        // OpenStreetMap car parks (the map servers): must load, and twice in a row (the second from the saved copy).
        run {
            var why = ""
            val a = try { Parking.near(ctx, 51.4393, 5.4780, 500.0) } catch (e: Exception) { why = "${e.javaClass.simpleName}: ${e.message?.take(200)}"; null }
            val b = try { Parking.near(ctx, 51.4393, 5.4780, 500.0) } catch (e: Exception) { why += " / ${e.message?.take(100)}"; null }
            val ok = a != null && a.isNotEmpty() && b != null && b.size == a.size
            // An outside server being down is reported, not a reason to block a release (our own maths is what blocks).
            out.append("| ${if (ok) "PASS" else "WARN"} | OpenStreetMap car parks, Eindhoven centre | ${a?.size ?: "error"} then ${b?.size ?: "error"} · ${Overpass.lastError ?: "ok"} $why ||||||\n")
        }
        // The one planner (Go, chat and "charge here" all use it): Utrecht Centraal, Tuesday 08:30 for 10.5 h, battery 40%.
        run {
            val tue = Calendar.getInstance().apply { while (get(Calendar.DAY_OF_WEEK) != Calendar.TUESDAY) add(Calendar.DAY_OF_MONTH, 1); set(Calendar.HOUR_OF_DAY, 8); set(Calendar.MINUTE, 30) }
            val p = try { Planner.make(ctx, Planner.Request(52.0894, 5.1100, 10.5, tue, Cars.list[0], 40.0)) } catch (e: Exception) { null }
            val d = p?.decide(ParkCharge.Mode.BALANCED)
            val ok = p != null && p.officialFailed == null && p.options.isNotEmpty() && p.zones.isNotEmpty() && d != null
            if (!ok) fails++
            out.append("| ${if (ok) "PASS" else "FAIL"} | Planner, Utrecht Centraal Tue 08:30 10.5 h | ${p?.options?.size ?: "error"} options, ${p?.zones?.size} zones, ${p?.garages?.size} garages · " +
                "park anyway: ${p?.parkOnly?.let { "${ParkCharge.money(it.first)} ${it.second}" }} · charge: ${d?.charge} · ${p?.officialFailed ?: "official data ok"} ||||||\n")
        }
        val fetched = HashMap<String, Triple<List<Station>, List<NlZones.Zone>, List<NlParking.Garage>>>()

        for (card in listOf<ChargeCards.Card?>(null, ChargeCards.ALL.first { it.id == "eneco" })) {
            Tariffs.card = card
            for (c in cases) {
                val cal = Calendar.getInstance().apply {
                    while (get(Calendar.DAY_OF_WEEK) != c.dow) add(Calendar.DAY_OF_MONTH, 1)
                    set(Calendar.HOUR_OF_DAY, c.hh); set(Calendar.MINUTE, c.mm)
                }
                val label = "${c.name}${card?.let { " · ${it.name} card" } ?: " · no card"}"
                try {
                    // Fetched once per place and reused for every card (servers rate-limit repeated calls).
                    val (st, z, g) = fetched.getOrPut(c.name) {
                        Triple(NdwApi.around(c.lat, c.lon, 800.0).filter { Geo.distanceM(c.lat, c.lon, it.lat, it.lon) <= 800 },
                            NlZones.near(ctx, c.lat, c.lon, 1100.0, listOf(c.hours), cal),
                            try { NlParking.near(ctx, c.lat, c.lon, 900.0, listOf(c.hours), cal) } catch (e: Exception) { emptyList() })
                    }
                    val opts = ParkCharge.options(st, { s -> Tariffs.lookup(ctx, s.tariffIds, s.powerKw) }, c.lat, c.lon, z, g, c.hours, car.acKw, need)
                    val ranked = ParkCharge.rank(opts, 0.3256)
                    val parkOnly = ParkCharge.parkOnlyCheapest(z, g, c.hours)
                    val verdict = ranked.firstOrNull()?.let { ParkCharge.verdict(it, parkOnly?.first ?: 0.0, 0.3256) }
                    val problems = ArrayList<String>()
                    if (st.isNotEmpty() && ranked.isEmpty()) problems.add("no answer although ${st.size} chargers nearby")
                    for (o in ranked) {
                        if (o.parkCost == null || o.chargeCost == null) problems.add("ranked with unknown price: ${o.station.address}")
                        if (Math.abs(o.total!! - (o.parkCost!! + o.chargeCost!!)) > 0.001) problems.add("total ≠ parking + charging")
                        if (o.parkWhere == "no paid zone" && !o.parkNote.contains("check signs")) problems.add("free parking without 'check signs'")
                        val t = o.tariff
                        if (t != null && t.base && !t.estimate && t.card == null && !t.yours)
                            problems.add("base tariff shown as a price at ${o.station.address}")
                    }
                    val b = ranked.firstOrNull()
                    val ok = problems.isEmpty()
                    if (!ok) fails++
                    fun m(v: Double?) = v?.let { String.format(Locale.US, "€%.2f", it) } ?: "?"
                    out.append("| ${if (ok) "PASS" else "FAIL"} | $label | ${b?.let { "**${m(it.total)}** at ${it.station.address} (${String.format(Locale.US, "%s/kWh incl. parking", m(it.perKwhAll))})" } ?: "—"} | " +
                        "${b?.let { "${m(it.parkCost)} · ${it.parkWhere} · ${it.parkNote}" } ?: "—"} | " +
                        "${b?.let { String.format(Locale.US, "%s · %.0f kWh at %s%s", m(it.chargeCost), it.kwh, UiText.priceShort(it.tariff), if (it.tariff?.estimate == true) " (estimate)" else "") } ?: "—"} | " +
                        "${b?.let { "${Math.round(it.walkM / 80.0)} min" } ?: "—"} | " +
                        "${verdict?.let { v -> (if (v.charge) "✅ charge: " else "❌ don't: ") + String.format(Locale.US, "adds €%.2f/kWh", v.extraPerKwh) + (parkOnly?.let { (pc, w) -> " · just park: $w ${m(pc)}" } ?: "") } ?: "—"} | " +
                        "${st.size} chargers, ${opts.count { it.total != null }} with full price, ${ranked.size} ranked${if (problems.isNotEmpty()) " · " + problems.take(3).joinToString("; ") else ""} |\n")
                } catch (e: Exception) {
                    fails++
                    out.append("| FAIL | $label | error: ${e.javaClass.simpleName}: ${e.message?.take(120)} ||||||\n")
                }
            }
        }
        Tariffs.card = null
        File("build").mkdirs()
        File("build/live-parkcharge.md").writeText(out.toString())
        System.getenv("GITHUB_STEP_SUMMARY")?.let { File(it).appendText(out.toString()) }
        println(out)
        assertTrue("Park + charge broke a rule:\n$out", fails == 0)
    }
}
