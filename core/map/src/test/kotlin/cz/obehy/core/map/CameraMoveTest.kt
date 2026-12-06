package cz.obehy.core.map

import cz.obehy.core.model.LatLon
import org.junit.Assert.assertEquals
import org.junit.Test

class CameraMoveTest {
    private val route = listOf(LatLon(50.0, 14.0), LatLon(50.1, 14.4))
    private val vehicle = LatLon(50.05, 14.2)

    private fun placed(
        framing: MapFraming,
        width: Float = 400f,
        points: List<LatLon> = route,
    ) = Placed(framing.camera(points, width, 300f), framing, points)

    private val whole = placed(MapFraming.Whole)
    private val following = placed(MapFraming.Follow(vehicle, 14.0))

    @Test
    fun `a map where it belongs stays`() {
        assertEquals(CameraMove.Stay, cameraMove(whole, placed(MapFraming.Whole), byHand = false))
    }

    @Test
    fun `another framing eases over`() {
        assertEquals(CameraMove.Reframe, cameraMove(whole, following, byHand = false))
        assertEquals(CameraMove.Reframe, cameraMove(following, whole, byHand = false))
        // Asked for by the user, so also from a view of their own.
        assertEquals(
            CameraMove.Reframe,
            cameraMove(whole, placed(MapFraming.Focus(route.take(1) + vehicle)), byHand = true),
        )
    }

    @Test
    fun `a route that arrives later is framed when it does`() {
        val longer = route + LatLon(50.6, 15.0)

        assertEquals(CameraMove.Reframe, cameraMove(whole, placed(MapFraming.Whole, points = longer), byHand = false))
    }

    @Test
    fun `a followed vehicle is glided along with`() {
        val next = placed(MapFraming.Follow(LatLon(50.06, 14.21), 14.0))

        assertEquals(CameraMove.Glide, cameraMove(following, next, byHand = false))
    }

    @Test
    fun `hands that take the map off the vehicle keep their view`() {
        assertEquals(CameraMove.Stay, cameraMove(following, whole, byHand = true))
    }

    @Test
    fun `a vehicle moving on doesn't pull the map from the hands on it`() {
        // The vehicle's next position comes before following is told to stop.
        val next = placed(MapFraming.Follow(LatLon(50.06, 14.21), 14.0))

        assertEquals(CameraMove.Stay, cameraMove(following, next, byHand = true))
    }

    @Test
    fun `the same view in a map of another size is taken at once`() {
        assertEquals(CameraMove.Jump, cameraMove(whole, placed(MapFraming.Whole, width = 800f), byHand = false))
    }

    @Test
    fun `a view of the user's own outlasts a change of size`() {
        assertEquals(CameraMove.Stay, cameraMove(whole, placed(MapFraming.Whole, width = 800f), byHand = true))
    }
}
