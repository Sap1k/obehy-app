package cz.obehy.core.map

import cz.obehy.core.model.MapBounds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveViewTest {
    private val prague = MapBounds(14.0, 50.0, 14.2, 50.1)

    @Test
    fun `a small pan stays in the area, a long one makes another`() {
        val view = LiveView(12.0)
        view.show(prague, 12.0)
        val area = view.area

        view.show(MapBounds(14.05, 50.02, 14.25, 50.12), 12.0)
        assertEquals(area, view.area)
        view.show(MapBounds(14.15, 50.0, 14.35, 50.1), 12.0)
        assertNotEquals(area, view.area)
    }

    @Test
    fun `pills are drawn from a little before they show, and only then do vehicles glide`() {
        val view = LiveView(9.0)
        assertFalse(view.pills)
        assertEquals(0, view.glideRules(1_500).millis)

        view.show(prague, 10.0)
        assertTrue(view.pills)
        assertEquals(1_500, view.glideRules(1_500).millis)
    }

    @Test
    fun `only what's in the area is drawn, and the selected one wherever it is`() {
        val near = vehicle("near", lat = 50.05, lon = 14.1)
        val far = vehicle("far", lat = 49.0)
        val wanted = WantedVehicles(listOf(near, far), null, alone = false, 1_500, prague, pills = false)

        assertEquals(listOf(near), wanted.drawn())
        assertEquals(listOf(near, far), wanted.copy(selected = far).drawn())
        assertEquals(listOf(far), wanted.copy(selected = far, alone = true).drawn())
        assertEquals(listOf(far), wanted.copy(selected = far).let { it.pictured(it.drawn()) })
    }
}
