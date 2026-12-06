package cz.obehy.core.network.obehy

import cz.obehy.core.model.PastDelay
import cz.obehy.core.model.PastRun
import cz.obehy.core.model.PastStop
import cz.obehy.core.model.PastSummary
import cz.obehy.core.model.Punctuality
import cz.obehy.core.model.TripHistory
import java.time.LocalDate

// A trip's history → domain types. The API measures and bands the delays; here they're only carried over.

/**
 * This history over the stretch the API answered for: its days with anything to tell (a delay, or
 * a cancellation), and the stops of the stretch alone.
 */
fun ObehyTripHistory.toDomain(): TripHistory {
    val ids = stops.map { it.locationId }
    val first = segment?.let { ids.indexOf(it.startLocationId) }?.takeIf { it >= 0 } ?: 0
    val last =
        segment
            ?.let { found -> (first + 1..ids.lastIndex).firstOrNull { ids[it] == found.endLocationId } }
            ?: ids.lastIndex
    return TripHistory(
        since = LocalDate.parse(since),
        until = LocalDate.parse(until),
        arriving =
            segment?.takeIf { it.runs > 0 }?.let {
                PastSummary(
                    runs = it.runs,
                    onTimeShare = it.onTimeShare,
                    typical = shown(it.medianDelayMin),
                    mostlyWithinMinutes = it.p90DelayS?.shownMinutes(),
                )
            },
        cancelled = cancelled,
        runs = days.mapNotNull { it.toRun() },
        stops = if (stops.isEmpty()) emptyList() else stops.subList(first, last + 1).map { it.toStop() },
    )
}

/** The day's run, if it says anything: cancelled, or late by a known amount somewhere on the stretch. */
private fun ObehyHistoryDay.toRun(): PastRun? {
    val run = segment
    val measured = run != null && listOf(run.start, run.end, run.worst).any { it.delayMin != null }
    if (!cancelled && !measured) return null
    return PastRun(
        date = LocalDate.parse(serviceDate),
        cancelled = cancelled,
        start = run?.start.toDelay(),
        end = run?.end.toDelay(),
        worst = run?.worst.toDelay(),
        vehicles = workedBy.filter { it.physical }.distinctBy { it.vehicleId }.map { it.displayName },
    )
}

private fun ObehyHistoryDelay?.toDelay(): PastDelay =
    if (this == null || delayMin == null) PastDelay.Unknown else PastDelay(delayMin, band(punctuality), estimated)

private fun ObehyHistoryStop.toStop() =
    PastStop(
        name = name,
        runs = runs,
        onTimeShare = onTimeShare,
        typical = shown(medianDelayS?.shownMinutes()),
        mostlyWithinMinutes = p90DelayS?.shownMinutes(),
        worstMinutes = maxDelayS?.shownMinutes(),
    )

/** The API's band by its name; none for `unknown`. */
private fun band(punctuality: String): Punctuality? =
    when (punctuality) {
        "early" -> Punctuality.Early
        "on_time" -> Punctuality.OnTime
        "late" -> Punctuality.Late
        "very_late" -> Punctuality.VeryLate
        else -> null
    }

/**
 * A delay over the days, which the API gives in minutes without its band (or, per stop, in seconds
 * alone): banded as a MOTIS time is.
 */
private fun shown(minutes: Int?): PastDelay =
    if (minutes == null) PastDelay.Unknown else PastDelay(minutes, Punctuality.of(minutes.toLong()))

/** Seconds late as shown minutes: against a whole-minute schedule, their floor (`api/punctuality.py`). */
private fun Int.shownMinutes(): Int = Math.floorDiv(this, SECONDS_PER_MINUTE)

private const val SECONDS_PER_MINUTE = 60
