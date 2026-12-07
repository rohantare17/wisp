package io.github.rohantare17.wisp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class TipsTest {
    @Test fun indian_kitchen_customers_free_two_hours() {
        // Rohan, 6 Dec 2026: "the first 2 hours, the people who shop at the Indian place park free".
        val d = SignReader.read("Customers of The Indian Kitchen park free for the first 2 hours")
        assertEquals("free", d.kind); assertEquals(120, d.maxMin); assertTrue(d.customersOnly)
        val t = Tip("1", 52.305, 4.869, "The Indian Kitchen", d.kind, d.maxMin, d.customersOnly, d.days, d.fromMin, d.untilMin, d.perHour, "x")
        assertEquals(0.0, t.cost(2.0, null)!!, 0.0)
        assertNull(t.cost(3.0, null))   // longer than 2 h: not covered by the tip
        assertEquals("Free for customers, max 2 h", t.summary())
    }

    @Test fun dutch_blue_zone_sign() {
        val d = SignReader.read("PARKEERSCHIJF\nma-za 9-18 uur\nmax 2 uur")
        assertEquals("disc", d.kind); assertEquals(120, d.maxMin)
        assertEquals(setOf(Calendar.MONDAY, Calendar.TUESDAY, Calendar.WEDNESDAY, Calendar.THURSDAY, Calendar.FRIDAY, Calendar.SATURDAY), d.days)
        assertEquals(9 * 60, d.fromMin); assertEquals(18 * 60, d.untilMin)
    }

    @Test fun dutch_paid_sign() {
        val d = SignReader.read("Betaald parkeren € 2,50 p/u ma t/m vr 9-21 uur")
        assertEquals("paid", d.kind); assertEquals(2.50, d.perHour!!, 0.001)
        assertEquals(5, d.days.size); assertEquals(21 * 60, d.untilMin)
    }

    @Test fun tip_becomes_a_zone_that_park_and_charge_uses() {
        val t = Tip("1", 52.40, 4.90, "Test shop", "free", 120, true, emptySet(), -1, -1, null, "customers free 2 h")
        val z = Tips.asZone(t, 52.40, 4.90, listOf(2.0), null)
        val p = ParkCharge.parkingAt(52.40, 4.90, listOf(z), emptyList(), 2.0)
        assertEquals(0.0, p.cost!!, 0.0); assertEquals("your tip", p.where)
    }
}
