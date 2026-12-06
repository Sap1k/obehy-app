package cz.obehy.feature.planner

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import cz.obehy.core.data.PinnedRouteRepository
import cz.obehy.core.data.PinnedRouteStore
import cz.obehy.core.data.SavedJourneyRepository
import cz.obehy.core.data.SavedJourneyStore
import cz.obehy.core.data.SettingsRepository
import cz.obehy.core.model.Experiment
import cz.obehy.core.model.Itinerary
import cz.obehy.core.model.JourneyQuery
import cz.obehy.core.model.Leg
import cz.obehy.core.model.Mode
import cz.obehy.core.model.PinnedRoute
import cz.obehy.core.model.Place
import cz.obehy.core.model.PlaceKind
import cz.obehy.core.model.SavedJourney
import cz.obehy.core.model.StopCall
import cz.obehy.core.model.Suggestion
import cz.obehy.core.model.TimePoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Duration
import java.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class SavedViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val journeyStore = MemoryJourneys()
    private val settings = SettingsRepository(MemorySettings())
    private var clock = Instant.parse("2026-12-06T20:00:00Z")
    private val a = Place("a", "A", null, PlaceKind.Stop, 50.0, 14.0)
    private val b = Place("b", "B", null, PlaceKind.Stop, 50.1, 14.1)

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.viewModel(): SavedViewModel {
        val viewModel =
            SavedViewModel(
                SavedJourneyRepository(journeyStore, settings),
                PinnedRouteRepository(MemoryRoutes(), settings),
                settings,
            )
        viewModel.now = { clock }
        backgroundScope.launch(dispatcher) { viewModel.state.collect {} }
        return viewModel
    }

    private fun open(
        trip: String,
        inHours: Long,
        late: Long = 0,
    ) = OpenJourney(journey(trip, clock.plus(Duration.ofHours(inHours)), late), fetchedAt = clock)

    @Test
    fun `the bookmark saves the open journey with its ends, and lets go of it again`() =
        runTest(dispatcher) {
            val vm = viewModel()
            val tomorrow = open("t1", inHours = 12)

            vm.toggle(tomorrow, JourneyQuery(a, b))
            advanceUntilIdle()

            val saved =
                vm.state.value.upcoming
                    .single()
            assertEquals(tomorrow.itinerary, saved.itinerary)
            assertEquals(a to b, saved.from to saved.to)
            assertTrue(vm.state.value.isSaved(tomorrow.itinerary))

            vm.toggle(tomorrow, JourneyQuery(a, b))
            advanceUntilIdle()
            assertTrue(
                vm.state.value.upcoming
                    .isEmpty(),
            )
            assertFalse(vm.state.value.isSaved(tomorrow.itinerary))
        }

    @Test
    fun `what's ahead comes next to leave first, what's over moves down as time goes by, the latest three`() =
        runTest(dispatcher) {
            val vm = viewModel()
            listOf("in5" to 5L, "in2" to 2L, "ago3" to -3L, "ago30" to -30L, "ago50" to -50L, "ago70" to -70L)
                .forEach { (trip, hours) -> vm.toggle(open(trip, hours), JourneyQuery(a, b)) }
            advanceUntilIdle()

            assertEquals(
                listOf("in2", "in5"),
                vm.state.value.upcoming
                    .map { it.key },
            )
            assertEquals(
                listOf("ago3", "ago30", "ago50"),
                vm.state.value.earlier
                    .map { it.key },
            )
            assertTrue(vm.state.value.isSaved(open("ago70", -70).itinerary))

            clock = clock.plus(Duration.ofHours(4))
            vm.tick()
            advanceUntilIdle()
            assertEquals(
                listOf("in5"),
                vm.state.value.upcoming
                    .map { it.key },
            )
            assertEquals(
                listOf("in2", "ago3", "ago30"),
                vm.state.value.earlier
                    .map { it.key },
            )
        }

    @Test
    fun `a removed journey can be put back, and a saved one takes a refresh's times`() =
        runTest(dispatcher) {
            val vm = viewModel()
            vm.toggle(open("t1", inHours = 2), JourneyQuery(a, b))
            advanceUntilIdle()
            val saved =
                vm.state.value.upcoming
                    .single()

            vm.remove(saved)
            advanceUntilIdle()
            assertTrue(
                vm.state.value.upcoming
                    .isEmpty(),
            )

            vm.restore(saved)
            advanceUntilIdle()
            assertEquals(listOf(saved), vm.state.value.upcoming)

            vm.keep(open("t1", inHours = 2, late = 6))
            vm.keep(open("never-saved", inHours = 2))
            advanceUntilIdle()
            assertEquals(
                6L,
                vm.state.value.upcoming
                    .single()
                    .itinerary.worstDelayMinutes,
            )
        }

    @Test
    fun `a pinned route is found for its search, hides its suggestion, and unpins by the same star`() =
        runTest(dispatcher) {
            val vm = viewModel()
            vm.togglePin(a, b)
            advanceUntilIdle()

            val state = vm.state.value
            assertEquals(listOf(PinnedRoute(a, b)), state.pinned)
            assertNotNull(state.pinOf(JourneyQuery(a, b)))
            assertNull(state.pinOf(JourneyQuery(b, a)))
            assertNull(state.pinOf(JourneyQuery(a, null)))
            val back = Suggestion(b, a, setOf(2))
            assertEquals(listOf(back), state.notPinned(listOf(Suggestion(a, b, setOf(1)), back)))

            vm.togglePin(a, b)
            advanceUntilIdle()
            assertTrue(
                vm.state.value.pinned
                    .isEmpty(),
            )
        }

    @Test
    fun `the picture's variant is the one picked in the settings`() =
        runTest(dispatcher) {
            val vm = viewModel()
            advanceUntilIdle()
            assertEquals("A", vm.state.value.shareCard)

            settings.setVariant(Experiment.ShareCard, "B")
            advanceUntilIdle()
            assertEquals("B", vm.state.value.shareCard)
        }

    private fun journey(
        trip: String,
        start: Instant,
        late: Long,
    ): Itinerary {
        fun time(at: Instant) = TimePoint(at, at.plus(Duration.ofMinutes(late)), realtime = late != 0L)

        fun call(name: String) = StopCall(name, "stop-$name", null, null, null, null)
        val ride =
            Leg.Transit(
                Mode.Tram,
                call("A"),
                call("B"),
                time(start),
                time(start.plus(Duration.ofHours(1))),
                name = "22",
                line = null,
                headsign = null,
                agency = null,
                color = null,
                textColor = null,
                accessible = null,
                cancelled = false,
                tripId = trip,
            )
        return Itinerary(listOf(ride), transfers = 0)
    }
}

private class MemoryJourneys : SavedJourneyStore {
    private val rows = MutableStateFlow<List<SavedJourney>>(emptyList())

    override fun journeys(provider: String): Flow<List<SavedJourney>> =
        rows.map { all -> all.sortedBy { it.itinerary.start.scheduled } }

    override suspend fun put(
        provider: String,
        journey: SavedJourney,
    ) {
        rows.value = rows.value.filterNot { it.key == journey.key } + journey
    }

    override suspend fun remove(
        provider: String,
        key: String,
    ) {
        rows.value = rows.value.filterNot { it.key == key }
    }

    override suspend fun prune(arrivedBefore: Instant) {
        rows.value = rows.value.filterNot { it.itinerary.end.scheduled < arrivedBefore }
    }
}

private class MemoryRoutes : PinnedRouteStore {
    private val rows = MutableStateFlow<List<PinnedRoute>>(emptyList())

    override fun routes(provider: String): Flow<List<PinnedRoute>> = rows

    override suspend fun put(
        provider: String,
        route: PinnedRoute,
        at: Instant,
    ) {
        rows.value = rows.value - route + route
    }

    override suspend fun remove(
        provider: String,
        route: PinnedRoute,
    ) {
        rows.value -= route
    }
}

private class MemorySettings : DataStore<Preferences> {
    private val state = MutableStateFlow(emptyPreferences())
    override val data: StateFlow<Preferences> = state

    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
        transform(state.value).also { state.value = it }
}
