package cz.obehy.core.data

import cz.obehy.core.model.AppMode
import cz.obehy.core.model.BoardSide
import cz.obehy.core.model.BoardSource
import cz.obehy.core.model.BoardStop
import cz.obehy.core.model.LatLon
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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

private val JSON = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())

private fun obehyStop(
    id: String,
    modes: String,
) = """{"location_id":"$id","name":"$id","kind":"stop_place","latitude":50.0,"longitude":14.0,"modes":[$modes]}"""

private val OBEHY_STOPS =
    """{"stops":[${obehyStop("halt", "\"bus\"")},${obehyStop("hub", "\"metro\",\"tram\",\"bus\"")}]}"""

private fun match(
    id: String,
    country: String,
) = """{"type":"STOP","name":"$id","id":"$id","lat":48.2,"lon":16.4,"country":"$country","modes":["TRAM"]}"""

private val MOTIS_MATCHES = "[${match("at_wien", "AT")},${match("cz_praha", "CZ")}]"

private const val OBEHY_BOARD =
    """{"generated_at":"2026-12-06T08:00:00+01:00","stop":{"location_id":"hub","name":"hub","kind":"stop_place"}}"""

class DeparturesRepositoryTest {
    private val settings = SettingsRepository(MemoryPreferences())
    private val store = FakeStopStore()
    private val asked = mutableListOf<String>()
    private var obehyWorks = true

    private val obehy =
        ObehyApi(
            apiClient(
                MockEngine { request ->
                    asked += "obehy ${request.url.encodedPath}"
                    when {
                        !obehyWorks -> respond("", HttpStatusCode.InternalServerError)
                        request.url.encodedPath.endsWith("/stops") -> respond(OBEHY_STOPS, HttpStatusCode.OK, JSON)
                        else -> respond(OBEHY_BOARD, HttpStatusCode.OK, JSON)
                    }
                },
                ObehyJson,
                "test",
            ),
        )
    private val motis =
        MotisApi(
            apiClient(
                MockEngine { request ->
                    asked += "motis ${request.url.encodedPath}"
                    when {
                        request.url.encodedPath.endsWith("/geocode") -> respond(MOTIS_MATCHES, HttpStatusCode.OK, JSON)
                        request.url.encodedPath.endsWith("/stoptimes") -> respond("{}", HttpStatusCode.OK, JSON)
                        else -> respond("[]", HttpStatusCode.OK, JSON)
                    }
                },
                MotisJson,
                "test",
            ),
        ) { "https://motis.test/" }
    private val departures =
        DeparturesRepository(
            obehy,
            motis,
            PlaceRepository(motis, Dispatchers.Unconfined),
            LiveMapRepository(motis, obehy, Dispatchers.Unconfined),
            settings,
            store,
            Dispatchers.Unconfined,
        )

    private val hub = BoardStop(BoardSource.Obehy, "hub", "Hub", null, 50.0, 14.0)
    private val wien = BoardStop(BoardSource.Motis, "at_wien", "Wien", null, 48.2, 16.4)
    private val at = Instant.parse("2026-12-06T08:00:00Z")

    @Test
    fun `with Oběhy alone, stops are Oběhy's, the hubs first`() =
        runTest {
            settings.setMode(AppMode.Obehy)

            val found = departures.search("h").getOrThrow()

            assertEquals(listOf("hub", "halt"), found.map { it.id })
            assertTrue(asked.none { it.startsWith("motis") })
        }

    @Test
    fun `beside Transitous, Czech stops are Oběhy's and the rest the server's`() =
        runTest {
            settings.setMode(AppMode.TransitousEnriched)

            val found = departures.search("h").getOrThrow()

            assertEquals(listOf("hub", "halt", "at_wien"), found.map { it.id })
            assertEquals(BoardSource.Motis, found.last().source)
        }

    @Test
    fun `beside Transitous, Oběhy failing leaves the server's stops`() =
        runTest {
            settings.setMode(AppMode.TransitousEnriched)
            obehyWorks = false

            assertEquals(listOf("at_wien"), departures.search("h").getOrThrow().map { it.id })
        }

    @Test
    fun `without Oběhy, it is never asked`() =
        runTest {
            settings.setMode(AppMode.MotisOnly)

            val found = departures.search("h").getOrThrow()
            departures.nearby(LatLon(50.0, 14.0))
            departures.board(wien, BoardSide.Departures)

            assertEquals(listOf("at_wien", "cz_praha"), found.map { it.id })
            assertTrue(asked.none { it.startsWith("obehy") })
            // Not even for a stop kept from a mode that had it.
            assertTrue(runCatching { departures.board(hub, BoardSide.Departures) }.isFailure)
            assertTrue(asked.none { it.startsWith("obehy") })
        }

    @Test
    fun `a search that fails everywhere is a failure`() =
        runTest {
            settings.setMode(AppMode.Obehy)
            obehyWorks = false

            assertTrue(departures.search("h").isFailure)
        }

    @Test
    fun `a board asks its stop's own source`() =
        runTest {
            settings.setMode(AppMode.TransitousEnriched)

            departures.board(hub, BoardSide.Departures)
            departures.board(wien, BoardSide.Arrivals)

            assertEquals(listOf("obehy /api/v1/stop-places/hub/departures", "motis /api/v6/stoptimes"), asked)
        }

    @Test
    fun `favourites stay in the order they were starred, and recents leave them out`() =
        runTest {
            settings.setMode(AppMode.TransitousEnriched)
            departures.setFavourite(hub, true, at)
            departures.setFavourite(wien, true, at.plusSeconds(1))
            departures.opened(hub, at.plusSeconds(2))
            val halt = hub.copy(id = "halt")
            departures.opened(halt, at.plusSeconds(3))

            assertEquals(listOf("hub", "at_wien"), departures.favourites.first().map { it.id })
            assertEquals(listOf("halt"), departures.recents.first().map { it.id })
            assertTrue(departures.isFavourite(hub).first())

            departures.setFavourite(hub, false)
            assertFalse(departures.isFavourite(hub).first())
            assertEquals(listOf("halt", "hub"), departures.recents.first().map { it.id })
        }

    @Test
    fun `a mode shows only the stops of its own sources`() =
        runTest {
            settings.setMode(AppMode.TransitousEnriched)
            departures.setFavourite(hub, true, at)
            departures.setFavourite(wien, true, at.plusSeconds(1))

            settings.setMode(AppMode.Obehy)
            assertEquals(listOf("hub"), departures.favourites.first().map { it.id })

            settings.setMode(AppMode.MotisOnly)
            assertEquals(listOf("at_wien"), departures.favourites.first().map { it.id })

            settings.setCustomMotisUrl("https://motis.example.org/")
            assertEquals(emptyList<String>(), departures.favourites.first().map { it.id })
        }

    @Test
    fun `clearing recents keeps favourites`() =
        runTest {
            settings.setMode(AppMode.Obehy)
            departures.setFavourite(hub, true, at)
            departures.opened(hub.copy(id = "halt"), at)

            departures.clearRecents()

            assertEquals(emptyList<BoardStop>(), departures.recents.first())
            assertEquals(1, departures.favourites.first().size)
        }

    @Test
    fun `forgetting recents takes every mode's, and keeps favourites`() =
        runTest {
            settings.setMode(AppMode.Obehy)
            departures.setFavourite(hub, true, at)
            departures.opened(hub.copy(id = "halt"), at)
            settings.setMode(AppMode.MotisOnly)
            departures.opened(hub.copy(source = BoardSource.Motis, id = "abroad"), at)

            departures.forgetRecents()

            assertEquals(emptyList<BoardStop>(), departures.recents.first())
            settings.setMode(AppMode.Obehy)
            assertEquals(emptyList<BoardStop>(), departures.recents.first())
            assertEquals(1, departures.favourites.first().size)
        }
}

internal class FakeStopStore : SavedStopStore {
    private data class Row(
        val kind: SavedStopKind,
        val provider: String,
        val saved: SavedStop,
    )

    private val rows = MutableStateFlow<List<Row>>(emptyList())

    override fun stops(
        kind: SavedStopKind,
        providers: List<String>,
    ): Flow<List<SavedStop>> =
        rows.map { all ->
            all.filter { it.kind == kind && it.provider in providers }.map { it.saved }.sortedByDescending { it.at }
        }

    override suspend fun put(
        kind: SavedStopKind,
        provider: String,
        stop: BoardStop,
        at: Instant,
    ) {
        remove(kind, provider, stop.id)
        rows.value += Row(kind, provider, SavedStop(stop, at))
    }

    override suspend fun remove(
        kind: SavedStopKind,
        provider: String,
        stopId: String,
    ) {
        rows.value = rows.value.filterNot { it.kind == kind && it.provider == provider && it.saved.stop.id == stopId }
    }

    override suspend fun trim(
        kind: SavedStopKind,
        provider: String,
        keep: Int,
    ) = Unit

    override suspend fun clear(
        kind: SavedStopKind,
        providers: List<String>,
    ) {
        rows.value = rows.value.filterNot { it.kind == kind && it.provider in providers }
    }

    override suspend fun clearAll(kind: SavedStopKind) {
        rows.value = rows.value.filterNot { it.kind == kind }
    }
}
