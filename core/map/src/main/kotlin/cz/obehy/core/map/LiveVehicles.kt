package cz.obehy.core.map

import android.os.LocaleList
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import cz.obehy.core.model.LiveVehicle
import cz.obehy.core.ui.components.VehicleMarkerPainter
import cz.obehy.core.ui.components.rememberVehicleMarkerPainter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.maplibre.compose.map.MapState
import org.maplibre.compose.source.GeoJsonData
import org.maplibre.compose.source.GeoJsonSourceHandle
import org.maplibre.compose.style.BaseStyle
import org.maplibre.compose.style.ResolvedStyleImage
import org.maplibre.compose.style.StyleImages
import org.maplibre.compose.style.StyleLoadState
import java.time.Instant

/**
 * Keeps [open]'s vehicle sources (see [VehicleSource]) showing [vehicles] and the [selected] one, as
 * its view sees them. It draws nothing itself, and nothing of the map is composed again for a step of a
 * glide: only the vehicles that move are sent, and all of it is worked out away from the main thread.
 */
@Composable
internal fun LiveVehicles(
    open: OpenLiveMap,
    look: MapLook,
    vehicles: List<LiveVehicle>,
    selected: LiveVehicle?,
    alone: Boolean,
    glideMillis: Int,
) {
    val view = open.view
    val style = open.map.style
    val painter = rememberVehicleMarkerPainter()
    val drawnFor = PicturesLook(look, LocalDensity.current, LocalConfiguration.current.locales)
    val colours =
        DotColours(MaterialTheme.colorScheme.secondary.hex(), MaterialTheme.colorScheme.surface.hex())
    val wanted by rememberUpdatedState(
        WantedVehicles(vehicles, selected, alone, glideMillis, view.area, view.pills),
    )
    LaunchedEffect(open, painter, drawnFor, colours) {
        // A map that loads its style anew (another theme) comes back with nothing in it.
        snapshotFlow { style.baseStyle.takeIf { style.loadState == StyleLoadState.Ready } }.collectLatest { loaded ->
            val pictures =
                loaded?.let {
                    open.pictures?.takeIf { it.style == loaded && it.look == drawnFor }
                        ?: MarkerPictures(style.images, painter, loaded, drawnFor)
                }
            open.pictures = pictures
            if (pictures != null) VehicleFeed(open.map, view, pictures, colours).run { wanted }
        }
    }
}

/** All that changes how a marker is drawn, whatever it says. */
internal data class PicturesLook(
    val map: MapLook,
    val density: Density,
    val locales: LocaleList,
)

/** Tells the [map], with one style loaded, about its vehicles. */
private class VehicleFeed(
    private val map: MapState,
    private val view: LiveView,
    private val pictures: MarkerPictures,
    private val colours: DotColours,
) {
    private var scene = VehicleScene()
    private val clock = GlideClock()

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
                val next = before.next(cast, now, rules, colours, pictures.painter::tipReach)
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

    /** Time for glides, frame by frame. For a crowd it stands still while a finger moves the map, which needs all the time there is. */
    private suspend fun frame(): Long =
        withFrameMillis { clock.at(it, held = scene.isCrowded && map.cameraMotion.gestureInProgress) }

    /** A source is sent only when it has changed: the map lays all of it out again. */
    private fun send(updates: List<SourceUpdate>) {
        updates.forEach { (source, json) ->
            if (sent[source] == json) return@forEach
            val handle = map.style.sources[source.id] as? GeoJsonSourceHandle
            handle?.asMutable?.setData(GeoJsonData.JsonString(json)) ?: return
            sent[source] = json
        }
    }
}

/**
 * The markers' pictures, each drawn once, in the background, and given to the map before any vehicle
 * is named after it: the first a little before pills show. They're good for as long as the map has
 * the [style] they were given to, and markers have this [look].
 */
internal class MarkerPictures(
    private val images: StyleImages,
    val painter: VehicleMarkerPainter,
    val style: BaseStyle,
    val look: PicturesLook,
) {
    /** The pictures the vehicles want, by name. */
    var wanted by mutableStateOf(emptyMap<String, MarkerPicture>())

    /** The names of those the map has. */
    var ready by mutableStateOf(emptySet<String>())
        private set

    /**
     * Draws what's [wanted] and not yet [ready], a batch at a time, in the order wanted. Each batch is twice the one before:
     * the first pills show soon, and a screenful needs only a few rounds of naming the vehicles anew.
     */
    suspend fun keepUp() {
        var batch = FIRST_BATCH
        while (true) {
            val missing = snapshotFlow { wanted.filterKeys { it !in ready } }.first { it.isNotEmpty() }
            val next = missing.entries.take(batch)
            val drawn =
                coroutineScope {
                    next
                        .map { (name, picture) ->
                            async(PAINTING) { name to ResolvedStyleImage.fromBitmap(painter.draw(picture)) }
                        }.awaitAll()
                        .toMap()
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

/** Markers are drawn a few at a time, off the main thread, which leaves it cores to draw the map with. */
private val PAINTING = Dispatchers.Default.limitedParallelism(4)

/** How many pictures are first drawn before they're handed to the map together. */
private const val FIRST_BATCH = 24

/** Past this many pictures in the map, those no vehicle needs are dropped. */
private const val PICTURES_KEPT = 800
