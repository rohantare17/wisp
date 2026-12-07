package io.github.rohantare17.wisp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CarsTest {
    private fun names(q: String) = Cars.search(q).map { Cars.list[it].name }

    @Test fun typo_finds_honda_and_ioniq() {
        val r = names("hona io")
        assertTrue(r.any { it.startsWith("Honda") })
        assertTrue(r.any { it.contains("Ioniq") })
    }

    @Test fun model_name_alone() = assertTrue(names("elroq").all { it.contains("Elroq") } && names("elroq").size == 3)

    @Test fun brand_typo() = assertTrue(names("volksvagen").any { it.startsWith("Volkswagen") })

    @Test fun short_or_odd_queries_do_not_crash() {
        listOf("e", "x", "ë-c4", "id.3", "#1", "zzzzzzzzzz", "a b c").forEach { Cars.search(it) }
    }

    @Test fun original_cars_keep_their_positions() {
        // Saved choices are indexes: the first 12 must never move.
        assertEquals("Kia EV5 (81.4 kWh)", Cars.list[0].name)
        assertEquals("Kia EV6 / Hyundai Ioniq 5 (84 kWh)", Cars.list[Cars.LEGACY_COUNT - 1].name)
    }
}
