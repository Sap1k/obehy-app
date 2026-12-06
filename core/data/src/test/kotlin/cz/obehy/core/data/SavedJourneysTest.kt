package cz.obehy.core.data

import cz.obehy.core.model.AppMode
import cz.obehy.core.model.Itinerary
import cz.obehy.core.model.Leg
import cz.obehy.core.model.LegEnrichment
import cz.obehy.core.model.Mode
import cz.obehy.core.model.PinnedRoute
import cz.obehy.core.model.Place
import cz.obehy.core.model.PlaceKind
import cz.obehy.core.model.SavedJourney
import cz.obehy.core.model.StopCall
import cz.obehy.core.model.TimePoint
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant

class SavedJourneysTest {
    private val journeyStore = FakeJourneyStore()
    private val routeStore = FakeRouteStore()
    private val settings = SettingsRepository(MemoryPreferences())
    private val journeys = SavedJourneyRepository(journeyStore, settings)
    private val routes = PinnedRouteRepository(routeStore, settings)
    private val at = Instant.parse("2026-12-06T20:00:00Z")
    private val a = Place("a", "A", "Praha 1", PlaceKind.Stop, 50.0, 14.0, setOf(Mode.Tram))
    private val b = Place("b", "B", null, PlaceKind.Address, 50.1, 14.1)

    @Test
    fun `a journey comes back from its row whole`() {
        val saved = SavedJourney(journey("t1", at, late = 3), a, Place.myLocation(), at, at.plusSeconds(60))

        val row = saved.toEntity("Obehy")

        assertEquals("Obehy", row.provider)
        assertEquals("t1", row.key)
        assertEquals(at.toEpochMilli(), row.departs)
        assertEquals(at.plus(Duration.ofHours(1)).toEpochMilli(), row.arrives)
        val back = row.toSaved()!!
        assertEquals(saved.itinerary, back.itinerary)
        assertEquals(a, back.from)
        assertEquals(PlaceKind.MyLocation, back.to?.kind)
        assertEquals(saved.fetchedAt, back.fetchedAt)
    }

    @Test
    fun `a row another version wrote is left out rather than read wrong`() {
        assertNull(SavedJourneyEntity("Obehy", "t1", 0, 0, """{"itinerary":{"legs":"?"}}""").toSaved())
    }

    @Test
    fun `saved journeys are listed by when they leave, and each server has its own`() =
        runTest {
            settings.setMode(AppMode.Obehy)
            journeys.save(journey("late", at.plusSeconds(7200)), a, b, at, at)
            journeys.save(journey("soon", at.plusSeconds(600)), a, b, at, at)
            assertEquals(listOf("soon", "late"), journeys.journeys.first().map { it.key })

            settings.setMode(AppMode.TransitousEnriched)
            assertEquals(emptyList<SavedJourney>(), journeys.journeys.first())

            settings.setMode(AppMode.Obehy)
            journeys.remove("soon")
            assertEquals(listOf("late"), journeys.journeys.first().map { it.key })
        }

    @Test
    fun `a refresh's times replace a saved journey's, and nothing else gets saved by it`() =
        runTest {
            journeys.save(journey("t1", at), a, b, fetchedAt = at, at = at)
            val later = at.plusSeconds(300)

            journeys.refreshed(journey("t1", at, late = 4), later)
            journeys.refreshed(journey("other", at), later)

            val kept = journeys.journeys.first().single()
            assertEquals(4L, kept.itinerary.worstDelayMinutes)
            assertEquals(later, kept.fetchedAt)
            assertEquals(at, kept.savedAt)
        }

    @Test
    fun `a journey over for a week goes, one that ended yesterday stays, and a removed one can be put back`() =
        runTest {
            journeys.save(journey("old", at.minus(Duration.ofDays(9))), a, b, at, at)
            journeys.save(journey("yesterday", at.minus(Duration.ofDays(1))), a, b, at, at)
            assertEquals(listOf("yesterday"), journeys.journeys.first().map { it.key })

            val removed = journeys.journeys.first().single()
            journeys.remove(removed.key)
            assertTrue(journeys.journeys.first().isEmpty())
            journeys.restore(removed)
            assertEquals(listOf(removed), journeys.journeys.first())
        }

    @Test
    fun `a pinned route comes back from its row, my location as wherever the phone is then`() {
        val here = Place.myLocation()
        val row = PinnedRoute(here, a).toEntity("Obehy", at)

        assertEquals(0.0, row.from.lat, 0.0)
        val back = row.toRoute()!!
        assertEquals(PlaceKind.MyLocation, back.from.kind)
        assertTrue(back.from.lat.isNaN())
        assertEquals(a, back.to)
    }

    @Test
    fun `routes stay in the order they were pinned, pinning twice keeps one, and unpinning removes it`() =
        runTest {
            routes.pin(a, b, at)
            routes.pin(b, a, at.plusSeconds(1))
            routes.pin(a, b, at.plusSeconds(2))
            assertEquals(listOf(PinnedRoute(b, a), PinnedRoute(a, b)), routes.routes.first())

            routes.unpin(PinnedRoute(b, a))
            assertEquals(listOf(PinnedRoute(a, b)), routes.routes.first())
        }

    /** One ride of an hour from [start], [late] minutes late. */
    private fun journey(
        trip: String,
        start: Instant,
        late: Long = 0,
    ): Itinerary {
        fun time(at: Instant) = TimePoint(at, at.plus(Duration.ofMinutes(late)), realtime = late != 0L)

        fun call(name: String) = StopCall(name, "stop-$name", null, null, "3", "3")
        val ride =
            Leg.Transit(
                Mode.RegionalRail,
                call("A"),
                call("B"),
                time(start),
                time(start.plus(Duration.ofHours(1))),
                name = "R 9",
                line = "R9",
                headsign = "B",
                agency = null,
                color = "0A6CB5",
                textColor = null,
                accessible = true,
                cancelled = false,
                tripId = trip,
                enrichment = LegEnrichment.Resolved("1", "2026-12-06"),
            )
        return Itinerary(listOf(ride), transfers = 0, refreshId = "refresh-$trip")
    }
}

private class FakeJourneyStore : SavedJourneyStore {
    private val rows = MutableStateFlow<List<Pair<String, SavedJourney>>>(emptyList())

    override fun journeys(provider: String): Flow<List<SavedJourney>> =
        rows.map { all ->
            all.filter { it.first == provider }.map { it.second }.sortedBy { it.itinerary.start.scheduled }
        }

    override suspend fun put(
        provider: String,
        journey: SavedJourney,
    ) {
        rows.value =
            rows.value.filterNot { it.first == provider && it.second.key == journey.key } + (provider to journey)
    }

    override suspend fun remove(
        provider: String,
        key: String,
    ) {
        rows.value = rows.value.filterNot { it.first == provider && it.second.key == key }
    }

    override suspend fun prune(arrivedBefore: Instant) {
        rows.value = rows.value.filterNot { it.second.itinerary.end.scheduled < arrivedBefore }
    }
}

private class FakeRouteStore : PinnedRouteStore {
    private val rows = MutableStateFlow<List<Triple<String, PinnedRoute, Instant>>>(emptyList())

    override fun routes(provider: String): Flow<List<PinnedRoute>> =
        rows.map { all -> all.filter { it.first == provider }.sortedBy { it.third }.map { it.second } }

    override suspend fun put(
        provider: String,
        route: PinnedRoute,
        at: Instant,
    ) {
        remove(provider, route)
        rows.value += Triple(provider, route, at)
    }

    override suspend fun remove(
        provider: String,
        route: PinnedRoute,
    ) {
        rows.value =
            rows.value.filterNot {
                it.first == provider && it.second.from.id == route.from.id && it.second.to.id == route.to.id
            }
    }
}
