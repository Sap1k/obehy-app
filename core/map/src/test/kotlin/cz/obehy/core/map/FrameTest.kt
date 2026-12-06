package cz.obehy.core.map

import cz.obehy.core.model.LatLon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameTest {
    private val wide = listOf(LatLon(50.08, 14.43), LatLon(49.19, 16.61))
    private val tall = listOf(LatLon(50.77, 15.05), LatLon(48.97, 14.47))

    private fun assertClear(
        points: List<LatLon>,
        top: Double,
        bottom: Double,
    ) {
        val camera = frame(points, 400f, 300f, top = top, bottom = bottom)
        points.forEach { point ->
            val (x, y) = camera.offsetTo(point)
            // 48 dp at the sides, and 80 more at the east for a stop's name.
            assertTrue("x $x", x in -152.01f..72.01f)
            assertTrue("y $y under the top", y >= -150 + top - 0.01)
            assertTrue("y $y over the bottom", y <= 150 - bottom + 0.01)
        }
    }

    @Test
    fun `a route stays clear of what lies over the top and the bottom of the map`() {
        assertClear(wide, top = 90.0, bottom = 50.0)
        assertClear(tall, top = 90.0, bottom = 50.0)
        assertClear(tall, top = 48.0, bottom = 48.0)
    }

    @Test
    fun `a route sits in the middle of the room left to it`() {
        val camera = frame(wide, 400f, 300f, top = 90.0, bottom = 50.0)
        val ys = wide.map { camera.offsetTo(it).second }
        assertEquals(20f, (ys.min() + ys.max()) / 2, 0.05f)
    }

    @Test
    fun `even margins frame as before`() {
        assertEquals(frame(wide, 400f, 300f), frame(wide, 400f, 300f, top = 48.0, bottom = 48.0))
    }
}
