package cz.obehy.core.map

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import cz.obehy.core.model.LiveVehicle
import cz.obehy.core.model.MapBounds

/** Vehicles are dots below this zoom, their pills from it on. */
internal const val PILLS_FROM = 11f

/** Pictures are drawn a little before pills show, so they're there when they do. */
private const val PILL_LEAD = 1f

/** The vehicles worked on reach this far past the view (a share of it), so a small pan finds them drawn. */
private const val VIEW_MARGIN = 0.5

/** Once they reach across this many views, zoomed in, there are too many of them out of sight. */
private const val VIEWS_ACROSS = 5

/**
 * What a live map has in view, as far as its vehicles care. Only [area], [pills] and [closeIn] are watched, and
 * they change seldom: a pan within the area, or a zoom that keeps dots dots, costs nothing.
 */
@Stable
internal class LiveView(
    private var zoom: Double,
) {
    /** The view when last outgrown, and a margin; null until the map is there. */
    var area: MapBounds? by mutableStateOf(null)
        private set

    /** Whether pills show, or are about to. */
    var pills: Boolean by mutableStateOf(needsPills(zoom))
        private set

    /** Whether the map has come to rest close enough in for pills, and not left since. */
    var closeIn: Boolean by mutableStateOf(false)
        private set

    private var bounds: MapBounds? = null

    /** Whether a camera on its way, now [zoom] in, is about to show pills that aren't being drawn yet. */
    fun nearsPills(zoom: Double): Boolean = !pills && needsPills(zoom)

    /** The camera is at [bounds], [zoom] in. */
    fun show(
        bounds: MapBounds,
        zoom: Double,
    ) {
        this.bounds = bounds
        this.zoom = zoom
        pills = needsPills(zoom)
        if (zoom < PILLS_FROM) closeIn = false
        val fits = area?.let { it.covers(bounds) && it.across < bounds.across * VIEWS_ACROSS } == true
        if (!fits) area = bounds.grown(VIEW_MARGIN)
    }

    /** The camera stays where it was last [show]n. */
    fun rest() {
        closeIn = zoom >= PILLS_FROM
    }

    private val MapBounds.across: Double get() = east - west

    private fun needsPills(zoom: Double) = zoom >= PILLS_FROM - PILL_LEAD

    /** Dots don't glide: so far out, no one could tell. */
    fun glideRules(millis: Int) = GlideRules(if (pills) millis else 0, zoom, bounds)
}

/** What a live map is asked to draw: the [vehicles] around, and the [selected] one, [alone] while its trip is open. */
internal data class WantedVehicles(
    val vehicles: List<LiveVehicle>,
    val selected: LiveVehicle?,
    val alone: Boolean,
    val glideMillis: Int,
    val area: MapBounds?,
    val pills: Boolean,
) {
    /** The vehicles worth working on: the others would only get in the way of an open trip, or are out of sight. */
    fun drawn(): List<LiveVehicle> {
        val others =
            if (alone) {
                emptyList()
            } else {
                vehicles.filter { it.id != selected?.id && (area == null || it.at.position in area) }
            }
        return others + listOfNotNull(selected)
    }

    /** Those of [drawn] that need pictures, the ones most in view first: dots go without. */
    fun pictured(drawn: List<LiveVehicle>): List<LiveVehicle> {
        if (!pills) return listOfNotNull(selected)
        val middle = area?.center ?: return drawn
        return drawn.sortedBy { if (it.id == selected?.id) -1.0 else it.at.position.metresTo(middle) }
    }
}
