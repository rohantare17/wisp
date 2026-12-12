package io.github.rohantare17.wisp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WalkLadderTest {
    private fun park(name: String, walkM: Double, price: Double?, full: Boolean = false) = ParkRow(
        name = name, lat = 51.44, lon = 5.47, distanceM = walkM, cost = price, free = price == 0.0, paidUnknown = price == null,
        priceText = "", details = listOf("120 spaces"), live = null, liveFull = if (full) true else null, official = true,
        dialog = "", walkM = walkM, walkRouted = true)

    private fun charger(name: String, walkM: Double, parkCost: Double, delta: Double) = ParkRow(
        name = "⚡ $name", lat = 51.44, lon = 5.47, distanceM = walkM, cost = parkCost + 10.0, free = false, paidUnknown = false,
        priceText = "", details = emptyList(), live = null, liveFull = null, official = true, dialog = "",
        sortCost = parkCost + delta, walkM = walkM, walkRouted = true, parkCost = parkCost, chargeDelta = delta, kwh = 20.0)

    @Test fun every_step_further_is_cheaper_and_dearer_options_are_skipped() {
        val steps = WalkLadder.build(listOf(
            park("A", 80.0, 12.40), park("B", 250.0, 8.75), park("Dear", 300.0, 11.00),
            park("D", 950.0, 4.20), park("Same", 1000.0, 4.20), park("E", 1400.0, 1.00)))
        assertEquals(listOf("A", "B", "D", "E"), steps.map { it.name })
        assertEquals(170.0, steps[1].addM, 0.01)
        assertEquals(3.65, steps[1].saves, 0.001)
        for (k in 1 until steps.size) assertTrue(steps[k].total < steps[k - 1].total && steps[k].walkM > steps[k - 1].walkM)
    }

    @Test fun a_saving_under_30_cents_is_not_worth_the_walk() {
        val steps = WalkLadder.build(listOf(park("A", 100.0, 5.00), park("B", 600.0, 4.80), park("C", 900.0, 4.60)))
        assertEquals(listOf("A", "C"), steps.map { it.name })
    }

    @Test fun a_charger_cheaper_than_home_lowers_the_total_and_one_dearer_is_skipped() {
        val good = charger("Garage C", 500.0, 6.50, -1.20)
        val bad = charger("Garage B", 250.0, 8.75, 1.65)
        val steps = WalkLadder.build(listOf(park("A", 80.0, 12.40), bad, good))
        assertEquals(listOf("A", "Garage B", "Garage C"), steps.map { it.name })
        assertFalse(steps[1].charges); assertEquals(8.75, steps[1].total, 0.001)
        assertTrue(steps[2].charges); assertEquals(5.30, steps[2].total, 0.001)
        assertTrue(WalkLadder.chargeText(steps[1]).endsWith("skip"))
        assertTrue(WalkLadder.chargeText(steps[2]).contains("€1.20 cheaper than home"))
    }

    @Test fun park_only_ignores_charging() {
        val steps = WalkLadder.build(listOf(park("A", 80.0, 7.00), charger("C", 500.0, 6.50, -3.00)), WalkLadder.Charge.PARK_ONLY)
        assertEquals(listOf("A", "C"), steps.map { it.name })
        assertEquals(6.50, steps[1].total, 0.001)
        assertFalse(steps[1].charges)
    }

    @Test fun full_and_unknown_price_car_parks_are_left_out() {
        val steps = WalkLadder.build(listOf(park("Full", 50.0, 2.00, full = true), park("Unknown", 60.0, null), park("A", 300.0, 6.00)))
        assertEquals(listOf("A"), steps.map { it.name })
    }

    @Test fun opens_on_the_balance_between_price_and_walking() {
        val steps = WalkLadder.build(listOf(park("A", 80.0, 12.40), park("B", 250.0, 8.75), park("C", 500.0, 5.30),
            park("D", 950.0, 4.20), park("E", 3000.0, 1.00)))
        assertEquals("C", steps[WalkLadder.startIndex(steps)].name)
        assertEquals("E", steps[WalkLadder.startIndex(steps, 0f)].name)
        assertTrue(WalkLadder.startIndex(steps, 100f) <= WalkLadder.startIndex(steps))
    }

    @Test fun distances_read_like_a_person_said_them() {
        assertEquals("50 m", WalkLadder.dist(12.0))
        assertEquals("350 m", WalkLadder.dist(347.0))
        assertEquals("950 m", WalkLadder.dist(960.0))
        assertEquals("1.0 km", WalkLadder.dist(990.0))
        assertEquals("1.2 km", WalkLadder.dist(1234.0))
        val s = WalkLadder.build(listOf(park("A", 80.0, 12.40), park("B", 430.0, 8.75)))[1]
        assertEquals("350 m further · saves €3.65", WalkLadder.savesText(s))
        assertEquals("≈ €10/km", WalkLadder.perKmText(s))
    }
}
