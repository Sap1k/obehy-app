package cz.obehy.core.model

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/**
 * How late something was, as the Oběhy API measured it: in shown minutes and its band. Without
 * [minutes] nobody saw it. [estimated] when it was inferred rather than seen.
 */
data class PastDelay(
    val minutes: Int?,
    val punctuality: Punctuality?,
    val estimated: Boolean = false,
) {
    companion object {
        val Unknown = PastDelay(null, null)
    }
}

/** One day's run over the stretch asked about: leaving its first stop, arriving at its last, and the latest it was between. */
data class PastRun(
    val date: LocalDate,
    val cancelled: Boolean,
    val start: PastDelay,
    val end: PastDelay,
    val worst: PastDelay,
    /** The physical vehicles that worked it, by their numbers, when a source named them. */
    val vehicles: List<String> = emptyList(),
)

/** How late a trip usually was at one stop over the recorded days: leaving it, at the last one arriving. */
data class PastStop(
    val name: String,
    val runs: Int,
    /** The share of runs in the on-time band, 0 to 1. */
    val onTimeShare: Double?,
    /** The run in the middle: half were no later. */
    val typical: PastDelay,
    /** Nine runs in ten were no later than this, in shown minutes. */
    val mostlyWithinMinutes: Int?,
    val worstMinutes: Int?,
)

/** How a stretch usually ended over the recorded days. */
data class PastSummary(
    val runs: Int,
    val onTimeShare: Double?,
    val typical: PastDelay,
    val mostlyWithinMinutes: Int?,
)

/**
 * A trip as it ran on the days before, over one stretch of it: the one a journey rides, or all of
 * it. Days nothing is known of are left out, so [runs] is only what there is to tell.
 */
data class TripHistory(
    val since: LocalDate,
    val until: LocalDate,
    /** How arriving at the stretch's end went. */
    val arriving: PastSummary?,
    /** Days it was cancelled. */
    val cancelled: Int,
    /** Latest first. */
    val runs: List<PastRun>,
    /** The stretch's stops in order, its two ends included. */
    val stops: List<PastStop>,
) {
    /** Where the stretch starts: how leaving it went. */
    val leaving: PastStop? get() = stops.firstOrNull()

    val fromName: String? get() = stops.firstOrNull()?.name

    val toName: String? get() = stops.lastOrNull()?.name

    /** Nothing was recorded: there is no history to show. */
    val isEmpty: Boolean get() = runs.isEmpty()
}

/** A day of a history's calendar: the [run] it had, if any. */
data class HistoryDay(
    val date: LocalDate,
    val run: PastRun?,
)

/** The days a history covers as weeks from Monday to Sunday, oldest first; null for a day outside of it. */
fun TripHistory.weeks(): List<List<HistoryDay?>> {
    val byDate = runs.associateBy { it.date }
    val first = maxOf(minOf(since, runs.lastOrNull()?.date ?: since), until.minusDays(MOST_DAYS - 1))
    val monday = first.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    val sunday = until.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY))
    return generateSequence(monday) { it.plusDays(1) }
        .takeWhile { it <= sunday }
        .map { date -> HistoryDay(date, byDate[date]).takeIf { date in first..until } }
        .chunked(DayOfWeek.entries.size)
        .toList()
}

/** As far back as a calendar of days goes. */
private const val MOST_DAYS = 42L

/** A trip's history as a screen has it: asked for only once someone looks. */
sealed interface HistoryLoad {
    data object NotAsked : HistoryLoad

    data object Loading : HistoryLoad

    data object Failed : HistoryLoad

    /** [history] is null where Oběhy keeps none for the trip. */
    data class Loaded(
        val history: TripHistory?,
    ) : HistoryLoad
}
