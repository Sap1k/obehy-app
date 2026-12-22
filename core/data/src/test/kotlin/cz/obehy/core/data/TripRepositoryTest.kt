package cz.obehy.core.data

import cz.obehy.core.model.AppMode
import cz.obehy.core.model.LatLon
import cz.obehy.core.model.TripRef
import cz.obehy.core.network.MotisJson
import cz.obehy.core.network.ObehyJson
import cz.obehy.core.network.apiClient
import cz.obehy.core.network.motis.MotisApi
import cz.obehy.core.network.obehy.ObehyApi
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val JSON = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())

private fun place(
    id: String,
    lon: Double,
) = """{"name":"$id","stopId":"$id","lat":50.0,"lon":$lon,"departure":"2026-11-04T20:00:00Z",
    "scheduledDeparture":"2026-11-04T20:00:00Z","arrival":"2026-11-04T20:00:00Z",
    "scheduledArrival":"2026-11-04T20:00:00Z"}"""

private val MOTIS_TRIP =
    """{"duration":600,"startTime":"2026-11-04T20:00:00Z","endTime":"2026-11-04T20:10:00Z","transfers":0,
    "legs":[{"mode":"REGIONAL_RAIL","tripId":"m","displayName":"Os 1","duration":600,
    "startTime":"2026-11-04T20:00:00Z","endTime":"2026-11-04T20:10:00Z",
    "scheduledStartTime":"2026-11-04T20:00:00Z","scheduledEndTime":"2026-11-04T20:10:00Z",
    "realTime":false,"from":${place("a", 14.0)},"to":${place("d", 14.3)},
    "intermediateStops":[${place("b", 14.1)},${place("c", 14.2)}]}]}"""

private fun call(
    sequence: Int,
    name: String,
) = """{"sequence":$sequence,"location_id":"o$name","name":"$name","status":"scheduled",
    "scheduled_departure":"2026-11-04T21:00:00+01:00"}"""

private val OBEHY_TRIP =
    """{"trip_id":"o","service_date":"2026-11-04","composition":true,
    "calls":[${call(10, "a")},${call(20, "b")},${call(30, "c")},${call(40, "d")}]}"""

private val MATCH =
    """{"trip":$OBEHY_TRIP,"stop_sequences":[10,20,30,40],"board_sequence":20,"alight_sequence":30}"""

private const val LIVE = """{"vehicles":[],"platforms":[],"alerts":[]}"""

private val HISTORY =
    """{"since":"2026-10-21","until":"2026-11-04","cancelled":1,
    "days":[{"service_date":"2026-11-03","cancelled":true,"worked_by":[],"calls":[]}],"stops":[],"segment":null}"""

class TripRepositoryTest {
    private val prefs = MemoryPreferences()
    private val settings = SettingsRepository(prefs)
    private val asked = mutableListOf<String>()
    private var obehyWorks = true
    private var motisTrip = MOTIS_TRIP
    private var live = LIVE
    private var historyStatus = HttpStatusCode.OK

    private val repository =
        TripRepository(
            MotisApi(
                apiClient(
                    MockEngine { request ->
                        asked += request.url.encodedPath
                        respond(motisTrip, HttpStatusCode.OK, JSON)
                    },
                    MotisJson,
                    "test",
                ),
            ) { "https://motis.test/" },
            ObehyApi(
                apiClient(
                    MockEngine { request ->
                        asked += request.url.encodedPath
                        when {
                            !obehyWorks -> {
                                respond("{}", HttpStatusCode.InternalServerError, JSON)
                            }

                            request.url.encodedPath.endsWith("trips/match") -> {
                                respond(MATCH, HttpStatusCode.OK, JSON)
                            }

                            request.url.encodedPath.endsWith("history") -> {
                                asked += request.url.encodedQuery
                                respond(HISTORY, historyStatus, JSON)
                            }

                            request.url.encodedPath.endsWith("live") -> {
                                respond(live, HttpStatusCode.OK, JSON)
                            }

                            else -> {
                                asked += request.url.encodedQuery
                                respond(OBEHY_TRIP, HttpStatusCode.OK, JSON)
                            }
                        }
                    },
                    ObehyJson,
                    "test",
                ),
            ),
            settings,
            Dispatchers.Default,
        )

    private suspend fun load(
        from: String?,
        to: String?,
    ): cz.obehy.core.model.TripDetail {
        val request = TripRequest("m", from, to)
        return repository.withDetails(repository.plain(request).getOrThrow(), request)
    }

    @Test
    fun `a plain trip fetched ahead is there at once, and asked for only once`() =
        runTest {
            settings.setMode(AppMode.Obehy)
            val request = TripRequest("m", "b", "c")
            assertNull(repository.fetchedAhead(request))

            repository.plain(request).getOrThrow()
            repository.plain(request).getOrThrow()

            assertEquals(1, asked.count { "trip" in it })
            assertEquals(1..2, repository.fetchedAhead(request)!!.boarded)
        }

    @Test
    fun `without Oběhy the trip comes from MOTIS alone, with the stops ridden found by their IDs`() =
        runTest {
            settings.setMode(AppMode.MotisOnly)

            val trip = load("b", "d")

            assertEquals(listOf("a", "b", "c", "d"), trip.stops.map { it.call.name })
            assertEquals(1..3, trip.boarded)
            assertNull(trip.info)
            assertTrue(asked.none { "trips" in it })
        }

    @Test
    fun `with Oběhy the stops stay MOTIS's, with its places in the timetable added`() =
        runTest {
            settings.setMode(AppMode.Obehy)

            val trip = load("b", "c")

            assertEquals(1, asked.count { "/v1/trips" in it })
            assertEquals(20, trip.stops[trip.boarded!!.first].sequence)
            assertEquals(1..2, trip.boarded)
            assertEquals("ob", trip.info!!.boardingLocationId)
            assertTrue(trip.info!!.hasComposition)
        }

    @Test
    fun `a trip opened once opens whole again, without asking Oběhy twice`() =
        runTest {
            settings.setMode(AppMode.Obehy)
            val request = TripRequest("m", "b", "c")
            load("b", "c")
            val askedOnce = asked.size

            // Kept with its details: it shows whole at once, and they aren't asked for again.
            val again = repository.fetchedAhead(request)
            assertTrue(again?.info != null)
            assertEquals(again, repository.withDetails(again!!, request))
            assertEquals(askedOnce, asked.size)
        }

    @Test
    fun `when Oběhy fails the trip still shows`() =
        runTest {
            settings.setMode(AppMode.Obehy)
            obehyWorks = false

            val trip = load("b", "c")

            assertNull(trip.info)
            assertEquals(1..2, trip.boarded)
        }

    @Test
    fun `a refresh keeps the journey's stretch and where it boards`() =
        runTest {
            settings.setMode(AppMode.Obehy)
            val trip = load("b", "c")
            asked.clear()

            val fresh = repository.refresh(trip, "m").getOrThrow()

            assertEquals(1..2, fresh.boarded)
            assertEquals("ob", fresh.info!!.boardingLocationId)
            // Only what changes: the trip itself is here already.
            assertEquals("/api/v1/trips/o/2026-11-04/live", asked.single { "trips" in it })
            assertTrue(fresh.info!!.hasComposition)
        }

    @Test
    fun `a refresh shows the platform the station board shows now, also where MOTIS moved the stop`() =
        runTest {
            settings.setMode(AppMode.Obehy)
            val trip = load("b", "c")
            assertNull(trip.stops[1].call.platformName)

            motisTrip = MOTIS_TRIP.replace(""""stopId":"b"""", """"stopId":"b:board:2:3"""")
            live =
                """{"platforms":[{"sequence":20,"platform":"1/1","live_platform":"2/3","live_sector":"J"}]}"""
            val fresh = repository.refresh(trip, "m").getOrThrow()

            assertEquals(20, fresh.stops[1].sequence)
            assertEquals("2/3J", fresh.stops[1].call.platformName)
            assertTrue(fresh.stops[1].call.trackChanged)
            assertNull(fresh.stops[2].call.platformName)
        }

    @Test
    fun `a trip opened on the map keeps its path when asked again, without fetching it`() =
        runTest {
            val ref = TripRef.Obehy("o", "2026-11-04")
            val first = repository.opened(ref).getOrThrow()
            assertTrue("shape" in asked.last())
            val path = listOf(LatLon(50.0, 14.0), LatLon(50.1, 14.1))

            val again = repository.opened(ref, first.copy(ride = first.ride.copy(path = path))).getOrThrow()

            assertEquals("include=run", asked.last())
            assertEquals(path, again.ride.path)
        }

    @Test
    fun `a trip's history is asked about the stretch the journey rides`() =
        runTest {
            settings.setMode(AppMode.Obehy)
            val info = load("b", "c").info!!

            val history = repository.history(info).getOrThrow()!!

            assertEquals("from=ob&to=oc", asked.last())
            assertEquals(1, history.cancelled)
            assertTrue(history.runs.single().cancelled)
        }

    @Test
    fun `a trip Oběhy keeps no history of has none, which is no failure`() =
        runTest {
            settings.setMode(AppMode.Obehy)
            val info = load("b", "c").info!!

            historyStatus = HttpStatusCode.NotFound
            assertNull(repository.history(info).getOrThrow())

            historyStatus = HttpStatusCode.InternalServerError
            assertTrue(repository.history(info).isFailure)
        }
}
