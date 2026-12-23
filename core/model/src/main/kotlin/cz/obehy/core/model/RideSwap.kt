package cz.obehy.core.model

import java.time.Duration
import java.time.Instant

/*
 * Swapping one ride of a journey for an earlier or a later one, the way the routing engine means it.
 *
 * A ride's neighbours come from two places, both MOTIS:
 *
 * 1. MOTIS's own alternatives for the leg (`numLegAlternatives`, what its web app shows under a
 *    ride): rides that fit between the rides around it, so the rest of the journey stays exactly
 *    as it is. For a first ride these are earlier ones, for a last ride later ones.
 *    [withAlternative] puts one in, as the web app does.
 * 2. Where a swap can't leave the rest alone, a new search, with the part of the journey that still
 *    holds kept:
 *    - a ride changed ONTO ([laterSearch], [earlierSearch], [goingOnWith]): everything up to the stop
 *      where it's boarded stays, as that's how you got there, and MOTIS plans on from that stop:
 *      leaving after the ride does for a later one, as soon as you're there for an earlier one. The
 *      changes after it are MOTIS's own again, so no swap leaves a change that can't be made;
 *    - the FIRST ride, earlier ([earlierSearch], [reachedBy]): everything from the stop where the ride
 *      is left stays, and MOTIS plans the way there, arriving before the ride does. With no ride
 *      after it, or for a later one, there is nothing to keep, and the search is the whole journey a
 *      little earlier or later: a plain MOTIS itinerary.
 *    Nothing is asked for before now: what has left already is no alternative.
 *
 * The kept part and the planned part meet at a stop, where the wait only ever gets longer than the
 * one MOTIS planned, so every journey made here could be ridden. Nothing is ever picked apart or
 * ranked on the phone: the neighbours are MOTIS's answers in MOTIS's order.
 */

/** A journey with one of its rides swapped: the [journey] as it would be, and the new ride at [index] of its legs. */
data class RideSwap(
    val journey: Itinerary,
    val index: Int,
) {
    val ride: Leg.Transit get() = journey.legs[index] as Leg.Transit
}

/**
 * What to ask the routing engine for a ride's neighbours on one side: [time] to leave after, or
 * with [arriveBy] to be there by. A null [from] or [to] is the journey's own, as it was searched.
 */
data class SwapSearch(
    val from: Place?,
    val to: Place?,
    val time: Instant,
    val arriveBy: Boolean,
)

/** How much later, or earlier, than a ride its neighbour has to be: the clock's smallest step. */
private val STEP: Duration = Duration.ofMinutes(1)

/** The rides that can be swapped, by where they are among the legs: each one that is boarded. */
val Itinerary.boardings: List<Int>
    get() = legs.indices.filter { index -> (legs[index] as? Leg.Transit)?.staySeated == false }

/** The last leg of the ride boarded at [index]: the vehicle may go on under another line or number. */
private fun List<Leg>.alighting(index: Int): Int {
    var last = index
    while ((getOrNull(last + 1) as? Leg.Transit)?.staySeated == true) last++
    return last
}

private fun List<Leg>.riding(): Boolean = any { it is Leg.Transit }

/** How many times these legs change vehicles. */
private fun List<Leg>.changes(): Int = (count { it is Leg.Transit && !it.staySeated } - 1).coerceAtLeast(0)

/**
 * This journey with the ride boarded at [index] swapped for [alternative], one of MOTIS's own for
 * it: the walk to it, the ride, the walk from it. They go in place of the ride and the walks on
 * either side of it, and the rest stays. The result has no [Itinerary.refreshId]: MOTIS never gave
 * one for it. Null when [index] isn't a ride or [alternative] has none.
 */
fun Itinerary.withAlternative(
    index: Int,
    alternative: List<Leg>,
): RideSwap? {
    if (legs.getOrNull(index) !is Leg.Transit) return null
    val ride = alternative.indexOfFirst { it is Leg.Transit }.takeIf { it >= 0 } ?: return null
    var first = index
    while (legs.getOrNull(first - 1) is Leg.Walk) first--
    var last = legs.alighting(index)
    while (legs.getOrNull(last + 1) is Leg.Walk) last++
    val swapped = legs.take(first) + alternative + legs.drop(last + 1)
    return RideSwap(Itinerary(swapped, swapped.changes()), first + ride)
}

/**
 * The search for what to ride later than the ride boarded at [index]: on from its stop after it
 * has left, or with no ride before it, the whole journey setting off later. Null when [index]
 * isn't a ride, or its stop can't be searched from. Never before [now].
 */
fun Itinerary.laterSearch(
    index: Int,
    now: Instant,
): SwapSearch? {
    val ride = legs.getOrNull(index) as? Leg.Transit ?: return null
    return if (changedOnto(index)) {
        ride.from.toPlace()?.let {
            SwapSearch(it, null, maxOf(ride.start.expected + STEP, now), arriveBy = false)
        }
    } else {
        SwapSearch(null, null, maxOf(start.expected + STEP, now), arriveBy = false)
    }
}

/** Whether there's a ride before the leg at [index]: one that a swap there mustn't touch. */
fun Itinerary.changedOnto(index: Int): Boolean = legs.take(index).riding()

/** Whether [swap], of the ride at [index], leaves the rides before it as they are. */
fun Itinerary.keepsWayTo(
    index: Int,
    swap: RideSwap,
): Boolean =
    legs.take(index).trips() ==
        swap.journey.legs
            .take(swap.index)
            .trips()

/** When the stop of the ride at [index] is reached from the ride before it: MOTIS may have the wait there before the walk. */
internal fun List<Leg>.reached(index: Int): Instant {
    val before = take(index).indexOfLast { it is Leg.Transit }
    return subList(before + 1, index).fold(get(before).end.expected) { at, walk -> at + walk.duration }
}

private fun List<Leg>.trips(): List<String?> = filterIsInstance<Leg.Transit>().map { it.tripId }

/** This journey up to where the ride at [index] is boarded, going [onward] from there: an answer to [laterSearch]. */
fun Itinerary.goingOnWith(
    index: Int,
    onward: Itinerary,
): RideSwap? {
    val kept = legs.take(index).takeIf { it.riding() }.orEmpty()
    val ride = onward.legs.indexOfFirst { it is Leg.Transit }.takeIf { it >= 0 } ?: return null
    val joined = kept + onward.legs
    return RideSwap(Itinerary(joined, joined.changes(), onward.refreshId.takeIf { kept.isEmpty() }), kept.size + ride)
}

/**
 * The search for what to ride earlier than the ride boarded at [index]. Onto a ride changed onto,
 * that's on from its stop as soon as you're there, or [now] if that has been; null when that's no
 * earlier. For the first ride it's to the stop where it's left, there before it is, or with no ride
 * after it, the whole journey getting there earlier.
 */
fun Itinerary.earlierSearch(
    index: Int,
    now: Instant,
): SwapSearch? {
    val boarded = legs.getOrNull(index) as? Leg.Transit ?: return null
    if (changedOnto(index)) {
        val there = maxOf(legs.reached(index), now)
        if (there >= boarded.start.expected) return null
        return boarded.from.toPlace()?.let { SwapSearch(it, null, there, arriveBy = false) }
    }
    val last = legs.alighting(index)
    val ride = legs[last]
    return if (legs.drop(last + 1).riding()) {
        ride.to.toPlace()?.let { SwapSearch(null, it, ride.end.expected - STEP, arriveBy = true) }
    } else {
        SwapSearch(null, null, end.expected - STEP, arriveBy = true)
    }
}

/** This journey from where the ride at [index] is left, reached by [before] instead: an answer to [earlierSearch]. */
fun Itinerary.reachedBy(
    index: Int,
    before: Itinerary,
): RideSwap? {
    if (legs.getOrNull(index) !is Leg.Transit) return null
    val kept = legs.drop(legs.alighting(index) + 1).takeIf { it.riding() }.orEmpty()
    val ride = before.boardings.lastOrNull() ?: return null
    val joined = before.legs + kept
    return RideSwap(Itinerary(joined, joined.changes(), before.refreshId.takeIf { kept.isEmpty() }), ride)
}

/**
 * This ride with the times its trip has now: [whole] is the trip from end to end, looked up again.
 * Null when the trip no longer calls where the ride is boarded and left as it did.
 */
fun Leg.Transit.refreshedFrom(whole: Leg.Transit): Leg.Transit? {
    val calls = listOf(whole.from) + whole.intermediateStops + whole.to
    val board = calls.indexOfFirst { it.stopId == from.stopId && it.departure?.scheduled == start.scheduled }
    val alight = calls.indexOfLast { it.stopId == to.stopId && it.arrival?.scheduled == end.scheduled }
    if (board < 0 || alight <= board) return null
    return copy(
        from = calls[board],
        to = calls[alight],
        start = calls[board].departure ?: return null,
        end = calls[alight].arrival ?: return null,
        intermediateStops = calls.subList(board + 1, alight).toList(),
        cancelled = whole.cancelled,
        alerts = whole.alerts,
    )
}
