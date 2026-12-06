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

/** One stretch of a [JourneyBar]: [seconds] on the [ride], or on foot and waiting when there is none. */
data class JourneyBarPart(
    val seconds: Int,
    val ride: Leg.Transit?,
)

/**
 * A journey as one bar of time: its [parts] end to end, the [changes] between rides as seconds
 * from the start, and how much of its [seconds] are [done].
 */
data class JourneyBar(
    val parts: List<JourneyBarPart>,
    val changes: List<Int>,
    val seconds: Int,
    val done: Int,
) {
    /** How far through, 0 to 1. */
    val fraction: Float get() = if (seconds == 0) 1f else done.toFloat() / seconds
}

/** The [JourneyBar] of these legs at [now], by the times expected: walks and waits run together. */
fun List<Leg>.barAt(now: Instant): JourneyBar {
    if (isEmpty()) return JourneyBar(emptyList(), emptyList(), 0, 0)
    val start = first().start.expected
    val parts = mutableListOf<JourneyBarPart>()
    val changes = mutableListOf<Int>()
    var reached = start
    // Where the last ride was left, as seconds from the start.
    var leftAt: Int? = null

    fun add(
        until: Instant,
        ride: Leg.Transit?,
    ) {
        val seconds = Duration.between(reached, until).seconds.toInt()
        if (seconds <= 0) return
        val last = parts.lastOrNull()
        if (ride == null && last != null && last.ride == null) {
            parts[parts.lastIndex] = last.copy(seconds = last.seconds + seconds)
        } else {
            parts += JourneyBarPart(seconds, ride)
        }
        reached = until
    }
    for (leg in this) {
        if (leg is Leg.Transit) {
            leftAt?.takeUnless { leg.staySeated }?.let { changes += it }
            add(leg.start.expected, null)
            add(leg.end.expected, leg)
            leftAt = Duration.between(start, reached).seconds.toInt()
        } else {
            add(leg.end.expected, null)
        }
    }
    val seconds = Duration.between(start, reached).seconds.toInt()
    val done =
        Duration
            .between(start, now)
            .seconds
            .coerceIn(0, seconds.toLong())
            .toInt()
    return JourneyBar(parts, changes, seconds, done)
}
