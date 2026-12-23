package cz.obehy.core.map

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import cz.obehy.core.model.LatLon
import cz.obehy.core.model.MapBounds
import cz.obehy.core.ui.ObehyTheme
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.launch
import org.maplibre.compose.camera.CameraAnimation
import org.maplibre.compose.camera.CameraFit
import org.maplibre.compose.camera.CameraUpdate
import org.maplibre.compose.camera.CubicBezier
import org.maplibre.compose.camera.DpPadding
import org.maplibre.compose.map.MapEvent
import org.maplibre.compose.map.MapState
import org.maplibre.spatialk.geojson.BoundingBox
import org.maplibre.spatialk.geojson.Position
import kotlin.time.Duration.Companion.milliseconds

/** Where a live map is asked to look. Each new value moves it; [Follow] keeps up with a vehicle. */
sealed interface LiveCamera {
    /** Go to [at], [zoom] in; [request] tells two asks for the same place apart. */
    data class Show(
        val at: LatLon,
        val zoom: Double,
        val request: Int,
    ) : LiveCamera

    /** All of [points] in view, above the sheet; [request] tells two asks apart. */
    data class Fit(
        val points: List<LatLon>,
        val request: Int,
    ) : LiveCamera

    /** Ride along with a vehicle now [at], this [zoom] in. */
    data class Follow(
        val at: LatLon,
        val zoom: Double,
    ) : LiveCamera
}

/** Easing over to another view. */
internal fun reframing(): CameraAnimation =
    CameraAnimation.Ease(CameraAnimation.Ease.Standard) {
        duration =
            REFRAME_TIME
    }

/** Carried along with a vehicle, at the even pace it glides at. */
internal fun ridingAlong(glideMillis: Int): CameraAnimation =
    CameraAnimation.Ease(CameraAnimation.Ease.Standard) {
        duration = glideMillis.milliseconds
        easing = CubicBezier.Linear
    }

/** How long the camera takes to go from one framing to another. */
private val REFRAME_TIME = 800.milliseconds

/**
 * Tells [view] what's in view as the camera moves, so that pills are drawn on the way to them, and
 * [onViewport] once it's at rest, or has gone so far that [view]'s area is another. [onGesture] is told
 * where a finger has left the map. The map calls every step of a drag a move of its own, begun and
 * ended: only its [MapState.cameraMotion] tells when a gesture is over, and the glide after it.
 */
@Composable
internal fun ViewportReports(
    state: MapState,
    view: LiveView,
    onViewport: (MapBounds, Double) -> Unit,
    onGesture: (MapBounds) -> Unit,
) {
    val report by rememberUpdatedState(onViewport)
    val gesture by rememberUpdatedState(onGesture)
    LaunchedEffect(state, view) {
        var byHand = false
        var reported: Pair<MapBounds, Double>? = null

        fun look() {
            val bounds = state.visibleBounds() ?: return
            val zoom = state.cameraPosition.zoom
            val area = view.area
            view.show(bounds, zoom)
            val resting = !state.cameraMotion.gestureInProgress
            if (resting) {
                view.rest()
                if (byHand) gesture(bounds)
                byHand = false
            }
            // A rest comes after every repaint, so only a view that has changed is told.
            if ((resting || view.area != area) && bounds to zoom != reported) {
                reported = bounds to zoom
                report(bounds, zoom)
            }
        }
        launch { snapshotFlow { state.cameraMotion.gestureInProgress }.filter { !it }.collect { look() } }
        state.events.collect { event ->
            when (event) {
                is MapEvent.GestureStarted -> byHand = true

                is MapEvent.CameraMoved -> if (view.nearsPills(state.cameraPosition.zoom)) look()

                // The first rest after loading counts too: until then nothing knows what's in view.
                is MapEvent.CameraMoveEnded, is MapEvent.StyleLoaded, is MapEvent.Idle -> look()

                else -> Unit
            }
        }
    }
}

private fun MapState.visibleBounds(): MapBounds? =
    viewport?.visibleBounds()?.let { MapBounds(it.west, it.south, it.east, it.north) }

/**
 * Moves the camera for each new [camera] ask; following glides along with the vehicle. An ask to
 * show or fit something is answered once: it's answered again, for the room now left by what lies
 * over the map, only while the map still looks where the ask put it. Once the user has moved the
 * map, or come back to it on its screen, an old ask doesn't pull it back.
 */
@Composable
internal fun CameraRequests(
    state: MapState,
    camera: LiveCamera?,
    glideMillis: Int,
    bottomInset: Dp,
    topInset: Dp,
) {
    // Whatever lies over the map (the controls at the top, the sheet below) is kept clear of.
    val side = ObehyTheme.spacing.m
    val clear = DpPadding(left = side, top = topInset, right = side, bottom = bottomInset)
    val fitMargin = ObehyTheme.spacing.xxl
    val following = remember { mutableStateOf(false) }
    val asks = rememberSaveable(saver = CameraAsks.Saver) { CameraAsks() }
    LaunchedEffect(state) {
        state.events.filterIsInstance<MapEvent.GestureStarted>().collect { asks.movedByHand() }
    }
    LaunchedEffect(state, camera, bottomInset, topInset) {
        val steady = following.value
        following.value = camera is LiveCamera.Follow
        when (camera) {
            null -> {
                asks.none()
                state.centreFocus()
            }

            is LiveCamera.Show -> {
                if (!asks.answers(camera.request)) return@LaunchedEffect
                state.animateCamera(
                    CameraUpdate(
                        center = Position(camera.at.lon, camera.at.lat),
                        zoom = camera.zoom,
                        focus = state.focusClearOf(clear),
                    ),
                    reframing(),
                )
            }

            is LiveCamera.Fit -> {
                val box = camera.points.box()
                if (box == null || !asks.answers(camera.request)) return@LaunchedEffect
                val margin =
                    DpPadding(
                        left = clear.left + fitMargin,
                        top = clear.top + fitMargin,
                        right = clear.right + fitMargin,
                        bottom = clear.bottom + fitMargin,
                    )
                state.animateCameraToBounds(
                    box,
                    CameraFit(focus = state.focusClearOf(margin), margin = margin),
                    reframing(),
                )
            }

            is LiveCamera.Follow -> {
                asks.none()
                state.animateCamera(
                    CameraUpdate(
                        center = Position(camera.at.lon, camera.at.lat),
                        // Once following, the zoom is the user's.
                        zoom = if (steady) null else camera.zoom,
                        focus = state.focusClearOf(clear),
                    ),
                    if (steady) ridingAlong(glideMillis) else reframing(),
                )
            }
        }
    }
}

private fun List<LatLon>.box(): BoundingBox? =
    if (isEmpty()) {
        null
    } else {
        BoundingBox(minOf { it.lon }, minOf { it.lat }, maxOf { it.lon }, maxOf { it.lat })
    }

/** Where on the map its camera has to look for the middle of what's left [clear] to show it. */
private suspend fun MapState.focusClearOf(clear: DpPadding): TransformOrigin? = awaitViewport().focusFor(clear)

/**
 * Lets go of the room an ask kept clear for what lay over the map, without moving what the map
 * shows. Left in place, the map's middle stays off-centre once the sheet has gone: pinching zooms
 * about the wrong point, and what counts as in view isn't what's seen.
 */
private suspend fun MapState.centreFocus() {
    if (cameraPosition.focus == TransformOrigin.Center) return
    val viewport = awaitViewport()
    val middle = viewport.positionFromScreenLocation(DpOffset(viewport.size.width / 2, viewport.size.height / 2))
    moveCamera(CameraUpdate(center = middle, focus = TransformOrigin.Center))
}

/**
 * Which ask to show or fit something the camera last answered, and whether the map is still where
 * that put it. Kept with the map's own view when its screen is left and come back to.
 */
internal class CameraAsks(
    private var answered: Int? = null,
    private var held: Boolean = false,
) {
    /**
     * Whether to move the camera for ask [request] now: a new ask always, the one already answered
     * only while the map is still held where it put it (the room around it has changed).
     */
    fun answers(request: Int): Boolean {
        if (request == answered) return held
        answered = request
        held = true
        return true
    }

    /** The user moved the map: it's theirs until the next ask. */
    fun movedByHand() {
        held = false
    }

    /** Nothing is asked for any more. */
    fun none() {
        answered = null
        held = false
    }

    companion object {
        val Saver: Saver<CameraAsks, Any> =
            listSaver(
                save = { listOf(it.answered, it.held) },
                restore = { CameraAsks(it[0] as Int?, it[1] as Boolean) },
            )
    }
}
