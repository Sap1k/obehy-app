package cz.obehy.feature.trip

import androidx.compose.runtime.remember
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import cz.obehy.core.model.LatLon
import cz.obehy.core.model.TripRef
import cz.obehy.core.ui.AnimatedDestination
import kotlinx.serialization.Serializable

/**
 * A trip's detail. Opened from a ride on a journey, it's [motisTripId] and the MOTIS stops it's
 * ridden between. Opened from a board, it's whichever trip the board's source named (an Oběhy trip
 * is [obehyTripId] on [serviceDate], with no MOTIS ID), ridden from the stop [near] (`lat,lon`).
 * [title] names the line until the trip arrives.
 */
@Serializable
data class TripRoute(
    val motisTripId: String?,
    val title: String,
    val fromStopId: String? = null,
    val toStopId: String? = null,
    val obehyTripId: String? = null,
    val serviceDate: String? = null,
    val near: String? = null,
) {
    /** The trip as its source names it. */
    internal val ref: TripRef?
        get() =
            when {
                obehyTripId != null && serviceDate != null -> TripRef.Obehy(obehyTripId, serviceDate)
                motisTripId != null -> TripRef.Motis(motisTripId)
                else -> null
            }

    /** What tells this trip from any other, whichever source it's from. */
    internal val key: String get() = motisTripId ?: "obehy:$obehyTripId/$serviceDate"

    internal val nearPosition: LatLon?
        get() =
            near
                ?.split(",")
                ?.mapNotNull { it.toDoubleOrNull() }
                ?.takeIf { it.size == 2 }
                ?.let { LatLon(it[0], it[1]) }

    companion object {
        /** The trip a board row names, to be ridden from the board's stop at [from]. */
        fun of(
            trip: TripRef,
            title: String,
            from: LatLon?,
        ): TripRoute {
            val near = from?.let { "${it.lat},${it.lon}" }
            return when (trip) {
                is TripRef.Motis -> {
                    TripRoute(trip.tripId, title, near = near)
                }

                is TripRef.Obehy -> {
                    TripRoute(
                        null,
                        title,
                        obehyTripId = trip.tripId,
                        serviceDate = trip.serviceDate,
                        near = near,
                    )
                }
            }
        }
    }
}

/** The open trip on a full-screen map; the app's navigation bar makes way for it. */
@Serializable
data object TripMapRoute

fun NavController.navigateToTrip(route: TripRoute) = navigate(route)

fun NavGraphBuilder.tripScreen(nav: NavController) {
    composable<TripRoute> {
        AnimatedDestination(this) {
            TripDestination(onBack = { nav.popBackStack() }, onMap = { nav.navigate(TripMapRoute) })
        }
    }
    composable<TripMapRoute> { entry ->
        val trip = remember(entry) { nav.getBackStackEntry<TripRoute>() }
        AnimatedDestination(this) { TripMapDestination(hiltViewModel(trip), onBack = { nav.popBackStack() }) }
    }
}
