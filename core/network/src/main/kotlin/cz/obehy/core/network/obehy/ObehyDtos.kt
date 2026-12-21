package cz.obehy.core.network.obehy

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// The parts of the Oběhy API (/api/v1, snake_case through ObehyJson) the app reads. Times are
// ISO 8601 with the Prague offset. Mirrors src/obehy/api/schema.py in the obehy repository.

@Serializable
data class EnrichLegRequest(
    /** The leg's MOTIS `tripId`, verbatim. */
    val tripId: String,
    val fromStopId: String? = null,
    val toStopId: String? = null,
    /** The MOTIS trip's stop IDs in order: the answer says which Oběhy call each is. */
    val stopIds: List<String> = emptyList(),
)

@Serializable
data class EnrichRequest(
    val legs: List<EnrichLegRequest>,
)

@Serializable
data class Enrichment(
    val releaseId: String,
    val generatedAt: String,
    val legs: List<EnrichedLeg>,
)

@Serializable
enum class EnrichOutcome {
    @SerialName("resolved")
    Resolved,

    @SerialName("not_running")
    NotRunning,

    @SerialName("not_found")
    NotFound,

    @SerialName("ambiguous")
    Ambiguous,

    @SerialName("unknown_dataset")
    UnknownDataset,

    @SerialName("malformed")
    Malformed,
}

@Serializable
data class EnrichedLeg(
    val motisTripId: String,
    val outcome: EnrichOutcome,
    val detail: String? = null,
    val trip: TripRef? = null,
    val journey: JourneyKey? = null,
    val line: Line? = null,
    val agency: String? = null,
    val tripShortName: String? = null,
    val headsign: String? = null,
    val realtime: TripRealtime? = null,
    val vehicles: List<TripVehicle> = emptyList(),
    val composition: Boolean = false,
    val calls: List<TripCall> = emptyList(),
    /** Whether [calls] are the leg's span (boarding to alighting), not the whole trip. */
    val legCalls: Boolean = false,
    /** Per asked stop ID, the sequence of the Oběhy call it is (by stop key, in order); null: none. */
    val stopSequences: List<Int?> = emptyList(),
    val alerts: List<Alert> = emptyList(),
)

@Serializable
data class TripRef(
    val tripId: String,
    val serviceDate: String,
)

@Serializable
data class JourneyKey(
    val namespace: String,
    val key: String,
)

@Serializable
data class Line(
    val routeId: String,
    val shortName: String? = null,
    val longName: String? = null,
    val mode: String,
    val color: String? = null,
    val textColor: String? = null,
)

@Serializable
data class TripRealtime(
    /** forecast, pre_trip, running, finished or cancelled. */
    val lifecycle: String,
    val offRoute: Boolean = false,
    val stale: Boolean = false,
    val updatedAt: String,
    /** How late the journey runs now, in shown minutes. */
    val delayMin: Int? = null,
    /** Its band; unknown when stale. */
    val punctuality: String = UNKNOWN,
)

@Serializable
data class VehicleTraits(
    val lowFloor: Boolean? = null,
    val airConditioning: Boolean? = null,
    val wheelchairAccessible: Boolean? = null,
    val manufacturer: String? = null,
    val model: String? = null,
    val operator: String? = null,
    val licencePlate: String? = null,
    val fleetNumber: String? = null,
)

@Serializable
data class TripVehicle(
    val vehicleId: String,
    val state: String,
    val lastSeen: String,
    val positionAt: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val bearing: Double? = null,
    val traits: VehicleTraits = VehicleTraits(),
    /** A vehicle a source names as such, not a run keyed by its trip or train number. */
    val physical: Boolean = true,
)

@Serializable
data class TripCall(
    val sequence: Int,
    val locationId: String,
    val name: String,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val platform: String? = null,
    /** What the station board shows now, written as [platform] is; null when none has shown one. */
    val livePlatform: String? = null,
    val liveSector: String? = null,
    val scheduledArrival: String? = null,
    val scheduledDeparture: String? = null,
    val estimatedArrival: String? = null,
    val estimatedDeparture: String? = null,
    /** scheduled, predicted, actual, inferred, no_realtime or cancelled. */
    val status: String,
    val sourceClass: String? = null,
    /** request_stop, on_request, conditional, exit_only, boarding_only, not_stopping, border_control_only. */
    val flags: List<String> = emptyList(),
    /** At the time a rider meets (departure; arrival at the last call): shown minutes late. */
    val delayMin: Int? = null,
    /** Its band, decided by the API (`early` … `very_late`, `unknown`, `cancelled`). */
    val punctuality: String = UNKNOWN,
    /** The vehicle has left it, as the API decides. */
    val passed: Boolean = false,
)

@Serializable
data class Alert(
    val alertId: String,
    val severity: String,
    val effect: String,
    /** Per language: `cs`, `en`, … */
    val header: Map<String, String> = emptyMap(),
    val description: Map<String, String> = emptyMap(),
    /** What it's about: lines, stops and trips. */
    val informs: List<AlertTarget> = emptyList(),
)

/** A line (`route`), stop (`stop`) or trip (`trip`) an alert is about, by its ID. */
@Serializable
data class AlertTarget(
    val kind: String,
    val id: String,
)

@Serializable
data class ObehyTrip(
    val tripId: String,
    val serviceDate: String,
    val line: Line? = null,
    /** Who runs it. */
    val agency: String? = null,
    /** The train number (Os 6819). */
    val tripShortName: String? = null,
    val headsign: String? = null,
    val realtime: TripRealtime? = null,
    val vehicles: List<TripVehicle> = emptyList(),
    val composition: Boolean = false,
    val calls: List<TripCall> = emptyList(),
    val notes: NoteGroups = NoteGroups(),
    val connections: List<Connection> = emptyList(),
    val alerts: List<Alert> = emptyList(),
    /** Index in [calls] of the first not passed. */
    val nextCall: Int? = null,
    /** With `include=run`: the run the trip is part of, the parts before and after it included. */
    val run: ObehyRun? = null,
    /** With `include=shape`: its path, when the release has one. */
    val shape: ObehyLineString? = null,
)

/** A trip's notes as the API groups them: when it runs, the marked codes in print order, the longer texts. */
@Serializable
data class NoteGroups(
    val operates: List<ObehyMarkedNote> = emptyList(),
    val marked: List<ObehyMarkedNote> = emptyList(),
    val long: List<String> = emptyList(),
)

@Serializable
data class ObehyMarkedNote(
    /** `system:code`. */
    val key: String,
    val text: String,
    val icon: String,
)

@Serializable
data class Label(
    val cs: String,
    val en: String,
)

@Serializable
data class Connection(
    /** waits_for or connects_to. */
    val direction: String,
    val atSequence: Int? = null,
    val waitMinutes: Int? = null,
    val line: String? = null,
    val destination: String? = null,
    val note: String? = null,
)

@Serializable
data class ObehyComposition(
    /** fresh, stale, pending or not_available. */
    val status: String,
    val retryAfterS: Int? = null,
    val units: List<ObehyCompositionUnit> = emptyList(),
    val segments: List<ObehyCompositionSegment> = emptyList(),
    val stretches: List<ObehyCompositionStretch> = emptyList(),
    val hereSegment: Int? = null,
    val hereStretch: Int? = null,
)

@Serializable
data class ObehyCompositionCall(
    val sequence: Int,
    val name: String,
)

@Serializable
data class ObehyUnitFeature(
    val feature: String,
    val label: Label? = null,
    val icon: String? = null,
    val text: String? = null,
)

@Serializable
data class ObehyCompositionUnit(
    val label: Label? = null,
    val source: String,
    /** locomotive, coach or unit. */
    val kind: String,
    val vehicleType: String? = null,
    val coachNumber: String? = null,
    val classes: List<Int> = emptyList(),
    val features: List<ObehyUnitFeature> = emptyList(),
    val destination: String? = null,
    val details: Map<String, String> = emptyMap(),
    val fromCall: ObehyCompositionCall,
    val toCall: ObehyCompositionCall,
)

@Serializable
data class ObehyCabEnds(
    val front: Boolean,
    val rear: Boolean,
)

@Serializable
data class ObehySegmentVehicle(
    val unit: Int,
    val cab: ObehyCabEnds,
    val partial: Boolean,
)

@Serializable
data class ObehyCompositionSegment(
    val fromCall: ObehyCompositionCall,
    val toCall: ObehyCompositionCall,
    val vehicles: List<ObehySegmentVehicle>,
)

@Serializable
data class ObehyCompositionStretch(
    val fromCall: ObehyCompositionCall,
    val toCall: ObehyCompositionCall,
    val segments: List<Int>,
)

/** `/trips/{id}/history`: the days are latest first, the stops in call order. */
@Serializable
data class ObehyTripHistory(
    val since: String,
    val until: String,
    val days: List<ObehyHistoryDay> = emptyList(),
    val cancelled: Int = 0,
    val stops: List<ObehyHistoryStop> = emptyList(),
    val segment: ObehyHistorySegment? = null,
)

@Serializable
data class ObehyHistoryDay(
    val serviceDate: String,
    val cancelled: Boolean = false,
    val workedBy: List<ObehyHistoryVehicle> = emptyList(),
    /** The run over the asked segment; none if the day doesn't call at both its ends. */
    val segment: ObehyHistoryRun? = null,
)

@Serializable
data class ObehyHistoryVehicle(
    val vehicleId: String,
    val displayName: String,
    /** A vehicle a source names as such, not a run keyed by its trip or train number. */
    val physical: Boolean = false,
)

@Serializable
data class ObehyHistoryDelay(
    val delayMin: Int? = null,
    val punctuality: String = UNKNOWN,
    val estimated: Boolean = false,
)

@Serializable
data class ObehyHistoryRun(
    val start: ObehyHistoryDelay,
    val end: ObehyHistoryDelay,
    val worst: ObehyHistoryDelay,
)

@Serializable
data class ObehyHistoryStop(
    val locationId: String,
    val name: String,
    val runs: Int = 0,
    val onTimeShare: Double? = null,
    val medianDelayS: Int? = null,
    val p90DelayS: Int? = null,
    val maxDelayS: Int? = null,
)

@Serializable
data class ObehyHistorySegment(
    val startLocationId: String,
    val endLocationId: String,
    val runs: Int = 0,
    val onTimeShare: Double? = null,
    val medianDelayMin: Int? = null,
    val p90DelayS: Int? = null,
)
