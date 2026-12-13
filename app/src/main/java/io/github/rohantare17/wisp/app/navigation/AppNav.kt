package io.github.rohantare17.wisp.app.navigation

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import io.github.rohantare17.wisp.app.ui.go.GoRouteScreen
import io.github.rohantare17.wisp.app.ui.theme.WispLogo
import io.github.rohantare17.wisp.app.ui.placeholder.PlaceholderScreen
import io.github.rohantare17.wisp.app.ui.sun.PlanRouteScreen
import io.github.rohantare17.wisp.app.ui.sun.SunRouteScreen
import io.github.rohantare17.wisp.app.ui.sun.SunSetupRouteScreen

/**
 * The new app's shell: top bar with Settings, bottom bar with tabs. Standard tab behaviour: switching tabs keeps
 * each tab's own back stack, re-selecting a tab returns to its start, system Back goes back within the tab and then
 * to Go (the start screen) before leaving the app.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppNav(
    nav: NavHostController = rememberNavController(),
    openOldApp: () -> Unit = {},
    /** The Go screen; tests hand in one without Hilt. */
    goScreen: @Composable () -> Unit = { GoRouteScreen() },
    /** Open on this tab instead of Go, e.g. from an Energy notification. */
    startTab: Tab? = null,
) {
    LaunchedEffect(startTab) { startTab?.let { nav.navigate(it.route) { launchSingleTop = true } } }
    val entry by nav.currentBackStackEntryAsState()
    val dest = entry?.destination
    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = { WispLogo() },
                actions = {
                    IconButton(onClick = { nav.navigate(SettingsRoute) { launchSingleTop = true } }, modifier = Modifier.testTag("settings")) {
                        Icon(Icons.Filled.Settings, contentDescription = "Settings")
                    }
                },
            )
        },
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { tab ->
                    val selected = dest?.hierarchy?.any { it.hasRoute(tab.route::class) } == true
                    NavigationBarItem(
                        selected = selected,
                        onClick = {
                            nav.navigate(tab.route) {
                                popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = { Icon(tab.icon, contentDescription = null) },
                        label = { Text(tab.label) },
                        modifier = Modifier.testTag("tab_${tab.name}"),
                    )
                }
            }
        },
    ) { padding ->
        NavHost(nav, startDestination = GoRoute, modifier = Modifier.padding(padding)) {
            composable<GoRoute> { goScreen() }
            composable<ChatRoute> { PlaceholderScreen("Ask", "Ask in plain English or Dutch", phase = 3, openOldApp) }
            composable<ChargersRoute> { PlaceholderScreen("My chargers", "Your main charger and favourites: live status, alerts, charging session, prices", phase = 4, openOldApp) }
            composable<SunRoute> { SunRouteScreen(onPlan = { nav.navigate(SunPlanRoute) }, onSetup = { nav.navigate(SunSetupRoute) }) }
            composable<SunPlanRoute> { PlanRouteScreen() }
            composable<SunSetupRoute> { SunSetupRouteScreen(done = { nav.popBackStack() }) }
            composable<TripRoute> { PlaceholderScreen("Trip", "Charging stops on longer trips", phase = 4, openOldApp) }
            composable<SettingsRoute> { PlaceholderScreen("Settings", "Offline cities, your car, home price, themes", phase = 5, openOldApp) }
        }
    }
}
