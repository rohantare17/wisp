package io.github.rohantare17.wisp

import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.Calendar
import java.util.Locale

/**
 * How complete and clean is the official parking data? 50 Dutch city centres, 1 km around the centre,
 * a Wednesday at 11:00 for 2 hours. Runs only when started by hand (COVERAGE=1), not on every build.
 */
class CoverageScanTest {
    private val cities = listOf(
        "Amsterdam" to (52.3731 to 4.8926), "Rotterdam" to (51.9225 to 4.4792), "Den Haag" to (52.0799 to 4.3130),
        "Utrecht" to (52.0927 to 5.1203), "Eindhoven" to (51.4393 to 5.4780), "Groningen" to (53.2190 to 6.5680),
        "Tilburg" to (51.5555 to 5.0913), "Almere" to (52.3708 to 5.2186), "Breda" to (51.5890 to 4.7760),
        "Nijmegen" to (51.8475 to 5.8640), "Apeldoorn" to (52.2112 to 5.9699), "Haarlem" to (52.3810 to 4.6368),
        "Arnhem" to (51.9800 to 5.9110), "Enschede" to (52.2215 to 6.8937), "Amersfoort" to (52.1561 to 5.3878),
        "Zaandam" to (52.4385 to 4.8264), "'s-Hertogenbosch" to (51.6886 to 5.3036), "Hoofddorp" to (52.3025 to 4.6889),
        "Zwolle" to (52.5125 to 6.0944), "Leiden" to (52.1601 to 4.4970), "Maastricht" to (50.8487 to 5.6889),
        "Dordrecht" to (51.8133 to 4.6901), "Zoetermeer" to (52.0607 to 4.4940), "Ede" to (52.0402 to 5.6649),
        "Delft" to (52.0116 to 4.3571), "Alkmaar" to (52.6324 to 4.7534), "Venlo" to (51.3704 to 6.1724),
        "Deventer" to (52.2550 to 6.1600), "Leeuwarden" to (53.2012 to 5.7999), "Helmond" to (51.4793 to 5.6570),
        "Hilversum" to (52.2292 to 5.1669), "Heerlen" to (50.8882 to 5.9795), "Oss" to (51.7650 to 5.5180),
        "Roosendaal" to (51.5308 to 4.4653), "Purmerend" to (52.5050 to 4.9597), "Schiedam" to (51.9192 to 4.3988),
        "Gouda" to (52.0115 to 4.7105), "Middelburg" to (51.4988 to 3.6100), "Veldhoven" to (51.4186 to 5.4036),
        "Den Helder" to (52.9563 to 4.7601), "Hengelo" to (52.2659 to 6.7931), "Lelystad" to (52.5185 to 5.4714),
        "Assen" to (52.9925 to 6.5649), "Bergen op Zoom" to (51.4946 to 4.2871), "Vlaardingen" to (51.9125 to 4.3419),
        "Emmen" to (52.7792 to 6.8996), "Nieuwegein" to (52.0292 to 5.0806), "Weert" to (51.2517 to 5.7069),
        "Roermond" to (51.1942 to 5.9870), "Amstelveen" to (52.3030 to 4.8590),
    )

    @Test fun scan() {
        assumeTrue("coverage scan: set COVERAGE=1", System.getenv("COVERAGE") == "1")
        val wed = Calendar.getInstance().apply {
            while (get(Calendar.DAY_OF_WEEK) != Calendar.WEDNESDAY) add(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, 11); set(Calendar.MINUTE, 0)
        }
        val rows = StringBuilder()
        var tPaid = 0; var tNoTar = 0; var tConf = 0; var tDisc = 0; var tDiscLim = 0; var tFree = 0
        var tGar = 0; var tGarP = 0; var empty = 0; var errors = 0
        for ((name, ll) in cities) {
            try {
                val z = NlZones.near(null, ll.first, ll.second, 1000.0, listOf(2.0), wed)
                val noTar = NlZones.lastNoTariff
                val g = try { NlParking.near(null, ll.first, ll.second, 1000.0, listOf(2.0), wed) } catch (e: Exception) { emptyList() }
                val paid = z.count { it.kind == "paid" }; val conf = z.count { it.conflict }
                val disc = z.count { it.kind == "disc" }; val discLim = z.count { it.kind == "disc" && it.limitMin > 0 }
                val free = z.count { it.kind == "free" }
                val gP = g.count { it.costFor[2.0] != null }
                tPaid += paid; tNoTar += noTar; tConf += conf; tDisc += disc; tDiscLim += discLim; tFree += free
                tGar += g.size; tGarP += gP
                if (z.isEmpty() && g.isEmpty()) empty++
                val all = paid + noTar + disc + free
                val reliable = paid - conf + discLim
                if (z.isEmpty()) rows.append("| $name — no zones: ${NlZones.lastDebug} |||||||\n")
                rows.append("| $name | $paid | $noTar | $conf | $disc ($discLim with limit) | $free | ${g.size} ($gP priced) | ${if (all > 0) "${100 * reliable / all}%" else "—"} |\n")
            } catch (e: Exception) {
                errors++; rows.append("| $name | error: ${e.message?.take(80)} |||||||\n")
            }
            Thread.sleep(300)
        }
        val allZones = tPaid + tNoTar + tDisc + tFree
        val rep = buildString {
            append("## Parking data coverage: ${cities.size} city centres (1 km, Wed 11:00, 2 h)\n\n")
            append(String.format(Locale.US, "**Zones: %d · paid with usable tariff %d · paid WITHOUT tariff %d · overlapping rules %d · blue zones %d (%d with published limit) · no-tariff car parks %d**\n\n",
                allZones, tPaid, tNoTar, tConf, tDisc, tDiscLim, tFree))
            append(String.format(Locale.US, "**Garages: %d · with a published price %d (%.0f%%)** · cities with no data: %d · errors: %d\n\n",
                tGar, tGarP, if (tGar > 0) 100.0 * tGarP / tGar else 0.0, empty, errors))
            append(String.format(Locale.US, "**Reliable street answers (clean tariff, or blue zone with published limit): %.0f%% of zones**\n\n",
                if (allZones > 0) 100.0 * (tPaid - tConf + tDiscLim) / allZones else 0.0))
            append("| City | Paid zones | Paid, no tariff | Overlapping rules | Blue zones | No-tariff car parks | Garages | Reliable |\n")
            append("|---|---|---|---|---|---|---|---|\n")
            append(rows)
        }
        File("build").mkdirs()
        File("build/coverage.md").writeText(rep)
        System.getenv("GITHUB_STEP_SUMMARY")?.let { File(it).appendText(rep) }
        println(rep)
    }
}
