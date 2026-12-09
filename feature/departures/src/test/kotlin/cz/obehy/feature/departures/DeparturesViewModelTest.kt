package cz.obehy.feature.departures

import androidx.lifecycle.SavedStateHandle
import cz.obehy.core.model.AppMode
import cz.obehy.core.model.LatLon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private fun stop(
    id: String,
    modes: String,
) = """{"location_id":"$id","name":"$id","kind":"stop_place","latitude":50.0,"longitude":14.0,"modes":[$modes]}"""

@OptIn(ExperimentalCoroutinesApi::class)
class DeparturesViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private var works = true
    private val backend =
        Backend(dispatcher) { request ->
            when {
                !works -> null
                request.url.parameters["near"] != null -> """{"stops":[${stop("near", "\"tram\"")}]}"""
                request.url.parameters["q"] == "nowhere" -> """{"stops":[]}"""
                else -> """{"stops":[${stop("halt", "\"bus\"")},${stop("hub", "\"tram\",\"bus\"")}]}"""
            }
        }
    private val location = FakeLocation()
    private val saved = SavedStateHandle()

    private fun model() = DeparturesViewModel(saved, backend.departures, location, backend.settings)

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `typing searches once the typing pauses, and what was typed comes back`() =
        runTest(dispatcher) {
            backend.settings.setMode(AppMode.Obehy)
            val model = model()
            val watching = launch { model.state.collect {} }

            model.type("h")
            model.type("hu")
            model.type("hub")
            advanceUntilIdle()

            assertEquals(
                listOf("halt", "hub"),
                model.state.value.results
                    ?.map { it.id },
            )
            assertEquals(listOf("hub"), backend.asked.map { it.url.parameters["q"] })
            assertFalse(model.state.value.searching)

            val back = model()
            assertEquals("hub", back.state.value.query)
            watching.cancel()
        }

    @Test
    fun `one letter is not searched for, and clearing shows the user's stops again`() =
        runTest(dispatcher) {
            backend.settings.setMode(AppMode.Obehy)
            val model = model()
            val watching = launch { model.state.collect {} }

            model.type("h")
            advanceUntilIdle()
            assertNull(model.state.value.results)
            assertTrue(backend.asked.isEmpty())

            model.type("hub")
            advanceUntilIdle()
            model.type("")
            advanceUntilIdle()
            assertFalse(model.state.value.isSearching)
            assertNull(model.state.value.results)
            watching.cancel()
        }

    @Test
    fun `a search that fails says so and can be tried again`() =
        runTest(dispatcher) {
            backend.settings.setMode(AppMode.Obehy)
            val model = model()
            val watching = launch { model.state.collect {} }
            works = false

            model.type("hub")
            advanceUntilIdle()
            assertTrue(model.state.value.searchFailed)

            works = true
            model.retrySearch()
            advanceUntilIdle()
            assertFalse(model.state.value.searchFailed)
            assertEquals(
                2,
                model.state.value.results
                    ?.size,
            )
            watching.cancel()
        }

    @Test
    fun `stops near you come once the location may be read`() =
        runTest(dispatcher) {
            backend.settings.setMode(AppMode.Obehy)
            location.fix = LatLon(50.0, 14.0)
            val model = model()
            val watching = launch { model.state.collect {} }

            model.shown()
            advanceUntilIdle()
            assertEquals(NearbyStatus.NeedsPermission, model.state.value.nearbyStatus)

            location.allowed.value = true
            advanceUntilIdle()
            assertEquals(NearbyStatus.Ready, model.state.value.nearbyStatus)
            assertEquals(
                listOf("near"),
                model.state.value.nearby
                    .map { it.stop.id },
            )

            location.enabled = false
            model.shown()
            advanceUntilIdle()
            assertEquals(NearbyStatus.Off, model.state.value.nearbyStatus)
            watching.cancel()
        }

    @Test
    fun `another mode searches its own source again`() =
        runTest(dispatcher) {
            backend.settings.setMode(AppMode.Obehy)
            val model = model()
            val watching = launch { model.state.collect {} }
            model.type("hub")
            advanceUntilIdle()
            assertEquals(
                2,
                model.state.value.results
                    ?.size,
            )

            backend.settings.setMode(AppMode.MotisOnly)
            advanceUntilIdle()

            // The routing server in the test knows no stops.
            assertEquals(
                emptyList<String>(),
                model.state.value.results
                    ?.map { it.id },
            )
            watching.cancel()
        }
}
