package cz.obehy.core.map

import cz.obehy.core.model.LatLon
import cz.obehy.core.model.MapBounds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VehicleMotionTest {
    private val there = VehicleMotion().towards(listOf(vehicle("a")), 0, GLIDING)

    @Test
    fun `a new vehicle appears in place`() {
        assertEquals(LatLon(50.0, 14.0), there.at("a", 0))
        assertFalse(there.isMoving("a", 0))
        assertNull(there.at("b", 0))
    }

    @Test
    fun `held, time stands still, and goes on from there`() {
        val clock = GlideClock()

        assertEquals(100, clock.at(100, held = false))
        assertEquals(116, clock.at(116, held = false))
        assertEquals(116, clock.at(132, held = true))
        assertEquals(116, clock.at(148, held = true))
        assertEquals(132, clock.at(164, held = false))
    }

    @Test
    fun `a move is slid through evenly`() {
        val motion = there.towards(listOf(vehicle("a", lat = 50.01)), 100, GLIDING)

        assertEquals(50.0, motion.at("a", 100)!!.lat, 1e-9)
        assertEquals(50.005, motion.at("a", 600)!!.lat, 1e-9)
        assertTrue(motion.isMoving("a", 1_099))
        assertEquals(50.01, motion.at("a", 1_100)!!.lat, 0.0)
        assertFalse(motion.isMoving("a", 1_100))
    }

    @Test
    fun `asked again for the same place, a vehicle keeps its pace`() {
        val moved = listOf(vehicle("a", lat = 50.01))
        val motion = there.towards(moved, 0, GLIDING).towards(moved, 500, GLIDING)

        assertEquals(50.0075, motion.at("a", 750)!!.lat, 1e-9)
        assertFalse(motion.isMoving("a", 1_000))
    }

    @Test
    fun `a new report on the way starts from where the vehicle is drawn`() {
        val motion =
            there
                .towards(listOf(vehicle("a", lat = 50.01)), 0, GLIDING)
                .towards(listOf(vehicle("a", lat = 50.015)), 500, GLIDING)

        assertEquals(50.005, motion.at("a", 500)!!.lat, 1e-9)
        assertEquals(50.01, motion.at("a", 1_000)!!.lat, 1e-9)
    }

    @Test
    fun `jumps, unseen moves and dots land in place`() {
        val elsewhere = GlideRules(1_000, zoom = 14.0, view = MapBounds(16.0, 49.0, 17.0, 49.5))
        val dots = GlideRules(0, zoom = 8.0, view = null)

        assertFalse(there.towards(listOf(vehicle("a", lat = 50.03)), 0, GLIDING).isMoving("a", 0))
        assertFalse(there.towards(listOf(vehicle("a", lat = 50.00001)), 0, GLIDING).isMoving("a", 0))
        assertFalse(there.towards(listOf(vehicle("a", lat = 50.01)), 0, elsewhere).isMoving("a", 0))
        assertFalse(there.towards(listOf(vehicle("a", lat = 50.01)), 0, dots).isMoving("a", 0))
    }
}
