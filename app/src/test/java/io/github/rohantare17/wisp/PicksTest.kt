package io.github.rohantare17.wisp

import org.junit.Assert.assertEquals
import org.junit.Test

class PicksTest {
    data class Spot(val name: String, val price: Double, val walk: Double)

    private fun pick(spots: List<Spot>, walkValue: Double) =
        Picks.choose(spots, spots, { it.price }, { it.price }, { it.walk }, walkValue)

    @Test fun same_price_goes_to_the_shorter_walk_even_in_cheapest_mode() {
        // Rohan, 6 Dec: Parking Fellenoord €5.30 at 13 min vs a car park €5.30 at 3 min.
        val spots = listOf(Spot("Fellenoord", 5.30, 13.0), Spot("Car park", 5.30, 3.0), Spot("Closest", 9.30, 1.0))
        assertEquals("Car park", pick(spots, 0.0).best?.name)
        assertEquals("Car park", pick(spots, 0.0).cheapest?.name)
        assertEquals("Closest", pick(spots, 0.0).closest?.name)
        assertEquals("Car park", pick(spots, 0.125).best?.name)
    }

    @Test fun cheapest_mode_still_prefers_a_real_saving() {
        val spots = listOf(Spot("Far", 4.00, 15.0), Spot("Near", 5.30, 3.0))
        assertEquals("Far", pick(spots, 0.0).best?.name)
        assertEquals("Near", pick(spots, 0.5).best?.name)   // 12 min less each way is worth more than €1.30 here
    }
}

class FreeSpotTilesTest {
    @org.junit.Test fun tiles_cover_the_circle_and_are_shared_by_neighbours() {
        val a = FreeSpots.tilesAround(51.4485, 5.4815, 300.0)
        val b = FreeSpots.tilesAround(51.4487, 5.4818, 300.0)   // 30 m away: same tiles, so the cache is reused
        org.junit.Assert.assertEquals(a, b)
        org.junit.Assert.assertTrue(a.size in 1..9)
    }
}
