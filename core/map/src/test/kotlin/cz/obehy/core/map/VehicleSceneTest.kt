package cz.obehy.core.map

import cz.obehy.core.model.LiveVehicle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VehicleSceneTest {
    private val still = listOf(vehicle("a"), vehicle("b"), vehicle("c", lon = 14.5))
    private val aMoved = listOf(vehicle("a", lat = 50.01)) + still.drop(1)

    /** The map as it is after each update, and every state it went through on the way. */
    private class FakeMap {
        val held = VehicleSource.entries.associateWithTo(mutableMapOf()) { NO_FEATURES }
        val states = mutableListOf<Map<VehicleSource, String>>()
        var sent = mutableListOf<VehicleSource>()

        fun apply(updates: List<SourceUpdate>) {
            states.clear()
            sent.clear()
            updates.forEach { (source, json) ->
                if (held[source] == json) return@forEach
                held[source] = json
                sent += source
                states += held.toMap()
            }
        }

        fun ids(
            source: VehicleSource,
            state: Map<VehicleSource, String> = held,
        ) = Regex("\"id\":\"(\\w+)\"").findAll(state.getValue(source)).map { it.groupValues[1] }.toSet()
    }

    private fun VehicleScene.with(
        vehicles: List<LiveVehicle>,
        now: Long,
        selectedId: String? = null,
        ready: Boolean = true,
        pictured: Boolean = true,
    ): VehicleScene {
        val looks = looksOf(if (pictured) vehicles else emptyList(), selectedId, NOW)
        val cast =
            VehicleCast(vehicles, selectedId, looks.byVehicle, if (ready) looks.pictures.keys + kept else emptySet())
        return next(cast, now, GLIDING, DotColours("#111111", "#FFFFFF")) { _, _ -> 12f }
    }

    private val kept = looksOf(still, null, NOW).pictures.keys

    @Test
    fun `an update with nothing new sends nothing`() {
        val map = FakeMap()
        val first = VehicleScene().with(still, 0)
        map.apply(first.updatesFrom(VehicleScene(), 0))
        assertEquals(listOf(VehicleSource.Resting), map.sent)

        map.apply(first.with(still, 10).updatesFrom(first, 10))
        assertEquals(emptyList<VehicleSource>(), map.sent)
    }

    @Test
    fun `a glide's frames send only the vehicles that glide`() {
        val map = FakeMap()
        val first = VehicleScene().with(still, 0)
        map.apply(first.updatesFrom(VehicleScene(), 0))
        val scene = first.with(aMoved, 0)
        map.apply(scene.updatesFrom(first, 0))
        assertEquals(setOf("a"), map.ids(VehicleSource.Gliding))
        assertEquals(setOf("b", "c"), map.ids(VehicleSource.Resting))

        map.apply(scene.frame(500))
        assertEquals(listOf(VehicleSource.Gliding), map.sent)
        val lat =
            map.held
                .getValue(VehicleSource.Gliding)
                .substringAfter("[14.0,")
                .substringBefore("]")
                .toDouble()
        assertEquals(50.005, lat, 1e-9)
        assertTrue(scene.isMoving(999))
        assertFalse(scene.isMoving(1_000))
    }

    @Test
    fun `no vehicle is ever missing on its way between sources`() {
        val map = FakeMap()
        val rounds =
            listOf(
                still to null,
                aMoved to null,
                aMoved to "a",
                aMoved to null,
                still to null,
                still to "b",
                still to null,
            )
        var scene = VehicleScene()
        rounds.forEachIndexed { round, (vehicles, selected) ->
            // Halfway through the glides of the round before.
            val now = round * 500L
            val next = scene.with(vehicles, now, selected)
            map.apply(next.updatesFrom(scene, now))
            if (round > 0) {
                map.states.forEach { state ->
                    val shown = VehicleSource.entries.flatMapTo(mutableSetOf()) { map.ids(it, state) }
                    assertEquals("round $round", setOf("a", "b", "c"), shown)
                }
            }
            assertEquals(3, VehicleSource.entries.sumOf { map.ids(it).size })
            scene = next
        }
    }

    @Test
    fun `the selected vehicle joins its own source once it has a picture`() {
        val map = FakeMap()
        val waiting = VehicleScene().with(still, 0, "a", ready = false)
        map.apply(waiting.updatesFrom(VehicleScene(), 0))
        assertEquals(emptySet<String>(), map.ids(VehicleSource.Selected))
        assertTrue("a" in map.ids(VehicleSource.Resting))

        map.apply(waiting.with(still, 10, "a").updatesFrom(waiting, 10))
        assertEquals(setOf("a"), map.ids(VehicleSource.Selected))
        assertFalse("a" in map.ids(VehicleSource.Resting))
    }

    @Test
    fun `zooming out to dots sends nothing`() {
        val map = FakeMap()
        val pills = VehicleScene().with(still, 0)
        map.apply(pills.updatesFrom(VehicleScene(), 0))

        map.apply(pills.with(still, 10, pictured = false).updatesFrom(pills, 10))
        assertEquals(emptyList<VehicleSource>(), map.sent)
    }

    @Test
    fun `a guess is a hollow dot, and a tip is set out along the heading`() {
        val guess = VehicleScene().with(listOf(vehicle("a", estimated = true, bearing = 90.0)), 0)
        val json = guess.updatesFrom(VehicleScene(), 0).first { it.source == VehicleSource.Resting }.json

        assertTrue("\"fill\":\"#FFFFFF\",\"rim\":\"#AA0000\"" in json)
        assertTrue("\"bearing\":90.0,\"reach\":[0,-12.0]" in json)
    }

    @Test
    fun `the more vehicles glide, the longer the steps`() {
        fun crowd(lat: Double) = List(300) { vehicle("v$it", lat = lat) }
        val few = VehicleScene().with(still, 0).with(aMoved, 0)
        val many = VehicleScene().with(crowd(50.0), 0).with(crowd(50.01), 0)

        assertEquals(15L, few.stepMillis)
        assertEquals(30L, many.stepMillis)
    }
}
