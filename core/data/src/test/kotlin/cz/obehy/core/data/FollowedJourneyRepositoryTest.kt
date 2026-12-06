package cz.obehy.core.data

import cz.obehy.core.model.Itinerary
import cz.obehy.core.model.Leg
import cz.obehy.core.model.Mode
import cz.obehy.core.model.StopCall
import cz.obehy.core.model.TimePoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant

class FollowedJourneyRepositoryTest {
    @get:Rule val folder = TemporaryFolder()

    private val start = Instant.parse("2026-11-06T10:00:00Z")

    private fun file() = File(folder.root, "followed-journey.json")

    private fun repository() = FollowedJourneyRepository(file(), Dispatchers.Unconfined)

    private fun journey(
        trip: String,
        lateSeconds: Long = 0,
    ): Itinerary {
        fun time(minutes: Long) =
            TimePoint(start.plusSeconds(minutes * 60), start.plusSeconds(minutes * 60 + lateSeconds), lateSeconds != 0L)

        fun stop(name: String) = StopCall(name, name, null, null, null, null)
        val ride =
            Leg.Transit(
                mode = Mode.Tram,
                from = stop("A"),
                to = stop("B"),
                start = time(0),
                end = time(10),
                name = "9",
                line = "9",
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

    private fun followed(
        trip: String,
        at: Instant = start,
    ) = FollowedJourney(journey(trip), null, null, at, "server")

    @Test
    fun `nothing is followed to begin with`() =
        runTest {
            assertNull(repository().current())
            assertNull(repository().followed.first())
        }

    @Test
    fun `the followed journey is still followed after the app is killed`() =
        runTest {
            repository().follow(followed("t1"))

            assertEquals(followed("t1"), repository().current())
        }

    @Test
    fun `following another journey takes the place of the first`() =
        runTest {
            val repository = repository()
            repository.follow(followed("t1"))
            repository.follow(followed("t2"))

            assertEquals("t2", repository.followed.first()?.key)
            assertEquals("t2", repository().current()?.key)
        }

    @Test
    fun `stopping forgets it, but not when it's another journey that ended`() =
        runTest {
            val repository = repository()
            repository.follow(followed("t1"))

            repository.stop(key = "t2")
            assertEquals("t1", repository.current()?.key)

            repository.stop()
            assertNull(repository.current())
            assertNull(repository().current())
        }

    @Test
    fun `newer times of the followed journey are taken, older ones and other journeys' are not`() =
        runTest {
            val repository = repository()
            repository.follow(followed("t1", at = start))

            repository.refreshed(journey("t1", lateSeconds = 120), start.plusSeconds(60))
            assertEquals(
                120,
                repository
                    .current()!!
                    .itinerary.start.delayMinutes!! * 60,
            )
            assertEquals(start.plusSeconds(60), repository.current()!!.fetchedAt)

            repository.refreshed(journey("t1", lateSeconds = 300), start.plusSeconds(30))
            repository.refreshed(journey("t2", lateSeconds = 300), start.plusSeconds(90))
            assertEquals(
                2L,
                repository
                    .current()!!
                    .itinerary.start.delayMinutes,
            )
            assertEquals(
                2L,
                repository()
                    .current()!!
                    .itinerary.start.delayMinutes,
            )
        }

    @Test
    fun `a swapped ride takes the following with it, another journey's swap doesn't`() =
        runTest {
            val repository = repository()
            repository.follow(followed("t1", at = start))

            repository.moved(from = "t2", to = journey("t3"), at = start.plusSeconds(30))
            assertEquals("t1", repository.current()?.key)

            repository.moved(from = "t1", to = journey("t2"), at = start.plusSeconds(60))
            assertEquals("t2", repository.followed.first()?.key)
            assertEquals(start.plusSeconds(60), repository.current()!!.fetchedAt)
            assertEquals("server", repository.current()!!.server)
            assertEquals("t2", repository().current()?.key)
        }

    @Test
    fun `a file this version can't read means nothing is followed`() =
        runTest {
            file().writeText("""{"itinerary": 5}""")

            assertNull(repository().current())
        }
}
