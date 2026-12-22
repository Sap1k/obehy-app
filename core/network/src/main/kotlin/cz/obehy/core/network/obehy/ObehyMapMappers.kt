package cz.obehy.core.network.obehy

import cz.obehy.core.model.BoardSide
import cz.obehy.core.model.BoardSource
import cz.obehy.core.model.BoardStop
import cz.obehy.core.model.CallFlag
import cz.obehy.core.model.HitKind
import cz.obehy.core.model.LatLon
import cz.obehy.core.model.Leg
import cz.obehy.core.model.LegEnrichment
import cz.obehy.core.model.LiveStop
import cz.obehy.core.model.LiveVehicle
import cz.obehy.core.model.Mode
import cz.obehy.core.model.RunLine
import cz.obehy.core.model.StopBoard
import cz.obehy.core.model.StopCall
import cz.obehy.core.model.StopDeparture
import cz.obehy.core.model.TimePoint
import cz.obehy.core.model.TripDetail
import cz.obehy.core.model.TripRef
import cz.obehy.core.model.TripStop
import cz.obehy.core.model.VehicleHit
import cz.obehy.core.model.VehiclePosition
import java.text.Normalizer
import java.time.Instant
import java.time.OffsetDateTime

// Oběhy's vehicles, stops, boards and whole trips → what a live map shows. Delay bands are the
// API's own: nothing here judges lateness.

/** An Oběhy mode (`rail`, `metro`, `tram`, `trolleybus`, `bus`, `water`, `cable`, `funicular`). Oběhy doesn't split rail. */
fun obehyMode(name: String?): Mode =
    when (name) {
        "rail" -> Mode.RegionalRail
        "metro" -> Mode.Subway
        "tram" -> Mode.Tram
        "trolleybus", "bus" -> Mode.Bus
        "water" -> Mode.Ferry
        "cable" -> Mode.AerialLift
        "funicular" -> Mode.Funicular
        else -> Mode.Other
    }

/** This vehicle on a map; null without a position. */
fun ObehyVehicle.toLiveVehicle(): LiveVehicle? {
    val lat = latitude ?: return null
    val lon = longitude ?: return null
    return LiveVehicle(
        id = vehicleId,
        at = VehiclePosition(LatLon(lat, lon), bearing, seenAt = instant(positionAt ?: lastSeen)),
        mode = obehyMode(line?.mode),
        line = line?.shortName ?: tripShortName,
        color = line?.color,
        textColor = line?.textColor,
        headsign = headsign,
        delayMinutes = delayMin?.toLong()?.takeIf { punctuality != UNKNOWN },
        late = lateBand(punctuality),
        trip = trip(tripId, serviceDate),
        tripShortName = tripShortName,
    )
}

/** When the position was fixed (the report's time when there is none). */
fun ObehyVehicle.fixedAt(): Instant = instant(positionAt ?: lastSeen)

/** A search's answer for [query], in the API's order, each said what it matched. */
fun ObehyVehicles.toHits(query: String): List<VehicleHit> {
    val asked = query.folded()
    return vehicles.mapNotNull { found ->
        val vehicle = found.toLiveVehicle() ?: return@mapNotNull null
        val numbers = listOfNotNull(found.traits?.fleetNumber, found.traits?.licencePlate)
        val kind =
            when {
                found.tripShortName?.folded()?.let {
                    it == asked ||
                        it.endsWith(
                            " $asked",
                        )
                } == true -> HitKind.TrainNumber

                found.line?.shortName?.folded() == asked -> HitKind.Line

                numbers.any { it.folded() == asked } -> HitKind.VehicleNumber

                found.line
                    ?.shortName
                    ?.folded()
                    ?.startsWith(asked) == true -> HitKind.Line

                else -> HitKind.Other
            }
        VehicleHit(
            vehicle,
            found.distanceM,
            kind,
            number = numbers.firstOrNull { it.folded() == asked } ?: found.traits?.fleetNumber,
        )
    }
}

/** Without case or diacritics, as the API compares. */
private fun String.folded(): String =
    Normalizer
        .normalize(lowercase().trim(), Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "")

/** These stops on a map; those without coordinates are left out. */
fun ObehyStops.toLiveStops(): List<LiveStop> =
    stops.mapNotNull { stop ->
        val lat = stop.latitude ?: return@mapNotNull null
        val lon = stop.longitude ?: return@mapNotNull null
        LiveStop(stop.locationId, stop.name, LatLon(lat, lon), stop.modes.mapTo(mutableSetOf(), ::obehyMode))
    }

/**
 * These stop places as stops to look a board up for. A station and the stop in front of it are one
 * board, so they are one row here: the first of them, with every mode of the group.
 */
fun ObehyStops.toBoardStops(): List<BoardStop> {
    val seen = mutableSetOf<String>()
    return stops.mapNotNull { stop ->
        val lat = stop.latitude ?: return@mapNotNull null
        val lon = stop.longitude ?: return@mapNotNull null
        val members = stop.group?.map { it.locationId }.orEmpty()
        if (stop.locationId in seen) return@mapNotNull null
        seen += members
        seen += stop.locationId
        BoardStop(
            source = BoardSource.Obehy,
            id = stop.locationId,
            name = stop.name,
            area = stop.municipality?.takeIf { !stop.name.startsWith(it) },
            lat = lat,
            lon = lon,
            modes = stop.allModes().mapTo(mutableSetOf(), ::obehyMode),
        )
    }
}

/** The modes of this stop place and of the rest of its group, as the API names them. */
fun ObehyStop.allModes(): Set<String> = (modes + group.orEmpty().flatMap { it.modes }).toSet()

/** This board for a stop sheet, its notices in [language]. */
fun ObehyBoard.toBoard(language: String): StopBoard {
    val lat = stop.latitude
    val lon = stop.longitude
    return StopBoard(
        stop =
            LiveStop(
                stop.locationId,
                stop.name,
                if (lat != null && lon != null) LatLon(lat, lon) else LatLon(0.0, 0.0),
                stop.allModes().mapTo(mutableSetOf(), ::obehyMode),
            ),
        departures =
            rows.map { row ->
                val scheduled = instant(row.scheduled)
                val live = row.punctuality != UNKNOWN && row.punctuality != CANCELLED
                StopDeparture(
                    trip = TripRef.Obehy(row.tripId, row.serviceDate),
                    mode = obehyMode(row.line.mode),
                    line = row.line.shortName ?: row.tripShortName,
                    color = row.line.color,
                    textColor = row.line.textColor,
                    headsign = row.headsign,
                    origin = row.origin,
                    via = row.via,
                    time = TimePoint(scheduled, row.estimated?.let(::instant) ?: scheduled, realtime = live),
                    late = lateBand(row.punctuality),
                    cancelled = row.punctuality == CANCELLED || row.status == CANCELLED,
                    platform = row.livePlatform ?: row.platform,
                    scheduledPlatform = row.platform,
                    sector = row.liveSector,
                    // A train's number; other trips' are only the timetable's internal ones.
                    number = row.tripShortName?.takeIf { row.line.mode == "rail" && it != row.line.shortName },
                    stepFree = row.stepFree == STEP_FREE,
                    key = "${row.tripId}/${row.serviceDate}/${row.locationId.orEmpty()}/${row.sequence ?: ""}",
                )
            },
        at = instant(generatedAt),
        side =
            when (this) {
                is ObehyDepartures -> BoardSide.Departures
                is ObehyArrivals -> BoardSide.Arrivals
            },
        next = next,
        notices = alerts.filter { it.alertId in stopAlerts }.map { it.toAlert(language) },
        until = until?.let(::instant),
    )
}

/**
 * This trip as a whole, from Oběhy alone (a vehicle or a board row opened on the map): the run's
 * calls when asked for (`include=run`), its path from the shape or else straight between its
 * calls, and what's live. [language] picks the wording of notes and alerts.
 */
fun ObehyTrip.toTripDetail(language: String): TripDetail {
    // The whole run, the parts before the trip quiet: it's ridden from its own first stop on.
    val runCalls = run?.calls?.takeIf { it.isNotEmpty() } ?: calls.map { ObehyRunCall(tripId, null, it) }
    val own = run?.start?.takeIf { run.calls.isNotEmpty() }?.coerceIn(runCalls.indices) ?: 0
    val stops =
        runCalls.map { (_, continuesAs, call) ->
            TripStop(
                call.toStopCall(),
                sequence = call.sequence,
                flags =
                    buildSet {
                        if ("request_stop" in call.flags) add(CallFlag.RequestStop)
                        if ("exit_only" in call.flags) add(CallFlag.ExitOnly)
                        if ("boarding_only" in call.flags) add(CallFlag.BoardingOnly)
                    },
                passed = call.passed,
                continuesAs =
                    continuesAs?.let {
                        RunLine(
                            mode = obehyMode(it.mode),
                            name = it.shortName ?: it.longName.orEmpty(),
                            color = it.color?.removePrefix("#"),
                            textColor = it.textColor?.removePrefix("#"),
                        )
                    },
            )
        }
    val path =
        shape
            ?.coordinates
            ?.mapNotNull { pair -> if (pair.size >= 2) LatLon(pair[1], pair[0]) else null }
            ?.takeIf { it.size >= 2 }
            ?: stops.mapNotNull { it.call.position }
    val first = stops[own].call
    val last = stops.last().call
    val start = requireNotNull(first.departure ?: first.arrival) { "a trip without a first time" }
    val end = requireNotNull(last.arrival ?: last.departure) { "a trip without a last time" }
    // A train's number; other trips' are only the timetable's internal ones.
    val number = tripShortName?.takeIf { it != line?.shortName && (line == null || line.mode == "rail") }
    // As search names it: `U3 (Os 16923)`.
    val name =
        when {
            line?.shortName == null -> number.orEmpty()
            number == null -> line.shortName
            else -> "${line.shortName} ($number)"
        }
    val ride =
        Leg.Transit(
            mode = obehyMode(line?.mode),
            from = first,
            to = last,
            start = start,
            end = end,
            name = name.ifEmpty { headsign.orEmpty() },
            line = line?.shortName ?: tripShortName,
            headsign = headsign,
            agency = agency,
            // Without the "#", as a ride's colours are everywhere else.
            color = line?.color?.removePrefix("#"),
            textColor = line?.textColor?.removePrefix("#"),
            accessible = null,
            cancelled = realtime?.lifecycle == CANCELLED,
            tripId = null,
            intermediateStops = stops.drop(own + 1).dropLast(1).map { it.call },
            path = path,
            enrichment = LegEnrichment.Resolved(tripId, serviceDate),
            tripShortName = tripShortName,
        )
    val boarded = if (own > 0) own..stops.lastIndex else null
    return TripDetail(ride, stops, boarded, info = toTripInfo(language))
}

private fun TripCall.toStopCall(): StopCall {
    val live = punctuality != UNKNOWN && punctuality != CANCELLED
    return StopCall(
        name = name,
        stopId = locationId,
        arrival = point(scheduledArrival, estimatedArrival, live),
        departure = point(scheduledDeparture, estimatedDeparture, live),
        track = livePlatform ?: platform,
        scheduledTrack = platform,
        sector = liveSector,
        cancelled = status == CANCELLED || punctuality == CANCELLED,
        position = if (latitude != null && longitude != null) LatLon(latitude, longitude) else null,
    )
}

private fun point(
    scheduled: String?,
    estimated: String?,
    live: Boolean,
): TimePoint? {
    val planned = (scheduled ?: estimated)?.let(::instant) ?: return null
    return TimePoint(planned, estimated?.let(::instant) ?: planned, realtime = live && estimated != null)
}

private fun trip(
    tripId: String?,
    serviceDate: String?,
): TripRef? = if (tripId != null && serviceDate != null) TripRef.Obehy(tripId, serviceDate) else null

private fun instant(iso: String): Instant = OffsetDateTime.parse(iso).toInstant()

private const val CANCELLED = "cancelled"

/** A board row one boards in a wheelchair without asking. */
private const val STEP_FREE = "accessible"
