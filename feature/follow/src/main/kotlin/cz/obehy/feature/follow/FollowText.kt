package cz.obehy.feature.follow

import cz.obehy.core.model.Itinerary
import cz.obehy.core.model.JourneyMoment
import cz.obehy.core.model.JourneyTrouble
import cz.obehy.core.model.Leg
import cz.obehy.core.model.Mode
import cz.obehy.core.model.momentAt
import cz.obehy.core.model.troubleAt
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** The words a followed journey is told with, in one language; the patterns are `String.format`'s. */
internal class FollowWords(
    val leave: String,
    val rideAt: String,
    val rideFromAt: String,
    val from: String,
    val platform: String,
    val late: String,
    val walkTo: String,
    val walkToEnd: String,
    val arrive: String,
    val getOff: String,
    val arrives: String,
    val change: String,
    val arrived: String,
    val cancelled: String,
    val missed: String,
    val ride: String,
    val stepRide: String,
    val stepWalk: String,
    val hours: String,
    val minutes: String,
    val asOf: String,
    /** "in 4 stops", or "next stop" for one. */
    val inStops: (Int) -> String,
    /** What a kind of transport is called before its line: "Tram". Null where the line says it all. */
    val mode: (Mode) -> String?,
)

/** What the picture beside the words shows: the journey's [Mode] now, or one of the moments without one. */
internal sealed interface FollowSign {
    data class Moving(
        val mode: Mode,
    ) : FollowSign

    data object Waiting : FollowSign

    data object Arrived : FollowSign
}

/**
 * A followed journey at one instant, in words: what to do now as the [title], what it leads to as
 * the [text], the one time that matters for the status bar ([chip]), and the [steps] still ahead.
 */
internal data class FollowContent(
    val title: String,
    val text: String?,
    val chip: String?,
    val steps: List<String>,
    val sign: FollowSign,
    /** Something ahead won't work as planned; the [title] says what. */
    val troubled: Boolean = false,
    /** Said small beside the rest when the times couldn't be brought up to date: "As of 08:12". */
    val note: String? = null,
)

/**
 * The notification opened out where Android has no journey bar to draw (before 16): what the title
 * leads to, then the steps still ahead, a line each.
 */
internal val FollowContent.opened: String get() = (listOfNotNull(text) + steps).joinToString("\n")

/**
 * Since when a followed journey's times stand, when that's too long ago to pass over in silence:
 * they were [fetchedAt], are asked for again every [every], and two askings in a row have gone
 * unanswered by [now] (no connection, or the server is down). Null while they're fresh.
 */
internal fun staleSince(
    fetchedAt: Instant,
    now: Instant,
    every: Duration,
): Instant? = fetchedAt.takeIf { Duration.between(it, now) >= every.multipliedBy(2).plus(STALE_SLACK) }

/** How long an answer may take before it counts as missing. */
private val STALE_SLACK: Duration = Duration.ofMinutes(1)

/**
 * [itinerary] at [now] as a notification's words: its [JourneyMoment], the same one its screen
 * shows, said plainly. [destination] names the end when the search did; the times are the reader's
 * clock (14:31, or 2:31 PM). [asOf] is since when its times stand, when they're stale ([staleSince]).
 */
internal fun followContent(
    itinerary: Itinerary,
    destination: String?,
    now: Instant,
    words: FollowWords,
    locale: Locale,
    zone: ZoneId,
    asOf: Instant? = null,
): FollowContent {
    val teller = Teller(words, locale, zone, now)
    val moment = itinerary.legs.momentAt(now)
    // Once it's over there's nothing left that could have changed.
    val note = asOf?.takeUnless { moment is JourneyMoment.Over }?.let { words.asOf.format(locale, teller.clock(it)) }
    val told = teller.tell(moment, itinerary.legs, destination).copy(note = note)
    val steps = teller.steps(itinerary.legs)
    val trouble = itinerary.troubleAt(now) ?: return told.copy(steps = steps)
    val title =
        when (trouble) {
            is JourneyTrouble.Cancelled -> {
                words.cancelled.format(locale, teller.label(trouble.ride))
            }

            is JourneyTrouble.MissedChange -> {
                words.missed.format(locale, teller.label(trouble.departing), teller.length(trouble.shortBy))
            }
        }
    return told.copy(title = title, text = told.title, steps = steps, troubled = true)
}

private class Teller(
    private val words: FollowWords,
    private val locale: Locale,
    zone: ZoneId,
    private val now: Instant,
) {
    private val time = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale).withZone(zone)

    fun clock(at: Instant): String = time.format(at)

    /** Minutes, rounded up as the journey's screen does: "1 min" until the very moment. */
    fun length(duration: Duration): String {
        val minutes = duration.plusSeconds(SECONDS_TO_ROUND_UP).toMinutes().coerceAtLeast(0)
        return if (minutes >= MINUTES_IN_HOUR) {
            words.hours.format(locale, minutes / MINUTES_IN_HOUR, minutes % MINUTES_IN_HOUR)
        } else {
            words.minutes.format(locale, minutes)
        }
    }

    /**
     * "Tram 9": the line, with what kind of transport it is where that has a name. A train that
     * isn't a suburban line goes by its full name, number and all ("Train RJ 384"), as the
     * journey's screen and the station's boards have it: "Train RJ" could be any of them.
     */
    fun label(ride: Leg.Transit): String {
        val line = if (ride.mode in NUMBERED) ride.name else ride.line ?: ride.name
        return words.mode(ride.mode)?.let { words.ride.format(locale, it, line) } ?: line
    }

    private fun platform(ride: Leg.Transit): String? = ride.from.track?.let { words.platform.format(locale, it) }

    private fun late(minutes: Long?): String? = minutes?.takeIf { it > 0 }?.let { words.late.format(locale, it) }

    private fun said(vararg pieces: String?): String = pieces.filterNotNull().joinToString(", ")

    /** "Tram 9 at 08:12, platform 2, 3 min late" */
    private fun boarding(ride: Leg.Transit): String =
        said(
            words.rideAt.format(locale, label(ride), clock(ride.start.expected)),
            platform(ride),
            late(ride.start.delayMinutes),
        )

    fun tell(
        moment: JourneyMoment,
        legs: List<Leg>,
        destination: String?,
    ): FollowContent =
        when (moment) {
            is JourneyMoment.Ahead -> {
                ahead(moment, legs, destination)
            }

            is JourneyMoment.Walking -> {
                walking(moment, legs, destination)
            }

            is JourneyMoment.Waiting -> {
                waiting(moment)
            }

            is JourneyMoment.Riding -> {
                val ride = moment.ride
                FollowContent(
                    title = words.getOff.format(locale, moment.alight.name),
                    text =
                        said(
                            label(ride),
                            words.arrives.format(locale, clock(moment.arrival.expected)),
                            words.inStops(moment.stopsLeft),
                            late(moment.arrival.delayMinutes),
                        ),
                    chip = clock(moment.arrival.expected),
                    steps = emptyList(),
                    sign = FollowSign.Moving(ride.mode),
                )
            }

            JourneyMoment.Over -> {
                FollowContent(
                    title = words.arrived,
                    text = destination ?: legs.lastOrNull { it is Leg.Transit }?.to?.name,
                    chip = null,
                    steps = emptyList(),
                    sign = FollowSign.Arrived,
                )
            }
        }

    private fun ahead(
        moment: JourneyMoment.Ahead,
        legs: List<Leg>,
        destination: String?,
    ): FollowContent {
        val ride = moment.ride
        val walk = moment.walk
        return when {
            ride == null -> {
                FollowContent(
                    title = words.leave.format(locale, clock(moment.leaveAt)),
                    text = said(walkToEnd(destination), words.arrive.format(locale, clock(legs.last().end.expected))),
                    chip = clock(moment.leaveAt),
                    steps = emptyList(),
                    sign = FollowSign.Moving(Mode.Walk),
                )
            }

            walk != null -> {
                FollowContent(
                    title = words.leave.format(locale, clock(moment.leaveAt)),
                    text =
                        said(
                            words.rideFromAt.format(locale, label(ride), ride.from.name, clock(ride.start.expected)),
                            platform(ride),
                            late(ride.start.delayMinutes),
                        ),
                    chip = clock(moment.leaveAt),
                    steps = emptyList(),
                    sign = FollowSign.Moving(Mode.Walk),
                )
            }

            else -> {
                waiting(JourneyMoment.Waiting(ride, from = null))
            }
        }
    }

    private fun walking(
        moment: JourneyMoment.Walking,
        legs: List<Leg>,
        destination: String?,
    ): FollowContent {
        val to = moment.to
        val sign = FollowSign.Moving(Mode.Walk)
        return when {
            to == null -> {
                val end = legs.last().end.expected
                FollowContent(
                    walkToEnd(destination),
                    words.arrive.format(locale, clock(end)),
                    clock(end),
                    emptyList(),
                    sign,
                )
            }

            moment.from != null -> {
                change(to, sign)
            }

            else -> {
                val title = words.walkTo.format(locale, to.from.name)
                FollowContent(title, boarding(to), clock(to.start.expected), emptyList(), sign)
            }
        }
    }

    private fun waiting(moment: JourneyMoment.Waiting): FollowContent {
        val ride = moment.ride
        if (moment.from != null) return change(ride, FollowSign.Waiting)
        return FollowContent(
            title = words.rideAt.format(locale, label(ride), clock(ride.start.expected)),
            text = said(words.from.format(locale, ride.from.name), platform(ride), late(ride.start.delayMinutes)),
            chip = clock(ride.start.expected),
            steps = emptyList(),
            sign = FollowSign.Waiting,
        )
    }

    /** Between two rides, on foot or at the stop: how long there is, and what to catch. */
    private fun change(
        to: Leg.Transit,
        sign: FollowSign,
    ): FollowContent =
        FollowContent(
            title = words.change.format(locale, to.from.name, length(Duration.between(now, to.start.expected))),
            text = boarding(to),
            chip = clock(to.start.expected),
            steps = emptyList(),
            sign = sign,
        )

    private fun walkToEnd(destination: String?): String =
        destination?.let { words.walkTo.format(locale, it) } ?: words.walkToEnd

    /** What's still ahead, a line each: rides with where they're left, and walks worth the name. */
    fun steps(legs: List<Leg>): List<String> =
        legs.filter { now < it.end.expected }.mapNotNull { leg ->
            when (leg) {
                is Leg.Transit -> {
                    words.stepRide.format(
                        locale,
                        clock(leg.start.expected),
                        label(leg),
                        leg.to.name,
                        clock(leg.end.expected),
                    )
                }

                is Leg.Walk -> {
                    if (leg.duration < SHORTEST_WALK) {
                        null
                    } else {
                        words.stepWalk.format(locale, clock(leg.start.expected), length(leg.duration))
                    }
                }
            }
        }

    private companion object {
        const val MINUTES_IN_HOUR = 60
        const val SECONDS_TO_ROUND_UP = 59L

        /** The kinds of train told apart by their number, not by a line. */
        val NUMBERED = setOf(Mode.RegionalRail, Mode.LongDistanceRail, Mode.HighSpeedRail, Mode.NightRail)

        /** A walk shorter than this is a few steps across a platform: not worth a line. */
        val SHORTEST_WALK: Duration = Duration.ofMinutes(1)
    }
}
