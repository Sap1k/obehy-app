package cz.obehy.core.map

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cz.obehy.core.model.LatLon
import cz.obehy.core.model.LiveStop
import cz.obehy.core.model.LiveVehicle
import cz.obehy.core.model.MapBounds
import cz.obehy.core.ui.ObehyTheme
import kotlinx.coroutines.flow.first
import org.maplibre.compose.camera.CameraConstraints
import org.maplibre.compose.camera.CameraPosition
import org.maplibre.compose.interaction.GestureOptions
import org.maplibre.compose.map.AndroidRenderMode
import org.maplibre.compose.map.MapEvent
import org.maplibre.compose.map.MapState
import org.maplibre.compose.map.MapUiOptions
import org.maplibre.compose.map.MaplibreMap
import org.maplibre.compose.map.RenderOptions
import org.maplibre.compose.map.rememberMapState
import org.maplibre.compose.overlay.attributions
import org.maplibre.compose.style.BaseStyle
import org.maplibre.compose.style.StyleLoadState
import org.maplibre.spatialk.geojson.Position

/** The selected trip's way on a live map, in its route's [color]; [estimated] draws it dashed. */
data class LivePath(
    val points: List<LatLon>,
    val color: String?,
    val estimated: Boolean,
    /** Where it calls, named on the map as on the web; the map's other stops step aside meanwhile. */
    val stops: List<PathStop> = emptyList(),
)

/** A stop of the open trip on the map; [passed] ones go grey. */
data class PathStop(
    val position: LatLon,
    val name: String,
    val passed: Boolean,
)

/**
 * Every vehicle around, live: dots when zoomed out, their line's pill (in its route colour,
 * hollow when only estimated) once there's room, a tip turned by each one's heading, and the
 * stops once zoomed in close. The map draws them all itself, so thousands stay smooth and glued
 * down as it's dragged; they glide to each new position over [glideMillis] (see [LiveVehicles]).
 * [selected] stands out in Lime with its trip's [path], alone. [onViewport] is told
 * what's in view each time the camera stops, [onGesture] when the user's own hands move it.
 */
@Composable
fun LiveMap(
    vehicles: List<LiveVehicle>,
    start: LatLon,
    startZoom: Double,
    onViewport: (MapBounds, Double) -> Unit,
    onVehicleClick: (String) -> Unit,
    onStopClick: (String) -> Unit,
    modifier: Modifier = Modifier,
    stops: List<LiveStop> = emptyList(),
    selected: LiveVehicle? = null,
    path: LivePath? = null,
    me: LatLon? = null,
    from: LatLon? = null,
    camera: LiveCamera? = null,
    glideMillis: Int = GLIDE_MS,
    bottomInset: Dp = 0.dp,
    topInset: Dp = 0.dp,
    onGesture: (MapBounds) -> Unit = {},
) {
    val context = LocalContext.current
    val look = mapLook()
    val loading = MaterialTheme.colorScheme.surfaceContainer
    val json by produceState<String?>(null, look) { value = liveStyle(context, look) }
    val style = remember(json) { json?.let { BaseStyle.Json(it) } }
    Box(modifier) {
        if (style == null) {
            Box(Modifier.fillMaxSize().background(loading))
            return@Box
        }
        val view = remember { LiveView(startZoom) }
        val state =
            rememberMapState(
                baseStyle = style,
                initialCameraPosition = CameraPosition(Position(start.lon, start.lat), zoom = startZoom),
            ) {
                LiveLayers(stops, path, me, from)
            }
        MaplibreMap(
            Modifier.fillMaxSize(),
            state = state,
            cameraConstraints = CameraConstraints.Fixed,
            renderOptions = GLUED_DOWN,
            gestureOptions = mostlyNorthUp(),
            interactions = liveInteractions(onVehicleClick, onStopClick),
            uiOptions =
                MapUiOptions {
                    renderMode = AndroidRenderMode.Surface
                    loadColor = loading
                },
            overlay = {},
        )
        LiveVehicles(
            state,
            view,
            vehicles,
            selected,
            // With a trip open, only its vehicle: the others would only get in the way of finding it.
            alone = selected != null || path != null,
            glideMillis,
        )
        ViewportReports(
            state,
            onViewport = { bounds, zoom ->
                view.show(bounds, zoom)
                onViewport(bounds, zoom)
            },
            onGesture = onGesture,
        )
        CameraRequests(state, camera, glideMillis, bottomInset, topInset)
        UntilDrawn(state, loading)
        // Down in the corner, clear of the status bar and whatever a screen puts at the top.
        MapCredits(
            { state.style.attributions() },
            Modifier.align(Alignment.BottomStart).padding(ObehyTheme.spacing.xs),
        )
        // Turned or tilted, a way back to north up, just under whatever is at the top.
        NorthUp(
            state,
            Modifier.align(Alignment.TopEnd).padding(top = topInset, end = ObehyTheme.spacing.m),
        )
    }
}

/** Covers the map with [colour] until it has drawn itself: a surface with nothing on it yet is black. */
@Composable
private fun UntilDrawn(
    state: MapState,
    colour: Color,
    modifier: Modifier = Modifier,
) {
    var drawn by remember(state) { mutableStateOf(false) }
    LaunchedEffect(state) {
        snapshotFlow { state.style.loadState }.first { it == StyleLoadState.Ready }
        state.events.first { it is MapEvent.FrameRendered || it is MapEvent.Idle }
        // Drawn is not on screen yet: that takes the surface another frame or two.
        repeat(FRAMES_TO_SHOW) { withFrameNanos { } }
        drawn = true
    }
    AnimatedVisibility(
        !drawn,
        modifier,
        enter = EnterTransition.None,
        exit = fadeOut(MaterialTheme.motionScheme.defaultEffectsSpec()),
    ) { Box(Modifier.fillMaxSize().background(colour)) }
}

private const val FRAMES_TO_SHOW = 2

/** Symbols appear at once: a vehicle moving to a new place shouldn't fade in there. */
private val GLUED_DOWN = RenderOptions { placementTransitions = false }

/**
 * A map to read, mostly north up: it only turns for a firm twist, never while pinching to zoom, and
 * settles back north when let go near it.
 */
@Composable
private fun mostlyNorthUp(): GestureOptions {
    val twist = ObehyTheme.sizes.mapTwist
    return remember(twist) {
        GestureOptions {
            rotate {
                detent {
                    resistance { enabled = false }
                    snap { tolerance = NORTH_SNAP }
                }
            }
            pinch {
                rotateDuringZoom = false
                rotateThreshold = twist
            }
        }
    }
}

/** Let go within this many degrees of north, the map settles north up. */
private const val NORTH_SNAP = 10.0
