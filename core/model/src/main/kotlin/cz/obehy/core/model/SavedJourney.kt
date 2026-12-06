package cz.obehy.core.model

import kotlinx.serialization.Serializable
import java.time.Instant

/**
 * A journey the user kept, whole, so it opens without a connection: the [itinerary] as it was at
 * [fetchedAt], and the places it was searched [from] and [to], which name its ends.
 */
@Serializable
data class SavedJourney(
    val itinerary: Itinerary,
    val from: Place?,
    val to: Place?,
    @Serializable(InstantSerializer::class) val savedAt: Instant,
    /** How old its times are. */
    @Serializable(InstantSerializer::class) val fetchedAt: Instant,
) {
    /** Tells it apart from the others, and stays the same when its times change: [Itinerary.key]. */
    val key: String get() = itinerary.key

    /** Whether it's over at [now]. */
    fun isOver(now: Instant): Boolean = itinerary.end.expected <= now
}

/** A pair of places the user travels between and pinned to the planner. */
data class PinnedRoute(
    val from: Place,
    val to: Place,
) {
    /** Whether this is the route [from] → [to]. */
    fun joins(
        from: Place?,
        to: Place?,
    ): Boolean = from != null && to != null && this.from.id == from.id && this.to.id == to.id
}
