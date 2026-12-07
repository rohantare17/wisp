package io.github.rohantare17.wisp

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaceWordsTest {
    @Test fun go_box_keeps_the_place_and_drops_time_battery() {
        assertEquals("indian tapas eindhoven", PlaceFinder.placeWords("indian tapas eindhoven"))
        assertEquals("Indian Tapas Eindhoven", PlaceFinder.placeWords("Indian Tapas Eindhoven Wednesday 18:00 for 2 hours, battery 40%"))
    }
}
