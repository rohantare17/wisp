package io.github.rohantare17.wisp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The shared option builder that old Go, chat and the new Compose Go all use. */
class ParkOptionsTest {
    private fun spot(name: String, fee: Boolean?, perHour: Double?, d: Double, access: String? = null, capacity: Int? = null) =
        ParkingSpot(name, "Car park", 51.44 + d / 111_000.0, 5.47, fee, perHour?.let { "€$it/hour" }, perHour, null, capacity, null, null, null, access, d)

    private fun input(spots: List<ParkingSpot>) =
        ParkOptions.Input(2.0, false, Place("here", 51.44, 5.47), emptyList(), spots, emptyList(), emptyList())

    @Test fun osm_rows_free_paid_unknown() {
        val rows = ParkOptions.build(input(listOf(spot("Free lot", false, null, 200.0), spot("Paid lot", true, 2.0, 100.0), spot("Mystery", null, null, 50.0))))
        val byName = rows.associateBy { it.name }
        assertTrue(byName["Free lot"]!!.free)
        assertEquals(4.0, byName["Paid lot"]!!.cost!!, 0.001)
        assertEquals("?", byName["Mystery"]!!.priceText)
    }

    @Test fun tie_goes_to_the_shorter_walk_and_free_wins_on_price() {
        val rows = ParkOptions.build(input(listOf(spot("Far paid", true, 2.0, 900.0, capacity = 50), spot("Near paid", true, 2.0, 100.0, capacity = 50))))
        val picks = ParkOptions.picks(rows, 0f)   // only price counts
        assertEquals("Near paid", picks.first { it.isBest }.row.name)
    }

    @Test fun customers_only_and_unnamed_lots_are_not_trusted() {
        val rows = ParkOptions.build(input(listOf(spot("Car park", false, null, 50.0), spot("Shop", false, null, 60.0, access = "customers"))))
        assertFalse(rows.any { ParkOptions.trusted(it) })
    }

    @Test fun sorted_puts_known_prices_first() {
        val rows = ParkOptions.build(input(listOf(spot("Mystery", null, null, 50.0), spot("Paid lot", true, 2.0, 300.0))))
        assertEquals("Paid lot", ParkOptions.sorted(rows, 50f).first().name)
    }

    @Test fun walking_value_grows_with_the_slider() {
        assertEquals(0.0, ParkOptions.walkValuePerMin(0f), 1e-9)
        assertTrue(ParkOptions.walkValuePerMin(100f) > ParkOptions.walkValuePerMin(50f))
    }
}
