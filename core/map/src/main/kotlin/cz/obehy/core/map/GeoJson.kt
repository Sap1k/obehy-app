package cz.obehy.core.map

import cz.obehy.core.model.LatLon

// GeoJSON put together as text: the map reads it from text, and there's a lot of it.

/** A map source with nothing in it. */
internal const val NO_FEATURES = """{"type":"FeatureCollection","features":[]}"""

/** A point of a map source, with its [properties] as a JSON object. */
internal fun pointFeature(
    at: LatLon,
    properties: String = "{}",
) = """{"type":"Feature","properties":$properties,"geometry":{"type":"Point","coordinates":[${at.lon},${at.lat}]}}"""

/** What a map source holds, of these features. */
internal fun List<String>.toCollection(): String =
    joinToString(",", """{"type":"FeatureCollection","features":[""", "]}")

/** The line through these points as a map source, empty when there are too few of them. */
internal fun List<LatLon>.toLineSource(): String {
    if (size < 2) return NO_FEATURES
    val points = joinToString(",") { "[${it.lon},${it.lat}]" }
    return listOf(
        """{"type":"Feature","properties":{},"geometry":{"type":"LineString","coordinates":[$points]}}""",
    ).toCollection()
}

internal fun String.quoted(): String = "\"" + replace("\\", "\\\\").replace("\"", "\\\"") + "\""

/** A route's colour, given as `RRGGBB` with or without its `#`, as the map reads it. */
internal fun String.asMapColour(): String = "#" + removePrefix("#")
