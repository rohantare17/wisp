package io.github.rohantare17.wisp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Calendar

/** Understanding questions: type, place, stay length and arrival time. */
class AskRulesTest {
    // Saturday 5 Dec 2026, 18:00
    private fun now() = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 5, 18, 0, 0); set(Calendar.MILLISECOND, 0) }
    private fun at(ms: Long?) = Calendar.getInstance().apply { timeInMillis = ms!! }

    @Test fun tomorrow_at_10() {
        val ms = AskRules.parseWhen(" park in veldhoven tomorrow at 10 for 2 hours ", now()).at
        val c = at(ms)
        assertEquals(6, c.get(Calendar.DAY_OF_MONTH)); assertEquals(10, c.get(Calendar.HOUR_OF_DAY))
    }

    @Test fun parking_with_time_keeps_place_and_hours() {
        val i = AskRules.parse("Park in Veldhoven tomorrow at 10 for 2 hours")
        assertEquals("parking", i.type); assertEquals("Veldhoven", i.place); assertEquals(2.0, i.hours!!, 0.001)
    }

    @Test fun dutch_time_is_not_a_stay_length() {
        val i = AskRules.parse("Parkeren bij Woensel om 15 uur voor 1 uur")
        assertEquals("parking", i.type); assertEquals(1.0, i.hours!!, 0.001)
    }

    @Test fun weekday_stops_the_place() {
        val i = AskRules.parse("Park near Woensel on Monday for 2 hours")
        assertEquals("Woensel", i.place)
    }

    @Test fun pm_and_tonight() {
        assertEquals(15, at(AskRules.parseWhen(" park at 3pm ", now()).at).get(Calendar.HOUR_OF_DAY))
        assertEquals(19, at(AskRules.parseWhen(" dinner tonight ", now()).at).get(Calendar.HOUR_OF_DAY))
    }

    @Test fun morning_time_already_passed_means_tomorrow() {
        val c = at(AskRules.parseWhen(" park at 9:30 ", now()).at)
        assertEquals(6, c.get(Calendar.DAY_OF_MONTH)); assertEquals(30, c.get(Calendar.MINUTE))
    }

    @Test fun no_time_means_now() = assertNull(AskRules.parseWhen(" cheapest charger near me ", now()).at)

    @Test fun battery_percent_is_not_a_time() =
        assertNull(AskRules.parseWhen(" will i make it to amsterdam with 60% ", now()).at)

    @Test fun thirty_minutes_free_parking() {
        val i = AskRules.parse("30 mins near Acme Mathilde where can I park for free")
        assertEquals("parking", i.type); assertEquals(0.5, i.hours!!, 0.001); assertEquals(true, i.free)
    }

    @Test fun food_while_charging() {
        val i = AskRules.parse("Indian restaurant near a free charger in Eindhoven")
        assertEquals("food", i.type); assertEquals("indian", i.topic); assertEquals("Eindhoven", i.place)
    }

    @Test fun home_and_work_come_from_the_profile() {
        val i = AskRules.parse("Cheapest charger near home")
        assertEquals("home", AskRules.profileKey(i.place))
        assertEquals("work", AskRules.profileKey(AskRules.parse("Park near my office tomorrow at 9").place))
    }

    @Test fun time_range_sets_start_and_stay() {
        // Bug in build-38: "Wednesday 08:45 to 18:00" was priced as a 2-hour stay.
        val i = AskRules.parse("park near Mathildelaan Amsterdam, Wednesday 08:45 to 18:00")
        assertEquals("parking", i.type)
        assertEquals(9.25, i.hours!!, 0.001)
        val c = at(i.at)
        assertEquals(Calendar.WEDNESDAY, c.get(Calendar.DAY_OF_WEEK)); assertEquals(8, c.get(Calendar.HOUR_OF_DAY)); assertEquals(45, c.get(Calendar.MINUTE))
    }

    @Test fun nine_to_five() =
        assertEquals(8 * 60, AskRules.parseWhen(" park from 9 to 5 ", now()).stayMin)

    @Test fun hour_range_is_not_a_time() {
        val i = AskRules.parse("Park near Woensel for 2-3 hours")
        assertNull(i.at)
    }

    @Test fun follow_up_refers_to_previous_place() {
        assertEquals(true, AskRules.isBackRef(AskRules.parse("indian near that").place))
        assertEquals(true, AskRules.isBackRef(AskRules.parse("where to eat indian there").place))
        assertEquals("food", AskRules.parse("where to eat indian there").type)
    }

    @Test fun country_narrows_the_search() {
        assertEquals("innsbruck" to "AT", Geo.splitCountry("innsbruck austria"))
        assertEquals("Woensel" to null, Geo.splitCountry("Woensel"))
        assertEquals(true, Geo.looksLikeDutchAddress("Stratumsedijk 79 Eindhoven"))
        assertEquals(false, Geo.looksLikeDutchAddress("Innsbruck"))
    }

    // ---- conversation context ----
    private fun ask(prev: String?, prevPlace: String?, q: String) =
        AskRules.resolve(prev?.let { AskRules.parse(it) }, prevPlace, AskRules.parse(q))

    @Test fun time_after_parking_reruns_parking_there() {
        val r = ask("Park near Woensel for 2 hours", "Woensel", "on Wednesday 8 am to 8pm")
        assertEquals("parking", r.intent!!.type)
        assertEquals("there", r.intent!!.place)
        assertEquals(12.0, r.intent!!.hours!!, 0.001)
    }

    @Test fun time_after_charger_asks_what_you_mean() {
        // Real case: "Cheapest charger near Acme World HQ" then "on Wednesday entire day 8 am to 8pm".
        val r = ask("Cheapest charger near Acme World HQ", "Acme World HQ", "on Wednesday entire day 8 am to 8pm")
        assertNull(r.intent)
        assertEquals(true, r.suggestions.first().startsWith("Park near Acme World HQ"))
        assertEquals("parking", AskRules.parse(r.suggestions.first()).type)
    }

    @Test fun new_topic_without_place_stays_at_previous_place() {
        val r = ask("Park near Strijp-S for 2 hours", "Strijp-S", "Indian restaurant")
        assertEquals("food", r.intent!!.type); assertEquals("there", r.intent!!.place)
    }

    @Test fun near_me_breaks_the_context() {
        val r = ask("Park near Strijp-S", "Strijp-S", "Cheapest charger near me")
        assertNull(r.intent!!.place)
    }

    @Test fun battery_after_trip_reruns_trip() {
        val r = ask("Will I make it to Utrecht and back with 50%?", "Utrecht", "and with 80%?")
        assertEquals("trip", r.intent!!.type); assertEquals(80, r.intent!!.battery); assertEquals("Utrecht", r.intent!!.place)
    }

    @Test fun place_starts_after_last_near() {
        // Real case (5 Dec): the question words ended up in the place and the app searched 5 km away.
        assertEquals("Acme HQ Amsterdam", AskRules.parse("where to cheap charge near Acme HQ Amsterdam").place)
        assertEquals("Strijp-S", AskRules.parse("where to cheap charge near Strijp-S").place)
        assertEquals("De Bilt", AskRules.parse("charger in De Bilt").place)
    }

    @Test fun place_scoring_prefers_full_match_and_asks_when_unsure() {
        val q = "Acme HQ Amsterdam"
        val ranked = PlaceFinder.rank(q, listOf(
            Triple("Amstel, Hoogte Kadijk, Amsterdam", 52.367 to 4.913, "street" to "photon"),
            Triple("Acme, Mathildelaan 10, Zuidas, Amsterdam", 52.3379 to 4.8730, "office" to "photon"),
        ))
        assertEquals("Acme, Mathildelaan 10, Zuidas, Amsterdam", ranked[0].label)
        assertEquals(true, PlaceFinder.decide(q, ranked).sure)
        // Only half the words found anywhere: ask, don't guess.
        val weak = PlaceFinder.rank("Foobar Plaza Amsterdam", listOf(Triple("Plaza, Amsterdam", 52.37 to 4.9, "street" to "photon")))
        assertEquals(false, PlaceFinder.decide("Foobar Plaza Amsterdam", weak).sure)
    }

    @Test fun and_back_is_not_part_of_the_destination() {
        assertEquals("Efteling", AskRules.parse("Drive to Efteling and back with 70%").place)
    }

    @Test fun entire_workday_monday_near_acme_hq_amsterdam_south() {
        // Real case (5 Dec): understood "near Amsterdam" from 12:00 for 2 h.
        val i = AskRules.parse("Park and Charge, the entire workday Monday, near Amsterdam, Acme headquarters, which is Amsterdam South")
        assertEquals("parking", i.type)
        assertEquals(listOf("charger"), i.also)
        assertEquals("Acme headquarters Amsterdam Zuid", i.place)
        assertEquals(9.0, i.hours!!, 0.01)   // a working day: 09:00–18:00
        val c = java.util.Calendar.getInstance().apply { timeInMillis = i.at!! }
        assertEquals(java.util.Calendar.MONDAY, c.get(java.util.Calendar.DAY_OF_WEEK))
        assertEquals(9, c.get(java.util.Calendar.HOUR_OF_DAY))
    }

    @Test fun follow_up_time_keeps_the_day_and_venue() {
        val first = AskRules.parse("next week Wednesday I have dinner at indian tapas Eindhoven")
        assertEquals("parking", first.type)
        val r = AskRules.resolve(first, null, AskRules.parse("restaurant indian tapas, dinner starts at 18:00"))
        val i = r.intent!!
        assertEquals("indian tapas Eindhoven", i.place)
        assertEquals("parking", i.type)
        val c = java.util.Calendar.getInstance().apply { timeInMillis = i.at!! }
        assertEquals(java.util.Calendar.WEDNESDAY, c.get(java.util.Calendar.DAY_OF_WEEK))
        assertEquals(18, c.get(java.util.Calendar.HOUR_OF_DAY))
    }

    @Test fun my_places_are_found_first() {
        PlaceFinder.myPlaces = listOf(Place("Indian Tapas", 51.4362, 5.4858, "myplace"))
        try {
            val r = PlaceFinder.find("indian tapas eindhoven")
            assertEquals(true, r.sure); assertEquals(51.4362, r.best!!.lat, 0.0001)
        } finally { PlaceFinder.myPlaces = emptyList() }
    }

    @Test fun charger_near_a_place_named_after_food_is_a_charger_question() {
        // Rohan, 6 Dec: "Cheapest charger near De Burger" was answered with parking.
        val i = AskRules.parse("Cheapest charger near De Burger")
        assertEquals("charger", i.type)
        org.junit.Assert.assertTrue(i.place!!.contains("Burger"))
        // Also as a follow-up to a parking question about the same place.
        val r = ask("park near De Burger Eindhoven", "De Burger, Kerkstraat 5, Centrum, Eindhoven", "Cheapest charger near De Burger")
        assertEquals("charger", r.intent!!.type)
        // Still food when you ask to eat.
        assertEquals("food", AskRules.parse("where can I eat a burger while charging").type)
    }

    @Test fun a_bare_place_name_answers_which_one() {
        // Rohan, 6 Dec: typed "de burger Eindhoven" after "Which de Burger do you mean?" and got burger restaurants.
        org.junit.Assert.assertTrue(AskRules.isBarePlace("de burger Eindhoven"))
        org.junit.Assert.assertTrue(AskRules.isBarePlace("Kerkstraat 5 Eindhoven".replace("5", "")))
        org.junit.Assert.assertFalse(AskRules.isBarePlace("where to park near de Burger"))
        org.junit.Assert.assertFalse(AskRules.isBarePlace("cheapest charger near De Burger"))
        org.junit.Assert.assertFalse(AskRules.isBarePlace("at 9 tonight"))
    }

    @Test fun near_you_beats_a_far_lookalike_but_far_places_stay_findable() {
        val old = PlaceFinder.bias
        try {
            PlaceFinder.bias = Place("home", 51.4416, 5.4697)   // Eindhoven
            val r = PlaceFinder.rank("de Burger", listOf(
                Triple("Bürgerwiese, Hartefeld, Geldern", 51.52 to 6.32, "street" to "photon"),
                Triple("De Burger, Kerkstraat 5, Centrum, Eindhoven", 51.4375 to 5.4810, "restaurant" to "photon"),
                Triple("Norbert-Burger-Platz, Deutz, Cologne", 50.94 to 6.97, "square" to "photon")))
            assertEquals("De Burger, Kerkstraat 5, Centrum, Eindhoven", r.first().label)
            // A far place that matches better than anything nearby is kept.
            val g = PlaceFinder.rank("Grote Markt Groningen", listOf(
                Triple("Markt, Centrum, Eindhoven", 51.4380 to 5.4780, "square" to "photon"),
                Triple("Grote Markt, Centrum, Groningen", 53.2185 to 6.5680, "square" to "photon")))
            assertEquals("Grote Markt, Centrum, Groningen", g.first().label)
        } finally { PlaceFinder.bias = old }
    }
}
