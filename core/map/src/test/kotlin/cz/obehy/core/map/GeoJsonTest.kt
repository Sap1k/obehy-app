package cz.obehy.core.map

import cz.obehy.core.model.LatLon
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class GeoJsonTest {
    @Test
    fun `names come through whatever is in them`() {
        val name = "U \"Lva\" \\ dvůr"
        val json = listOf(pointFeature(LatLon(50.0, 14.0), "{\"name\":${name.quoted()}}")).toCollection()
        val feature =
            Json
                .parseToJsonElement(json)
                .jsonObject
                .getValue("features")
                .jsonArray
                .single()
                .jsonObject

        assertEquals(JsonPrimitive(name), feature.getValue("properties").jsonObject["name"])
    }

    @Test
    fun `a line needs two points`() {
        assertEquals(NO_FEATURES, listOf(LatLon(50.0, 14.0)).toLineSource())
        val line = listOf(LatLon(50.0, 14.0), LatLon(50.1, 14.2)).toLineSource()
        assertEquals(true, "[[14.0,50.0],[14.2,50.1]]" in line)
    }

    @Test
    fun `the live style has a source for each kind of vehicle beside its own`() {
        val style = Json.parseToJsonElement("""{"version":8,"sources":{"tiles":{"type":"vector"}},"layers":[]}""")
        val sources =
            style.jsonObject
                .withVehicles()
                .getValue("sources")
                .jsonObject

        assertEquals(setOf("tiles") + VehicleSource.entries.map { it.id }, sources.keys)
        assertEquals(JsonPrimitive(true), (sources.getValue("live-gliding") as JsonObject)["synchronousUpdate"])
    }
}
