package cz.obehy.feature.planner

import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.navigation
import cz.obehy.core.model.Leg
import cz.obehy.core.ui.AnimatedDestination
import kotlinx.serialization.Serializable

/** The journey planner: the top-level destination the app starts on. */
@Serializable
data object PlannerRoute

@Serializable
internal data object SearchRoute

/** The open journey ([PlannerState.open]). */
@Serializable
internal data object ItineraryRoute

/** The open journey on a full-screen map; the app's navigation bar makes way for it. */
@Serializable
data object JourneyMapRoute

/** Set on the planner's graph to have its start open the followed journey. */
private const val OPEN_FOLLOWED = "openFollowed"

/**
 * Opens the journey being followed, from wherever the app is: back to the planner's start, which
 * then opens it as it would a saved one.
 */
fun NavController.openFollowedJourney() {
    popBackStack(SearchRoute, inclusive = false)
    getBackStackEntry<PlannerRoute>().savedStateHandle[OPEN_FOLLOWED] = true
}

/**
 * Journey search, results, a journey's detail and its map (PLAN.md, milestone 1). The screens
 * share one view model, scoped to the planner graph, so the detail shows the journey picked.
 * [onOpenTrip] leaves the planner for one ride's whole trip.
 */
fun NavGraphBuilder.plannerScreen(
    nav: NavController,
    onOpenTrip: (Leg.Transit) -> Unit,
) {
    navigation<PlannerRoute>(startDestination = SearchRoute) {
        composable<SearchRoute> { entry ->
            val graph = remember(entry) { nav.getBackStackEntry<PlannerRoute>() }
            val openFollowed by graph.savedStateHandle.getStateFlow(OPEN_FOLLOWED, false).collectAsStateWithLifecycle()
            AnimatedDestination(this) {
                PlannerDestination(
                    hiltViewModel(graph),
                    saved = hiltViewModel(graph),
                    follow = hiltViewModel(graph),
                    openFollowed = openFollowed,
                    onFollowedOpen = { graph.savedStateHandle[OPEN_FOLLOWED] = false },
                    onOpen = { nav.navigate(ItineraryRoute) },
                    onOpenTrip = onOpenTrip,
                )
            }
        }
        composable<ItineraryRoute> { entry ->
            val graph = remember(entry) { nav.getBackStackEntry<PlannerRoute>() }
            val top by nav.currentBackStackEntryAsState()
            AnimatedDestination(this) {
                ItineraryDestination(
                    hiltViewModel(graph),
                    saved = hiltViewModel(graph),
                    follow = hiltViewModel(graph),
                    // The map or a trip growing over the journey, which then stays as it is under them.
                    covered =
                        top?.destination?.let { it.hasRoute<ItineraryRoute>() || it.hasRoute<SearchRoute>() } == false,
                    onBack = { nav.popBackStack() },
                    onMap = { nav.navigate(JourneyMapRoute) },
                    onOpenTrip = onOpenTrip,
                )
            }
        }
        composable<JourneyMapRoute> { entry ->
            val graph = remember(entry) { nav.getBackStackEntry<PlannerRoute>() }
            AnimatedDestination(this) {
                JourneyMapDestination(hiltViewModel(graph), onBack = { nav.popBackStack() })
            }
        }
    }
}
