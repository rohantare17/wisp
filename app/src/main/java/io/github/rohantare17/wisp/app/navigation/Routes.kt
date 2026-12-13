package io.github.rohantare17.wisp.app.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.EvStation
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.LocalParking
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.ui.graphics.vector.ImageVector
import kotlinx.serialization.Serializable

/** Type-safe destinations (Navigation Compose). */
@Serializable object GoRoute
@Serializable object ChatRoute
@Serializable object ChargersRoute
@Serializable object TripRoute
@Serializable object SettingsRoute
@Serializable object SunRoute
@Serializable object SunPlanRoute
@Serializable object SunSetupRoute

/**
 * The bottom bar (decided 6 Dec 2026): tabs with distinct jobs, the app opens on Go. Home's useful part became
 * My chargers; Cost folded into Go's verdict and each charger's price. Energy ("Use your sun first", 13 Dec 2026)
 * plans home energy around the sun (docs/SUN.md). Each tab keeps its own back stack.
 */
enum class Tab(val label: String, val icon: ImageVector, val route: Any) {
    GO("Go", Icons.Filled.LocalParking, GoRoute),
    CHAT("Ask", Icons.Filled.Forum, ChatRoute),
    CHARGERS("My chargers", Icons.Filled.EvStation, ChargersRoute),
    ENERGY("Energy", Icons.Filled.WbSunny, SunRoute),
    TRIP("Trip", Icons.Filled.DirectionsCar, TripRoute),
}
