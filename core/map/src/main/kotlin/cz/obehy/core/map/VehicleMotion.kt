package cz.obehy.core.map

import cz.obehy.core.model.LatLon
import cz.obehy.core.model.LiveVehicle
import cz.obehy.core.model.MapBounds
import kotlin.math.abs
import kotlin.math.pow

/**
 * How long a vehicle takes to slide to a position it was reported at: just enough for the eye to
 * follow, since all the while it's shown behind where it's known to be.
 */
const val GLIDE_MS = 1_500

/** Further than this (degrees, about 2 km) is a jump, not a move: drawn in place. */
private const val JUMP = 0.02

/** A move shorter than this (in dp on screen) isn't glided: it can't be seen. */
private const val SNAP_DP = 2.0

/** How many degrees one dp spans at zoom 0 (512 dp tiles round the world). */
private const val DEGREES_PER_DP_AT_ZOOM_0 = 360.0 / 512.0

/** A vehicle's way [from] where it was drawn [to] where it was reported, at an even pace. Times are in ms. */
internal class Glide(
    private val from: LatLon,
    val to: LatLon,
    private val start: Long,
    private val millis: Int,
) {
    fun at(now: Long): LatLon {
        if (isOver(now)) return to
        val share = (now - start).coerceAtLeast(0).toDouble() / millis
        return LatLon(from.lat + (to.lat - from.lat) * share, from.lon + (to.lon - from.lon) * share)
    }

    fun isOver(now: Long): Boolean = now - start >= millis

    companion object {
        /** Not going anywhere: at [place] already. */
        fun still(place: LatLon) = Glide(place, place, start = 0, millis = 0)
    }
}

/** The time glides go by: the frames', less all the time it was held. */
internal class GlideClock {
    private var last: Long? = null
    private var held = 0L

    /** The time at a frame drawn at [frame]; when [held], the same as at the frame before. */
    fun at(
        frame: Long,
        held: Boolean,
    ): Long {
        if (held) this.held += frame - (last ?: frame)
        last = frame
        return frame - this.held
    }
}

/** What decides which vehicles glide: over how long, and what of it can be seen at this [zoom] in this [view]. */
internal class GlideRules(
    val millis: Int,
    private val zoom: Double,
    private val view: MapBounds?,
) {
    /** Whether a move can be told from a jump, and from standing still, and happens where someone sees it. */
    fun glides(
        from: LatLon,
        to: LatLon,
    ): Boolean {
        if (millis <= 0) return false
        val step = maxOf(abs(from.lat - to.lat), abs(from.lon - to.lon))
        val smallest = SNAP_DP * DEGREES_PER_DP_AT_ZOOM_0 / 2.0.pow(zoom)
        return step in smallest..JUMP && (view == null || from in view || to in view)
    }
}

/**
 * Where each vehicle is drawn, and is going. Each keeps its own time: news of one, or a new look
 * of it, never makes another start over.
 */
internal class VehicleMotion private constructor(
    private val glides: Map<String, Glide>,
) {
    constructor() : this(emptyMap())

    /** Where vehicle [id] is drawn at [now]. */
    fun at(
        id: String,
        now: Long,
    ): LatLon? = glides[id]?.at(now)

    fun isMoving(
        id: String,
        now: Long,
    ): Boolean = glides[id]?.isOver(now) == false

    /** The motion from [now] on, with [vehicles] on their way from where they're drawn to their latest positions. */
    fun towards(
        vehicles: List<LiveVehicle>,
        now: Long,
        rules: GlideRules,
    ): VehicleMotion =
        VehicleMotion(
            vehicles.associate { vehicle ->
                val to = vehicle.at.position
                val glide = glides[vehicle.id]
                vehicle.id to
                    when {
                        glide == null || rules.millis <= 0 -> Glide.still(to)
                        glide.to == to -> glide
                        rules.glides(glide.at(now), to) -> Glide(glide.at(now), to, now, rules.millis)
                        else -> Glide.still(to)
                    }
            },
        )
}
