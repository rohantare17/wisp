package io.github.rohantare17.wisp

import org.junit.Assume.assumeTrue
import org.junit.Test
import org.json.JSONArray
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Build machine only (LIVE=1): download the parking tables of the main cities and pack them into the app,
 * so the phone still has official prices when it can't reach RDW (VPN, outage). Runs before assembleDebug.
 */
class CityPackTest {
    @Test fun pack_cities() {
        assumeTrue(System.getenv("LIVE") == "1")
        val dir = File("src/main/assets/cities").apply { mkdirs() }
        val sb = StringBuilder("## City packs\n\n")
        for (gm in NlZones.BUNDLED.keys) {
            for ((kind, url) in NlZones.cityUrls(gm)) {
                try {
                    val body = Http.getText(url, 120_000)
                    val n = JSONArray(body).length()   // only valid data is packed
                    File(dir, "$gm.$kind.json").writeText(body)
                    sb.append("- $gm $kind: $n rows, ${body.length / 1024} KB\n")
                } catch (e: Exception) { sb.append("- $gm $kind: FAILED ${e.message}\n") }
            }
        }
        File(dir, "built.txt").writeText(SimpleDateFormat("d MMM yyyy", Locale.US).format(Date()))
        File("build/live-citypack.md").writeText(sb.toString())
        println(sb)
    }
}
