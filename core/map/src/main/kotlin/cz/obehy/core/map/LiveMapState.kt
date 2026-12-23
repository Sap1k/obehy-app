package cz.obehy.core.map

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.intl.Locale
import cz.obehy.core.model.LatLon
import cz.obehy.core.model.LiveStop
import cz.obehy.core.model.MapBounds
import org.maplibre.compose.camera.CameraPosition
import org.maplibre.compose.map.DefaultMapRuntime
import org.maplibre.compose.map.MapState
import org.maplibre.compose.style.BaseStyle
import org.maplibre.spatialk.geojson.Position
import kotlin.math.cos
import kotlin.math.pow

/** Where a live map looks when it's first opened. */
data class MapStart(
    val at: LatLon,
    val zoom: Double,
) {
    /** About what a phone shows from here: enough to ask for what's there before the map says. */
    fun view(): MapBounds {
        val degreesPerDp = 360 / (TILE_DP * 2.0.pow(zoom))
        val dx = PHONE_WIDTH_DP * degreesPerDp / 2
        val dy = PHONE_HEIGHT_DP * degreesPerDp * cos(Math.toRadians(at.lat)) / 2
        return MapBounds(at.lon - dx, at.lat - dy, at.lon + dx, at.lat + dy)
    }

    internal fun camera() = CameraPosition(Position(at.lon, at.lat), zoom = zoom)

    private companion object {
        const val TILE_DP = 512
        const val PHONE_WIDTH_DP = 400
        const val PHONE_HEIGHT_DP = 800
    }
}

/**
 * A live map that outlives its screen: however often its [LiveMap] comes and goes, it's found as it
 * was left, loaded and with its markers drawn. Whoever keeps one closes it when done.
 */
@Stable
class LiveMapState : AutoCloseable {
    private var opened: OpenLiveMap? = null

    /** The map, opened with this [style] and [camera] if it isn't yet. */
    internal fun open(
        style: BaseStyle,
        camera: CameraPosition,
    ): OpenLiveMap = opened ?: OpenLiveMap(style, camera).also { opened = it }

    override fun close() {
        opened?.map?.close()
        opened = null
    }

    /** Keeps where the map looks for when the app is killed; the map itself is kept here. */
    internal fun saver(style: BaseStyle): Saver<OpenLiveMap, Any> =
        listSaver(
            save = { open ->
                open.map.cameraPosition.let {
                    listOf(it.center.longitude, it.center.latitude, it.zoom, it.bearing, it.pitch)
                }
            },
            restore = { (lon, lat, zoom, bearing, pitch) ->
                open(style, CameraPosition(Position(lon, lat), zoom = zoom, bearing = bearing, pitch = pitch))
            },
        )
}

/** What the composed layers of a live map show; its vehicles go past composition (see [LiveVehicles]). */
internal data class LiveContent(
    val stops: List<LiveStop> = emptyList(),
    val path: LivePath? = null,
    val me: LatLon? = null,
    val from: LatLon? = null,
)

/** The map itself, and all that's worth keeping with it. */
@Stable
internal class OpenLiveMap(
    style: BaseStyle,
    camera: CameraPosition,
) {
    var content by mutableStateOf(LiveContent())
    val view = LiveView(camera.zoom)

    /** The markers' pictures the map has; null until some are drawn for the style it has now. */
    var pictures: MarkerPictures? = null

    val map: MapState =
        DefaultMapRuntime.instance.createMapState(
            baseStyle = style,
            cameraPosition = camera,
            textLocale = Locale.current,
        ) {
            LiveLayers(content.stops, content.path, content.me, content.from)
        }
}
