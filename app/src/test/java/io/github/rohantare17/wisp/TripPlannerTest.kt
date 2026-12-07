package io.github.rohantare17.wisp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TripPlannerTest {
    @Test fun short_trip_needs_no_stop() =
        assertTrue(TripPlanner.stopPositions(200.0, 4.0, 80.0, 10.0).isEmpty())   // 4 km per % -> 280 km usable

    @Test fun long_trip_gets_spaced_stops() {
        // Eindhoven -> Innsbruck-ish: 800 km, 3.5 km per %, start 100%.
        val s = TripPlanner.stopPositions(800.0, 3.5, 100.0, 10.0)
        assertTrue(s.size in 2..4)
        assertTrue(s.first() < 85 * 3.5)                        // first stop before the battery hits 15%
        s.zipWithNext().forEach { (a, b) -> assertTrue(b - a <= 65 * 3.5 + 0.1) }   // 80% -> 15% legs
    }

    @Test fun base_tariff_detection() {
        // Real case: Eneco "WS020" at Flight Forum 1500 = €0.20 + VAT wholesale, not what drivers pay.
        assertTrue(Tariffs.isBaseTariff("NL-ENE|WS020", 0.242))
        assertEquals(false, Tariffs.isBaseTariff("NL-NUO|2000000000-2000000001", 0.39))
    }

    @Test fun eneco_card_prices() {
        // Flight Forum 1500 is an Eneco charger: with the Eneco card about €0.42/kWh, not the €0.24 base tariff.
        val eneco = ChargeCards.ALL.first { it.id == "eneco" }
        val base = Tariff(0.242, 0.0, 0.0, base = true)
        assertEquals(0.42, eneco.price("NL-ENE", false, base)!!.perKwh, 0.001)
        assertEquals(0.54, eneco.price("NL-NUO", false, null)!!.perKwh, 0.001)
        assertEquals(0.39, eneco.price("NL-NUO", false, null)!!.startFee, 0.001)
    }

    @Test fun base_tariff_is_never_shown_as_the_price() {
        // Real case: Flight Forum 1500 kept showing "€0.24*" as the cheapest charger (5 Dec).
        val m = mapOf("NL-ENE|WS020" to Tariff(0.242, 0.0, 0.0))
        val saved = Tariffs.card
        try {
            Tariffs.card = null
            val t = Tariffs.find(m, "NL-ENE|WS020", 22.0)!!
            assertTrue(t.estimate); assertTrue(t.perKwh >= 0.5)
            Tariffs.card = ChargeCards.ALL.first { it.id == "eneco" }
            assertEquals(0.42, Tariffs.find(m, "NL-ENE|WS020", 22.0)!!.perKwh, 0.001)
        } finally { Tariffs.card = saved }
    }
}
