package cz.obehy.core.map

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.util.concurrent.ConcurrentHashMap

/** The live map's style for this [look], if it has been made. */
internal fun preparedLiveStyle(look: MapLook): String? = liveStyles[look]

/** The live map's style, made away from the main thread, once per [look]. */
internal suspend fun liveStyle(
    context: Context,
    look: MapLook,
): String =
    liveStyles[look]
        ?: withContext(Dispatchers.Default) { journeyMap(context, look, emptyList()).withVehicles().toString() }
            .also { liveStyles[look] = it }

private val liveStyles = ConcurrentHashMap<MapLook, String>()

/**
 * This style with an empty source for each [VehicleSource]. They're the style's own rather than
 * composed, so a step of a glide replaces the data of one and touches nothing else. The map draws
 * new data of theirs in its very next frame, and in the order it's given: that's what lets a vehicle
 * change sources without blinking. No vehicle is laid out twice for being near a tile's edge, as it's
 * drawn whole past the edge anyway: moving many takes half the time so.
 */
internal fun JsonObject.withVehicles(): JsonObject {
    val empty =
        buildJsonObject {
            put("type", "geojson")
            put("synchronousUpdate", true)
            put("buffer", 0)
            put("data", Json.parseToJsonElement(NO_FEATURES))
        }
    val sources = JsonObject(getValue("sources").jsonObject + VehicleSource.entries.associate { it.id to empty })
    return JsonObject(this + ("sources" to sources))
}
