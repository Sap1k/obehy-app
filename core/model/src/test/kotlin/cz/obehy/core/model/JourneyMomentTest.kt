package cz.obehy.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Duration
import java.time.Instant

class JourneyMomentTest {
    private val start = Instant.parse("2026-11-06T10:00:00Z")

    private fun at(
        minutes: Long,
        seconds: Long = 0,
    ) = start.plus(Duration.ofMinutes(minutes)).plusSeconds(seconds)

    private fun time(minutes: Long) = TimePoint(at(minutes))

    private fun stop(minutes: Long) = StopCall("S$minutes", "id$minutes", time(minutes), time(minutes), null, null)

    private fun walk(
        from: Long,
        to: Long,
    ) = Leg.Walk(stop(from), stop(to), time(from), time(to), null)

    private fun ride(
        from: Long,
        to: Long,
        passing: List<Long> = emptyList(),
        staySeated: Boolean = false,
    ) = Leg.Transit(
        mode = Mode.Tram,
        from = stop(from),
        to = stop(to),
        start = time(from),
        end = time(to),
        name = "R$from",
        line = null,
        headsign = null,
        agency = null,
        color = null,
        textColor = null,
        accessible = null,
        cancelled = false,
        tripId = "t$from",
        staySeated = staySeated,
        intermediateStops = passing.map(::stop),
    )

    // Walk 0–5, ride 7–20 (stops at 10 and 15), walk 20–22, ride 25–40, walk 40–45.
    private val first = ride(7, 20, passing = listOf(10, 15))
    private val second = ride(25, 40)
    private val legs = listOf(walk(0, 5), first, walk(20, 22), second, walk(40, 45))

    @Test
    fun `before it starts, the journey is ahead with its first walk and ride`() {
        assertEquals(JourneyMoment.Ahead(at(0), legs[0] as Leg.Walk, first), legs.momentAt(at(-30)))
        assertNull(legs.stageAt(at(-30)))
    }

    @Test
    fun `a journey that starts with a ride is ahead without a walk`() {
        assertEquals(JourneyMoment.Ahead(at(7), null, first), listOf(first).momentAt(at(0)))
    }

    @Test
    fun `the walk to the first stop leads to the first ride, from none`() {
        assertEquals(JourneyMoment.Walking(legs[0] as Leg.Walk, from = null, to = first), legs.momentAt(at(0)))
        assertEquals(JourneyMoment.Walking(legs[0] as Leg.Walk, from = null, to = first), legs.momentAt(at(4, 59)))
    }

    @Test
    fun `at the first stop it waits for the ride, which is no change`() {
        assertEquals(JourneyMoment.Waiting(first, from = null), legs.momentAt(at(5)))
        assertEquals(JourneyStage.Waiting(first), legs.stageAt(at(6)))
    }

    @Test
    fun `on a ride the stops left count down to the one to get off at`() {
        val boarded = legs.momentAt(at(7)) as JourneyMoment.Riding
        assertEquals(first, boarded.ride)
        assertEquals("S20", boarded.alight.name)
        assertEquals(at(20), boarded.arrival.expected)
        assertEquals("S10" to 3, boarded.nextStop.name to boarded.stopsLeft)

        val afterOne = legs.momentAt(at(10)) as JourneyMoment.Riding
        assertEquals("S15" to 2, afterOne.nextStop.name to afterOne.stopsLeft)

        val last = legs.momentAt(at(19, 59)) as JourneyMoment.Riding
        assertEquals("S20" to 1, last.nextStop.name to last.stopsLeft)
        assertEquals(JourneyStage.Riding(first), legs.stageAt(at(19)))
    }

    @Test
    fun `between two rides, the walk and the wait are both a change`() {
        assertEquals(JourneyMoment.Walking(legs[2] as Leg.Walk, from = first, to = second), legs.momentAt(at(20)))
        assertEquals(JourneyMoment.Waiting(second, from = first), legs.momentAt(at(22)))
        assertEquals(JourneyMoment.Waiting(second, from = first), legs.momentAt(at(24, 59)))
    }

    @Test
    fun `the last walk leads to no ride, and then it is over`() {
        assertEquals(JourneyMoment.Walking(legs[4] as Leg.Walk, from = second, to = null), legs.momentAt(at(40)))
        assertEquals(JourneyMoment.Over, legs.momentAt(at(45)))
        assertEquals(JourneyMoment.Over, legs.momentAt(at(600)))
        assertEquals(JourneyMoment.Over, emptyList<Leg>().momentAt(at(0)))
        assertNull(legs.stageAt(at(45)))
    }

    @Test
    fun `a vehicle that goes on as the next ride is ridden to the end of that one`() {
        val on = ride(22, 30, passing = listOf(26), staySeated = true)
        val through = listOf(first, on)

        val riding = through.momentAt(at(16)) as JourneyMoment.Riding
        assertEquals(first, riding.ride)
        assertEquals("S30", riding.alight.name)
        assertEquals(at(30), riding.arrival.expected)
        // Its own end, the stop passed on the next and where that ends.
        assertEquals("S20" to 3, riding.nextStop.name to riding.stopsLeft)

        // Standing between the two is still on board, not a wait.
        val standing = through.momentAt(at(21)) as JourneyMoment.Riding
        assertEquals(on, standing.ride)
        assertEquals("S26" to 2, standing.nextStop.name to standing.stopsLeft)
    }

    @Test
    fun `a ride's progress runs to where it's left, also where the vehicle goes on`() {
        val hop = ride(0, 10).copy(intermediateStops = emptyList())
        assertEquals(RideProgress(600, 300), listOf(hop).rideProgress(at(5)))

        val on = hop.copy(start = TimePoint(at(12)), end = TimePoint(at(20)), staySeated = true)
        assertEquals(RideProgress(1200, 840), listOf(hop, on).rideProgress(at(14)))

        // Late, it's as long as it now takes.
        val late = hop.copy(end = TimePoint(at(10), at(15), realtime = true))
        assertEquals(RideProgress(900, 720), listOf(late).rideProgress(at(12)))
        // Off board there's none.
        assertNull(listOf(hop).rideProgress(at(-1)))
        assertNull(listOf(hop).rideProgress(at(11)))
    }

    @Test
    fun `old times don't say you're off a ride, until newer ones do or it has been long`() {
        // Asked for well before the end: it may be running late.
        assertEquals(at(19), legs.tellableAt(at(19), asOf = at(10)))
        assertEquals(first, (legs.momentAt(legs.tellableAt(at(21), asOf = at(10))) as JourneyMoment.Riding).ride)
        assertEquals(at(30), legs.tellableAt(at(30), asOf = at(10)))
        // Asked for as it was coming in: that's its real end.
        assertEquals(at(21), legs.tellableAt(at(21), asOf = at(19)))
    }

    @Test
    fun `old times don't end a journey early either`() {
        val ride = listOf(first)
        assertEquals(first, (ride.momentAt(ride.tellableAt(at(21), asOf = at(10))) as JourneyMoment.Riding).ride)
        assertEquals(JourneyMoment.Over, ride.momentAt(ride.tellableAt(at(31), asOf = at(10))))
    }

    @Test
    fun `the journey is over only by times from after its last ride`() {
        val ride = listOf(first)
        assertEquals(first, (ride.momentAt(ride.tellableAt(at(20), asOf = at(19, 30))) as JourneyMoment.Riding).ride)
        assertEquals(JourneyMoment.Over, ride.momentAt(ride.tellableAt(at(21), asOf = at(20, 30))))
        // The walk that ends it goes on being told until then.
        assertEquals(second, (legs.momentAt(legs.tellableAt(at(45), asOf = at(39))) as JourneyMoment.Walking).from)
        assertEquals(JourneyMoment.Over, legs.momentAt(legs.tellableAt(at(45), asOf = at(41))))
    }

    @Test
    fun `where the vehicle goes on, nobody gets off to be held back`() {
        val through = listOf(first, ride(22, 30, staySeated = true))
        assertEquals(at(21), through.tellableAt(at(21), asOf = at(10)))
    }
}
