package cz.obehy.feature.departures

import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import cz.obehy.core.model.BoardStop
import cz.obehy.core.model.LatLon
import cz.obehy.core.model.TripRef
import cz.obehy.core.ui.AnimatedDestination
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The departures tab: a stop to look up, the user's own stops and the ones around. */
@Serializable
data object DeparturesRoute

/**
 * One stop's board. The stop travels whole ([stop] is a [BoardStop] as JSON), so the board comes
 * back after the app was killed.
 */
@Serializable
data class BoardRoute(
    val stop: String,
) {
    internal companion object {
        /** The saved-state key of [stop]. */
        const val STOP = "stop"

        fun of(stop: BoardStop): BoardRoute = BoardRoute(Json.encodeToString(stop))

        fun stopOf(json: String): BoardStop = Json.decodeFromString(json)
    }
}

/**
 * The departures tab and the boards opened from it. [onOpenTrip] leaves for a row's whole trip:
 * the trip as the board's source names it, what to call it until it loads, and where the board's
 * stop is when the trip is to be ridden from there.
 */
fun NavGraphBuilder.departuresScreen(
    nav: NavController,
    onOpenTrip: (trip: TripRef, title: String, from: LatLon?) -> Unit,
) {
    composable<DeparturesRoute> {
        AnimatedDestination(this) { DeparturesDestination(onOpen = { nav.navigate(BoardRoute.of(it)) }) }
    }
    composable<BoardRoute> {
        AnimatedDestination(this) { BoardDestination(onBack = { nav.popBackStack() }, onOpenTrip = onOpenTrip) }
    }
}
