package cz.obehy.feature.departures

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import cz.obehy.core.data.DeparturesRepository
import cz.obehy.core.data.LiveMapRepository
import cz.obehy.core.data.LocationRepository
import cz.obehy.core.data.PlaceRepository
import cz.obehy.core.data.SavedStop
import cz.obehy.core.data.SavedStopKind
import cz.obehy.core.data.SavedStopStore
import cz.obehy.core.data.SettingsRepository
import cz.obehy.core.model.BoardStop
import cz.obehy.core.model.LatLon
import cz.obehy.core.network.MotisJson
import cz.obehy.core.network.ObehyJson
import cz.obehy.core.network.apiClient
import cz.obehy.core.network.motis.MotisApi
import cz.obehy.core.network.obehy.ObehyApi
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import java.time.Instant

private val JSON = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())

/** The departures repository over an Oběhy that answers with [answer] (null: an error) and a MOTIS that knows nothing. */
internal class Backend(
    dispatcher: CoroutineDispatcher,
    val answer: (HttpRequestData) -> String?,
) {
    val settings = SettingsRepository(MemoryPreferences())
    val asked = mutableListOf<HttpRequestData>()
    private val obehy =
        ObehyApi(
            apiClient(
                // The engine runs on the test's clock, so advanceUntilIdle() waits for answers too.
                MockEngine(
                    MockEngineConfig().apply {
                        this.dispatcher = dispatcher
                        addHandler { request ->
                            asked += request
                            answer(request)?.let { respond(it, HttpStatusCode.OK, JSON) }
                                ?: respond("", HttpStatusCode.InternalServerError)
                        }
                    },
                ),
                ObehyJson,
                "test",
            ),
        )
    private val motis =
        MotisApi(
            apiClient(
                MockEngine(
                    MockEngineConfig().apply {
                        this.dispatcher = dispatcher
                        addHandler { respond("[]", HttpStatusCode.OK, JSON) }
                    },
                ),
                MotisJson,
                "test",
            ),
        ) { "https://motis.test/" }
    val departures =
        DeparturesRepository(
            obehy,
            motis,
            PlaceRepository(motis, dispatcher),
            LiveMapRepository(motis, obehy, dispatcher),
            settings,
            MemoryStops(),
            dispatcher,
        )
}

internal class MemoryPreferences : DataStore<Preferences> {
    private val state = MutableStateFlow(emptyPreferences())
    override val data: StateFlow<Preferences> = state

    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
        transform(state.value).also { state.value = it }
}

internal class MemoryStops : SavedStopStore {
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

internal class FakeLocation : LocationRepository {
    var fix: LatLon? = null
    var enabled = true
    override val allowed = MutableStateFlow(false)

    override suspend fun isEnabled() = enabled

    override fun recheck() = Unit

    override suspend fun lastKnown(): LatLon? = fix

    override suspend fun current(): LatLon? = fix
}
