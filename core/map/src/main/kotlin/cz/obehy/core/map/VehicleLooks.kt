package cz.obehy.core.map

import cz.obehy.core.model.LiveVehicle
import cz.obehy.core.ui.components.VehicleCertainty
import java.time.Instant

/** The look of a vehicle without a picture: a plain dot, which the map draws itself. */
internal const val DOT = "dot"

/**
 * The pictures a vehicle is drawn with, by name: its [pill], and its [tip] when it has a heading. The
 * pill doesn't say which way it faces: the map turns the tip, so a corner needs nothing new drawn.
 */
internal data class VehicleLook(
    val pill: String,
    val tip: String? = null,
) {
    /**
     * This look as far as the map has its pictures ([ready]). Until a new pill is drawn a vehicle
     * keeps the one it had [before], or stays a dot, so it never blinks out.
     */
    fun drawable(
        ready: Set<String>,
        before: VehicleLook?,
    ): VehicleLook {
        val shown = listOfNotNull(pill, before?.pill).firstOrNull { it in ready } ?: return VehicleLook(DOT)
        return VehicleLook(shown, tip?.takeIf { it in ready })
    }
}

/** What a marker's picture shows, enough to draw it: a vehicle's pill, or a [tip] in its colours. */
internal data class MarkerPicture(
    val line: String,
    val color: String?,
    val textColor: String?,
    val certainty: VehicleCertainty,
    val delayMinutes: Long?,
    val tip: Boolean,
    val selected: Boolean,
) {
    /** All it shows, so that the same picture is drawn once however many vehicles have it. */
    val name: String
        get() =
            listOf(if (tip) "tip" else "pill", line, color, textColor, certainty, delayMinutes, selected)
                .joinToString("|")
}

/** Every vehicle's look, and the pictures these take. */
internal class VehicleLooks(
    val byVehicle: Map<String, VehicleLook>,
    val pictures: Map<String, MarkerPicture>,
)

/** How [vehicles] look at [now]: all judged at one moment, as a name must match its picture. */
internal fun looksOf(
    vehicles: List<LiveVehicle>,
    selectedId: String?,
    now: Instant,
): VehicleLooks {
    val tips = LinkedHashMap<String, MarkerPicture>()
    val pills = LinkedHashMap<String, MarkerPicture>()
    val looks =
        vehicles.associate { vehicle ->
            val pill =
                MarkerPicture(
                    line = vehicle.line ?: "",
                    color = vehicle.color,
                    textColor = vehicle.textColor,
                    certainty = vehicle.certaintyAt(now),
                    delayMinutes = vehicle.delayMinutes?.takeIf { vehicle.late },
                    tip = false,
                    selected = vehicle.id == selectedId,
                )
            // A tip is the same whatever the line and its delay.
            val tip = pill.copy(line = "", delayMinutes = null, tip = true).takeIf { vehicle.at.bearing != null }
            val look = VehicleLook(pill.name, tip?.name)
            pills[look.pill] = pill
            if (tip != null && look.tip != null) tips[look.tip] = tip
            vehicle.id to look
        }
    // Tips first, as they're quick to draw.
    return VehicleLooks(looks, tips + pills)
}

private fun LiveVehicle.certaintyAt(now: Instant): VehicleCertainty =
    when {
        at.estimated -> VehicleCertainty.Estimated
        at.isStaleAt(now) -> VehicleCertainty.Stale
        else -> VehicleCertainty.Live
    }
