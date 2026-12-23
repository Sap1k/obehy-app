package cz.obehy.core.model

import java.time.Duration
import java.time.Instant

/**
 * Where a journey stands at one instant, going by the clock, and what comes next. The journey's
 * screen ([stageAt]) and the notification that follows it both read this, so they never disagree.
 */
sealed interface JourneyMoment {
    /** Not set off yet: it starts with [walk] to the first [ride], or straight with the ride. */
    data class Ahead(
        val leaveAt: Instant,
        val walk: Leg.Walk?,
        val ride: Leg.Transit?,
    ) : JourneyMoment

    /** On foot: off the ride [from] (null at the start), to catch [to] (null on the way to the end). */
    data class Walking(
        val walk: Leg.Walk,
        val from: Leg.Transit?,
        val to: Leg.Transit?,
    ) : JourneyMoment

    /** At the stop for [ride]; a change when there was a ride [from] before it. */
    data class Waiting(
        val ride: Leg.Transit,
        val from: Leg.Transit?,
    ) : JourneyMoment

    /**
     * On board [ride] until [alight], reached at [arrival]: further than the ride's own end when
     * the same vehicle goes on as the next one. [stopsLeft] counts the stops still to come, the one
     * to get off at included, and [nextStop] is the first of them.
     */
    data class Riding(
        val ride: Leg.Transit,
        val alight: StopCall,
        val arrival: TimePoint,
        val nextStop: StopCall,
        val stopsLeft: Int,
    ) : JourneyMoment

    /** It's over: you should be there. */
    data object Over : JourneyMoment
}

/** The [JourneyMoment] of these legs at [now]. A journey without legs is over. */
fun List<Leg>.momentAt(now: Instant): JourneyMoment {
    if (isEmpty() || now >= last().end.expected) return JourneyMoment.Over
    if (now < first().start.expected) {
        return JourneyMoment.Ahead(first().start.expected, first() as? Leg.Walk, firstRide(from = 0))
    }
    val index = indexOfFirst { now < it.end.expected }
    val before = subList(0, index).lastOrNull { it is Leg.Transit } as? Leg.Transit
    return when (val leg = this[index]) {
        is Leg.Walk -> {
            JourneyMoment.Walking(leg, before, firstRide(from = index))
        }

        is Leg.Transit -> {
            if (now < leg.start.expected &&
                !leg.staySeated
            ) {
                JourneyMoment.Waiting(leg, before)
            } else {
                riding(index, now)
            }
        }
    }
}

/** Times asked for this long before a ride's end, or later, are taken to know when it really is. */
private val CONFIRMED: Duration = Duration.ofSeconds(90)

/** How long a ride's end is held back for want of newer times: past this, the old ones are all there is. */
private val HELD_BACK: Duration = Duration.ofMinutes(10)

/**
 * The instant to tell these legs at, when it's [now] and their times are [asOf]. Usually now; but
 * nobody is off a ride because old times say it has ended, as it may be running late. Until newer
 * ones confirm it, that's just before its end, for a while at most. The end of the journey takes
 * times from after the last ride: nothing asks for newer ones once it's over.
 */
fun List<Leg>.tellableAt(
    now: Instant,
    asOf: Instant,
): Instant {
    forEachIndexed { index, leg ->
        val end = leg.end.expected
        if (now < end) return now
        val getsOff = leg is Leg.Transit && (getOrNull(index + 1) as? Leg.Transit)?.staySeated != true
        if (getsOff && asOf < end - CONFIRMED && now < end + HELD_BACK) return end.minusMillis(1)
    }
    val last = lastOrNull { it is Leg.Transit }?.end?.expected ?: return now
    val end = last().end.expected
    return if (asOf < last && now < end + HELD_BACK) end.minusMillis(1) else now
}

private fun List<Leg>.firstRide(from: Int): Leg.Transit? = drop(from).firstOrNull { it is Leg.Transit } as? Leg.Transit

/** On board the ride at [index], which may go on as the rides after it without a change. */
private fun List<Leg>.riding(
    index: Int,
    now: Instant,
): JourneyMoment.Riding {
    val ride = this[index] as Leg.Transit
    val onBoard =
        listOf(ride) + drop(index + 1).takeWhile { it is Leg.Transit && it.staySeated }.map { it as Leg.Transit }
    val stops = onBoard.flatMap { it.intermediateStops + it.to }
    // A stop without a time went by with the timed ones before it. The last one is still to come.
    val next =
        stops.dropLast(1).indexOfLast { stop -> (stop.arrival ?: stop.departure)?.let { it.expected <= now } == true } +
            1
    return JourneyMoment.Riding(ride, onBoard.last().to, onBoard.last().end, stops[next], stops.size - next)
}

/** How far a ride has got: how many [seconds] it takes, and how many of those are [done]. */
data class RideProgress(
    val seconds: Int,
    val done: Int,
)

/** The [RideProgress] of the ride on board at [now], to where it's got off; null when there's none. */
fun List<Leg>.rideProgress(now: Instant): RideProgress? {
    if (momentAt(now) !is JourneyMoment.Riding) return null
    val index = indexOfFirst { now < it.end.expected }
    // Back to where the vehicle was boarded, and on to where it's left: it may go by several names.
    var first = index
    while ((this[first] as Leg.Transit).staySeated && getOrNull(first - 1) is Leg.Transit) first--
    val onBoard =
        listOf(this[first] as Leg.Transit) +
            drop(first + 1).takeWhile { it is Leg.Transit && it.staySeated }.map { it as Leg.Transit }
    val start = onBoard.first().start.expected
    val whole = Duration.between(start, onBoard.last().end.expected).seconds
    if (whole <= 0) return null
    return RideProgress(
        whole.toInt(),
        Duration
            .between(start, now)
            .seconds
            .coerceIn(0L, whole)
            .toInt(),
    )
}
