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
import cz.obehy.core.model.AppMode
import cz.obehy.core.model.Itinerary
import cz.obehy.core.model.JourneyQuery
import cz.obehy.core.model.LatLon
import cz.obehy.core.model.Leg
import cz.obehy.core.model.Mode
import cz.obehy.core.model.Place
import cz.obehy.core.model.PlaceKind
import cz.obehy.core.model.SavedJourney
import cz.obehy.core.model.SearchOptions
import cz.obehy.core.model.StopCall
import cz.obehy.core.model.Suggestion
import cz.obehy.core.model.TimePoint
import cz.obehy.core.model.TransportType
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.Duration
import java.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class PlannerViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val requests = mutableListOf<HttpRequestData>()
    private var failing = false

    /** Refreshes answer with the ride stripped of its trip, as MOTIS sometimes does. */
    private var stripped = false
    private var clock = Instant.parse("2026-11-03T08:00:00Z")
    private val location = FakeLocation()
    private val store = FakeHistoryStore()

    @get:Rule
    val folder = TemporaryFolder()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.viewModel(
        saved: SavedStateHandle = SavedStateHandle(),
    ): Pair<PlannerViewModel, SettingsRepository> {
        // The engine runs on the test's clock, so advanceUntilIdle() waits for answers too.
        val engine =
            MockEngine(
                MockEngineConfig().apply {
                    dispatcher = this@PlannerViewModelTest.dispatcher
                    addHandler { request ->
                        requests += request
                        val json = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                        when {
                            failing -> {
                                respond("{}", HttpStatusCode.ServiceUnavailable)
                            }

                            request.url.encodedPath.endsWith("map/stops") -> {
                                respond(MAP_STOPS, HttpStatusCode.OK, json)
                            }

                            request.url.encodedPath.endsWith("v6/trip") -> {
                                val tripId = request.url.parameters["tripId"]!!
                                respond(itinerary(tripId, minute = 10), HttpStatusCode.OK, json)
                            }

                            request.url.encodedPath.endsWith("refresh-itinerary") -> {
                                val tripId = request.url.parameters["itineraryId"]!!
                                respond(
                                    itinerary(tripId, minute = 10, late = 2, stripped = stripped),
                                    HttpStatusCode.OK,
                                    json,
                                )
                            }

                            else -> {
                                val page = request.url.parameters["pageCursor"] ?: "first"
                                respond(plan(page), HttpStatusCode.OK, json)
                            }
                        }
                    }
                },
            )
        val motis = MotisApi(apiClient(engine, MotisJson, "test")) { "https://motis.test/" }
        val settings = SettingsRepository(MemoryStore())
        val session = SessionStore(folder.root, settings, dispatcher, dispatcher)
        val viewModel =
            PlannerViewModel(
                saved,
                session,
                settings,
                PlaceRepository(motis, dispatcher),
                JourneyRepository(motis, dispatcher),
                TripRepository(motis, ObehyApi(apiClient(engine, ObehyJson, "test")), settings, dispatcher),
                location,
                SearchHistoryRepository(store, settings, session),
                dispatcher,
            )
        viewModel.now = { clock }
        backgroundScope.launch(dispatcher) { viewModel.state.collect {} }
        return viewModel to settings
    }

    private fun stop(id: String) = Place(id, id, null, PlaceKind.Stop, 0.0, 0.0)

    private fun PlannerViewModel.fill(vararg vias: String) {
        act(PlannerAction.Pick(PlaceTarget.From))
        act(PlannerAction.Choose(stop("A")))
        vias.forEachIndexed { i, via ->
            act(PlannerAction.Pick(PlaceTarget.Via(i)))
            act(PlannerAction.Choose(stop(via)))
        }
        act(PlannerAction.Pick(PlaceTarget.To))
        act(PlannerAction.Choose(stop("D")))
    }

    private fun allowLocation(fix: LatLon? = HERE) {
        location.fix = fix
        location.allowed.value = true
    }

    @Test
    fun `with the location allowed a search starts from my location, and a new search does too`() =
        runTest(dispatcher) {
            allowLocation()
            val (vm, _) = viewModel()
            advanceUntilIdle()
            assertEquals(
                PlaceKind.MyLocation,
                vm.state.value.query.from
                    ?.kind,
            )
            assertFalse(vm.state.value.canReset)

            vm.act(PlannerAction.Pick(PlaceTarget.From))
            vm.act(PlannerAction.Choose(stop("A")))
            advanceUntilIdle()
            assertTrue(vm.state.value.canReset)

            vm.act(PlannerAction.Reset)
            advanceUntilIdle()
            assertEquals(
                PlaceKind.MyLocation,
                vm.state.value.query.from
                    ?.kind,
            )
        }

    @Test
    fun `without the location nothing is filled in`() =
        runTest(dispatcher) {
            val (vm, _) = viewModel()
            advanceUntilIdle()

            assertEquals(null, vm.state.value.query.from)
        }

    @Test
    fun `my location swapped to the destination is not filled in again as the start`() =
        runTest(dispatcher) {
            allowLocation()
            val (vm, _) = viewModel()
            advanceUntilIdle()

            vm.act(PlannerAction.Swap)
            vm.act(PlannerAction.Reset)
            vm.act(PlannerAction.Swap)
            location.allowed.value = false
            location.allowed.value = true
            advanceUntilIdle()

            assertEquals(null, vm.state.value.query.from)
            assertEquals(
                PlaceKind.MyLocation,
                vm.state.value.query.to
                    ?.kind,
            )
        }

    @Test
    fun `a search from my location sends a fresh fix, and later pages keep that start`() =
        runTest(dispatcher) {
            allowLocation()
            val (vm, _) = viewModel()
            advanceUntilIdle()
            vm.act(PlannerAction.Pick(PlaceTarget.To))
            vm.act(PlannerAction.Choose(stop("D")))

            vm.act(PlannerAction.Search)
            advanceUntilIdle()
            location.fix = LatLon(1.0, 2.0)
            vm.act(PlannerAction.Later)
            advanceUntilIdle()

            val sent = requests.filter { it.url.parameters["fromPlace"] != null }
            assertEquals(listOf("50.08,14.43", "50.08,14.43"), sent.map { it.url.parameters["fromPlace"] })
        }

    @Test
    fun `no fix says so instead of searching`() =
        runTest(dispatcher) {
            allowLocation(fix = null)
            val (vm, _) = viewModel()
            advanceUntilIdle()
            vm.act(PlannerAction.Pick(PlaceTarget.To))
            vm.act(PlannerAction.Choose(stop("D")))

            vm.act(PlannerAction.Search)
            advanceUntilIdle()

            assertEquals(Results.NoLocation, vm.state.value.results)
            assertTrue(requests.isEmpty())
        }

    @Test
    fun `the picker shows nearby stops, or asks for what is missing`() =
        runTest(dispatcher) {
            val (vm, _) = viewModel()
            vm.act(PlannerAction.Pick(PlaceTarget.From))
            advanceUntilIdle()
            assertEquals(
                NearbyStatus.NeedsPermission,
                vm.state.value.placeSearch
                    ?.nearbyStatus,
            )

            allowLocation()
            vm.act(PlannerAction.CheckLocation)
            advanceUntilIdle()
            val search = vm.state.value.placeSearch
            assertEquals(NearbyStatus.Ready, search?.nearbyStatus)
            assertEquals(listOf("Muzeum"), search?.nearby?.map { it.place.name })

            vm.act(PlannerAction.ClosePlaceSearch)
            location.enabled = false
            clock += Duration.ofMinutes(3)
            vm.act(PlannerAction.Pick(PlaceTarget.From))
            advanceUntilIdle()
            assertEquals(
                NearbyStatus.Off,
                vm.state.value.placeSearch
                    ?.nearbyStatus,
            )
        }

    private fun stopRequests() = requests.count { it.url.encodedPath.endsWith("map/stops") }

    @Test
    fun `stops fetched ahead are there the moment the picker opens`() =
        runTest(dispatcher) {
            allowLocation()
            val (vm, _) = viewModel()
            vm.act(PlannerAction.CheckLocation)
            advanceUntilIdle()
            val fetched = stopRequests()

            vm.act(PlannerAction.Pick(PlaceTarget.From))
            runCurrent()

            assertEquals(
                NearbyStatus.Ready,
                vm.state.value.placeSearch
                    ?.nearbyStatus,
            )
            assertEquals(
                listOf("Muzeum"),
                vm.state.value.placeSearch
                    ?.nearby
                    ?.map { it.place.name },
            )
            assertEquals(fetched, stopRequests())
        }

    @Test
    fun `opening before the stops have come waits for that same fetch`() =
        runTest(dispatcher) {
            allowLocation()
            val fix = CompletableDeferred<Unit>()
            location.waitFor = fix
            val (vm, _) = viewModel()
            vm.act(PlannerAction.CheckLocation)
            vm.act(PlannerAction.Pick(PlaceTarget.From))
            advanceUntilIdle()
            assertEquals(
                NearbyStatus.Loading,
                vm.state.value.placeSearch
                    ?.nearbyStatus,
            )

            fix.complete(Unit)
            advanceUntilIdle()

            assertEquals(
                NearbyStatus.Ready,
                vm.state.value.placeSearch
                    ?.nearbyStatus,
            )
            assertEquals(1, location.fixes)
        }

    @Test
    fun `stops from a while ago are fetched again`() =
        runTest(dispatcher) {
            allowLocation()
            val (vm, _) = viewModel()
            vm.act(PlannerAction.CheckLocation)
            advanceUntilIdle()
            val fetched = stopRequests()

            clock += Duration.ofMinutes(3)
            vm.act(PlannerAction.Pick(PlaceTarget.From))
            advanceUntilIdle()

            assertEquals(
                NearbyStatus.Ready,
                vm.state.value.placeSearch
                    ?.nearbyStatus,
            )
            assertTrue(stopRequests() > fetched)
        }

    @Test
    fun `stops from another provider are not kept`() =
        runTest(dispatcher) {
            allowLocation()
            val (vm, settings) = viewModel()
            settings.setMode(AppMode.TransitousEnriched)
            advanceUntilIdle()
            vm.act(PlannerAction.CheckLocation)
            advanceUntilIdle()
            val fetched = stopRequests()

            settings.setMode(AppMode.Obehy)
            advanceUntilIdle()
            vm.act(PlannerAction.Pick(PlaceTarget.From))
            advanceUntilIdle()

            assertTrue(stopRequests() > fetched)
        }

    @Test
    fun `journeys from another server go, the search stays to be run again`() =
        runTest(dispatcher) {
            val (vm, settings) = viewModel()
            settings.setMode(AppMode.Obehy)
            advanceUntilIdle()
            vm.fill()
            vm.act(PlannerAction.Search)
            advanceUntilIdle()
            val picked = (vm.state.value.results as Results.Loaded).itineraries.first()
            vm.act(PlannerAction.Select(picked))
            val query = vm.state.value.query

            settings.setMode(AppMode.TransitousEnriched)
            advanceUntilIdle()

            assertEquals(Results.Idle, vm.state.value.results)
            assertEquals(null, vm.state.value.open)
            assertEquals(query, vm.state.value.query)
        }

    @Test
    fun `nearby stops are only for the start`() =
        runTest(dispatcher) {
            allowLocation()
            val (vm, _) = viewModel()
            advanceUntilIdle()

            vm.act(PlannerAction.Pick(PlaceTarget.To))
            advanceUntilIdle()
            assertEquals(
                emptyList<Any>(),
                vm.state.value.placeSearch
                    ?.nearby,
            )
            vm.act(PlannerAction.ClosePlaceSearch)
            vm.act(PlannerAction.Pick(PlaceTarget.Via(0)))
            advanceUntilIdle()

            assertEquals(
                emptyList<Any>(),
                vm.state.value.placeSearch
                    ?.nearby,
            )
            assertTrue(requests.none { it.url.encodedPath.endsWith("map/stops") })
        }

    @Test
    fun `a search that finds journeys is remembered, one that fails is not`() =
        runTest(dispatcher) {
            val (vm, _) = viewModel()
            vm.fill()

            failing = true
            vm.act(PlannerAction.Search)
            advanceUntilIdle()
            assertTrue(store.rows.value.isEmpty())

            failing = false
            vm.act(PlannerAction.Search)
            advanceUntilIdle()
            assertEquals(listOf("A>D"), store.rows.value.map { "${it.from.id}>${it.to.id}" })
        }

    /** Two rides at 09:00: the first gets in at 09:30, [late] minutes late; the second leaves at 09:40. */
    private fun twoRides(late: Long): Itinerary {
        fun time(
            minute: Long,
            delay: Long = 0,
        ): TimePoint {
            val planned = Instant.parse("2026-11-03T09:00:00Z").plus(Duration.ofMinutes(minute))
            return TimePoint(planned, planned.plus(Duration.ofMinutes(delay)), realtime = delay != 0L)
        }

        fun call(name: String) = StopCall(name, "stop-$name", null, null, null, null, position = LatLon(1.0, 2.0))

        fun ride(
            from: String,
            to: String,
            start: TimePoint,
            end: TimePoint,
        ) = Leg.Transit(
            Mode.Tram,
            call(from),
            call(to),
            start,
            end,
            name = "22",
            line = null,
            headsign = null,
            agency = null,
            color = null,
            textColor = null,
            accessible = null,
            cancelled = false,
            tripId = "trip-$from",
        )
        return Itinerary(
            listOf(ride("A", "B", time(0), time(30, late)), ride("B", "D", time(40), time(70))),
            transfers = 1,
        )
    }

    @Test
    fun `replanning a missed change offers ways on from that stop over the journey, leaving the history alone`() =
        runTest(dispatcher) {
            val (vm, _) = viewModel()
            vm.fill("C")
            vm.act(PlannerAction.Search)
            advanceUntilIdle()
            val missed = twoRides(late = 15)
            vm.act(PlannerAction.Select(missed))
            advanceUntilIdle()
            val searched = vm.state.value.query

            vm.act(PlannerAction.Replan)
            advanceUntilIdle()

            // The journey and the search stay as they were; the ways on come beside them.
            val state = vm.state.value
            assertEquals(missed, state.open?.itinerary)
            assertEquals(searched, state.query)
            val alternatives = requireNotNull(state.alternatives)
            assertEquals("B", alternatives.from)
            assertEquals(Instant.parse("2026-11-03T09:45:00Z"), alternatives.after)
            assertEquals(Instant.parse("2026-11-03T10:10:00Z"), alternatives.arriving)
            assertEquals("stop-B", alternatives.query.from?.routingRef)
            assertEquals("D", alternatives.query.to?.id)
            assertTrue(alternatives.query.vias.isEmpty())
            assertEquals("stop-B", requests.last { it.url.encodedPath.endsWith("plan") }.url.parameters["fromPlace"])
            assertEquals(1, store.rows.value.size)

            // Taking one makes it the journey, from that stop on.
            val way = requireNotNull(alternatives.found).itineraries.first()
            vm.act(PlannerAction.TakeAlternative(way))
            advanceUntilIdle()
            val taken = vm.state.value
            assertEquals(way, taken.open?.itinerary)
            assertEquals(null, taken.alternatives)
            assertEquals("stop-B", taken.query.from?.routingRef)
            assertEquals(1, store.rows.value.size)
        }

    @Test
    fun `a journey that still works has nothing to replan`() =
        runTest(dispatcher) {
            val (vm, _) = viewModel()
            vm.fill()
            vm.act(PlannerAction.Search)
            advanceUntilIdle()
            val fine = twoRides(late = 0)
            vm.act(PlannerAction.Select(fine))
            advanceUntilIdle()

            vm.act(PlannerAction.Replan)
            advanceUntilIdle()

            assertEquals(
                fine,
                vm.state.value.open
                    ?.itinerary,
            )
        }

    @Test
    fun `my location is remembered with where the phone was`() =
        runTest(dispatcher) {
            allowLocation()
            val (vm, _) = viewModel()
            advanceUntilIdle()
            vm.act(PlannerAction.Pick(PlaceTarget.To))
            vm.act(PlannerAction.Choose(stop("D")))

            vm.act(PlannerAction.Search)
            advanceUntilIdle()

            val from =
                store.rows.value
                    .single()
                    .from
            assertEquals(PlaceKind.MyLocation, from.kind)
            assertEquals(HERE, from.position)
        }

    @Test
    fun `a suggestion searches at once, and forgetting it takes it away`() =
        runTest(dispatcher) {
            store.rows.value = listOf(PastSearch(1, clock, stop("A"), stop("D")))
            val (vm, _) = viewModel()
            advanceUntilIdle()
            val suggestion: Suggestion =
                vm.state.value.suggestions
                    .single()

            vm.act(PlannerAction.UseSuggestion(suggestion))
            advanceUntilIdle()
            assertEquals(
                "A",
                vm.state.value.query.from
                    ?.id,
            )
            assertEquals(
                "D",
                vm.state.value.query.to
                    ?.id,
            )
            assertTrue(vm.state.value.results is Results.Loaded)

            vm.act(PlannerAction.ForgetSuggestion(suggestion))
            advanceUntilIdle()
            assertTrue(
                vm.state.value.suggestions
                    .none { it.to.id == "D" && it.searches.contains(1) },
            )
        }

    @Test
    fun `the picker offers your places, and forgetting one drops it`() =
        runTest(dispatcher) {
            store.rows.value = listOf(PastSearch(1, clock, stop("A"), stop("D")))
            val (vm, _) = viewModel()

            vm.act(PlannerAction.Pick(PlaceTarget.To))
            advanceUntilIdle()
            val recents =
                vm.state.value.placeSearch
                    ?.recents
                    .orEmpty()
            assertEquals(listOf("D", "A"), recents.map { it.id })

            vm.act(PlannerAction.ForgetPlace(recents.first()))
            advanceUntilIdle()
            assertEquals(
                listOf("A"),
                vm.state.value.placeSearch
                    ?.recents
                    ?.map { it.id },
            )
            assertTrue(store.rows.value.isEmpty())
        }

    @Test
    fun `swapping reverses the route without searching before the first search`() =
        runTest(dispatcher) {
            val (vm, _) = viewModel()
            vm.fill("B", "C")

            vm.act(PlannerAction.Swap)
            advanceUntilIdle()

            val query = vm.state.value.query
            assertEquals(
                listOf("D", "C", "B", "A"),
                listOfNotNull(query.from).map { it.id } + query.vias.map { it.id } +
                    listOfNotNull(query.to).map { it.id },
            )
            assertTrue(requests.isEmpty())
        }

    @Test
    fun `a search loads journeys, later ones are added and the vias are sent`() =
        runTest(dispatcher) {
            val (vm, _) = viewModel()
            vm.fill("B")

            vm.act(PlannerAction.Search)
            advanceUntilIdle()
            vm.act(PlannerAction.Later)
            advanceUntilIdle()

            val results = vm.state.value.results as Results.Loaded
            assertEquals(2, results.itineraries.size)
            assertEquals("next-next-first", results.laterCursor)
            assertEquals("B", requests.first().url.parameters["via"])
            assertEquals("next-first", requests.last().url.parameters["pageCursor"])
        }

    @Test
    fun `later journeys that fail to load say so, and asking again clears it`() =
        runTest(dispatcher) {
            val (vm, _) = viewModel()
            vm.fill()
            vm.act(PlannerAction.Search)
            advanceUntilIdle()

            failing = true
            vm.act(PlannerAction.Later)
            advanceUntilIdle()

            val failed = vm.state.value.results as Results.Loaded
            assertTrue(failed.moreFailed)
            assertTrue(!failed.moreEarlier)
            assertTrue(!failed.loadingMore)
            assertEquals(1, failed.itineraries.size)
            assertEquals("next-first", failed.laterCursor)

            failing = false
            vm.act(PlannerAction.Later)
            advanceUntilIdle()

            val results = vm.state.value.results as Results.Loaded
            assertTrue(!results.moreFailed)
            assertEquals(2, results.itineraries.size)
        }

    @Test
    fun `back from the results keeps what was typed`() =
        runTest(dispatcher) {
            val (vm, _) = viewModel()
            vm.fill("B")
            vm.act(PlannerAction.Search)
            advanceUntilIdle()
            val query = vm.state.value.query

            vm.act(PlannerAction.CloseResults)
            advanceUntilIdle()

            assertEquals(Results.Idle, vm.state.value.results)
            assertEquals(query, vm.state.value.query)
            assertEquals(1, requests.size)
        }

    @Test
    fun `options are remembered and journeys on screen are searched again with them`() =
        runTest(dispatcher) {
            val (vm, settings) = viewModel()
            vm.fill()
            vm.act(PlannerAction.Search)
            advanceUntilIdle()

            val options = SearchOptions(lowFloor = true, types = setOf(TransportType.Tram))
            vm.act(PlannerAction.SetOptions(options))
            advanceUntilIdle()

            assertEquals(options, settings.searchOptions.first())
            assertEquals(options, vm.state.value.options)
            assertEquals(2, requests.size)
            assertEquals("WHEELCHAIR", requests.last().url.parameters["pedestrianProfile"])
        }

    @Test
    fun `a failed search says so`() =
        runTest(dispatcher) {
            val (vm, _) = viewModel()
            vm.fill()
            failing = true

            vm.act(PlannerAction.Search)
            advanceUntilIdle()

            assertEquals(Results.Failed, vm.state.value.results)
        }

    @Test
    fun `a new search clears the places and results but keeps the options`() =
        runTest(dispatcher) {
            val (vm, _) = viewModel()
            vm.act(PlannerAction.SetOptions(SearchOptions(lowFloor = true)))
            vm.fill("B")
            vm.act(PlannerAction.Search)
            advanceUntilIdle()

            vm.act(PlannerAction.Reset)
            advanceUntilIdle()

            val state = vm.state.value
            assertEquals(JourneyQuery(), state.query)
            assertEquals(Results.Idle, state.results)
            assertTrue(state.options.lowFloor)
            assertTrue(!state.canReset)
        }

    @Test
    fun `refreshing the open journey brings fresh times to it and to its card`() =
        runTest(dispatcher) {
            val (vm, _) = viewModel()
            vm.fill()
            vm.act(PlannerAction.Search)
            advanceUntilIdle()
            val picked = (vm.state.value.results as Results.Loaded).itineraries.first()
            vm.act(PlannerAction.Select(picked))
            clock = clock.plusSeconds(90)

            vm.act(PlannerAction.Refresh)
            advanceUntilIdle()

            val open = vm.state.value.open!!
            assertEquals(2L, open.itinerary.start.delayMinutes)
            assertEquals(clock, open.fetchedAt)
            // Asked for its times alone: opening it also asked what its ride could be swapped for.
            val refresh =
                requests.last {
                    it.url.encodedPath.endsWith("refresh-itinerary") && it.url.parameters["numLegAlternatives"] == null
                }
            assertEquals(picked.refreshId, refresh.url.parameters["itineraryId"])
            val card = (vm.state.value.results as Results.Loaded).itineraries.first()
            assertEquals(2L, card.start.delayMinutes)
        }

    @Test
    fun `the ride being watched asks for its times again at once, then every half minute`() =
        runTest(dispatcher) {
            val (vm, _) = viewModel()
            vm.fill()
            vm.act(PlannerAction.Search)
            advanceUntilIdle()
            val picked = (vm.state.value.results as Results.Loaded).itineraries.first()
            vm.act(PlannerAction.Select(picked))
            advanceUntilIdle()
            val ride = picked.legs.filterIsInstance<Leg.Transit>().single()
            val asked = { requests.count { it.url.encodedPath.endsWith("v6/trip") } }
            // Fetched ahead when the journey opened.
            assertEquals(1, asked())

            backgroundScope.launch(dispatcher) { vm.watchRide(ride) }
            runCurrent()
            assertEquals(2, asked())
            assertEquals(
                ride.tripId,
                vm.state.value.watched
                    ?.ride
                    ?.tripId,
            )

            advanceTimeBy(29_000)
            runCurrent()
            assertEquals(2, asked())
            advanceTimeBy(2_000)
            runCurrent()
            assertEquals(3, asked())
        }

    @Test
    fun `a failed refresh keeps the journey and says it is not fresh`() =
        runTest(dispatcher) {
            val (vm, _) = viewModel()
            vm.fill()
            vm.act(PlannerAction.Search)
            advanceUntilIdle()
            val picked = (vm.state.value.results as Results.Loaded).itineraries.first()
            vm.act(PlannerAction.Select(picked))
            failing = true

            vm.act(PlannerAction.Refresh)
            advanceUntilIdle()

            val open = vm.state.value.open!!
            assertEquals(picked, open.itinerary)
            assertTrue(open.failed)
            assertEquals(Instant.parse("2026-11-03T08:00:00Z"), open.fetchedAt)
        }

    @Test
    fun `a refresh that comes back stripped of its trip is not taken`() =
        runTest(dispatcher) {
            val (vm, _) = viewModel()
            vm.fill()
            vm.act(PlannerAction.Search)
            advanceUntilIdle()
            val picked = (vm.state.value.results as Results.Loaded).itineraries.first()
            vm.act(PlannerAction.Select(picked))
            stripped = true

            vm.act(PlannerAction.Refresh)
            advanceUntilIdle()

            val open = vm.state.value.open!!
            assertEquals(picked, open.itinerary)
            assertTrue(open.failed)
            assertTrue(open.gone)
        }

    @Test
    fun `a saved journey opens as it was kept, its ends filled in, and says when it can't be refreshed`() =
        runTest(dispatcher) {
            val (vm, _) = viewModel()
            val kept = Instant.parse("2026-11-02T20:00:00Z")
            val saved = SavedJourney(twoRides(late = 0), stop("A"), stop("D"), kept, kept)

            vm.act(PlannerAction.OpenSaved(saved))
            advanceUntilIdle()

            val state = vm.state.value
            assertEquals(OpenJourney(saved.itinerary, kept), state.open)
            assertEquals(JourneyQuery(stop("A"), stop("D")), state.query)
            assertEquals(Results.Idle, state.results)

            // Offline it stays as it was kept, and nothing says it's gone.
            failing = true
            vm.act(PlannerAction.Refresh)
            advanceUntilIdle()
            val offline = vm.state.value.open!!
            assertEquals(saved.itinerary, offline.itinerary)
            assertTrue(offline.failed)
            assertFalse(offline.gone)
        }

    @Test
    fun `refreshing the results looks each journey up again and moves their age`() =
        runTest(dispatcher) {
            val (vm, _) = viewModel()
            vm.fill()
            vm.act(PlannerAction.Search)
            advanceUntilIdle()
            clock = clock.plusSeconds(300)

            vm.act(PlannerAction.RefreshResults)
            advanceUntilIdle()

            val results = vm.state.value.results as Results.Loaded
            assertEquals(clock, results.fetchedAt)
            assertTrue(!results.refreshing)
            assertEquals(
                2L,
                results.itineraries
                    .single()
                    .start.delayMinutes,
            )
            assertTrue(
                requests
                    .last()
                    .url.encodedPath
                    .endsWith("refresh-itinerary"),
            )
        }

    @Test
    fun `coming back after being killed finds the journey as it was, without asking the network`() =
        runTest(dispatcher) {
            val saved = SavedStateHandle()
            val (vm, _) = viewModel(saved)
            vm.fill()
            vm.act(PlannerAction.Search)
            advanceUntilIdle()
            val loaded = vm.state.value.results as Results.Loaded
            vm.act(PlannerAction.Select(loaded.itineraries.single()))
            advanceUntilIdle()
            val before = vm.state.value
            clock = clock.plusSeconds(180)
            requests.clear()

            failing = true
            val (back, _) = viewModel(saved)
            assertTrue(back.state.value.restoring)
            advanceUntilIdle()

            val after = back.state.value
            assertFalse(after.restoring)
            assertEquals(before.query, after.query)
            assertEquals(before.results, after.results)
            assertEquals(before.open, after.open)
            assertEquals(
                loaded.fetchedAt,
                after.open?.fetchedAt,
            )
            // The search isn't run again; only the rides' neighbours are looked for, which carry a time.
            assertTrue(requests.none { it.url.encodedPath.endsWith("plan") && it.url.parameters["time"] == null })
        }

    @Test
    fun `starting afresh forgets the last session`() =
        runTest(dispatcher) {
            val (vm, _) = viewModel()
            vm.fill()
            vm.act(PlannerAction.Search)
            advanceUntilIdle()

            val fresh = SavedStateHandle()
            viewModel(fresh)
            advanceUntilIdle()
            val (back, _) = viewModel(fresh)
            advanceUntilIdle()

            assertEquals(Results.Idle, back.state.value.results)
            assertEquals(JourneyQuery(), back.state.value.query)
        }

    @Test
    fun `coming back with nothing saved is a new search`() =
        runTest(dispatcher) {
            val (vm, _) = viewModel(SavedStateHandle(mapOf("planner" to true)))
            assertTrue(vm.state.value.restoring)
            advanceUntilIdle()

            assertFalse(vm.state.value.restoring)
            assertEquals(Results.Idle, vm.state.value.results)
        }

    @Test
    fun `a search cut short by being killed runs again`() =
        runTest(dispatcher) {
            val saved = SavedStateHandle()
            val (vm, _) = viewModel(saved)
            failing = true
            vm.fill()
            vm.act(PlannerAction.Search)
            advanceUntilIdle()
            assertEquals(Results.Failed, vm.state.value.results)

            failing = false
            val (back, _) = viewModel(saved)
            advanceUntilIdle()

            assertTrue(back.state.value.results is Results.Loaded)
        }

    @Test
    fun `what was under way is not under way when coming back`() {
        val itinerary = Itinerary(emptyList(), 0)
        val state =
            PlannerState(
                results = Results.Loaded(listOf(itinerary), null, null, clock, loadingMore = true, refreshing = true),
                open = OpenJourney(itinerary, clock, refreshing = true),
            )

        val snapshot = state.toSnapshot()

        assertFalse(snapshot.loaded!!.refreshing)
        assertFalse(snapshot.loaded!!.loadingMore)
        assertFalse(snapshot.open!!.refreshing)
    }

    @Test
    fun `the place being picked comes back with what was typed`() =
        runTest(dispatcher) {
            val saved = SavedStateHandle()
            val (vm, _) = viewModel(saved)
            vm.act(PlannerAction.Pick(PlaceTarget.Via(0)))
            vm.act(PlannerAction.Type("Mus"))
            advanceUntilIdle()

            val (back, _) = viewModel(saved)
            advanceUntilIdle()

            assertEquals(
                PlaceTarget.Via(0),
                back.state.value.placeSearch
                    ?.target,
            )
            assertEquals(
                "Mus",
                back.state.value.placeSearch
                    ?.text,
            )
        }

    private fun plan(page: String): String =
        """{"itineraries":[${itinerary("trip-$page", minute = if (page == "first") 10 else 20)}],
            "previousPageCursor":"prev-$page","nextPageCursor":"next-$page"}"""

    /** A journey on one tram, trip [tripId], at 08:[minute], [late] minutes late by realtime data. */
    private fun itinerary(
        tripId: String,
        minute: Int,
        late: Int = 0,
        stripped: Boolean = false,
    ): String {
        val start = "2026-11-03T08:$minute:00Z"
        val end = "2026-11-03T08:${minute + 30}:00Z"
        val actual = "2026-11-03T08:${minute + late}:00Z"
        return """
            {"id":"$tripId","duration":1800,"startTime":"$actual","endTime":"$end","transfers":0,"legs":[
              {"mode":"TRAM","from":{"name":"A","lat":0,"lon":0},"to":{"name":"D","lat":0,"lon":0},"duration":1800,
               "startTime":"$actual","endTime":"$end","scheduledStartTime":"$start","scheduledEndTime":"$end",
               "realTime":${late > 0},${if (stripped) "" else "\"tripId\":\"$tripId\","}"displayName":"22","routeShortName":"22"}]}
            """.trimIndent()
    }
}

/** DataStore in memory: writes land before the test's clock moves on. */
private val HERE = LatLon(50.08, 14.43)

private const val MAP_STOPS =
    """[{"name":"Muzeum","stopId":"cz-PID_U400Z1P","lat":50.0795,"lon":14.4305,"modes":["SUBWAY"]}]"""

private class FakeLocation : LocationRepository {
    var fix: LatLon? = null

    /** Holds a fix back until the test lets it through. */
    var waitFor: CompletableDeferred<Unit>? = null
    var fixes = 0
    override val allowed = MutableStateFlow(false)
    var enabled = true

    override suspend fun isEnabled() = enabled

    override fun recheck() = Unit

    override suspend fun lastKnown(): LatLon? = fix

    override suspend fun current(): LatLon? {
        fixes++
        waitFor?.await()
        return fix
    }
}

private class FakeHistoryStore : SearchHistoryStore {
    val rows = MutableStateFlow<List<PastSearch>>(emptyList())

    override fun searches(provider: String): Flow<List<PastSearch>> = rows.map { it.sortedByDescending(PastSearch::at) }

    override suspend fun add(
        provider: String,
        search: PastSearch,
    ) {
        rows.value += search.copy(id = rows.value.size + 1L)
    }

    override suspend fun trim(
        oldest: Instant,
        keep: Int,
    ) = Unit

    override suspend fun delete(ids: Set<Long>) {
        rows.value = rows.value.filter { it.id !in ids }
    }

    override suspend fun clear() {
        rows.value = emptyList()
    }
}

private class MemoryStore : DataStore<Preferences> {
    private val state = MutableStateFlow(emptyPreferences())
    override val data: StateFlow<Preferences> = state

    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
        transform(state.value).also {
            state.value =
                it
        }
}
