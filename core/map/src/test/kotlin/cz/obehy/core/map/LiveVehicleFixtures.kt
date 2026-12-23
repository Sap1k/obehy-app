package cz.obehy.core.map

import cz.obehy.core.model.LatLon
import cz.obehy.core.model.LiveVehicle
import cz.obehy.core.model.Mode
import cz.obehy.core.model.VehiclePosition
import java.time.Instant

internal val NOW: Instant = Instant.parse("2026-12-23T10:00:00Z")

/** Close enough in that a hundredth of a degree is a move to be seen. */
internal val GLIDING = GlideRules(millis = 1_000, zoom = 14.0, view = null)

internal fun vehicle(
    id: String,
    lat: Double = 50.0,
    lon: Double = 14.0,
    line: String = "22",
    bearing: Double? = null,
    estimated: Boolean = false,
    seenAt: Instant? = NOW,
    delayMinutes: Long? = null,
    late: Boolean = false,
) = LiveVehicle(
    id = id,
    at = VehiclePosition(LatLon(lat, lon), bearing, estimated, seenAt),
    mode = Mode.Tram,
    line = line,
    color = "AA0000",
    textColor = "FFFFFF",
    headsign = null,
    delayMinutes = delayMinutes,
    late = late,
    trip = null,
)
