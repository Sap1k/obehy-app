package cz.obehy.core.network.obehy

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.encodeURLPathPart

/** The Oběhy API (`/api/v1`). */
class ObehyApi(
    private val client: HttpClient,
    private val baseUrl: String = DEFAULT_BASE_URL,
) {
    /** The Oběhy trip a MOTIS trip is, whole, with which of its calls each MOTIS stop is. */
    suspend fun match(request: TripMatchRequest): TripMatch =
        client
            .post("${baseUrl}trips/match") {
                contentType(ContentType.Application.Json)
                setBody(request)
            }.body()

    /** What changes on a trip while it runs, for one already here. */
    suspend fun live(
        tripId: String,
        serviceDate: String,
    ): ObehyTripLive = client.get("${tripUrl(tripId, serviceDate)}/live").body()

    /**
     * A trip on a service date, whole, with its calls, notes and what's live on it. [include] asks
     * for more: `shape` (its path) and `run` (a rail run's later parts merged in).
     */
    suspend fun trip(
        tripId: String,
        serviceDate: String,
        include: List<String> = emptyList(),
    ): ObehyTrip =
        client
            .get(tripUrl(tripId, serviceDate)) {
                if (include.isNotEmpty()) parameter("include", include.joinToString(","))
            }.body()

    /** The vehicles in [bbox] (`minlon,minlat,maxlon,maxlat`, at most [BBOX_MAX_DEG2] square degrees). */
    suspend fun vehicles(bbox: String): ObehyVehicles =
        client.get("${baseUrl}vehicles") { parameter("bbox", bbox) }.body()

    /**
     * Vehicles found by line, train number, headsign, fleet number or plate: an exact line or train
     * number first, then the number or plate, a line it starts, any match; nearest [near] (`lat,lon`) first in each.
     */
    suspend fun searchVehicles(
        query: String,
        near: String? = null,
        limit: Int = SEARCH_LIMIT,
    ): ObehyVehicles =
        client
            .get("${baseUrl}vehicles") {
                parameter("q", query)
                near?.let { parameter("near", it) }
                parameter("limit", limit)
            }.body()

    /** One vehicle: its state, registry entry and the source reports that are it. */
    suspend fun vehicle(vehicleId: String): ObehyVehicleDetail =
        client.get("${baseUrl}vehicles/${vehicleId.encodeURLPathPart()}").body()

    /** The stops in [bbox] (at most [STOPS_BBOX_MAX_DEG2] square degrees). */
    suspend fun stops(bbox: String): ObehyStops = client.get("${baseUrl}stops") { parameter("bbox", bbox) }.body()

    /** Stop places whose name matches [query], the likeliest first; [near] (`lat,lon`) favours those around it. */
    suspend fun searchStops(
        query: String,
        near: String? = null,
        limit: Int = STOP_SEARCH_LIMIT,
    ): ObehyStops =
        client
            .get("${baseUrl}stops") {
                parameter("q", query)
                near?.let { parameter("near", it) }
                parameter("limit", limit)
            }.body()

    /** The stop places within [radius] metres of [near] (`lat,lon`), nearest first. */
    suspend fun stopsNear(
        near: String,
        radius: Int,
        limit: Int,
    ): ObehyStops =
        client
            .get("${baseUrl}stops") {
                parameter("near", near)
                parameter("radius", radius)
                parameter("limit", limit)
            }.body()

    /**
     * A stop place's next [limit] departures; from [cursor] on (a board's `next`), or from [from]
     * (ISO 8601 with an offset) rather than now. With [group], a station and the stop in front of
     * it are one board.
     */
    suspend fun departures(
        locationId: String,
        limit: Int,
        cursor: String? = null,
        from: String? = null,
        group: Boolean = false,
    ): ObehyDepartures = board("departures", locationId, limit, cursor, from, group).body()

    /** A stop place's next [limit] arrivals, asked for as [departures] are. */
    suspend fun arrivals(
        locationId: String,
        limit: Int,
        cursor: String? = null,
        from: String? = null,
        group: Boolean = false,
    ): ObehyArrivals = board("arrivals", locationId, limit, cursor, from, group).body()

    private suspend fun board(
        side: String,
        locationId: String,
        limit: Int,
        cursor: String?,
        from: String?,
        group: Boolean,
    ): HttpResponse =
        client.get("${baseUrl}stop-places/${locationId.encodeURLPathPart()}/$side") {
            parameter("limit", limit)
            cursor?.let { parameter("cursor", it) }
            from?.let { parameter("from", it) }
            if (group) parameter("group", true)
        }

    /**
     * A train's composition from the stop [from] (default: its next stop). The API asks its source
     * lazily, so the first answer is usually `pending`, with when to ask again.
     */
    suspend fun composition(
        tripId: String,
        serviceDate: String,
        from: String? = null,
    ): ObehyComposition =
        client
            .get("${tripUrl(tripId, serviceDate)}/composition") {
                from?.let { parameter("from", it) }
            }.body()

    /**
     * A trip's journey as it ran on the service dates the API keeps (two weeks by default), and how
     * late it usually was between the stops [from] and [to] (location IDs of its calls; the whole
     * trip without them, or where they aren't its stops in that order).
     */
    suspend fun history(
        tripId: String,
        from: String? = null,
        to: String? = null,
    ): ObehyTripHistory =
        client
            .get("${baseUrl}trips/${tripId.encodeURLPathPart()}/history") {
                from?.let { parameter("from", it) }
                to?.let { parameter("to", it) }
            }.body()

    /** What Oběhy has to say to those with this [build] of the app, if anything. */
    suspend fun notice(build: Int): ObehyNoticeAnswer =
        client.get("${baseUrl}app/notice") { parameter("build", build) }.body()

    /** A trip ID's `%` is part of the ID: it goes out encoded again, or the ID names another trip. */
    private fun tripUrl(
        tripId: String,
        serviceDate: String,
    ) = "${baseUrl}trips/${tripId.encodeURLPathPart()}/$serviceDate"

    companion object {
        const val DEFAULT_BASE_URL = "https://obehy.cz/api/v1/"

        /** The API's `vehicles.bbox_max_deg2` (src/obehy/data/api/api-v1.toml). */
        const val BBOX_MAX_DEG2 = 4.0

        /** The API's `vehicles.limit`: a box answering this many may be missing some. */
        const val VEHICLES_LIMIT = 3000

        /** The API's `vehicles.search_limit`. */
        const val SEARCH_LIMIT = 20

        /** How many stops a search asks for. */
        const val STOP_SEARCH_LIMIT = 30

        /** The API's `departures.limit_max`: the longest board it answers. */
        const val DEPARTURES_LIMIT_MAX = 200

        /** The API's `stops.bbox_max_deg2`. */
        const val STOPS_BBOX_MAX_DEG2 = 0.5
    }
}
