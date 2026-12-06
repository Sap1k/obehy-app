package cz.obehy.core.map

import cz.obehy.core.model.LatLon
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot

/** Where a stop's name is written from its mark. */
internal enum class NameSide(
    /** The value of the stop's `side` property in the map's source. */
    val key: String,
    /** MapLibre's anchors to try, in order: the corner or edge of the text that sits at the stop. */
    val anchors: List<String>,
) {
    /** East of the stop, as a name is read. */
    East("east", listOf("left", "right", "top", "bottom")),

    /** East of it and above: the route runs east from here. */
    Above("above", listOf("bottom-left", "top-left", "bottom", "top", "right")),

    /** East of it and below. */
    Below("below", listOf("top-left", "bottom-left", "top", "bottom", "right")),
}

/** A name is taken to be this long, as a share of the larger side of what the route covers. */
private const val NAME_LENGTH = 0.4

/** Where a name starts and how far up and down it reaches, as shares of its length. */
private const val NAME_START = 0.05
private const val NAME_HALF_HEIGHT = 0.12
private const val NAME_HEIGHT = 0.3

/** How finely a path is walked, as a share of a name's length. */
private const val STEP = 0.04

private const val METRES_PER_DEGREE = 111_320.0

/**
 * Where to write the name of the stop at [stop] so that it doesn't lie on the route drawn through
 * [paths]: east of it, unless the route runs east from there (Praha to Brno), in which case it goes
 * above or below, whichever side the route keeps clear. The name's size is taken from what the
 * route covers, as the map is framed on that.
 */
internal fun nameSide(
    stop: LatLon,
    paths: List<List<LatLon>>,
): NameSide {
    val all = paths.flatten()
    if (all.size < 2) return NameSide.East
    val shrink = cos(Math.toRadians(stop.lat))

    fun x(point: LatLon) = (point.lon - stop.lon) * shrink * METRES_PER_DEGREE

    fun y(point: LatLon) = (point.lat - stop.lat) * METRES_PER_DEGREE
    val across = (all.maxOf { it.lon } - all.minOf { it.lon }) * shrink * METRES_PER_DEGREE
    val along = (all.maxOf { it.lat } - all.minOf { it.lat }) * METRES_PER_DEGREE
    val length = maxOf(across, along) * NAME_LENGTH
    if (length <= 0.0) return NameSide.East
    var east = 0
    var above = 0
    var below = 0
    val step = length * STEP
    paths.forEach { path ->
        path.zipWithNext { from, to ->
            val fromX = x(from)
            val fromY = y(from)
            val toX = x(to)
            val toY = y(to)
            // Nowhere near where a name could be: not worth walking.
            if (maxOf(fromX, toX) < 0 || minOf(fromX, toX) > length) return@zipWithNext
            if (minOf(fromY, toY) > length * NAME_HEIGHT ||
                maxOf(fromY, toY) < -length * NAME_HEIGHT
            ) {
                return@zipWithNext
            }
            val steps = ceil(hypot(toX - fromX, toY - fromY) / step).toInt().coerceIn(1, MAX_STEPS)
            for (at in 0..steps) {
                val px = fromX + (toX - fromX) * at / steps
                val py = fromY + (toY - fromY) * at / steps
                if (px < length * NAME_START || px > length) continue
                when {
                    py > length * NAME_HEIGHT || py < -length * NAME_HEIGHT -> Unit
                    py > length * NAME_HALF_HEIGHT -> above++
                    py < -length * NAME_HALF_HEIGHT -> below++
                    else -> east++
                }
            }
        }
    }
    return when {
        east == 0 -> NameSide.East
        above <= below -> NameSide.Above
        else -> NameSide.Below
    }
}

/** A long straight stretch is walked in no more steps than this. */
private const val MAX_STEPS = 64
