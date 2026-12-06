package cz.obehy.core.model

import kotlinx.serialization.Serializable

/** Who answers for a stop's board; a stop's [BoardStop.id] means something to that source alone. */
enum class BoardSource {
    /** Oběhy's stop places: Czech stops, in the modes with Oběhy. */
    Obehy,

    /** The routing server's stops: everything in the mode without Oběhy, and stops abroad beside it. */
    Motis,
}

/** A stop whose departures can be looked up, as a search, the neighbourhood or the user's own list gave it. */
@Serializable
data class BoardStop(
    val source: BoardSource,
    val id: String,
    val name: String,
    /** The town it is in, when that adds something to [name]. */
    val area: String?,
    val lat: Double,
    val lon: Double,
    val modes: Set<Mode> = emptySet(),
) {
    val position: LatLon get() = LatLon(lat, lon)

    /** This stop as a board is asked for. */
    fun toLiveStop(): LiveStop = LiveStop(id, name, position, modes)
}

/** A stop near the user, [metres] away in a straight line. */
data class NearbyBoardStop(
    val stop: BoardStop,
    val metres: Int,
)
