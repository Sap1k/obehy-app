package cz.obehy.core.map

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import cz.obehy.core.model.LatLon
import cz.obehy.core.model.LiveStop
import cz.obehy.core.model.MapMode
import cz.obehy.core.model.Mode
import cz.obehy.core.ui.ObehyTheme
import cz.obehy.core.ui.components.rememberStopSign
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.jsonPrimitive
import org.maplibre.compose.MaplibreComposable
import org.maplibre.compose.expression.Expression
import org.maplibre.compose.expression.dsl.Feature
import org.maplibre.compose.expression.dsl.asBoolean
import org.maplibre.compose.expression.dsl.asDpOffset
import org.maplibre.compose.expression.dsl.asNumber
import org.maplibre.compose.expression.dsl.asString
import org.maplibre.compose.expression.dsl.branch
import org.maplibre.compose.expression.dsl.case
import org.maplibre.compose.expression.dsl.const
import org.maplibre.compose.expression.dsl.convertToColor
import org.maplibre.compose.expression.dsl.eq
import org.maplibre.compose.expression.dsl.image
import org.maplibre.compose.expression.dsl.match
import org.maplibre.compose.expression.dsl.neq
import org.maplibre.compose.expression.dsl.textOffset
import org.maplibre.compose.expression.value.ColorValue
import org.maplibre.compose.expression.value.IconRotationAlignment
import org.maplibre.compose.expression.value.LineCap
import org.maplibre.compose.expression.value.LineJoin
import org.maplibre.compose.expression.value.SymbolAnchor
import org.maplibre.compose.interaction.ClickResult
import org.maplibre.compose.interaction.FeatureClickEvent
import org.maplibre.compose.interaction.FeatureRowsBuilder
import org.maplibre.compose.interaction.MapInteractions
import org.maplibre.compose.layer.CircleLayer
import org.maplibre.compose.layer.CircleLayerBuilder
import org.maplibre.compose.layer.LineLayer
import org.maplibre.compose.layer.SymbolLayer
import org.maplibre.compose.layer.SymbolLayerBuilder
import org.maplibre.compose.source.GeoJsonData
import org.maplibre.compose.source.GeoJsonSource
import org.maplibre.compose.source.getBaseSource
import org.maplibre.compose.source.rememberGeoJsonSource

/**
 * How a live map draws what's on it, from the bottom up: its [stops], the open trip's [path], the
 * vehicles, and [me]. The vehicles' own sources belong to the map's style (see [liveStyle]) and are
 * filled past composition, so none of this is gone over again as they move.
 */
@Composable
@MaplibreComposable
internal fun LiveLayers(
    stops: List<LiveStop>,
    path: LivePath?,
    me: LatLon?,
    from: LatLon?,
) {
    // Kept even while a path hides their layers, so they're back as soon as it closes.
    val stopSource = rememberMapSource(stops) { it.toStopSource() }
    if (path == null) StopLayers(stopSource) else PathLayers(path)
    FromLayer(from)
    RestAndGlide.forEach { source -> VehicleLayers(source) }
    SelectedLayers()
    MeLayers(me)
}

/** A source holding [value] as [toJson] writes it, away from the main thread. */
@Composable
@MaplibreComposable
private fun <T> rememberMapSource(
    value: T,
    toJson: (T) -> String,
): GeoJsonSource {
    val write by rememberUpdatedState(toJson)
    val json by produceState(NO_FEATURES, value) {
        this.value = withContext(Dispatchers.Default) { write(value) }
    }
    return rememberGeoJsonSource(GeoJsonData.JsonString(json))
}

/** Any stop: a plain sign from a little way out, its name once closer still. */
@Composable
@MaplibreComposable
private fun StopLayers(stops: GeoJsonSource) {
    val signs = MapMode.entries.map { it to rememberStopSign(it.sign) }
    val names = labelStyle()
    SymbolLayer(id = STOPS_LAYER, source = stops) {
        minZoom = STOPS_FROM
        iconImage =
            match(
                Feature["sign"].asString(),
                signs.map { (mode, sign) -> branch(mode.name, image(sign)) },
                fallback = image(signs.first { (mode) -> mode == MapMode.Bus }.second),
            )
        alwaysShown()
    }
    val ink = const(MaterialTheme.colorScheme.onSurface)
    SymbolLayer(id = "live-stop-names", source = stops) {
        minZoom = STOP_NAMES_FROM
        label(names, ink)
    }
}

/** The open trip's way, and its stops as the web draws them: rings in its colour, grey once passed, named. */
@Composable
@MaplibreComposable
private fun PathLayers(path: LivePath) {
    val sizes = ObehyTheme.sizes
    val scheme = MaterialTheme.colorScheme
    val surface = const(scheme.surface)
    val route = path.color?.let { const(it.asMapColour()).convertToColor() } ?: const(scheme.secondary)
    val way = rememberMapSource(path.points) { it.toLineSource() }
    LineLayer(id = "live-path-casing", source = way) {
        color = surface
        width = const(sizes.mapPathCasing)
        cap = const(LineCap.Round)
        join = const(LineJoin.Round)
    }
    LineLayer(id = "live-path", source = way) {
        color = route
        width = const(sizes.mapPath)
        join = const(LineJoin.Round)
        if (path.estimated) dasharray = const(listOf<Number>(DASH, GAP)) else cap = const(LineCap.Round)
    }
    val stops = rememberMapSource(path.stops) { it.toPathStopSource() }
    val names = labelStyle()
    CircleLayer(id = "live-trip-stops", source = stops) {
        radius = const(sizes.mapStop)
        color = surface
        strokeColor = passedOr(const(scheme.outline), route)
        strokeWidth = const(sizes.mapStopRim)
    }
    SymbolLayer(id = "live-trip-stop-names", source = stops) {
        minZoom = TRIP_NAMES_FROM
        label(names, passedOr(const(scheme.onSurfaceVariant), const(scheme.onSurface)))
    }
}

private fun passedOr(
    passed: Expression<ColorValue>,
    ahead: Expression<ColorValue>,
): Expression<ColorValue> = case(branch(Feature["passed"].asBoolean(), passed), fallback = ahead)

/** Where the ride starts: a Lime ring round its stop. */
@Composable
@MaplibreComposable
private fun FromLayer(from: LatLon?) {
    val sizes = ObehyTheme.sizes
    val scheme = MaterialTheme.colorScheme
    val source = rememberMapSource(from) { it.toPointSource() }
    CircleLayer(id = "live-trip-from", source = source) {
        radius = const(sizes.mapStop + sizes.mapStopRim)
        color = const(scheme.surface)
        strokeColor = const(scheme.primaryContainer)
        strokeWidth = const(sizes.mapMeRim)
    }
}

/** The user: a dot in a soft halo. */
@Composable
@MaplibreComposable
private fun MeLayers(me: LatLon?) {
    val sizes = ObehyTheme.sizes
    val scheme = MaterialTheme.colorScheme
    val source = rememberMapSource(me) { it.toPointSource() }
    CircleLayer(id = "live-me-halo", source = source) {
        radius = const(sizes.mapMeHalo)
        color = const(scheme.primary)
        opacity = const(ME_HALO)
    }
    CircleLayer(id = "live-me", source = source) {
        radius = const(sizes.mapMe)
        color = const(scheme.primary)
        strokeColor = const(scheme.surface)
        strokeWidth = const(sizes.mapMeRim)
    }
}

/** The vehicles of one source: dots when zoomed out, their pills from [PILLS_FROM]. */
@Composable
@MaplibreComposable
private fun VehicleLayers(from: VehicleSource) {
    val source = getBaseSource<GeoJsonSource>(from.id) ?: return
    val sizes = ObehyTheme.sizes

    fun CircleLayerBuilder.dot() {
        radius = const(sizes.mapVehicleDot)
        color = Feature["fill"].asString().convertToColor()
        strokeColor = Feature["rim"].asString().convertToColor()
        strokeWidth = const(sizes.mapVehicleDotRim)
    }
    CircleLayer(id = from.dots, source = source) {
        maxZoom = PILLS_FROM
        dot()
    }
    // Closer in, a vehicle whose pill isn't drawn yet stays a dot until it is.
    CircleLayer(id = from.waiting, source = source) {
        minZoom = PILLS_FROM
        filter = Feature["pill"].asString() eq const(DOT)
        dot()
    }
    SymbolLayer(id = from.tips, source = source) {
        minZoom = PILLS_FROM
        tip()
    }
    SymbolLayer(id = from.pills, source = source) {
        minZoom = PILLS_FROM
        pill()
    }
}

/** The selected vehicle over the rest: no halo round it, as its own picture is ringed in Lime, and a size up. */
@Composable
@MaplibreComposable
private fun SelectedLayers() {
    val source = getBaseSource<GeoJsonSource>(VehicleSource.Selected.id) ?: return
    SymbolLayer(id = VehicleSource.Selected.tips, source = source) {
        minZoom = PILLS_FROM
        tip()
        iconSize = const(SELECTED_SIZE)
    }
    SymbolLayer(id = VehicleSource.Selected.pills, source = source) {
        pill()
        iconSize = const(SELECTED_SIZE)
    }
}

private fun SymbolLayerBuilder.pill() {
    filter = Feature["pill"].asString() neq const(DOT)
    iconImage = image(Feature["pill"].asString())
    alwaysShown()
}

/** A pill's tip, turned by its vehicle's heading and set out to the pill's edge. */
private fun SymbolLayerBuilder.tip() {
    filter = Feature.has("tip")
    iconImage = image(Feature["tip"].asString())
    iconRotate = Feature["bearing"].asNumber()
    iconRotationAlignment = const(IconRotationAlignment.Map)
    // Out along the heading: the map turns the offset with the tip.
    iconOffset = Feature["reach"].asDpOffset()
    alwaysShown()
}

/** Shown whatever else is on the map there. */
private fun SymbolLayerBuilder.alwaysShown() {
    iconAllowOverlap = const(true)
    iconIgnorePlacement = const(true)
}

/** How a stop's name is written on the map. */
private class LabelStyle(
    val size: TextUnit,
    val halo: Expression<ColorValue>,
    val haloWidth: Dp,
)

@Composable
private fun labelStyle() =
    LabelStyle(
        size = MaterialTheme.typography.labelMedium.fontSize,
        halo = const(MaterialTheme.colorScheme.surface),
        haloWidth = ObehyTheme.sizes.mapStopRim,
    )

/** A stop's name to the right of it, where there's room. */
private fun SymbolLayerBuilder.label(
    style: LabelStyle,
    ink: Expression<ColorValue>,
) {
    textField = Feature["name"].asString()
    textFont = const(listOf(STOP_FONT))
    textSize = const(style.size)
    textColor = ink
    textHaloColor = style.halo
    textHaloWidth = const(style.haloWidth)
    textAnchor = const(SymbolAnchor.Left)
    textOffset = textOffset(STOP_LABEL_OFFSET.em, 0.em)
    textOptional = const(true)
}

/** What a tap on a live map opens: the vehicle there, or else the stop. */
@Composable
internal fun liveInteractions(
    onVehicleClick: (String) -> Unit,
    onStopClick: (String) -> Unit,
): MapInteractions {
    val slop = ObehyTheme.sizes.mapTapSlop

    fun FeatureRowsBuilder.tappable(
        layers: List<String>,
        open: (String) -> Unit,
    ) = layers(*layers.toTypedArray()) {
        // Small marks, but finger-sized targets.
        hitPadding = slop
        onClick { event ->
            event.firstId()?.let(open)
            ClickResult.Consume
        }
    }
    return MapInteractions {
        features {
            tappable(RestAndGlide.flatMap { listOf(it.dots, it.waiting, it.pills) }, onVehicleClick)
            tappable(listOf(STOPS_LAYER), onStopClick)
        }
    }
}

/** The `id` of the frontmost of the features tapped that has one. */
private fun FeatureClickEvent.firstId(): String? =
    hits.firstNotNullOfOrNull {
        it.feature.properties
            ?.get("id")
            ?.jsonPrimitive
            ?.content
    }

private fun List<LiveStop>.toStopSource(): String =
    map { stop ->
        val sign = stop.modes.map { MapMode.of(it) }.minOrNull() ?: MapMode.Bus
        pointFeature(
            stop.position,
            "{\"id\":${stop.id.quoted()},\"name\":${stop.name.quoted()},\"sign\":${sign.name.quoted()}}",
        )
    }.toCollection()

private fun List<PathStop>.toPathStopSource(): String =
    map { pointFeature(it.position, "{\"name\":${it.name.quoted()},\"passed\":${it.passed}}") }.toCollection()

private fun LatLon?.toPointSource(): String = listOfNotNull(this).map { pointFeature(it) }.toCollection()

/** The mode a stop's sign shows. */
private val MapMode.sign: Mode
    get() =
        when (this) {
            MapMode.Rail -> Mode.RegionalRail
            MapMode.Metro -> Mode.Subway
            MapMode.Tram -> Mode.Tram
            MapMode.Bus -> Mode.Bus
            MapMode.Other -> Mode.Ferry
        }

/** The vehicles drawn alike, and tapped: all but the selected one. */
private val RestAndGlide = listOf(VehicleSource.Resting, VehicleSource.Gliding)

private const val STOPS_LAYER = "live-stops"
private val VehicleSource.dots get() = "$id-dots"
private val VehicleSource.waiting get() = "$id-waiting"
private val VehicleSource.tips get() = "$id-tips"
private val VehicleSource.pills get() = "$id-pills"

/** How much larger the selected vehicle is drawn than the rest. */
private const val SELECTED_SIZE = 1.2f

/** Stops come in from here, and their names closer still. */
private const val STOPS_FROM = 14f
private const val STOP_NAMES_FROM = 16f

/** The open trip's stops are named from here on. */
private const val TRIP_NAMES_FROM = 11f

/** Stop names sit this far right of their stop, in ems. */
private const val STOP_LABEL_OFFSET = 0.9f
private const val STOP_FONT = "Noto Sans Regular"

/** How strongly the halo round where you are shows. */
private const val ME_HALO = 0.2f

/** A dashed path: dash and gap, in line widths. */
private const val DASH = 2
private const val GAP = 1.5
