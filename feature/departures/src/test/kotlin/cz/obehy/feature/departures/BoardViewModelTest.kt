package cz.obehy.feature.departures

import androidx.lifecycle.SavedStateHandle
import cz.obehy.core.model.AppMode
import cz.obehy.core.model.BoardSide
import cz.obehy.core.model.BoardSource
import cz.obehy.core.model.BoardStop
import cz.obehy.core.model.MapMode
import cz.obehy.core.model.Mode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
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
import java.time.Instant

private fun row(
    trip: String,
    mode: String,
    platform: String?,
    minute: Int,
) = """{"trip_id":"$trip","service_date":"2026-12-07","location_id":"hub","sequence":1,
    "line":{"route_id":"r$trip","short_name":"$trip","mode":"$mode"},"headsign":"Somewhere",
    "scheduled":"2026-12-07T08:${"%02d".format(minute)}:00+01:00","status":"scheduled",
    "platform":${platform?.let { "\"$it\"" }}}"""

private fun board(
    rows: List<String>,
    next: String? = null,
    side: String = "departures",
) = """{"generated_at":"2026-12-07T08:00:00+01:00","stop":{"location_id":"hub","name":"Hub","kind":"stop_place"},
    "$side":[${rows.joinToString(",")}],"next":${next?.let { "\"$it\"" }},"until":"2026-12-07T09:30:00+01:00"}"""

@OptIn(ExperimentalCoroutinesApi::class)
class BoardViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val first = listOf(row("9", "tram", "A", 1), row("22", "tram", "B", 2), row("B", "metro", "1", 3))
    private val second = listOf(row("B", "metro", "1", 3), row("176", "bus", "C", 5))
    private val third = listOf(row("7", "tram", "A", 9))
    private var works = true
    private var chained = false
    private val backend =
        Backend(dispatcher) { request ->
            val parameters = request.url.parameters
            when {
                !works -> null

                request.url.encodedPath.endsWith(
                    "/arrivals",
                ) -> board(listOf(row("9", "tram", "A", 1)), side = "arrivals")

                parameters["cursor"] == "more" -> board(second, next = "further".takeIf { chained })

                parameters["cursor"] == "further" -> board(third)

                parameters["from"] != null -> board(emptyList())

                else -> board(first, next = "more")
            }
        }

    private val saved =
        SavedStateHandle(
            mapOf(
                "stop" to
                    BoardRoute
                        .of(BoardStop(BoardSource.Obehy, "hub", "Hub", null, 50.0, 14.0, setOf(Mode.Tram, Mode.Subway)))
                        .stop,
            ),
        )

    private fun TestScope.model() = BoardViewModel(saved, backend.departures).also { advanceUntilIdle() }

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `opening a board loads it whole, as a group, and remembers the stop`() =
        runTest(dispatcher) {
            backend.settings.setMode(AppMode.Obehy)
            val model = model()

            val state = model.state.value
            assertEquals(listOf("9", "22", "B"), state.rows.map { it.line })
            assertEquals(
                "true",
                backend.asked
                    .single()
                    .url.parameters["group"],
            )
            assertEquals(
                listOf("hub"),
                backend.departures.recents
                    .first()
                    .map { it.id },
            )
            assertEquals(listOf(MapMode.Metro, MapMode.Tram), state.modeChoices)
            assertEquals(listOf("1", "A", "B"), state.platformChoices)
        }

    @Test
    fun `later rows that fail to come say so, and come when asked again`() =
        runTest(dispatcher) {
            backend.settings.setMode(AppMode.Obehy)
            val model = model()

            works = false
            model.later()
            advanceUntilIdle()

            assertTrue(model.state.value.moreFailed)
            assertFalse(model.state.value.loadingMore)
            assertEquals(
                listOf("9", "22", "B"),
                model.state.value.rows
                    .map { it.line },
            )

            works = true
            model.later()
            advanceUntilIdle()

            assertFalse(model.state.value.moreFailed)
            assertEquals(
                listOf("9", "22", "B", "176"),
                model.state.value.rows
                    .map { it.line },
            )
        }

    @Test
    fun `later rows join the board, each once`() =
        runTest(dispatcher) {
            backend.settings.setMode(AppMode.Obehy)
            val model = model()

            model.later()

            advanceUntilIdle()

            val state = model.state.value
            assertEquals(listOf("9", "22", "B", "176"), state.rows.map { it.line })
            assertFalse(state.loadingMore)
            // Nothing more for this stretch: the board moves on to where Oběhy stopped looking.
            assertNull(state.board?.next)
            model.later()
            advanceUntilIdle()
            assertEquals(Instant.parse("2026-12-07T08:30:00Z"), model.state.value.from)
            assertEquals(
                "2026-12-07T08:30:00Z",
                backend.asked
                    .last()
                    .url.parameters["from"],
            )
            assertTrue(
                model.state.value.board!!
                    .departures
                    .isEmpty(),
            )
        }

    @Test
    fun `with a kind picked, later rows go on past a page that has none of it`() =
        runTest(dispatcher) {
            backend.settings.setMode(AppMode.Obehy)
            chained = true
            val model = model()
            model.toggle(MapMode.Tram)

            model.later()

            advanceUntilIdle()
            val state = model.state.value
            // The second page is a metro and a bus: the third, with a tram, is fetched in the same go.
            assertEquals(listOf("9", "22", "7"), state.rows.map { it.line })
            assertFalse(state.loadingMore)
            assertFalse(state.moreFailed)
        }

    @Test
    fun `picking kinds and a platform leaves the other rows out, and survives the app being killed`() =
        runTest(dispatcher) {
            backend.settings.setMode(AppMode.Obehy)
            val model = model()

            model.toggle(MapMode.Tram)

            advanceUntilIdle()
            assertEquals(
                listOf("9", "22"),
                model.state.value.rows
                    .map { it.line },
            )
            // The platforms offered are those of the kinds picked.
            assertEquals(listOf("A", "B"), model.state.value.platformChoices)
            model.pick("B")
            advanceUntilIdle()
            assertEquals(
                listOf("22"),
                model.state.value.rows
                    .map { it.line },
            )

            val back = model()
            assertEquals(
                listOf("22"),
                back.state.value.rows
                    .map { it.line },
            )
            back.showAll()
            advanceUntilIdle()
            assertEquals(3, back.state.value.rows.size)
        }

    @Test
    fun `the other side is another board`() =
        runTest(dispatcher) {
            backend.settings.setMode(AppMode.Obehy)
            val model = model()

            model.show(BoardSide.Arrivals)

            advanceUntilIdle()

            assertEquals(BoardSide.Arrivals, model.state.value.side)
            assertEquals(
                listOf("9"),
                model.state.value.rows
                    .map { it.line },
            )
            assertEquals(BoardSide.Arrivals, model().state.value.side)
        }

    @Test
    fun `a refresh that fails keeps the rows, and a board that never came is tried again`() =
        runTest(dispatcher) {
            backend.settings.setMode(AppMode.Obehy)
            val model = model()
            works = false

            model.refresh()

            advanceUntilIdle()
            assertEquals(3, model.state.value.rows.size)
            assertFalse(model.state.value.failed)
            assertFalse(model.state.value.refreshing)

            val failing = model()
            assertTrue(failing.state.value.failed)
            works = true
            failing.refresh(asked = false)
            advanceUntilIdle()
            assertEquals(3, failing.state.value.rows.size)
            assertFalse(failing.state.value.failed)
        }

    @Test
    fun `the star keeps the stop`() =
        runTest(dispatcher) {
            backend.settings.setMode(AppMode.Obehy)
            val model = model()

            model.toggleFavourite()

            advanceUntilIdle()
            assertTrue(model.state.value.favourite)
            assertEquals(
                listOf("hub"),
                backend.departures.favourites
                    .first()
                    .map { it.id },
            )

            model.toggleFavourite()

            advanceUntilIdle()
            assertFalse(model.state.value.favourite)
        }
}
