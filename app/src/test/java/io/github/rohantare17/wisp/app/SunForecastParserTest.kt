package io.github.rohantare17.wisp.app

import io.github.rohantare17.wisp.app.data.SunForecastParser
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

/** Open-Meteo's answer → days, with each hour's sunlight moved to the hour it was measured over. */
class SunForecastParserTest {
    private fun json(days: Int): String {
        val start = LocalDate.of(2027, 6, 5)
        val times = ArrayList<String>(); val gti = ArrayList<String>(); val cloud = ArrayList<String>()
        for (d in 0 until days) for (h in 0 until 24) {
            times += "\"${start.plusDays(d.toLong())}T%02d:00\"".format(h)
            gti += if (h == 13) "500" else if (h == 0) "null" else "0"
            cloud += "20"
        }
        val daily = (0 until days).map { start.plusDays(it.toLong()) }
        return """{"hourly":{"time":[${times.joinToString(",")}],"global_tilted_irradiance":[${gti.joinToString(",")}],
            "cloud_cover":[${cloud.joinToString(",")}]},
            "daily":{"time":[${daily.joinToString(",") { "\"$it\"" }}],
            "sunrise":[${daily.joinToString(",") { "\"${it}T05:20\"" }}],"sunset":[${daily.joinToString(",") { "\"${it}T22:01\"" }}]}}"""
    }

    @Test fun three_days_with_hours_shifted_back() {
        val days = SunForecastParser.parse(json(3))
        assertEquals(3, days.size)
        val d = days[0]
        assertEquals(LocalTime.of(5, 20), d.sunrise)
        assertEquals(LocalTime.of(22, 1), d.sunset)
        // The 13:00 stamp is the mean over 12:00–13:00.
        assertEquals(500.0, d.hours.first { it.time == LocalTime.of(12, 0) }.wm2, 0.0)
        assertEquals(0.0, d.hours.first { it.time == LocalTime.of(13, 0) }.wm2, 0.0)
        assertEquals(20, d.hours[10].cloudPct)
        // The last day ends an hour early, which is fine: it's night.
        assertEquals(23, days[2].hours.size)
    }
}
