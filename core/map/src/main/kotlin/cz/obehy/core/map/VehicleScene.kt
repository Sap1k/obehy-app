package cz.obehy.core.map

import cz.obehy.core.model.LatLon
import cz.obehy.core.model.LiveVehicle

/**
 * The map's sources of vehicles. Apart, because the map lays a source out again whenever its data
 * changes: a frame of a glide costs only the vehicles that glide.
 */
internal enum class VehicleSource(
    val id: String,
) {
    /** Those standing still. */
    Resting("live-resting"),

    /** Those on their way to a new position. */
    Gliding("live-gliding"),

    /** The one the user picked, drawn over the rest. */
    Selected("live-selected"),
}

/** All that [source] holds from now on. */
internal data class SourceUpdate(
    val source: VehicleSource,
    val json: String,
)

/** What dots are coloured with: [route] when a vehicle has no route colour, and [surface] around or inside. */
internal data class DotColours(
    val route: String,
    val surface: String,
)

/** The vehicles to draw, and how. */
internal class VehicleCast(
    val vehicles: List<LiveVehicle>,
    val selectedId: String?,
    val looks: Map<String, VehicleLook>,
    /** The pictures the map has by now. */
    val ready: Set<String>,
)

/**
 * The vehicles as the map draws them: which source each is in, and where it is there. Works out what
 * the map has to be told, without telling it, so it can run away from the main thread.
 */
internal class VehicleScene private constructor(
    private val markers: Map<String, Marker>,
    private val motion: VehicleMotion,
    private val gliding: Set<String>,
    private val selected: String?,
) {
    constructor() : this(emptyMap(), VehicleMotion(), emptySet(), null)

    /** A vehicle ready to be put anywhere: only its place changes from frame to frame. */
    private class Marker(
        val look: VehicleLook,
        val properties: String,
    )

    /** The scene from [now] on. [reach] tells how far out from a line's pill its tip goes, for a heading. */
    fun next(
        cast: VehicleCast,
        now: Long,
        rules: GlideRules,
        colours: DotColours,
        reach: (String, Float) -> Float?,
    ): VehicleScene {
        val motion = motion.towards(cast.vehicles, now, rules)
        val markers =
            cast.vehicles.associate { vehicle ->
                val before = markers[vehicle.id]?.look
                // One that needs no pictures now (zoomed out) keeps its last: nothing new to send.
                val look = (cast.looks[vehicle.id] ?: before)?.drawable(cast.ready, before) ?: VehicleLook(DOT)
                vehicle.id to Marker(look, vehicle.properties(look, colours, reach))
            }
        // Until its picture is drawn, the selected one stays a dot among the rest.
        val selected = cast.selectedId?.takeIf { id -> markers[id]?.let { it.look.pill != DOT } == true }
        val gliding = markers.keys.filterTo(mutableSetOf()) { it != selected && motion.isMoving(it, now) }
        return VehicleScene(markers, motion, gliding, selected)
    }

    /**
     * What to tell the map, in order, to get from the scene [before] to this one. Each update reaches
     * it on its own, so a vehicle changing sources is put in the new one before it leaves the old:
     * never in neither for a frame.
     */
    fun updatesFrom(
        before: VehicleScene,
        now: Long,
    ): List<SourceUpdate> {
        val picked = setOfNotNull(selected)
        val resting = markers.keys.filter { it !in gliding && it !in picked }
        return listOf(
            update(VehicleSource.Gliding, gliding + before.gliding, now),
            update(VehicleSource.Selected, picked + setOfNotNull(before.selected), now),
            update(VehicleSource.Resting, resting, now),
            update(VehicleSource.Gliding, gliding, now),
            update(VehicleSource.Selected, picked, now),
        )
    }

    /** What to tell the map for one more frame of the glides under way. */
    fun frame(now: Long): List<SourceUpdate> =
        listOf(
            update(VehicleSource.Gliding, gliding, now),
            update(VehicleSource.Selected, setOfNotNull(selected), now),
        )

    /** The names of the pictures the vehicles are drawn with. */
    val pictures: Set<String>
        get() = markers.values.flatMapTo(mutableSetOf()) { listOfNotNull(it.look.pill, it.look.tip) }

    /**
     * The least time from one step of the glides to the next: every frame of an ordinary screen while
     * few glide, longer the more there are, as moving each takes the map time it needs to follow a finger.
     */
    val stepMillis: Long
        get() = maxOf(LEAST_STEP_MS, gliding.size / GLIDERS_PER_MS)

    /** Whether so many glide that each step holds up the map. */
    val isCrowded: Boolean
        get() = gliding.size > CROWD

    /** Whether anything still moves at [now]. */
    fun isMoving(now: Long): Boolean =
        gliding.any { motion.isMoving(it, now) } || (selected != null && motion.isMoving(selected, now))

    private fun update(
        source: VehicleSource,
        ids: Collection<String>,
        now: Long,
    ) = SourceUpdate(
        source,
        ids
            .mapNotNull { id ->
                val marker = markers[id] ?: return@mapNotNull null
                motion.at(id, now)?.let { pointFeature(it, marker.properties) }
            }.toCollection(),
    )
}

/** A little under a frame at 60 Hz: a faster screen would only cost the map more. */
private const val LEAST_STEP_MS = 15L

/** More gliding vehicles than this are a crowd: a busy city's, never a town's. */
private const val CROWD = 60

/** How many gliding vehicles add a millisecond to a step: some 300 make 30 steps a second. */
private const val GLIDERS_PER_MS = 10L

private fun LiveVehicle.properties(
    look: VehicleLook,
    colours: DotColours,
    reach: (String, Float) -> Float?,
): String {
    val route = color?.asMapColour() ?: colours.route
    val bearing = at.bearing
    // A guess is hollow, as a dot too.
    val (fill, rim) = if (at.estimated) colours.surface to route else route to colours.surface
    return buildString {
        append("{\"id\":").append(id.quoted())
        append(",\"pill\":").append(look.pill.quoted())
        append(",\"fill\":").append(fill.quoted())
        append(",\"rim\":").append(rim.quoted())
        if (look.tip != null && bearing != null) {
            // Set out to where the pill's edge is, that way.
            reach(line ?: "", bearing.toFloat())?.let {
                append(",\"tip\":").append(look.tip.quoted())
                append(",\"bearing\":").append(bearing)
                append(",\"reach\":[0,").append(-it).append(']')
            }
        }
        append('}')
    }
}
