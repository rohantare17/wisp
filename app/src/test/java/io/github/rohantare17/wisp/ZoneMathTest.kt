package io.github.rohantare17.wisp

import io.github.rohantare17.wisp.ZoneMath.Part
import io.github.rohantare17.wisp.ZoneMath.Win
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Parking-price regression tests, built from real cases where the app was wrong.
 * Each test names the place and what the correct answer is.
 */
class ZoneMathTest {
    private fun t(h: Int, m: Int = 0) = h * 60 + m
    private val eps = 0.001

    // Amsterdam zone T13B (near Acme HQ), a Saturday: hourly rate 09–24 plus a day ticket 09–19
    // and an evening ticket 19–24 (shape from RDW; amounts simplified).
    private val t13b = listOf(
        Win(t(9), t(24), "HOURLY"),
        Win(t(9), t(19), "DAY0919"),
        Win(t(19), t(24), "EVENING"),
    )
    private val t13bParts = mapOf(
        "HOURLY" to listOf(Part(7.50, 60, 0, 999999)),
        "DAY0919" to listOf(Part(45.0, 600, 0, 999999)),
        "EVENING" to listOf(Part(20.0, 300, 0, 999999)),
    )

    @Test fun t13b_at_1744_for_1h_is_not_free() {
        // Bug in build-31: the evening ticket covered 0 of these minutes, so it priced at €0 and won.
        assertEquals(7.50, ZoneMath.stayCost(t13b, t13bParts, t(17, 44), 60)!!, eps)
    }

    @Test fun t13b_evening_ticket_caps_a_long_evening() {
        // 19:30 to midnight is 4.5 paid hours: hourly would be €37.50, the evening ticket is €20.
        assertEquals(20.0, ZoneMath.stayCost(t13b, t13bParts, t(19, 30), 300)!!, eps)
    }

    @Test fun t13b_short_evening_stay_uses_hourly() {
        assertEquals(7.50, ZoneMath.stayCost(t13b, t13bParts, t(19, 30), 60)!!, eps)
    }

    // Winkelcentrum Woensel style: €0.10 first 30 min, €0.60 for 30 min–1 h, then €1.50/h, day ticket €4.40.
    private val woensel = listOf(Win(t(9), t(18), "SHORT"), Win(t(9), t(18), "DAY"))
    private val woenselParts = mapOf(
        "SHORT" to listOf(Part(0.10, 30, 0, 30), Part(0.60, 30, 30, 60), Part(1.50, 60, 60, 999999)),
        "DAY" to listOf(Part(4.40, 540, 0, 999999)),
    )

    @Test fun woensel_30_minutes_costs_ten_cents() =
        assertEquals(0.10, ZoneMath.stayCost(woensel, woenselParts, t(11), 30)!!, eps)

    @Test fun woensel_1_hour() =
        assertEquals(0.70, ZoneMath.stayCost(woensel, woenselParts, t(11), 60)!!, eps)

    @Test fun woensel_all_day_is_capped_by_day_ticket() =
        // Bug in build-23: this showed "€4.40 per 540 min" for every stay; it must only cap long stays.
        assertEquals(4.40, ZoneMath.stayCost(woensel, woenselParts, t(9), 540)!!, eps)

    @Test fun free_after_paid_hours() =
        assertEquals(0.0, ZoneMath.stayCost(woensel, woenselParts, t(18, 30), 120)!!, eps)

    @Test fun only_paid_part_of_stay_is_charged() =
        // 17:30–19:30 with paid hours until 18:00: 30 paid minutes.
        assertEquals(0.10, ZoneMath.stayCost(woensel, woenselParts, t(17, 30), 120)!!, eps)

    @Test fun zero_price_window_is_free() {
        val sunday = listOf(Win(0, t(24), "TC0"))
        assertEquals(0.0, ZoneMath.stayCost(sunday, mapOf("TC0" to listOf(Part(0.0, 60, 0, 999999))), t(12), 60)!!, eps)
    }

    // Veldhoven centre blue zone (RDW zone 2012012): disc needed Mon–Sat 09:00–18:00, limit not published.
    private val veldhoven = listOf(Win(t(9), t(18), ""))

    @Test fun veldhoven_blue_zone_2_hours_is_free() =
        assertEquals(0.0, ZoneMath.discCost(veldhoven, t(10), 120, 0)!!, eps)

    @Test fun veldhoven_blue_zone_3_hours_is_not_allowed() =
        assertNull(ZoneMath.discCost(veldhoven, t(10), 180, 0))

    @Test fun blue_zone_long_stay_ok_when_disc_time_ends() =
        // 17:00–20:00: the disc is only needed for the first hour.
        assertEquals(0.0, ZoneMath.discCost(veldhoven, t(17), 180, 0)!!, eps)

    @Test fun blue_zone_published_limit_wins() =
        assertNull(ZoneMath.discCost(veldhoven, t(10), 90, 60))

    @Test fun paid_minutes_merges_overlapping_windows() =
        assertEquals(t(5), ZoneMath.paidMinutes(listOf(t(9) to t(12), t(11) to t(14)), t(9), t(20)))
}
