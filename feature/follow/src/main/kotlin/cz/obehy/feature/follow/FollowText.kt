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
    /** "in 4 min" */
    val within: String,
    val platform: String,
    val late: String,
    val walkTo: String,
    val walkToEnd: String,
    val arrive: String,
    val getOff: String,
    val arrived: String,
    val cancelled: String,
    val missed: String,
    val missedBy: String,
    val tight: String,
    val ride: String,
    val then: String,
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
 * A followed journey at one instant, in words: where to get off, what to catch or where to walk as the
 * [title], which a Now Bar shows with nothing but the [chip] under it, so it never has that time in it;
 * more about it as the [text], the one time that matters for the status bar ([chip]), the ride whose line shows as a
 * badge beside them ([ride]), and what comes [next] when it's opened out.
 */
internal data class FollowContent(
    val title: String,
    val text: String?,
    val chip: String?,
    val ride: Leg.Transit? = null,
    val sign: FollowSign,
    val next: String? = null,
    /** Said small above the words: how far, how late. */
    val about: String? = null,
    /** Something ahead won't work as planned; the [title] says what. */
    val troubled: Boolean = false,
    /** Said small beside the rest when the times couldn't be brought up to date: "As of 08:12". */
    val note: String? = null,
)

/** The notification opened out: what the title leads to, then what comes after that. */
internal val FollowContent.opened: String get() = listOfNotNull(text, next).joinToString("\n")

/** What a ride's badge says under its icon: its line, or of a long one ("R 9 Vysočina") how it starts. */
internal val Leg.Transit.badge: String?
    get() = listOf(shownLine, shownLine.substringBefore(' ')).firstOrNull { it.length <= LONGEST_BADGE }

/** As many letters as a notification's badge has room for. */
private const val LONGEST_BADGE = 6

/**
 * What a ride is called. A train that isn't a suburban line goes by its full name, number and all
 * ("RJ 384"), as the journey's screen and the station's boards have it: "RJ" could be any of them.
 */
private val Leg.Transit.shownLine: String get() = if (mode in NUMBERED) name else line ?: name

/** The kinds of train told apart by their number, not by a line. */
private val NUMBERED = setOf(Mode.RegionalRail, Mode.LongDistanceRail, Mode.HighSpeedRail, Mode.NightRail)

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
    val trouble =
        itinerary.troubleAt(now) ?: return told.copy(next = told.next ?: teller.next(itinerary.legs, told.ride))
    return when (trouble) {
        is JourneyTrouble.Cancelled -> {
            told.copy(
                title = words.cancelled.format(locale, teller.label(trouble.ride)),
                text = listOfNotNull(told.title, told.text).joinToString(", "),
                troubled = true,
            )
        }

        is JourneyTrouble.MissedChange -> {
            if (trouble.tight) {
                return told.copy(
                    about = listOfNotNull(told.about?.ifEmpty { null }, words.tight).joinToString(", "),
                    next = told.next ?: teller.next(itinerary.legs, told.ride),
                )
            }
            val by = words.missedBy.format(locale, teller.label(trouble.departing), teller.length(trouble.shortBy))
            told.copy(
                title = words.missed,
                text = by,
                next = listOfNotNull(told.title, told.text).joinToString(", "),
                troubled = true,
            )
        }
    }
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

    /** "Tram 9": the line, with what kind of transport it is where that has a name. */
    fun label(ride: Leg.Transit): String =
        words.mode(ride.mode)?.let { words.ride.format(locale, it, ride.shownLine) } ?: ride.shownLine

    private fun platform(ride: Leg.Transit): String? = ride.from.track?.let { words.platform.format(locale, it) }

    private fun late(minutes: Long?): String? = minutes?.takeIf { it > 0 }?.let { words.late.format(locale, it) }

    private fun said(vararg pieces: String?): String = pieces.filterNotNull().joinToString(", ")

    /** "Tram 9 at 08:12" */
    private fun boarding(ride: Leg.Transit): String =
        words.rideAt.format(locale, label(ride), clock(ride.start.expected))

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
                catch(moment.ride, FollowSign.Waiting)
            }

            is JourneyMoment.Riding -> {
                val ride = moment.ride
                FollowContent(
                    title = moment.alight.name,
                    text = words.getOff.format(locale, clock(moment.arrival.expected)),
                    about = said(words.inStops(moment.stopsLeft), late(moment.arrival.delayMinutes)),
                    chip = clock(moment.arrival.expected),
                    sign = FollowSign.Moving(ride.mode),
                    ride = ride,
                )
            }

            JourneyMoment.Over -> {
                FollowContent(
                    title = words.arrived,
                    text = destination ?: legs.lastOrNull { it is Leg.Transit }?.to?.name,
                    chip = null,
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
                    title = walkToEnd(destination),
                    text = words.leave.format(locale, clock(moment.leaveAt)),
                    about = words.arrive.format(locale, clock(legs.last().end.expected)),
                    chip = clock(moment.leaveAt),
                    sign = FollowSign.Moving(Mode.Walk),
                )
            }

            walk != null -> {
                FollowContent(
                    title = words.walkTo.format(locale, ride.from.name),
                    text = words.leave.format(locale, clock(moment.leaveAt)),
                    next = said(boarding(ride), platform(ride)),
                    about = late(ride.start.delayMinutes),
                    chip = clock(moment.leaveAt),
                    sign = FollowSign.Moving(Mode.Walk),
                    ride = ride,
                )
            }

            else -> {
                catch(ride, FollowSign.Waiting)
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
                    title = walkToEnd(destination),
                    text = words.arrive.format(locale, clock(end)),
                    chip = clock(end),
                    sign = sign,
                )
            }

            else -> {
                catch(to, sign, moment.walk)
            }
        }
    }

    /** A ride to catch, from the stop or changing onto it: how long there is, and where it goes from. */
    private fun catch(
        ride: Leg.Transit,
        sign: FollowSign,
        walk: Leg.Walk? = null,
    ): FollowContent {
        val stop = ride.from.name
        val where = if (walk != null && walk.from.name != stop) words.walkTo.format(locale, stop) else stop
        val left = Duration.between(now, ride.start.expected)
        return FollowContent(
            title = label(ride),
            text = said(where, platform(ride)),
            about =
                said(
                    if (left < SOON) {
                        words.within.format(locale, length(left))
                    } else {
                        clock(ride.start.expected)
                    },
                    late(ride.start.delayMinutes),
                ),
            chip = clock(ride.start.expected),
            ride = ride,
            sign = sign,
        )
    }

    private fun walkToEnd(destination: String?): String =
        destination?.let { words.walkTo.format(locale, it) } ?: words.walkToEnd

    /** The ride to change onto after the one being told about ([told]), if there is one. */
    fun next(
        legs: List<Leg>,
        told: Leg.Transit?,
    ): String? {
        told ?: return null
        val ride =
            legs
                .drop(legs.indexOf(told) + 1)
                .firstOrNull { it is Leg.Transit && !it.staySeated } as? Leg.Transit ?: return null
        return words.then.format(locale, boarding(ride))
    }

    private companion object {
        const val MINUTES_IN_HOUR = 60
        const val SECONDS_TO_ROUND_UP = 59L

        /** A ride leaving within this is told by how long that is, not by the clock. */
        val SOON: Duration = Duration.ofHours(1)
    }
}
