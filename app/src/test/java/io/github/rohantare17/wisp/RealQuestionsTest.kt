package io.github.rohantare17.wisp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

/**
 * Regression suite: real questions Rohan asked (5 Dec 2026) and how they must be understood.
 * The build fails if any of these readings breaks again.
 */
class RealQuestionsTest {
    private fun p(q: String) = AskRules.parse(q)
    private fun cal(ms: Long?) = Calendar.getInstance().apply { timeInMillis = ms!! }
    private fun placeHas(q: String, vararg words: String) {
        val pl = p(q).place
        assertNotNull("no place for: $q", pl)
        words.forEach { assertTrue("'$it' missing in '$pl' for: $q", pl!!.contains(it, ignoreCase = true)) }
    }

    @Test fun acme_hq_on_wednesday_charging_whole_day() {
        val q = "Wednesday I need to go to Amsterdam, Zaud, Acme headquarters. Where do I charge for the whole day"
        val i = p(q)
        assertEquals("charger", i.type)
        placeHas(q, "Acme", "Amsterdam")
        assertEquals(Calendar.WEDNESDAY, cal(i.at).get(Calendar.DAY_OF_WEEK))
        assertEquals(9, cal(i.at).get(Calendar.HOUR_OF_DAY))
        assertEquals(9.0, i.hours!!, 0.01)
    }

    @Test fun amsterdam_zuid_parking_and_charger_entire_day() {
        val q = "Amsterdam zuid where to park economically for entire day and with cheapest charger"
        val i = p(q)
        assertEquals("parking", i.type)
        assertEquals(listOf("charger"), i.also)
        assertEquals("Amsterdam zuid", i.place)
        val c = cal(i.at)
        assertTrue(c.get(Calendar.DAY_OF_WEEK) in Calendar.MONDAY..Calendar.FRIDAY)
        assertEquals(9, c.get(Calendar.HOUR_OF_DAY))
        assertEquals("next working day", i.assumption)
    }

    @Test fun mathildelaan_wednesday_range() {
        val q = "park near Mathildelaan Amsterdam, Wednesday 08:45 to 18:00"
        val i = p(q)
        assertEquals("parking", i.type); placeHas(q, "Mathilde")
        assertEquals(9.25, i.hours!!, 0.01)
    }

    @Test fun thirty_minutes_free_near_acme() {
        val q = "30 mins near Acme mathilde headqu. where can I park for free, some parkings are first 30 mins free"
        val i = p(q)
        assertEquals("parking", i.type); assertTrue(i.free); assertEquals(0.5, i.hours!!, 0.01)
        placeHas(q, "Acme", "mathilde")
        // "headqu" stays: the place search uses it to prefer the head office over a branch.
    }

    @Test fun cheapest_charger_near_woensel() {
        val i = p("Cheapest charger near Winkelcentrum Woensel")
        assertEquals("charger", i.type); assertEquals("Winkelcentrum Woensel", i.place)
    }

    @Test fun veldhoven_two_hours() {
        val i = p("Park in Veldhoven for 2 hours")
        assertEquals("parking", i.type); assertEquals("Veldhoven", i.place); assertEquals(2.0, i.hours!!, 0.01)
    }

    @Test fun trip_amsterdam_and_back() {
        val i = p("Will I make it to Amsterdam and back with 60%?")
        assertEquals("trip", i.type); assertEquals("Amsterdam", i.place); assertTrue(i.roundTrip); assertEquals(60, i.battery)
    }

    @Test fun train_station() {
        val i = p("Eindhoven train station")
        assertNotNull(i.place); assertTrue(i.place!!.contains("Eindhoven", true))
    }

    @Test fun eat_while_charging_strijp() {
        val i = p("Eat while I charge near Strijp-S")
        assertEquals("food", i.type); assertEquals("Strijp-S", i.place)
    }

    @Test fun things_to_do_no_place() {
        val i = p("Things to do while I charge")
        assertEquals("do", i.type); assertNull(i.place)
    }

    @Test fun indian_in_eindhoven() {
        val i = p("Indian restaurant near a free charger in Eindhoven")
        assertEquals("food", i.type); assertEquals("indian", i.topic); assertEquals("Eindhoven", i.place)
    }

    @Test fun how_long_to_80() {
        val i = p("How long to charge to 80%?")
        assertEquals("charging_time", i.type); assertEquals(80, i.target); assertNull(i.place)
    }

    @Test fun charging_now() = assertEquals("session", p("I'm charging now").type)

    @Test fun cheapest_charger_alone_has_no_place() = assertNull(p("Cheapest charger").place)

    @Test fun drive_to_city_is_a_trip() {
        val i = p("I need to go to Utrecht tomorrow with 50%")
        assertEquals("trip", i.type); assertEquals("Utrecht", i.place); assertEquals(50, i.battery)
    }

    @Test fun tidy_place_keeps_the_specific_part() {
        assertEquals("Acme headquarters Amsterdam", AskRules.tidyPlace("Amsterdam, Zaud, Acme headquarters"))
        assertEquals("Strijp-S", AskRules.tidyPlace("Strijp-S"))
    }

    @Test fun indian_within_5km() {
        val i = p("indian place in 5km")
        assertEquals("food", i.type); assertEquals("indian", i.topic)
        assertEquals(5000.0, i.radiusM!!, 0.1); assertNull(i.place)
    }

    @Test fun duration_reads_naturally() {
        assertEquals("1 h", UiText.duration(1.0)); assertEquals("1 h 30 min", UiText.duration(1.5)); assertEquals("45 min", UiText.duration(0.75))
    }
}
