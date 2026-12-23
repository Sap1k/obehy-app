package cz.obehy.core.map

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.graphics.ImageBitmap
import cz.obehy.core.model.LiveVehicle
import cz.obehy.core.ui.components.VehicleMarkerPainter
import cz.obehy.core.ui.components.rememberVehicleMarkerPainter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.maplibre.compose.map.MapState
import org.maplibre.compose.source.GeoJsonData
import org.maplibre.compose.source.GeoJsonSourceHandle
import org.maplibre.compose.style.MapStyleState
import org.maplibre.compose.style.ResolvedStyleImage
import org.maplibre.compose.style.StyleImages
import org.maplibre.compose.style.StyleLoadState
import java.time.Instant

/**
 * Keeps [state]'s vehicle sources (see [VehicleSource]) showing [vehicles] and the [selected] one, as
 * [view] sees them. It draws nothing itself, and nothing of the map is composed again for a step of a
 * glide: only the vehicles that move are sent, and all of it is worked out away from the main thread.
 */
@Composable
internal fun LiveVehicles(
    state: MapState,
    view: LiveView,
    vehicles: List<LiveVehicle>,
    selected: LiveVehicle?,
    alone: Boolean,
    glideMillis: Int,
) {
    val painter = rememberVehicleMarkerPainter()
    val colours =
        DotColours(MaterialTheme.colorScheme.secondary.hex(), MaterialTheme.colorScheme.surface.hex())
    val wanted by rememberUpdatedState(
        WantedVehicles(vehicles, selected, alone, glideMillis, view.area, view.pills),
    )
    LaunchedEffect(state, view, painter, colours) {
        // A map that loads its style anew (another theme) comes back with nothing in it.
        snapshotFlow { state.style.loadState == StyleLoadState.Ready }.collectLatest { ready ->
            if (ready) VehicleFeed(state.style, view, painter, colours).run { wanted }
        }
    }
}

/** Tells one loaded map [style] about its vehicles. */
private class VehicleFeed(
    private val style: MapStyleState,
    private val view: LiveView,
    private val painter: VehicleMarkerPainter,
    private val colours: DotColours,
) {
    private val pictures = MarkerPictures(style.images, painter)
    private var scene = VehicleScene()

    /** What each source holds, as far as this feed knows: at first nothing, as the map may still hold another's. */
    private val sent = mutableMapOf<VehicleSource, String>()

    suspend fun run(wanted: () -> WantedVehicles) {
        coroutineScope {
            launch { pictures.keepUp() }
            snapshotFlow(wanted).collectLatest { now ->
                val drawn = withContext(Dispatchers.Default) { now.drawn() }
                val looks =
                    withContext(Dispatchers.Default) { looksOf(now.pictured(drawn), now.selected?.id, Instant.now()) }
                pictures.wanted = looks.pictures
                snapshotFlow { pictures.ready }.collectLatest { ready ->
                    show(VehicleCast(drawn, now.selected?.id, looks.byVehicle, ready), now.glideMillis)
                }
            }
        }
    }

    /** Moves on to a scene of this [cast], and goes on until every glide in it is over. */
    private suspend fun show(
        cast: VehicleCast,
        glideMillis: Int,
    ) {
        var now = frame()
        val before = scene
        val rules = view.glideRules(glideMillis)
        val (next, updates) =
            withContext(Dispatchers.Default) {
                val next = before.next(cast, now, rules, colours, painter::tipReach)
                next to next.updatesFrom(before, now)
            }
        scene = next
        send(updates)
        pictures.dropAllBut(next.pictures)
        while (next.isMoving(now)) {
            val due = now + next.stepMillis
            do now = frame() while (now < due)
            send(withContext(Dispatchers.Default) { next.frame(now) })
        }
    }

    private suspend fun frame(): Long = withFrameMillis { it }

    /** A source is sent only when it has changed: the map lays all of it out again. */
    private fun send(updates: List<SourceUpdate>) {
        updates.forEach { (source, json) ->
            if (sent[source] == json) return@forEach
            val handle = style.sources[source.id] as? GeoJsonSourceHandle
            handle?.asMutable?.setData(GeoJsonData.JsonString(json)) ?: return
            sent[source] = json
        }
    }
}

/**
 * The markers' pictures, each drawn once, in the background, and given to the map before any vehicle
 * is named after it: the first a little before pills show.
 */
private class MarkerPictures(
    private val images: StyleImages,
    private val painter: VehicleMarkerPainter,
) {
    /** The pictures the vehicles want, by name. */
    var wanted by mutableStateOf(emptyMap<String, MarkerPicture>())

    /** The names of those the map has. */
    var ready by mutableStateOf(emptySet<String>())
        private set

    /**
     * Draws what's [wanted] and not yet [ready], a batch at a time. Each batch is twice the one before:
     * the first pills show soon, and a screenful needs only a few rounds of naming the vehicles anew.
     */
    suspend fun keepUp() {
        var batch = FIRST_BATCH
        while (true) {
            val missing = snapshotFlow { wanted.filterKeys { it !in ready } }.first { it.isNotEmpty() }
            val next = missing.entries.take(batch)
            val drawn =
                withContext(PAINTING) {
                    next.associate { (name, picture) -> name to ResolvedStyleImage.fromBitmap(painter.draw(picture)) }
                }
            images.setAll(drawn)
            ready += drawn.keys
            batch = if (missing.size > batch) batch * 2 else FIRST_BATCH
        }
    }

    /** Once there are many, forgets the pictures that are neither [used] by a vehicle now nor wanted. */
    fun dropAllBut(used: Set<String>) {
        if (ready.size <= PICTURES_KEPT) return
        val unused = ready - used - wanted.keys
        ready -= unused
        unused.forEach(images::remove)
    }
}

private fun VehicleMarkerPainter.draw(picture: MarkerPicture): ImageBitmap =
    if (picture.tip) {
        drawTip(picture.color, picture.textColor, picture.certainty, picture.selected)
    } else {
        draw(
            line = picture.line,
            color = picture.color,
            textColor = picture.textColor,
            certainty = picture.certainty,
            delayMinutes = picture.delayMinutes,
            heading = null,
            selected = picture.selected,
        )
    }

/** Markers are drawn one at a time, off the main thread: the painter isn't for two at once. */
@OptIn(ExperimentalCoroutinesApi::class)
private val PAINTING = Dispatchers.Default.limitedParallelism(1)

/** How many pictures are first drawn before they're handed to the map together. */
private const val FIRST_BATCH = 24

/** Past this many pictures in the map, those no vehicle needs are dropped. */
private const val PICTURES_KEPT = 1_500
