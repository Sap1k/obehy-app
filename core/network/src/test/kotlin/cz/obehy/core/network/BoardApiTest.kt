package cz.obehy.core.network

import cz.obehy.core.model.BoardSide
import cz.obehy.core.model.BoardSource
import cz.obehy.core.model.Mode
import cz.obehy.core.network.motis.MotisApi
import cz.obehy.core.network.obehy.ObehyApi
import cz.obehy.core.network.obehy.ObehyStops
import cz.obehy.core.network.obehy.toBoard
import cz.obehy.core.network.obehy.toBoardStops
import io.ktor.client.request.HttpRequestData
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

// Fixtures recorded from obehy.cz on 2026-12-06.
class BoardApiTest {
    private val seen = mutableListOf<HttpRequestData>()

    private fun obehy(file: String) = ObehyApi(mockClient(ObehyJson, seen) { json(fixture(file)) })

    @Test
    fun `a stop search asks by name, and a station counts with the stop in front of it`() =
        runTest {
            val stops =
                obehy(
                    "obehy/stops-search-praha-hl.json",
                ).searchStops("praha hl.n.", near = "50.08,14.43").toBoardStops()

            assertEquals("praha hl.n.", seen.single().url.parameters["q"])
            assertEquals("50.08,14.43", seen.single().url.parameters["near"])
            assertEquals(listOf("Praha,Hlavní", "Praha,Hloubětín", "Praha hlavní nádraží"), stops.map { it.name })
            val station = stops.last()
            assertEquals(BoardSource.Obehy, station.source)
            assertEquals("czptt:stop:CZ:57076", station.id)
            assertEquals(setOf(Mode.RegionalRail, Mode.Subway, Mode.Tram, Mode.Bus), station.modes)
            // "Praha" is in the name already.
            assertNull(stops.first().area)
        }

    @Test
    fun `a station and the stop in front of it are one row`() {
        val group =
            """[{"location_id":"a","name":"Station","modes":["rail"]},{"location_id":"b","name":"Stop","modes":["bus"]}]"""

        fun stop(id: String) =
            """{"location_id":"$id","name":"$id","kind":"stop_place","latitude":50.0,"longitude":14.0,"group":$group}"""
        val found = ObehyJson.decodeFromString<ObehyStops>("""{"stops":[${stop("a")},${stop("b")}]}""")

        assertEquals(listOf("a"), found.toBoardStops().map { it.id })
    }

    @Test
    fun `stops near a point are asked by it`() =
        runTest {
            obehy("obehy/stops-search-praha-hl.json").stopsNear("50.075,14.438", radius = 1500, limit = 6)

            val parameters = seen.single().url.parameters
            assertEquals("50.075,14.438", parameters["near"])
            assertEquals("1500", parameters["radius"])
            assertEquals("6", parameters["limit"])
        }

    @Test
    fun `a board of a group starts when asked, and says how far it looked`() =
        runTest {
            val board =
                obehy("obehy/departures-group.json")
                    .departures("czptt:stop:CZ:57076", 3, from = "2026-12-07T07:00:00Z", group = true)
                    .toBoard("en", BoardSide.Departures)

            val request = seen.single().url
            assertEquals("/api/v1/stop-places/czptt:stop:CZ:57076/departures", request.encodedPath.replace("%3A", ":"))
            assertEquals("2026-12-07T07:00:00Z", request.parameters["from"])
            assertEquals("true", request.parameters["group"])
            assertEquals(Instant.parse("2026-12-07T08:30:00Z"), board.until)
            // The station's own modes and the stop's in front of it.
            assertEquals(setOf(Mode.RegionalRail, Mode.Subway, Mode.Tram, Mode.Bus), board.stop.modes)
            assertEquals(3, board.departures.size)
            // Three rows at the same minute from the same stop place are still three rows.
            assertEquals(
                3,
                board.departures
                    .map { it.key }
                    .toSet()
                    .size,
            )
        }

    @Test
    fun `MOTIS stop times start when asked, to the second`() =
        runTest {
            val motis =
                MotisApi(
                    mockClient(MotisJson, seen) { json(fixture("motis/stoptimes-tram.json")) },
                ) { "https://motis.test/" }

            motis.stopTimes("stop", 5, time = Instant.parse("2026-12-07T07:00:00.250Z"))

            assertEquals("2026-12-07T07:00:00Z", seen.single().url.parameters["time"])
        }
}
