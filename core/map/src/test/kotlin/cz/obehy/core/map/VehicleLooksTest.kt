package cz.obehy.core.map

import cz.obehy.core.ui.components.VehicleCertainty
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VehicleLooksTest {
    @Test
    fun `vehicles that look the same share a picture, whichever way they face`() {
        val looks = looksOf(listOf(vehicle("a", bearing = 10.0), vehicle("b", bearing = 200.0)), null, NOW)

        assertEquals(looks.byVehicle["a"], looks.byVehicle["b"])
        assertEquals(2, looks.pictures.size)
        assertEquals(
            true,
            looks.pictures.values
                .first()
                .tip,
        )
    }

    @Test
    fun `tips are shared between lines and delays`() {
        val a = vehicle("a", line = "22", bearing = 1.0)
        val b = vehicle("b", line = "9", bearing = 1.0, delayMinutes = 7, late = true)
        val looks = looksOf(listOf(a, b), null, NOW).byVehicle

        assertEquals(looks["a"]?.tip, looks["b"]?.tip)
        assertNotEquals(looks["a"]?.pill, looks["b"]?.pill)
    }

    @Test
    fun `a delay shows only once it counts as late`() {
        val pictures = looksOf(listOf(vehicle("a", delayMinutes = 1)), null, NOW).pictures

        assertNull(pictures.values.single().delayMinutes)
    }

    @Test
    fun `the selected, the stale and the estimated have pictures of their own`() {
        val old = NOW.minusSeconds(600)
        val vehicles =
            listOf(vehicle("a"), vehicle("b"), vehicle("c", seenAt = old), vehicle("d", seenAt = old, estimated = true))
        val looks = looksOf(vehicles, "b", NOW)

        assertEquals(
            4,
            looks.byVehicle.values
                .map { it.pill }
                .toSet()
                .size,
        )
        assertEquals(
            listOf(VehicleCertainty.Live, VehicleCertainty.Live, VehicleCertainty.Stale, VehicleCertainty.Estimated),
            looks.byVehicle.values.map { looks.pictures.getValue(it.pill).certainty },
        )
        assertEquals(
            "b",
            looks.byVehicle.entries
                .single { looks.pictures.getValue(it.value.pill).selected }
                .key,
        )
    }

    @Test
    fun `until its picture is there, a vehicle keeps the one it had or stays a dot`() {
        val wanted = VehicleLook("new", "tip")

        assertEquals(VehicleLook(DOT), wanted.drawable(emptySet(), null))
        assertEquals(VehicleLook(DOT), wanted.drawable(setOf("tip"), VehicleLook("old")))
        assertEquals(VehicleLook("old", "tip"), wanted.drawable(setOf("old", "tip"), VehicleLook("old")))
        assertEquals(VehicleLook("new"), wanted.drawable(setOf("old", "new"), VehicleLook("old")))
    }
}
