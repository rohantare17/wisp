package io.github.rohantare17.wisp.app

import io.github.rohantare17.wisp.app.data.SunForecastParser
import io.github.rohantare17.wisp.app.sun.Load
import io.github.rohantare17.wisp.app.sun.SunSeason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Month

/** The winter season card, PVGIS parsing and the town-only place search. */
class SunSeasonTest {
    private val eindhoven = listOf(110.0, 180.0, 320.0, 450.0, 520.0, 520.0, 520.0, 460.0, 350.0, 240.0, 130.0, 90.0)

    @Test fun winter_is_off_season_and_the_season_starts_in_spring() {
        val o = SunSeason.outlook(eindhoven, Load.entries.toSet())
        assertTrue(!o.inSeason(Month.DECEMBER))
        val start = o.seasonStart(Month.DECEMBER)!!
        assertTrue("starts Feb–Apr, was $start", start in listOf(Month.FEBRUARY, Month.MARCH, Month.APRIL))
        assertTrue(o.best.month in listOf(Month.MAY, Month.JUNE, Month.JULY))
        assertTrue(o.months[Month.DECEMBER.ordinal].eur < SunSeason.SEASON_EUR)
    }

    @Test fun fewer_loads_less_to_gain() {
        val all = SunSeason.outlook(eindhoven, Load.entries.toSet()).best.eur
        val few = SunSeason.outlook(eindhoven, setOf(Load.APPLIANCES)).best.eur
        assertTrue(few < all)
    }

    @Test fun pvgis_monthly() {
        val json = """{"outputs":{"monthly":{"fixed":[${(1..12).joinToString(",") { """{"month":$it,"E_d":1.0,"E_m":${it * 10.0}}""" }}]}}}"""
        assertEquals((1..12).map { it * 10.0 }, SunForecastParser.parseMonthly(json))
    }

    @Test fun towns_keep_the_town_name_only() {
        val json = """{"response":{"docs":[
            {"woonplaatsnaam":"Eindhoven","weergavenaam":"Eindhoven, Eindhoven, Noord-Brabant","centroide_ll":"POINT(5.47 51.44)"},
            {"weergavenaam":"5611AA, Eindhoven","woonplaatsnaam":"Eindhoven","centroide_ll":"POINT(5.48 51.43)"}]}}"""
        val towns = SunForecastParser.parseTowns(json)
        assertEquals("Eindhoven", towns[0].first)
        assertEquals(51.44, towns[0].second, 1e-9)
        assertEquals(5.47, towns[0].third, 1e-9)
        assertEquals("Eindhoven", towns[1].first)
    }
}
