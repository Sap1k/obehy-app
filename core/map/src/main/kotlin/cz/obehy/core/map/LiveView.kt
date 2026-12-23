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

/**
 * What a live map has in view, as far as its vehicles care. Only [area] and [pills] are watched, and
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
    var pills: Boolean by mutableStateOf(needsPills())
        private set

    private var bounds: MapBounds? = null

    /** The camera came to rest on [bounds], [zoom] in. */
    fun show(
        bounds: MapBounds,
        zoom: Double,
    ) {
        this.bounds = bounds
        this.zoom = zoom
        pills = needsPills()
        if (area?.covers(bounds) != true) area = bounds.grown(VIEW_MARGIN)
    }

    private fun needsPills() = zoom >= PILLS_FROM - PILL_LEAD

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

    /** Those of [drawn] that need pictures: dots go without. */
    fun pictured(drawn: List<LiveVehicle>): List<LiveVehicle> = if (pills) drawn else listOfNotNull(selected)
}
