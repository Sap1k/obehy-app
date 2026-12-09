package cz.obehy.feature.planner

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.lifecycle.SavedStateHandle
import cz.obehy.core.data.JourneyRepository
import cz.obehy.core.data.LocationRepository
import cz.obehy.core.data.PastSearch
import cz.obehy.core.data.PlaceRepository
import cz.obehy.core.data.SearchHistoryRepository
import cz.obehy.core.data.SearchHistoryStore
import cz.obehy.core.data.SessionStore
import cz.obehy.core.data.SettingsRepository
import cz.obehy.core.data.TripRepository
import cz.obehy.core.model.Itinerary
import cz.obehy.core.model.LatLon
import cz.obehy.core.model.Place
import cz.obehy.core.model.PlaceKind
import cz.obehy.core.model.RideSwap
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.Instant

/**
 * Swapping the rides of a journey, against MOTIS's answers as recorded from motis.obehy.cz for
 * Praha, Náměstí Míru → Kladno on 7 December 2026: metro A at 7:09 to Nádraží Veleslavín, bus 330
 * at 7:25 from there (times here are UTC, an hour less).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RideSwapTest {
    private val dispatcher = StandardTestDispatcher()
    private val requests = mutableListOf<HttpRequestData>()
    private var failing = false
    private var clock = Instant.parse("2026-12-06T20:00:00Z")

    @get:Rule
    val folder = TemporaryFolder()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun fixture(name: String): String =
        requireNotNull(javaClass.getResource("/swap/$name.json")) { "no fixture $name" }.readText()

    /** MOTIS as it answered: the search itself, the journey with its alternatives, and the four kinds of search around a ride. */
    private fun answer(request: HttpRequestData): String? {
        val asked = request.url.parameters
        val fromStop = asked["fromPlace"]?.contains(',') == false
        val toStop = asked["toPlace"]?.contains(',') == false
        return when {
            failing -> {
                null
            }

            request.url.encodedPath.endsWith("refresh-itinerary") -> {
                fixture("journey-with-alternatives").takeIf {
                    asked["itineraryId"] ==
                        found
                }
            }

            !request.url.encodedPath.endsWith("plan") -> {
                null
            }

            fromStop -> {
                fixture("later-from-stop")
            }

            toStop -> {
                fixture("earlier-to-stop")
            }

            asked["arriveBy"] == "true" -> {
                fixture("earlier-whole")
            }

            asked["time"] == SEARCHED.toString() -> {
                fixture("plan")
            }

            else -> {
                fixture("later-whole")
            }
        }
    }

    /** The id of the journey MOTIS is asked about: only that one has alternatives recorded. */
    private var found: String? = null

    private fun TestScope.viewModel(saved: SavedStateHandle = SavedStateHandle()): PlannerViewModel {
        val engine =
            MockEngine(
                MockEngineConfig().apply {
                    dispatcher = this@RideSwapTest.dispatcher
                    addHandler { request ->
                        requests += request
                        val json = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                        answer(request)?.let { respond(it, HttpStatusCode.OK, json) }
                            ?: respond("{}", HttpStatusCode.ServiceUnavailable)
                    }
                },
            )
        val motis = MotisApi(apiClient(engine, MotisJson, "test")) { "https://motis.test/" }
        val settings = SettingsRepository(SwapSettingsStore())
        val session = SessionStore(folder.root, settings, dispatcher, dispatcher)
        val viewModel =
            PlannerViewModel(
                saved,
                session,
                settings,
                PlaceRepository(motis, dispatcher),
                JourneyRepository(motis, dispatcher),
                TripRepository(motis, ObehyApi(apiClient(engine, ObehyJson, "test")), settings, dispatcher),
                NoLocation,
                SearchHistoryRepository(NoHistory, settings, session),
                dispatcher,
            )
        viewModel.now = { clock }
        backgroundScope.launch(dispatcher) { viewModel.state.collect {} }
        return viewModel
    }

    /** The journey of the recording, open, with its neighbours found. */
    private fun TestScope.opened(saved: SavedStateHandle = SavedStateHandle()): PlannerViewModel {
        val vm = viewModel(saved)
        vm.act(PlannerAction.Pick(PlaceTarget.From))
        vm.act(PlannerAction.Choose(Place("home", "Home", null, PlaceKind.Address, 50.0755, 14.4378)))
        vm.act(PlannerAction.Pick(PlaceTarget.To))
        vm.act(PlannerAction.Choose(Place("kladno", "Kladno", null, PlaceKind.Address, 50.1436, 14.1036)))
        vm.act(PlannerAction.SetTime(SEARCHED, arriveBy = false))
        vm.act(PlannerAction.Search)
        advanceUntilIdle()
        val journey = (vm.state.value.results as Results.Loaded).itineraries.first()
        found = journey.refreshId
        vm.act(PlannerAction.Select(journey))
        advanceUntilIdle()
        return vm
    }

    private val PlannerViewModel.journey: Itinerary get() = state.value.open!!.itinerary

    private fun PlannerViewModel.options(
        index: Int,
        later: Boolean,
    ): List<RideSwap> =
        (
            state.value.neighbours
                .getValue(index)
                .side(later) as SwapSide.Found
        ).options

    private fun List<RideSwap>.departures(): List<String> =
        map { "${it.ride.line ?: it.ride.name} ${it.ride.start.scheduled.toString().substring(11, 16)}" }

    private fun Itinerary.told(): List<String> =
        rides.map { "${it.line ?: it.name} ${it.start.scheduled.toString().substring(11, 16)}" }

    private fun plans() = requests.filter { it.url.encodedPath.endsWith("plan") }.map { it.url.parameters }

    @Test
    fun `an open journey finds what each ride could be swapped for, both ways`() =
        runTest(dispatcher) {
            val vm = opened()

            assertEquals(listOf("A 06:09", "330 06:25"), vm.journey.told())
            assertEquals(setOf(1, 3), vm.state.value.neighbours.keys)
            // MOTIS's own alternatives, in its order: earlier metros that still make the bus, later buses off the metro.
            assertEquals(listOf("A 06:06", "A 06:03", "A 06:00"), vm.options(1, later = false).departures())
            assertEquals(listOf("300 06:30", "X399 06:35", "330 06:55"), vm.options(3, later = true).departures())
            // The other way nothing fits around the rest: the whole journey is asked for again, a minute on,
            // while the bus is reached just as it leaves, so there is no earlier one to look for.
            assertEquals(listOf("A 06:12", "A 06:18", "A 06:30", "A 06:40"), vm.options(1, later = true).departures())
            assertEquals(
                SwapSide.None,
                vm.state.value.neighbours
                    .getValue(3)
                    .earlier,
            )
            val asked = plans().drop(1)
            assertEquals("2026-12-07T06:07:00Z", asked.single()["time"])
            assertEquals(
                "3",
                requests
                    .single {
                        it.url.encodedPath.endsWith(
                            "refresh-itinerary",
                        )
                    }.url.parameters["numLegAlternatives"],
            )
        }

    @Test
    fun `an alternative of MOTIS's own changes the ride and leaves the rest of the journey alone`() =
        runTest(dispatcher) {
            val vm = opened()
            val original = vm.journey

            vm.act(PlannerAction.SwapRide(1, vm.options(1, later = false).first()))
            advanceUntilIdle()

            assertEquals(listOf("A 06:06", "330 06:25"), vm.journey.told())
            assertEquals(original.legs.drop(3), vm.journey.legs.drop(3))
            assertEquals(1, vm.journey.transfers)
            assertNull(vm.journey.refreshId)
            assertEquals(
                original,
                vm.state.value.open
                    ?.original,
            )
            assertEquals(
                original.key,
                vm.state.value.open
                    ?.morphKey,
            )
        }

    @Test
    fun `a later first ride is the journey planned again, changes and all`() =
        runTest(dispatcher) {
            val vm = opened()

            vm.act(PlannerAction.SwapRide(1, vm.options(1, later = true).first()))
            advanceUntilIdle()

            // The 7:25 bus can't be made off the later metro: MOTIS found the 7:30 one.
            assertEquals(listOf("A 06:12", "300 06:30"), vm.journey.told())
            assertNotNull(vm.journey.refreshId)
        }

    @Test
    fun `a journey with a swapped ride plans on from the stop, or up to it for an earlier first one`() =
        runTest(dispatcher) {
            val vm = opened()
            vm.act(PlannerAction.SwapRide(1, vm.options(1, later = false).first()))
            advanceUntilIdle()
            val swapped = vm.journey
            val metro = swapped.rides.first()
            val bus = swapped.rides.last()

            // No id, so no alternatives of MOTIS's own: every side is a search around what's kept.
            val onward =
                plans().single {
                    it["fromPlace"] == bus.from.stopId && it["time"] == "2026-12-07T06:26:00Z"
                }
            assertEquals("50.1436,14.1036", onward["toPlace"])
            val upTo = plans().single { it["toPlace"] == metro.to.stopId }
            assertEquals("2026-12-07T06:19:00Z", upTo["time"])
            assertEquals("true", upTo["arriveBy"])

            val later = vm.options(3, later = true)
            assertEquals(listOf("300 06:30", "X399 06:35", "399 06:47", "330 06:55"), later.departures())
            // Up to the bus stop it is the journey as it was; from there, MOTIS's.
            assertEquals(
                swapped.legs.take(3),
                later
                    .first()
                    .journey.legs
                    .take(3),
            )
            assertEquals(listOf("A 06:06", "399 06:47", "606 07:13"), later[2].journey.told())
            assertEquals(2, later[2].journey.transfers)

            val earlier = vm.options(1, later = false)
            assertEquals(listOf("A 06:03", "A 06:00", "A 05:57", "A 05:54"), earlier.departures())
            assertEquals(
                swapped.legs.takeLast(3),
                earlier
                    .first()
                    .journey.legs
                    .takeLast(3),
            )
        }

    @Test
    fun `swiping back returns to the journey swiped away from, and the original can be had in one step`() =
        runTest(dispatcher) {
            val vm = opened()
            val original = vm.journey
            vm.act(PlannerAction.SwapRide(1, vm.options(1, later = false).first()))
            advanceUntilIdle()
            val first = vm.journey
            vm.act(PlannerAction.SwapRide(3, vm.options(3, later = true).first()))
            advanceUntilIdle()
            assertEquals(listOf("A 06:06", "300 06:30"), vm.journey.told())

            // The way back is the nearest neighbour on the other side.
            vm.act(PlannerAction.SwapRide(3, vm.options(3, later = false).first()))
            advanceUntilIdle()
            assertEquals(first, vm.journey)
            assertEquals(
                original,
                vm.state.value.open
                    ?.original,
            )
            vm.act(PlannerAction.SwapRide(1, vm.options(1, later = true).first()))
            advanceUntilIdle()
            assertEquals(original, vm.journey)
            assertNull(
                vm.state.value.open
                    ?.original,
            )

            vm.act(PlannerAction.SwapRide(3, vm.options(3, later = true)[1]))
            advanceUntilIdle()
            assertEquals(listOf("A 06:09", "X399 06:35"), vm.journey.told())
            vm.act(PlannerAction.RestoreOriginal)
            advanceUntilIdle()
            assertEquals(original, vm.journey)
            assertNull(
                vm.state.value.open
                    ?.original,
            )
            assertEquals(listOf("A 06:06", "A 06:03", "A 06:00"), vm.options(1, later = false).departures())
        }

    @Test
    fun `an earlier ride is only offered while its journey can still be set off on`() =
        runTest(dispatcher) {
            // Four minutes before the journey sets off on foot at 7:06.
            clock = Instant.parse("2026-12-07T06:02:00Z")
            val vm = opened()

            // The metro before means leaving at 7:03; the one before that, at 7:00, which is gone.
            assertEquals(listOf("A 06:06"), vm.options(1, later = false).departures())
            // Every journey with an earlier bus has left already: the end of the list.
            assertEquals(
                SwapSide.None,
                vm.state.value.neighbours
                    .getValue(3)
                    .earlier,
            )
            assertEquals(3, vm.options(3, later = true).size)
        }

    @Test
    fun `no swap of a later ride changes the rides before it`() =
        runTest(dispatcher) {
            val vm = opened()
            repeat(3) { step ->
                val before =
                    vm.journey.rides
                        .first()
                        .tripId
                listOf(false, true)
                    .mapNotNull {
                        vm.state.value.neighbours
                            .getValue(3)
                            .side(it) as? SwapSide.Found
                    }.flatMap { it.options }
                    .forEach { swap ->
                        assertEquals(
                            before,
                            swap.journey.rides
                                .first()
                                .tripId,
                        )
                    }
                // The metro first, then the bus twice.
                val index = if (step == 0) 1 else 3
                vm.act(PlannerAction.SwapRide(index, vm.options(index, later = step > 0).first()))
                advanceUntilIdle()
            }
        }

    @Test
    fun `after a missed change only what is still to leave is offered`() =
        runTest(dispatcher) {
            val vm = opened()
            clock = Instant.parse("2026-12-07T06:40:00Z")
            vm.act(PlannerAction.RetrySwaps)
            advanceUntilIdle()
            // MOTIS's own 6:30 and 6:35 are gone.
            assertEquals(listOf("330 06:55"), vm.options(3, later = true).departures())
        }

    @Test
    fun `nothing found is the end of the list, a failure can be tried again`() =
        runTest(dispatcher) {
            val vm = opened()
            failing = true
            vm.act(PlannerAction.SwapRide(1, vm.options(1, later = false).first()))
            advanceUntilIdle()
            assertEquals(
                SwapSide.Failed,
                vm.state.value.neighbours
                    .getValue(3)
                    .later,
            )
            // The way back needs no network.
            assertEquals(listOf("A 06:09"), vm.options(1, later = true).departures())

            failing = false
            vm.act(PlannerAction.RetrySwaps)
            advanceUntilIdle()
            assertEquals("300 06:30", vm.options(3, later = true).departures().first())

            // A swap that isn't on offer does nothing.
            val journey = vm.journey
            vm.act(PlannerAction.SwapRide(0, vm.options(3, later = true).first()))
            advanceUntilIdle()
            assertEquals(journey, vm.journey)
        }

    @Test
    fun `a swapped journey and its original come back after the app was killed`() =
        runTest(dispatcher) {
            val saved = SavedStateHandle()
            val vm = opened(saved)
            val original = vm.journey
            vm.act(PlannerAction.SwapRide(3, vm.options(3, later = true).first()))
            advanceUntilIdle()
            val swapped = vm.journey

            val back = viewModel(saved)
            advanceUntilIdle()

            assertEquals(swapped, back.journey)
            assertEquals(
                original,
                back.state.value.open
                    ?.original,
            )
            assertEquals(setOf(1, 3), back.state.value.neighbours.keys)
            back.act(PlannerAction.RestoreOriginal)
            advanceUntilIdle()
            assertEquals(original, back.journey)
        }

    private companion object {
        val SEARCHED: Instant = Instant.parse("2026-12-07T06:00:00Z")
    }
}

private object NoLocation : LocationRepository {
    override val allowed = MutableStateFlow(false)

    override suspend fun isEnabled() = false

    override fun recheck() = Unit

    override suspend fun lastKnown(): LatLon? = null

    override suspend fun current(): LatLon? = null
}

private object NoHistory : SearchHistoryStore {
    override fun searches(provider: String): Flow<List<PastSearch>> = flowOf(emptyList())

    override suspend fun add(
        provider: String,
        search: PastSearch,
    ) = Unit

    override suspend fun trim(
        oldest: Instant,
        keep: Int,
    ) = Unit

    override suspend fun delete(ids: Set<Long>) = Unit

    override suspend fun clear() = Unit
}

/** DataStore in memory: writes land before the test's clock moves on. */
private class SwapSettingsStore : DataStore<Preferences> {
    private val state = MutableStateFlow(emptyPreferences())
    override val data: StateFlow<Preferences> = state

    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
        transform(state.value).also { state.value = it }
}
