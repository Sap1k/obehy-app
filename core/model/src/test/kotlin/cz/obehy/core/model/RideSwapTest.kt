package cz.obehy.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

class RideSwapTest {
    private val at = Instant.parse("2026-12-07T06:00:00Z")

    private fun time(
        minute: Long,
        late: Long = 0,
    ) = TimePoint(at.plusSeconds(minute * 60), at.plusSeconds((minute + late) * 60), realtime = late != 0L)

    private fun call(
        name: String,
        arrival: TimePoint?,
        departure: TimePoint? = arrival,
    ) = StopCall(name, "id-$name", arrival, departure, null, null, position = LatLon(50.0, 14.0))

    private fun walk(
        from: String,
        to: String,
        start: Long,
        end: Long,
    ) = Leg.Walk(call(from, time(start)), call(to, time(end)), time(start), time(end), 100)

    private fun ride(
        trip: String,
        from: String,
        to: String,
        start: Long,
        end: Long,
        staySeated: Boolean = false,
        stops: List<StopCall> = emptyList(),
    ) = Leg.Transit(
        Mode.Bus,
        call(from, time(start)),
        call(to, time(end)),
        time(start),
        time(end),
        name = trip,
        line = null,
        headsign = null,
        agency = null,
        color = null,
        textColor = null,
        accessible = null,
        cancelled = false,
        tripId = trip,
        intermediateStops = stops,
        staySeated = staySeated,
    )

    @Test
    fun `a refresh brings times, and leaves the changes as the search counted them`() {
        // One train under two numbers: no change, though a refresh counts one.
        val through = Itinerary(listOf(ride("1", "A", "B", 0, 10), ride("2", "B", "C", 10, 20, true)), transfers = 0)
        val late = Itinerary(listOf(ride("1", "A", "B", 2, 12), ride("2", "B", "C", 12, 22, true)), transfers = 1)

        val fresh = through.refreshedBy(late)

        assertEquals(0, fresh?.transfers)
        assertEquals(late.legs, fresh?.legs)
        assertNull(through.refreshedBy(Itinerary(listOf(ride("1", "A", "B", 0, 10), ride("9", "B", "C", 10, 20)), 1)))
    }

    /** A → B on foot, B → C by 1, which goes on to D as 2, a walk to E, E → F by 3, and a walk to G. */
    private val journey =
        Itinerary(
            listOf(
                walk("A", "B", 0, 5),
                ride("1", "B", "C", 5, 15),
                ride("2", "C", "D", 15, 20, staySeated = true),
                walk("D", "E", 20, 23),
                ride("3", "E", "F", 30, 40),
                walk("F", "G", 40, 45),
            ),
            transfers = 1,
            refreshId = "id",
        )

    @Test
    fun `a change leaves the same time over whether the wait is before the walk or after it`() {
        // Off at 20, three minutes on foot, away at 30: seven to spare.
        assertEquals(7L, journey.legs.spareAfterWalk(3)?.toMinutes())
        val swapped = journey.legs.toMutableList().also { it[3] = walk("D", "E", 27, 30) }
        assertEquals(7L, swapped.spareAfterWalk(3)?.toMinutes())
        // The walk to the first stop ends as its ride leaves; the last walk has no ride to make.
        assertEquals(0L, journey.legs.spareAfterWalk(0)?.toMinutes())
        assertNull(journey.legs.spareAfterWalk(5))
    }

    @Test
    fun `the rides that can be swapped are the ones boarded`() {
        assertEquals(listOf(1, 4), journey.boardings)
    }

    @Test
    fun `an alternative takes the place of the whole ride and the walks beside it`() {
        val alternative = listOf(walk("A", "B", 2, 7), ride("9", "B", "D", 7, 18), walk("D", "E", 18, 21))

        val swap = journey.withAlternative(1, alternative)!!

        assertEquals(alternative + journey.legs.drop(4), swap.journey.legs)
        assertEquals("9", swap.ride.tripId)
        assertEquals(1, swap.journey.transfers)
        assertNull(swap.journey.refreshId)
        assertNull(journey.withAlternative(0, alternative))
        assertNull(journey.withAlternative(1, listOf(walk("A", "B", 2, 7))))
    }

    @Test
    fun `later than the first ride is the whole journey later, and its answer is the journey`() {
        assertEquals(SwapSearch(null, null, at.plusSeconds(60), arriveBy = false), journey.laterSearch(1, at))

        val onward = Itinerary(listOf(walk("A", "B", 3, 8), ride("9", "B", "F", 8, 30)), 0, "new")
        val swap = journey.goingOnWith(1, onward)!!

        assertEquals(onward.legs, swap.journey.legs)
        assertEquals("new", swap.journey.refreshId)
        assertEquals(1, swap.index)
    }

    @Test
    fun `later than a ride changed onto goes on from its stop once it has left, keeping the way there`() {
        val search = journey.laterSearch(4, at)!!
        assertEquals("id-E", search.from?.id)
        assertEquals(PlaceKind.Stop, search.from?.kind)
        assertNull(search.to)
        assertEquals(at.plusSeconds(31 * 60), search.time)

        val onward = Itinerary(listOf(ride("9", "E", "X", 35, 50), ride("10", "X", "G", 55, 60)), 1, "new")
        val swap = journey.goingOnWith(4, onward)!!

        assertEquals(journey.legs.take(4) + onward.legs, swap.journey.legs)
        assertEquals("9", swap.ride.tripId)
        assertEquals(2, swap.journey.transfers)
        assertNull(swap.journey.refreshId)
    }

    @Test
    fun `earlier than a ride changed from is the way to where it's left, there before it, keeping the rest`() {
        // Ride 1 is left at D, where it gets as ride 2.
        val search = journey.earlierSearch(1, at)!!
        assertEquals("id-D", search.to?.id)
        assertNull(search.from)
        assertEquals(at.plusSeconds(19 * 60), search.time)
        assertEquals(true, search.arriveBy)

        val before =
            Itinerary(listOf(ride("8", "A", "M", 0, 5), walk("M", "N", 5, 6), ride("9", "N", "D", 8, 17)), 1, "new")
        val swap = journey.reachedBy(1, before)!!

        assertEquals(before.legs + journey.legs.drop(3), swap.journey.legs)
        assertEquals("9", swap.ride.tripId)
        assertEquals(2, swap.journey.transfers)
        assertNull(swap.journey.refreshId)
    }

    @Test
    fun `earlier than a ride changed onto goes on from its stop as soon as you're there, keeping the way there`() {
        val search = journey.earlierSearch(4, at)!!
        assertEquals("id-E", search.from?.id)
        assertNull(search.to)
        assertEquals(at.plusSeconds(23 * 60), search.time)
        assertEquals(false, search.arriveBy)
        // However MOTIS has it, the wait is there to be used.
        val waitFirst = journey.copy(legs = journey.legs.toMutableList().also { it[3] = walk("D", "E", 27, 30) })
        assertEquals(search.time, waitFirst.earlierSearch(4, at)!!.time)
        // Standing at the stop already: only what's still to come. Once it has left, there's nothing earlier.
        assertEquals(at.plusSeconds(26 * 60), journey.earlierSearch(4, at.plusSeconds(26 * 60))!!.time)
        assertNull(journey.earlierSearch(4, at.plusSeconds(30 * 60)))
    }

    @Test
    fun `earlier than an only ride is the whole journey arriving earlier`() {
        val only = Itinerary(listOf(walk("A", "B", 0, 5), ride("1", "B", "C", 5, 45)), 0)
        assertEquals(SwapSearch(null, null, at.plusSeconds(44 * 60), arriveBy = true), only.earlierSearch(1, at))
        val before = Itinerary(listOf(ride("9", "A", "C", 0, 30)), 0, "new")
        assertEquals(before, only.reachedBy(1, before)!!.journey)
    }

    @Test
    fun `a missed ride is looked past from now on, not from when it left`() {
        val now = at.plusSeconds(50 * 60)
        assertEquals(now, journey.laterSearch(4, now)!!.time)
        assertEquals(now, journey.laterSearch(1, now)!!.time)
    }

    @Test
    fun `a swap keeps the way to it only with the same rides before it`() {
        val onward = Itinerary(listOf(ride("9", "E", "G", 35, 50)), 0, "new")
        assertEquals(true, journey.keepsWayTo(4, journey.goingOnWith(4, onward)!!))
        val another = Itinerary(listOf(ride("8", "A", "E", 0, 20), ride("9", "E", "G", 35, 50)), 1)
        assertEquals(false, journey.keepsWayTo(4, RideSwap(another, 1)))
    }

    @Test
    fun `a ride takes its times from its trip as it runs now`() {
        val leg = ride("3", "E", "F", 30, 40, stops = listOf(call("M", time(35))))
        val whole =
            ride("3", "S", "T", 10, 60).copy(
                intermediateStops =
                    listOf(
                        call("E", time(29, late = 4), time(30, late = 4)),
                        call("M", time(35, late = 3)),
                        call("F", time(40, late = 2), time(41, late = 2)),
                    ),
                cancelled = true,
            )

        val fresh = leg.refreshedFrom(whole)!!

        assertEquals(time(30, late = 4), fresh.start)
        assertEquals(time(40, late = 2), fresh.end)
        assertEquals(listOf("M"), fresh.intermediateStops.map { it.name })
        assertEquals(time(35, late = 3), fresh.intermediateStops.single().arrival)
        assertEquals(true, fresh.cancelled)
        // The trip no longer calls at F at that time: it isn't this ride any more.
        assertNull(leg.refreshedFrom(whole.copy(intermediateStops = whole.intermediateStops.dropLast(1))))
    }
}
