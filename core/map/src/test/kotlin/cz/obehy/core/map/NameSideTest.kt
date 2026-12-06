package cz.obehy.core.map

import cz.obehy.core.model.LatLon
import org.junit.Assert.assertEquals
import org.junit.Test

class NameSideTest {
    private val praha = LatLon(50.083, 14.435)
    private val kolin = LatLon(50.025, 15.213)
    private val brno = LatLon(49.190, 16.613)

    @Test
    fun `a name goes east of a stop the route leaves another way`() {
        val route = listOf(praha, kolin, LatLon(49.9, 16.45), brno)

        // Into Brno the route comes from the north: nothing lies east of it.
        assertEquals(NameSide.East, nameSide(brno, listOf(route)))
        // A stop on its own has nothing to keep clear of.
        assertEquals(NameSide.East, nameSide(praha, emptyList()))
    }

    @Test
    fun `where the route runs east from a stop, its name goes on the side the route keeps clear`() {
        // Praha to Brno: east and a little south at first, so the name goes above.
        val falling = listOf(praha, kolin, LatLon(49.9, 16.45), brno)
        assertEquals(NameSide.Above, nameSide(praha, listOf(falling)))

        // East and well to the north: below.
        val rising = listOf(praha, LatLon(50.25, 15.2), LatLon(50.4, 15.83), LatLon(50.6, 16.6))
        assertEquals(NameSide.Below, nameSide(praha, listOf(rising)))
    }

    @Test
    fun `another leg of the journey counts as much as the stop's own`() {
        // Tábor to Praha comes in from the south; the next ride leaves Praha eastwards.
        val first = listOf(LatLon(49.414, 14.677), praha)
        val second = listOf(praha, kolin, LatLon(49.6, 17.25))

        assertEquals(NameSide.Above, nameSide(praha, listOf(first, second)))
    }
}
