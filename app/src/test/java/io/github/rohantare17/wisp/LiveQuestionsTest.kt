package io.github.rohantare17.wisp

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.Locale

/**
 * Rohan's real questions against the LIVE map and charger data.
 * Runs only in CI (LIVE=1): the phone-free build machine can reach the real servers.
 *
 * Verdicts per question:
 *  PASS - the app is sure and searches in the right place
 *  ASK  - the app isn't sure and offers choices, and the right place is one of them (acceptable)
 *  FAIL - the app is sure but wrong, or the right place isn't among the choices  -> release blocked
 */
class LiveQuestionsTest {

    /** question, expected lat, lon, tolerance km. */
    private data class Case(val q: String, val lat: Double, val lon: Double, val tolKm: Double)

    private val acmeHq = doubleArrayOf(52.3379, 4.8730)

    private val cases = listOf(
        Case("where to cheap charge near Acme HQ Amsterdam", acmeHq[0], acmeHq[1], 0.6),
        Case("Cheapest charger near Acme World HQ", acmeHq[0], acmeHq[1], 0.6),
        Case("Park and Charge, the entire workday Monday, near Amsterdam, Acme headquarters, which is Amsterdam South", acmeHq[0], acmeHq[1], 0.6),
        Case("Wednesday I need to go to Amsterdam, Zaud, Acme headquarters. Where do I charge for the whole day", acmeHq[0], acmeHq[1], 1.0),
        Case("30 mins near Acme mathilde headqu. where can I park for free", acmeHq[0], acmeHq[1], 0.6),
        Case("park near Mathildelaan Amsterdam, Wednesday 08:45 to 18:00", 52.3385, 4.8715, 1.0),
        Case("Amsterdam zuid where to park economically for entire day", 52.340, 4.870, 3.0),
        Case("parking near Zuidas", 52.338, 4.873, 1.5),
        Case("free parking near Gelderlandplein", 52.3322, 4.8779, 0.8),
        Case("Park near Johan Cruijff Arena", 52.3143, 4.9419, 1.0),
        Case("where to park near Rijksmuseum", 52.3600, 4.8852, 0.8),
        Case("park in Amsterdam for 3 hours", 52.370, 4.895, 5.0),
        Case("Cheapest charger near Schiphol", 52.310, 4.765, 3.0),
        Case("charge near Zaandam", 52.440, 4.825, 4.0),
        Case("Park near Strijp-S for 2 hours", 51.4485, 5.4565, 1.0),
        Case("Park near Woensel for 2 hours", 51.4727, 5.4713, 3.0),
        Case("Parkeren bij Woensel om 15 uur voor 1 uur", 51.4727, 5.4713, 3.0),
        Case("Park in Veldhoven tomorrow at 10 for 2 hours", 51.418, 5.403, 3.0),
        Case("Park in Veldhoven centre for 2 hours", 51.4186, 5.4036, 1.5),
        Case("Indian restaurant near a free charger in Eindhoven", 51.441, 5.478, 4.0),
        // Rohan, 6 Dec: found "Indian Tapas" restaurants in England. A town in the question must limit the search.
        Case("next week Wednesday I have dinner at indian tapas Eindhoven", 51.441, 5.478, 6.0),
        Case("Cheapest charger near Eindhoven train station", 51.4431, 5.4797, 0.8),
        Case("charger near Flight Forum 1500 Eindhoven", 51.4580, 5.3920, 1.5),
        Case("Park near Philips Stadion", 51.4417, 5.4675, 0.8),
        // Rohan, 6 Dec: "dorp nunnen" (Dorp, Nuenen; typed with a typo).
        Case("park near dorp nunnen", 51.4706, 5.5517, 1.5),
        Case("charger near High Tech Campus Eindhoven", 51.411, 5.458, 1.5),
        Case("eat near Stratumseind", 51.4366, 5.4819, 0.8),
        Case("Cheapest charger in Den Bosch", 51.690, 5.300, 4.0),
        Case("Park near Rotterdam Centraal", 51.9249, 4.4690, 1.0),
        Case("Laadpaal bij station Utrecht Centraal", 52.0894, 5.1101, 1.0),
        Case("Will I make it to Utrecht and back with 50%?", 52.090, 5.120, 5.0),
        Case("Park near Vrijthof Maastricht", 50.8487, 5.6889, 0.8),
        Case("Drive to Efteling and back with 70%", 51.650, 5.049, 2.0),
        Case("drive to Keukenhof", 52.270, 4.546, 2.0),
        Case("Will I make it to innsbruck austria", 47.263, 11.394, 6.0),
        Case("Will I make it to Munich", 48.137, 11.575, 8.0),
        Case("Drive to Paris", 48.857, 2.352, 8.0),
    )

    @Test fun real_questions_find_the_right_place() {
        assumeTrue("live test: set LIVE=1", System.getenv("LIVE") == "1")
        // Searches are nudged towards home (Eindhoven), like on the phone.
        PlaceFinder.bias = Place("home", 51.4416, 5.4697)
        Geo.bias = PlaceFinder.bias

        val rows = ArrayList<String>()
        var pass = 0; var ask = 0; val fails = ArrayList<String>()
        for (c in cases) {
            val intent = AskRules.parse(c.q)
            val place = intent.place
            var verdict: String
            var detail: String
            if (place == null) {
                verdict = "FAIL"; detail = "no place understood"
            } else try {
                val r = PlaceFinder.find(place)
                val best = r.best
                if (best == null) { verdict = "FAIL"; detail = "nothing found (${r.why})" }
                else {
                    val d = PlaceFinder.km(best.lat, best.lon, c.lat, c.lon)
                    val inChoices = r.choices.any { PlaceFinder.km(it.lat, it.lon, c.lat, c.lon) <= c.tolKm }
                    verdict = when {
                        r.sure && d <= c.tolKm -> "PASS"
                        !r.sure && inChoices -> "ASK"
                        else -> "FAIL"
                    }
                    detail = String.format(Locale.US, "%s → **%s** (%s/%s) %.1f km off · %s%s",
                        if (r.sure) "sure" else "asks", best.label, best.source, best.kind.ifBlank { "?" }, d, r.why,
                        if (!r.sure) " · choices: " + r.choices.joinToString(" | ") { it.label } else "")
                    if (verdict != "FAIL") {
                        // Data check: are there chargers around the place we'd search?
                        val n = try { NdwApi.around(best.lat, best.lon, 1000.0).size.toString() } catch (e: Exception) { "error: ${e.message}" }
                        detail += " · chargers ≤1 km: $n"
                    }
                }
            } catch (e: Exception) { verdict = "FAIL"; detail = "error: ${e.message}" }
            when (verdict) { "PASS" -> pass++; "ASK" -> ask++; else -> fails.add(c.q) }
            rows.add("| $verdict | ${c.q} | ${place ?: "—"} (${intent.type}) | $detail |")
            Thread.sleep(1100) // Nominatim asks for at most 1 request per second
        }
        val report = buildString {
            append("## Live test: ${cases.size} real questions\n\n")
            append("**$pass pass · $ask ask (right place offered) · ${fails.size} fail**\n\n")
            append("| | Question | Understood place (type) | What happened |\n|---|---|---|---|\n")
            rows.forEach { append(it).append('\n') }
        }
        File("build").mkdirs()
        File("build/live-report.md").writeText(report)
        System.getenv("GITHUB_STEP_SUMMARY")?.let { File(it).appendText(report) }
        println(report)
        assertTrue("Wrong place for: ${fails.joinToString("; ")}", fails.isEmpty())
    }

    /** Street-parking prices from the official RDW data, shown in full so they can be checked against a parking app. */
    @Test fun parking_prices_report() {
        assumeTrue("live test: set LIVE=1", System.getenv("LIVE") == "1")
        data class P(val name: String, val lat: Double, val lon: Double, val dow: Int, val hh: Int, val mm: Int)
        val spots = listOf(
            P("Gelderlandplein, Wed 9 Dec 08:30", 52.3322, 4.8779, java.util.Calendar.WEDNESDAY, 8, 30),
            P("Persijn 53A (Buitenveldert), Wed 9 Dec 08:30", 52.3290, 4.8745, java.util.Calendar.WEDNESDAY, 8, 30),
            P("Acme HQ, Wed 08:45", 52.3379, 4.8730, java.util.Calendar.WEDNESDAY, 8, 45),
            P("Veldhoven centre, Sat 11:00", 51.4186, 5.4036, java.util.Calendar.SATURDAY, 11, 0),
            P("Stratumseind Eindhoven, Fri 19:00", 51.4366, 5.4819, java.util.Calendar.FRIDAY, 19, 0),
        )
        val hours = listOf(1.0, 2.0, 9.0)
        val out = StringBuilder("## Live parking prices (official RDW data)\n\n")
        // Rohan, 6 Dec: "The Indian Kitchen (Karel Doormanweg 6, Amstelveen) has a blue zone, why not recommended?"
        try {
            val ik = PlaceFinder.find("Karel Doormanweg 6 Amstelveen").best!!
            val wed17 = java.util.Calendar.getInstance().apply {
                while (get(java.util.Calendar.DAY_OF_WEEK) != java.util.Calendar.WEDNESDAY) add(java.util.Calendar.DAY_OF_MONTH, 1)
                set(java.util.Calendar.HOUR_OF_DAY, 17); set(java.util.Calendar.MINUTE, 0)
            }
            val zs = NlZones.near(null, ik.lat, ik.lon, 600.0, listOf(2.0), wed17).sortedBy { it.distanceM }
            out.append("### Karel Doormanweg 6, Amstelveen (${ik.label} ${String.format(Locale.US, "%.5f,%.5f", ik.lat, ik.lon)}), Wed 17:00, 2 h\n\n")
            out.append("_${NlZones.lastDebug} · paid zones without tariff: ${NlZones.lastNoTariff}_\n\n")
            zs.take(10).forEach { z -> out.append("- ${z.areaId} · ${z.kind}/${z.usage} · ${z.distanceM.toInt()} m · ${z.tariffText} · ${z.rules ?: z.paidHoursToday} · 2 h: ${z.costFor[2.0]}\n") }
            val gs = NlParking.near(null, ik.lat, ik.lon, 1000.0, listOf(2.0), wed17).sortedBy { it.distanceM }.take(6)
            gs.forEach { g -> out.append("- garage ${g.name} · ${g.distanceM.toInt()} m · ${g.tariffText} · 2 h: ${g.costFor[2.0]}\n") }
            out.append("\n")
        } catch (e: Exception) { out.append("Indian Kitchen check failed: ${e.message}\n\n") }
        for (sp in spots) {
            val cal = java.util.Calendar.getInstance()
            while (cal.get(java.util.Calendar.DAY_OF_WEEK) != sp.dow) cal.add(java.util.Calendar.DAY_OF_MONTH, 1)
            cal.set(java.util.Calendar.HOUR_OF_DAY, sp.hh); cal.set(java.util.Calendar.MINUTE, sp.mm)
            out.append("### ${sp.name}\n\n| Zone | Kind | Distance | Tariff | Hours | 1 h | 2 h | 9 h |\n|---|---|---|---|---|---|---|---|\n")
            try {
                val zones = NlZones.near(null, sp.lat, sp.lon, 1000.0, hours, cal).sortedBy { it.distanceM }.take(12)
                if (zones.isEmpty()) out.append("| (no zones) |||||||\n")
                for (z in zones) {
                    fun c(h: Double) = z.costFor[h]?.let { String.format(Locale.US, "€%.2f", it) } ?: "not allowed"
                    out.append("| ${z.areaId} | ${z.kind}/${z.usage} | ${z.distanceM.toInt()} m | ${z.tariffText ?: "—"} | ${z.rules ?: z.paidHoursToday ?: "—"} | ${c(1.0)} | ${c(2.0)} | ${c(9.0)} |\n")
                }
            } catch (e: Exception) { out.append("| error: ${e.message} |||||||\n") }
            out.append("\n_${NlZones.lastDebug}_\n\n")
            try {
                val gs = NlParking.near(null, sp.lat, sp.lon, 1000.0, hours, cal).sortedBy { it.distanceM }.take(8)
                out.append("| Garage | Distance | Tariff | 1 h | 2 h | 9 h |\n|---|---|---|---|---|---|\n")
                if (gs.isEmpty()) out.append("| (no official garages) ||||||\n")
                for (g in gs) {
                    fun c(h: Double) = g.costFor[h]?.let { String.format(Locale.US, "€%.2f", it) } ?: "?"
                    out.append("| ${g.name} | ${g.distanceM.toInt()} m | ${g.tariffText ?: "not published"} | ${c(1.0)} | ${c(2.0)} | ${c(9.0)} |\n")
                }
            } catch (e: Exception) { out.append("garages: error ${e.message}\n") }
            out.append("\n")
        }
        // Ground truth checked by Rohan against a parking app (5 Dec 2026): zone T16B near Gelderlandplein
        // is €3.01/h, capped at €18 for the day. If Amsterdam changes its tariffs this fails on purpose.
        val wed = java.util.Calendar.getInstance().apply {
            while (get(java.util.Calendar.DAY_OF_WEEK) != java.util.Calendar.WEDNESDAY) add(java.util.Calendar.DAY_OF_MONTH, 1)
            set(java.util.Calendar.HOUR_OF_DAY, 8); set(java.util.Calendar.MINUTE, 30)
        }
        val t16b = NlZones.near(null, 52.3322, 4.8779, 1000.0, listOf(1.0, 9.0), wed).firstOrNull { it.areaId == "T16B" }
        val truth = StringBuilder("## Checked against real prices\n\n")
        val ok1 = t16b?.tariffText?.startsWith("€3.01/h") == true
        val ok2 = t16b?.costFor?.get(9.0)?.let { Math.abs(it - 18.0) < 0.01 } == true
        truth.append("| ${if (ok1) "PASS" else "FAIL"} | Gelderlandplein T16B is €3.01/h | ${t16b?.tariffText} |\n")
        truth.append("| ${if (ok2) "PASS" else "FAIL"} | Gelderlandplein T16B all day from 08:30 = €18.00 | ${t16b?.costFor?.get(9.0)} |\n\n")
        // Ground truth #2 (Rohan, 5 Dec 2026, parking app): Utrecht zone 7100 is Mon–Sat 09:00–21:00,
        // €5.34 per hour, max €37.54 per day.
        val wed9 = (wed.clone() as java.util.Calendar).apply { set(java.util.Calendar.HOUR_OF_DAY, 9); set(java.util.Calendar.MINUTE, 0) }
        val utr = NlZones.near(null, 52.0907, 5.1214, 3000.0, listOf(1.0, 10.0), wed9)
        val z7100 = utr.firstOrNull { it.areaId == "7100" || it.areaId.endsWith("_7100") || it.areaId.endsWith("-7100") }
        val ok3 = z7100?.costFor?.get(1.0)?.let { Math.abs(it - 5.34) < 0.01 } == true
        val ok4 = z7100?.costFor?.get(10.0)?.let { Math.abs(it - 37.54) < 0.01 } == true
        truth.append("| ${if (ok3) "PASS" else "FAIL"} | Utrecht zone 7100: 1 h from 09:00 = €5.34 | ${z7100?.tariffText ?: "zone not found (ids: ${utr.take(12).joinToString { it.areaId }})"} → ${z7100?.costFor?.get(1.0)} |\n")
        truth.append("| ${if (ok4) "PASS" else "FAIL"} | Utrecht zone 7100: 10 h from 09:00 = max €37.54 | ${z7100?.costFor?.get(10.0)} · ${z7100?.rules} |\n\n")
        // Ground truth #3 (Rohan, 6 Dec 2026, parking app): near Indian Tapas, Stratumsedijk Eindhoven:
        // A11 (in front) €4.80 first hour, B11 (Hertogstraat, a street behind) €2.75 first hour; paid Mon–Sun 09–21.
        val ein = (wed.clone() as java.util.Calendar).apply { set(java.util.Calendar.HOUR_OF_DAY, 16); set(java.util.Calendar.MINUTE, 30) }
        val st = PlaceFinder.find("Stratumsedijk 23A Eindhoven").best!!
        val ez = NlZones.near(null, st.lat, st.lon, 600.0, listOf(1.0, 2.0), ein)
        val a11 = ez.firstOrNull { it.areaId == "A11" }; val b11 = ez.firstOrNull { it.areaId == "B11" }
        val ok5 = a11?.costFor?.get(1.0)?.let { Math.abs(it - 4.80) < 0.01 } == true
        val ok6 = b11?.costFor?.get(1.0)?.let { Math.abs(it - 2.75) < 0.01 } == true
        truth.append("| ${if (ok5) "PASS" else "FAIL"} | Eindhoven A11 (Stratumsedijk) first hour = €4.80 | ${a11?.costFor?.get(1.0)} · 2 h ${a11?.costFor?.get(2.0)} |\n")
        truth.append("| ${if (ok6) "PASS" else "FAIL"} | Eindhoven B11 (Hertogstraat) first hour = €2.75 | ${b11?.costFor?.get(1.0)} · 2 h ${b11?.costFor?.get(2.0)} |\n\n")
        // Ground truth #4 (Rohan, 6 Dec 2026): De Burger, Kerkstraat 5 Eindhoven, 21:00 for 2 h. A11 (5133) is paid
        // Mon–Sun 09:00–21:00 (€0.30 start + €4.50/h), so from 21:00 the street is free.
        val late = (wed.clone() as java.util.Calendar).apply { set(java.util.Calendar.HOUR_OF_DAY, 21); set(java.util.Calendar.MINUTE, 0) }
        val db = PlaceFinder.find("Kerkstraat 5 Eindhoven").best!!
        val dz = NlZones.near(null, db.lat, db.lon, 600.0, listOf(2.0), late)
        val a11late = dz.firstOrNull { it.areaId == "A11" }
        val ok7 = a11late?.costFor?.get(2.0) == 0.0
        truth.append("| ${if (ok7) "PASS" else "FAIL"} | De Burger: A11 from 21:00 for 2 h = €0.00 (paid until 21:00) | ${a11late?.costFor?.get(2.0)} · ${a11late?.rules} |\n\n")
        // Ground truth #5 (Rohan's EasyPark screenshot, 6 Dec 2026): Holiday Inn, Veldmaarschalk Montgomerylaan 1 Eindhoven.
        // The hotel's own yard is not public parking; the street is zone B11/B21 at €2.75 for the first hour.
        val tue10 = (wed.clone() as java.util.Calendar).apply { set(java.util.Calendar.HOUR_OF_DAY, 10); set(java.util.Calendar.MINUTE, 0) }
        val hi = PlaceFinder.find("Veldmaarschalk Montgomerylaan 1 Eindhoven").best!!
        val hz = NlZones.near(null, hi.lat, hi.lon, 300.0, listOf(1.0), tue10)
        val bz = hz.firstOrNull { (it.areaId == "B11" || it.areaId == "B21") && it.costFor[1.0] != null }
        val ok8 = bz != null && Math.abs(bz.costFor[1.0]!! - 2.75) < 0.01
        truth.append("| ${if (ok8) "PASS" else "FAIL"} | Holiday Inn Eindhoven: street zone B11/B21, first hour €2.75 (EasyPark) | ${bz?.areaId} ${bz?.costFor?.get(1.0)} · zones: ${hz.joinToString { it.areaId }} |\n\n")
        val fsHi = FreeSpots.near(null, hi.lat, hi.lon)
        truth.append("| INFO | Probably-free street parking near the Holiday Inn (BGT + RDW) | " +
            (if (fsHi.isEmpty()) "none: ${FreeSpots.lastNote}" else fsHi.joinToString { "${it.street} ${Geo.distanceM(hi.lat, hi.lon, it.lat, it.lon).toInt()} m" }) + " |\n\n")
        out.insert(0, truth)
        File("build").mkdirs()
        File("build/live-parking.md").writeText(out.toString())
        assertTrue("Parking price differs from the checked real price:\n$truth", ok1 && ok2 && ok3 && ok4 && ok5 && ok6 && ok7 && ok8)
        System.getenv("GITHUB_STEP_SUMMARY")?.let { File(it).appendText(out.toString()) }
    }
}
