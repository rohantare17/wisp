package io.github.rohantare17.wisp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ParkChargeTest {
    // A square zone around (52.330, 4.875).
    private val square = listOf(52.329 to 4.874, 52.329 to 4.876, 52.331 to 4.876, 52.331 to 4.874)
    private fun zone(id: String, kind: String, cost: Double?) = NlZones.Zone(id, "BETAALDP", 52.33, 4.875, 0.0,
        mapOf(9.0 to cost), null, null, null, square, kind = kind)
    private fun station(lat: Double, lon: Double) =
        Station("NL-ENE|1", "Teststraat 1", lat, lon, "Eneco", 2, 2, 22.0, false, listOf("NL-ENE|WS020"), 0L)

    @Test fun total_is_parking_plus_charging() {
        // Gelderlandplein-like case: zone €18 for the day, Eneco card €0.42/kWh, need 30 kWh, car charges at 11 kW.
        val o = ParkCharge.options(listOf(station(52.330, 4.875)), { Tariff(0.42, 0.0, 0.0, card = "Eneco") },
            52.330, 4.875, listOf(zone("T16B", "paid", 18.0)), emptyList(), 9.0, 11.0, 30.0).single()
        assertEquals(18.0, o.parkCost!!, 0.001)
        assertEquals(30.0, o.kwh, 0.001)
        assertEquals(12.60, o.chargeCost!!, 0.001)
        assertEquals(30.60, o.total!!, 0.001)
        assertEquals(1.02, o.perKwhAll!!, 0.001)
    }

    @Test fun outside_every_zone_is_free_but_says_check_signs() {
        val p = ParkCharge.parkingAt(52.40, 4.90, listOf(zone("T16B", "paid", 18.0)), emptyList(), 9.0)
        assertEquals(0.0, p.cost!!, 0.0)
        assertTrue(p.note.contains("check signs"))
    }

    @Test fun blue_zone_too_long_is_left_out() {
        val opts = ParkCharge.options(listOf(station(52.330, 4.875)), { Tariff(0.42, 0.0, 0.0) },
            52.330, 4.875, listOf(zone("B1", "disc", null)), emptyList(), 9.0, 11.0, 30.0)
        assertEquals(false, opts.single().parkAllowed)
        assertTrue(ParkCharge.rank(opts).isEmpty())
    }

    @Test fun unknown_price_gives_no_total() {
        val o = ParkCharge.options(listOf(station(52.330, 4.875)), { null },
            52.330, 4.875, listOf(zone("T16B", "paid", 18.0)), emptyList(), 9.0, 11.0, 30.0).single()
        assertNull(o.total)
    }

    @Test fun short_stay_limits_the_kwh() {
        val (kwh, cost) = ParkCharge.charging(Tariff(0.40, 0.0, 0.0), 22.0, false, 11.0, 50.0, 2.0)
        assertEquals(19.8, kwh, 0.01)
        assertEquals(7.92, cost!!, 0.01)
    }

    @Test fun multipolygon_parts_and_holes() {
        // Two separate squares; a point in the second one must count as inside (it didn't before 6 Dec).
        val rings = NlZones.parseRings("MULTIPOLYGON (((4.0 52.0, 4.01 52.0, 4.01 52.01, 4.0 52.01, 4.0 52.0)), ((4.1 52.1, 4.11 52.1, 4.11 52.11, 4.1 52.11, 4.1 52.1)))")
        assertEquals(2, rings.size)
        assertTrue(NlZones.containsAny(rings, 52.105, 4.105))
        assertTrue(!NlZones.containsAny(rings, 52.05, 4.05))   // between the parts: outside
        // A hole is outside.
        val holed = NlZones.parseRings("POLYGON ((4.0 52.0, 4.1 52.0, 4.1 52.1, 4.0 52.1, 4.0 52.0), (4.04 52.04, 4.06 52.04, 4.06 52.06, 4.04 52.06, 4.04 52.04))")
        assertTrue(!NlZones.containsAny(holed, 52.05, 4.05))
        assertTrue(NlZones.containsAny(holed, 52.02, 4.02))
    }

    @Test fun navigate_to_the_zone_edge_not_its_far_corner() {
        // A long strip: corners 1 km apart, its edge 50 m from the destination.
        val strip = listOf(listOf(52.3000 to 4.8600, 52.3000 to 4.8750, 52.3010 to 4.8750, 52.3010 to 4.8600))
        val (la, lo) = NlZones.edgePoint(strip, 52.29955, 4.8675)
        assertTrue(Geo.distanceM(52.29955, 4.8675, la, lo) < 60)
        assertEquals(4.8675, lo, 0.0002)
    }

    @Test fun next_to_a_paid_zone_is_not_free() {
        // 50 m outside the square's edge.
        val p = ParkCharge.parkingAt(52.3315, 4.875, listOf(zone("T16B", "paid", 18.0)), emptyList(), 9.0)
        assertEquals(18.0, p.cost!!, 0.001)
        assertTrue(p.note.contains("assumed paid"))
    }

    @Test fun verdict_against_home_home_price() {
        val home = 0.3256   // Home charger, Charging Co (Rohan, 5 Dec 2026)
        // Paid zone €18 you'd pay anyway, charger €0.42 there: adds €0.42/kWh -> home is cheaper.
        val paid = ParkCharge.options(listOf(station(52.330, 4.875)), { Tariff(0.42, 0.0, 0.0) },
            52.330, 4.875, listOf(zone("T16B", "paid", 18.0)), emptyList(), 9.0, 11.0, 30.0).single()
        val v1 = ParkCharge.verdict(paid, 18.0, home)!!
        assertEquals(0.42, v1.extraPerKwh, 0.001); assertEquals(false, v1.charge)
        // Free office parking, but the charger is in a €18 zone: €1.02/kWh -> don't.
        assertEquals(false, ParkCharge.verdict(paid, 0.0, home)!!.charge)
        // Free street, charger €0.34: about the same as home -> charge.
        val free = ParkCharge.options(listOf(station(52.40, 4.90)), { Tariff(0.34, 0.0, 0.0) },
            52.40, 4.90, emptyList(), emptyList(), 9.0, 11.0, 30.0).single()
        assertEquals(true, ParkCharge.verdict(free, 0.0, home)!!.charge)
    }

    @Test fun slow_charger_is_not_cheaper_just_because_it_charges_less() {
        val slow = Station("A|1", "Slow 1", 52.40, 4.90, "X", 1, 1, 3.7, false, emptyList(), 0L)
        val normal = Station("B|1", "Normal 1", 52.40, 4.90, "X", 1, 1, 11.0, false, emptyList(), 0L)
        // Cheaper than home (€0.29): the charger that adds more energy wins.
        val cheap = ParkCharge.options(listOf(slow, normal), { Tariff(0.29, 0.0, 0.0) }, 52.40, 4.90, emptyList(), emptyList(), 3.0, 11.0, 30.0)
        assertEquals("Normal 1", ParkCharge.rank(cheap, 0.3256).first().station.address)
        // Dearer than home (€0.36): charging less here and the rest at home really is cheaper.
        val dear = ParkCharge.options(listOf(slow, normal), { Tariff(0.36, 0.0, 0.0) }, 52.40, 4.90, emptyList(), emptyList(), 3.0, 11.0, 30.0)
        assertEquals("Slow 1", ParkCharge.rank(dear, 0.3256).first().station.address)
    }

    @Test fun cheapest_balanced_least_walking() {
        // Destination at 52.40,4.90. Near: 1 min walk, €0.45. Far: ~12 min walk, €0.30.
        val near = Station("A|1", "Near", 52.4005, 4.90, "X", 1, 1, 11.0, false, emptyList(), 0L)
        val far = Station("B|1", "Far", 52.4085, 4.90, "X", 1, 1, 11.0, false, emptyList(), 0L)
        val opts = ParkCharge.options(listOf(near, far), { s -> Tariff(if (s.address == "Near") 0.45 else 0.30, 0.0, 0.0) },
            52.40, 4.90, emptyList(), emptyList(), 3.0, 11.0, 30.0)
        assertEquals("Far", ParkCharge.rank(opts, 0.3256, ParkCharge.Mode.CHEAPEST).first().station.address)
        assertEquals("Near", ParkCharge.rank(opts, 0.3256, ParkCharge.Mode.LEAST_WALK).first().station.address)
        // Balanced: €4.40 saved vs ~22 extra minutes walking (worth €5.50) -> Near.
        assertEquals("Near", ParkCharge.rank(opts, 0.3256, ParkCharge.Mode.BALANCED).first().station.address)
    }

    private val home = 0.3256

    private fun opt(kwh: Double, perKwh: Double, start: Double, park: Double, perHour: Double = 0.0, hours: Double = 2.0): ParkCharge.Option {
        val st = Station("X|1", "Test", 52.40, 4.90, "X", 1, 1, 11.0, false, emptyList(), 0L)
        val (k, c) = ParkCharge.charging(Tariff(perKwh, start, perHour), 11.0, false, 11.0, kwh, hours)
        return ParkCharge.Option(st, Tariff(perKwh, start, perHour), 0.0, park, "zone Z", "official", true, k, c, hours, kwh)
    }

    @Test fun short_top_up_with_a_start_fee_is_not_worth_it() {
        // Eneco elsewhere: €0.54 + €0.39 start. +10% of 60 kWh = 6 kWh -> €3.63 (€0.61/kWh), €1.68 more than Home.
        val v = ParkCharge.verdict(opt(6.0, 0.54, 0.39, 0.0), 0.0, home)!!
        assertEquals(3.63, v.extra, 0.01); assertEquals(1.68, v.vsHome, 0.01); assertEquals(false, v.charge)
    }

    @Test fun cheaper_than_home_wins_once_over_the_start_fee() {
        val v = ParkCharge.verdict(opt(20.0, 0.25, 0.50, 0.0, hours = 3.0), 0.0, home)!!
        assertTrue(v.vsHome < 0); assertEquals(true, v.charge)
        // Same charger, but only 3 kWh: never worth a session.
        val tiny = ParkCharge.verdict(opt(3.0, 0.25, 0.0, 0.0), 0.0, home)!!
        assertEquals(true, tiny.tiny); assertEquals(false, tiny.charge)
    }

    @Test fun cheaper_parking_at_the_charger_is_not_cheap_charging() {
        // Rohan's screenshot, 6 Dec 2026: Patrijsstraat 13, €0.3256/kWh, 19.8 kWh, zone B21 €5.30; closest spot €9.30.
        // Used to say "€0.12/kWh, €4.00 cheaper than home": the parking saving leaked into the charging price.
        val v = ParkCharge.verdict(opt(19.8, 0.3256, 0.0, 5.30), 9.30, home)!!
        assertEquals(0.3256, v.extraPerKwh, 0.001)
        assertEquals(0.0, v.vsHome, 0.01)
        assertEquals(4.00, v.parkSaving, 0.001)
        assertEquals(true, v.charge)   // same as home: fine to charge, but no "cheaper" claim
        // The charger's spot is dearer than the closest one: that extra parking IS a charging cost.
        val dear = ParkCharge.verdict(opt(19.8, 0.3256, 0.0, 9.30), 5.30, home)!!
        assertEquals((19.8 * 0.3256 + 4.0) / 19.8, dear.extraPerKwh, 0.001)
        assertEquals(0.0, dear.parkSaving, 0.001)
    }

    @Test fun hourly_fees_count_for_the_whole_stay() {
        // 10 h workshop, €0.10/h while plugged in: €1.00 even though the car is full after 3 h.
        val (_, c) = ParkCharge.charging(Tariff(0.30, 0.0, 0.10), 11.0, false, 11.0, 30.0, 10.0)
        assertEquals(30.0 * 0.30 + 1.0, c!!, 0.001)
    }

    @Test fun must_charge_to_get_home() {
        // 10% left, 100 km from home, 60 kWh car at 180 Wh/km: trip ~37.5% + 15% buffer -> must charge ~25.5 kWh.
        val b = ParkCharge.battery(10.0, 80.0, 60.0, 100.0, 180.0, 12.0)
        assertEquals(ParkCharge.Need.MUST, b.need); assertEquals(25.5, b.minKwh, 0.1)
        // Cold: +15% use and a 20% buffer.
        assertTrue(ParkCharge.battery(10.0, 80.0, 60.0, 100.0, 180.0, 2.0).minKwh > b.minKwh)
        // Near home with 60%: optional. 85%: no need.
        assertEquals(ParkCharge.Need.OPTIONAL, ParkCharge.battery(60.0, 80.0, 60.0, 20.0, 180.0, 12.0).need)
        assertEquals(ParkCharge.Need.NO_NEED, ParkCharge.battery(85.0, 80.0, 60.0, 20.0, 180.0, 12.0).need)
    }

    @Test fun must_charge_picks_a_charger_even_if_dearer_than_home() {
        val b = ParkCharge.battery(10.0, 80.0, 60.0, 100.0, 180.0, 12.0)
        val d = ParkCharge.decide(listOf(opt(30.0, 0.59, 0.39, 0.0, hours = 3.0)), 0.0, home, b)
        assertTrue(d.must); assertEquals(true, d.charge)
    }

    // Rival test, 7 Dec (Vrijthof): a charger inside a residents' permit area must never read as "no paid zone, free".
    @Test fun permit_area_is_never_free() {
        val ring = listOf(listOf(52.395 to 4.895, 52.395 to 4.905, 52.405 to 4.905, 52.405 to 4.895, 52.395 to 4.895))
        val inPermit = ParkCharge.parkingAt(52.40, 4.90, emptyList(), emptyList(), 2.0, listOf("permit" to ring))
        assertEquals(null, inPermit.cost)
        assertFalse(inPermit.allowed)
        val outside = ParkCharge.parkingAt(52.50, 4.90, emptyList(), emptyList(), 2.0, listOf("permit" to ring))
        assertEquals(0.0, outside.cost!!, 0.0)
        assertEquals("no paid zone", outside.where)
    }
}
