package cz.obehy.core.map

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraAsksTest {
    @Test
    fun `a new ask is answered`() {
        val asks = CameraAsks()

        assertTrue(asks.answers(1))
        assertTrue(asks.answers(2))
    }

    @Test
    fun `an ask is answered again while the map is still where it put it`() {
        val asks = CameraAsks()
        asks.answers(1)

        // The sheet over the map has grown: the same ask, with less room.
        assertTrue(asks.answers(1))
    }

    @Test
    fun `an ask the user has moved away from doesn't pull the map back`() {
        val asks = CameraAsks()
        asks.answers(1)
        asks.movedByHand()

        assertFalse(asks.answers(1))
        assertTrue(asks.answers(2))
    }

    @Test
    fun `moving the map by hand with nothing asked changes nothing`() {
        val asks = CameraAsks()
        asks.movedByHand()

        assertTrue(asks.answers(1))
    }

    @Test
    fun `once nothing is asked, the same number is a new ask`() {
        // A view model started anew counts its asks from the start again.
        val asks = CameraAsks()
        asks.answers(1)
        asks.movedByHand()
        asks.none()

        assertTrue(asks.answers(1))
    }
}
