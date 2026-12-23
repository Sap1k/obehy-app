package cz.obehy.feature.map

import cz.obehy.core.model.LatLon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MapStartsTest {
    private val prague = LatLon(50.08, 14.43)

    @Test
    fun `the map opens on Czechia only while no one knows where the user is`() {
        val starts = MapStarts()
        assertEquals(MapStarts.CZECHIA, starts.around(null))
        assertEquals(prague, starts.around(prague).at)
        assertEquals(MapStarts.CZECHIA, starts.around(null))
    }

    @Test
    fun `a few steps don't move where it opens, a walk does`() {
        val starts = MapStarts()
        val first = starts.around(prague)
        assertEquals(first, starts.around(LatLon(50.0805, 14.4305)))

        val further = LatLon(50.09, 14.44)
        assertEquals(further, starts.around(further).at)
    }

    @Test
    fun `what a phone shows is about the place it opens at`() {
        val view = MapStarts().around(prague).view()
        assertTrue(prague in view)
        assertTrue(view.east - view.west < 0.1)
    }
}
