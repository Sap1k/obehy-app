package cz.obehy.feature.planner

import android.content.res.Resources
import cz.obehy.core.model.Itinerary
import cz.obehy.core.model.Leg
import cz.obehy.core.model.Mode
import cz.obehy.core.ui.label
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import cz.obehy.core.ui.R as UiR

/** The words a shared journey is written with, in one language; the patterns are `String.format`'s. */
internal data class ShareWords(
    val journey: String,
    val summary: String,
    /** A line under its kind of transport: "Tram 9". */
    val line: String,
    val platform: String,
    val towards: String,
    val stop: String,
    /** What a kind of transport is called before its line. Null where the line says it all. */
    val mode: (Mode) -> String?,
    val late: String,
    val cancelled: String,
    val change: String,
    val walk: String,
    val stay: String,
    val hours: String,
    val minutes: String,
    val datePattern: String,
)

internal fun shareWords(resources: Resources) =
    ShareWords(
        journey = resources.getString(R.string.share_text_journey),
        summary = resources.getString(R.string.share_text_summary),
        line = resources.getString(R.string.share_text_line),
        platform = resources.getString(R.string.share_text_platform),
        towards = resources.getString(R.string.share_text_towards),
        stop = resources.getString(R.string.share_text_stop),
        mode = { mode ->
            mode.takeUnless { it.label == UiR.string.mode_other }?.let { resources.getString(it.label) }
        },
        late = resources.getString(R.string.share_text_late),
        cancelled = resources.getString(R.string.share_text_cancelled),
        change = resources.getString(R.string.share_text_change),
        walk = resources.getString(R.string.share_text_walk),
        stay = resources.getString(R.string.share_text_stay),
        hours = resources.getString(R.string.duration_hours),
        minutes = resources.getString(R.string.duration_minutes),
        datePattern = resources.getString(R.string.date_pattern),
    )

/** How a shared journey tells its times: the reader's clock (14:31, or 2:31 PM) and calendar. */
internal class ShareClock(
    private val words: ShareWords,
    private val locale: Locale,
    zone: ZoneId,
) {
    private val time = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale).withZone(zone)
    private val day = DateTimeFormatter.ofPattern(words.datePattern, locale).withZone(zone)

    fun time(at: Instant): String = time.format(at)

    fun day(at: Instant): String = day.format(at)

    fun length(duration: Duration): String {
        val minutes = duration.toMinutes().coerceAtLeast(0)
        return if (minutes >= MINUTES_IN_HOUR) {
            words.hours.format(locale, minutes / MINUTES_IN_HOUR, minutes % MINUTES_IN_HOUR)
        } else {
            words.minutes.format(locale, minutes)
        }
    }

    private companion object {
        const val MINUTES_IN_HOUR = 60
    }
}

/**
 * [itinerary], searched [from] → [to], as a message to a friend: where and when, then each ride and
 * what comes between them, set apart. The times are the ones expected now; a ride running
 * late says so, with its timetable times.
 */
internal fun journeyShareText(
    itinerary: Itinerary,
    from: String,
    to: String,
    words: ShareWords,
    locale: Locale,
    zone: ZoneId,
): String {
    val clock = ShareClock(words, locale, zone)
    val head =
        listOf(
            words.journey.format(locale, from, to),
            words.summary.format(
                locale,
                clock.day(itinerary.start.expected),
                clock.time(itinerary.start.expected),
                clock.time(itinerary.end.expected),
                clock.length(itinerary.duration),
            ),
        )
    val legs = itinerary.legs
    val parts =
        legs.flatMapIndexed { index, leg ->
            when (leg) {
                is Leg.Transit -> {
                    val before = legs.subList(0, index).lastOrNull { it is Leg.Transit }
                    val change =
                        if (before == null || leg.staySeated) {
                            null
                        } else {
                            val wait = Duration.between(before.end.expected, leg.start.expected)
                            listOf(words.change.format(locale, clock.length(wait)))
                        }
                    listOfNotNull(change, rideLines(leg, words, locale, clock))
                }

                is Leg.Walk -> {
                    val target = if (index == legs.lastIndex) to else leg.to.name
                    val between = index in 1 until legs.lastIndex
                    // Between two rides at one stop, the change already says it.
                    if ((between && leg.from.name == leg.to.name) || leg.duration < SHORTEST_WALK) {
                        emptyList()
                    } else {
                        listOf(listOf(words.walk.format(locale, clock.length(leg.duration), target)))
                    }
                }
            }
        }
    return (listOf(head) + parts).joinToString("\n\n") { it.joinToString("\n") }
}

/** One ride: what it is and where it goes, then where and when it is boarded and left, and how late it runs. */
private fun rideLines(
    ride: Leg.Transit,
    words: ShareWords,
    locale: Locale,
    clock: ShareClock,
): List<String> =
    buildList {
        if (ride.staySeated) add(words.stay)
        val line = words.mode(ride.mode)?.let { words.line.format(locale, it, ride.name) } ?: ride.name
        add(ride.headsign?.let { words.towards.format(locale, line, it) } ?: line)
        val boarding = ride.from.track?.let { words.platform.format(locale, ride.from.name, it) } ?: ride.from.name
        add(words.stop.format(locale, clock.time(ride.start.expected), boarding))
        add(words.stop.format(locale, clock.time(ride.end.expected), ride.to.name))
        val late = maxOf(ride.start.delayMinutes ?: 0, ride.end.delayMinutes ?: 0)
        when {
            ride.cancelled -> {
                add(words.cancelled)
            }

            late > 0 -> {
                add(
                    words.late.format(
                        locale,
                        late,
                        clock.time(ride.start.scheduled),
                        clock.time(ride.end.scheduled),
                    ),
                )
            }
        }
    }
