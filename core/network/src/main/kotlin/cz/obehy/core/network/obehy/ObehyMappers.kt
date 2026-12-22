package cz.obehy.core.network.obehy

import cz.obehy.core.model.CabEnds
import cz.obehy.core.model.CallFlag
import cz.obehy.core.model.CoachFeature
import cz.obehy.core.model.Composition
import cz.obehy.core.model.CompositionCall
import cz.obehy.core.model.CompositionSegment
import cz.obehy.core.model.CompositionStatus
import cz.obehy.core.model.CompositionStretch
import cz.obehy.core.model.CompositionUnit
import cz.obehy.core.model.LatLon
import cz.obehy.core.model.MarkedNote
import cz.obehy.core.model.SegmentVehicle
import cz.obehy.core.model.TripAlert
import cz.obehy.core.model.TripConnection
import cz.obehy.core.model.TripInfo
import cz.obehy.core.model.TripNotes
import cz.obehy.core.model.TripStop
import cz.obehy.core.model.TripVehicleInfo
import cz.obehy.core.model.UnitKind
import cz.obehy.core.model.VehiclePosition
import cz.obehy.core.model.signIcon
import java.time.OffsetDateTime

// Oběhy answers → domain types. Nothing Oběhy-shaped leaves this file's callers.

/**
 * [stops] with what only Oběhy knows about each: its place in Oběhy's timetable, for the train's
 * composition, the request stops MOTIS can't say and the station boards' platforms. [sequences] are
 * the Oběhy API's answer of which call each stop is (by stop key, `TripMatch.stopSequences`); a stop
 * without one stays as it is.
 */
fun ObehyTrip.addedTo(
    stops: List<TripStop>,
    sequences: List<Int?>,
): List<TripStop> {
    val bySequence = calls.associateBy { it.sequence }
    val placed =
        stops.mapIndexed { n, stop ->
            val call = sequences.getOrNull(n)?.let(bySequence::get) ?: return@mapIndexed stop
            val request = if ("request_stop" in call.flags) setOf(CallFlag.RequestStop) else emptySet()
            stop.copy(sequence = call.sequence, flags = stop.flags + request)
        }
    return placed.withPlatforms(calls.mapNotNull { it.boardPlatform() })
}

private fun TripCall.boardPlatform() = livePlatform?.let { ObehyLivePlatform(sequence, platform, it, liveSector) }

/**
 * These stops, already placed in the trip ([addedTo]), with the platforms station boards show now:
 * MOTIS has no sectors, and can't say a platform its feed has no stop for.
 */
fun List<TripStop>.withPlatforms(platforms: List<ObehyLivePlatform>): List<TripStop> {
    val bySequence = platforms.associateBy { it.sequence }
    return map { stop ->
        val shown = stop.sequence?.let(bySequence::get) ?: return@map stop
        val planned = stop.call.scheduledTrack ?: shown.platform
        stop.copy(
            call = stop.call.copy(track = shown.livePlatform, scheduledTrack = planned, sector = shown.liveSector),
        )
    }
}

/** This trip's details in [language], for a journey riding from the call [board] to [alight] (sequences). */
fun ObehyTrip.toTripInfo(
    language: String,
    board: Int? = null,
    alight: Int? = null,
): TripInfo =
    TripInfo(
        tripId = tripId,
        serviceDate = serviceDate,
        cancelled = realtime.cancelled,
        vehicles = vehicles.toVehicleInfos(),
        notes =
            TripNotes(
                operates = notes.operates.map { it.toMarkedNote() },
                marked = notes.marked.map { it.toMarkedNote() },
                long = notes.long,
            ),
        connections = connections.map { connection -> connection.toConnection(call(connection.atSequence)?.name) },
        alerts = alerts.toAlerts(tripId, language),
        hasComposition = composition,
        boardingLocationId = call(board)?.locationId,
        boardingSequence = board,
        alightingLocationId = call(alight)?.locationId,
        positions = vehicles.toPositions(),
    )

/** These details as they are now ([live]), in [language]. */
fun TripInfo.updated(
    live: ObehyTripLive,
    language: String,
): TripInfo =
    copy(
        cancelled = live.realtime.cancelled,
        vehicles = live.vehicles.toVehicleInfos(),
        alerts = live.alerts.toAlerts(tripId, language),
        positions = live.vehicles.toPositions(),
    )

private val TripRealtime?.cancelled get() = this?.lifecycle == "cancelled"

private fun List<TripVehicle>.toVehicleInfos() = filter { it.physical }.map { it.traits.toVehicleInfo() }

private fun List<Alert>.toAlerts(
    tripId: String,
    language: String,
) = filter { it.concerns(tripId) }.map { it.toAlert(language) }

private fun List<TripVehicle>.toPositions() =
    mapNotNull { vehicle ->
        val lat = vehicle.latitude
        val lon = vehicle.longitude
        if (lat != null && lon != null) {
            val seenAt = OffsetDateTime.parse(vehicle.positionAt ?: vehicle.lastSeen).toInstant()
            VehiclePosition(LatLon(lat, lon), vehicle.bearing, seenAt = seenAt)
        } else {
            null
        }
    }

private fun ObehyTrip.call(sequence: Int?) = sequence?.let { asked -> calls.firstOrNull { it.sequence == asked } }

private fun VehicleTraits.toVehicleInfo() =
    TripVehicleInfo(
        model = listOfNotNull(manufacturer, model).joinToString(" ").ifEmpty { null },
        operator = operator,
        fleetNumber = fleetNumber,
        licencePlate = licencePlate,
        lowFloor = lowFloor,
        airConditioning = airConditioning,
    )

private fun ObehyMarkedNote.toMarkedNote() =
    MarkedNote(text, if (icon == CALENDAR) "${CALENDAR}_${key.substringAfter(':')}" else signIcon(key, icon))

/** A calendar designation's icon (`jdf:X`, `jdf:1` … `jdf:7`, `jdf:+`): its day code is added to it. */
private const val CALENDAR = "calendar"

private fun Label.of(language: String) = if (language == "cs") cs else en

private fun Connection.toConnection(stopName: String?) =
    TripConnection(
        waitsForIt = direction == "waits_for",
        stopName = stopName,
        waitMinutes = waitMinutes,
        line = line,
        destination = destination,
        note = note,
    )

/**
 * Whether an alert is this trip's business. A line's alerts are, except its cancellations: those
 * name one departure of the line ("the 12:34 won't run"), some other trip's, and mean nothing here.
 */
internal fun Alert.concerns(tripId: String): Boolean =
    effect != NO_SERVICE || informs.any { it.kind == "trip" && it.id == tripId } || informs.none { it.kind == "route" }

internal fun Alert.toAlert(language: String) =
    TripAlert(
        title = header.of(language).orEmpty(),
        text = description.of(language),
        severe = severity.equals("severe", ignoreCase = true),
    )

/** The text in [language], else in Czech, else whatever there is. */
private fun Map<String, String>.of(language: String): String? = this[language] ?: this["cs"] ?: values.firstOrNull()

/** This composition, with its wording in [language]. */
fun ObehyComposition.toDomain(language: String): Composition =
    Composition(
        status =
            when (status) {
                "fresh" -> CompositionStatus.Fresh
                "stale" -> CompositionStatus.Stale
                "pending" -> CompositionStatus.Pending
                else -> CompositionStatus.NotAvailable
            },
        retryAfterSeconds = retryAfterS,
        units = units.map { it.toUnit(language) },
        segments =
            segments.map { segment ->
                CompositionSegment(
                    segment.fromCall.toCall(),
                    segment.toCall.toCall(),
                    segment.vehicles.map { SegmentVehicle(it.unit, CabEnds(it.cab.front, it.cab.rear), it.partial) },
                )
            },
        stretches = stretches.map { CompositionStretch(it.fromCall.toCall(), it.toCall.toCall(), it.segments) },
        hereSegment = hereSegment,
        hereStretch = hereStretch,
        sources = units.map { it.label?.of(language) ?: it.source }.distinct(),
    )

private fun ObehyCompositionCall.toCall() = CompositionCall(sequence, name)

private fun ObehyCompositionUnit.toUnit(language: String) =
    CompositionUnit(
        kind =
            when (kind) {
                "locomotive" -> UnitKind.Locomotive
                "unit" -> UnitKind.MultipleUnit
                else -> UnitKind.Coach
            },
        vehicleType = vehicleType,
        coachNumber = coachNumber,
        classes = classes,
        features = features.map { it.toCoachFeature(language) },
        destination = destination,
        fromCall = fromCall.toCall(),
        toCall = toCall.toCall(),
        description = details["label"],
        notes = details["notes"],
        leavesAt = details["direct_coach_leaves_at"],
        continuesAs = details["direct_coach_train"],
    )

private fun ObehyUnitFeature.toCoachFeature(language: String) =
    CoachFeature(
        id = feature,
        text = label?.of(language) ?: text ?: feature.replace(RAW_CODE, ""),
        icon = icon,
    )

private val RAW_CODE = Regex("^raw:[^:]+:")
private const val NO_SERVICE = "NO_SERVICE"
