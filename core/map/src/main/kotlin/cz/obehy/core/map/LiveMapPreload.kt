package cz.obehy.core.map

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.DpSize
import kotlinx.coroutines.delay
import org.maplibre.compose.camera.CameraPosition

/** The app's own start comes first; the map is drawn once that has settled. */
private const val PRELOAD_AFTER_MS = 1_500L

/**
 * What the live map will show when it's first opened, drawn ahead: it covers the map while that
 * loads, and what it took to draw (the style, the tiles) is there for the map too. Needed once, as
 * an opened map is kept by its [LiveMapState].
 */
internal object FirstView {
    private class Drawn(
        val look: MapLook,
        val camera: CameraPosition,
        val image: ImageBitmap,
    )

    private var drawn: Drawn? = null

    /** Whether a live map has been opened: no picture is needed from then on. */
    var isOver = false
        private set

    fun isDrawn(
        look: MapLook,
        camera: CameraPosition,
    ) = drawn?.let { it.look == look && it.camera == camera } == true

    fun keep(
        look: MapLook,
        camera: CameraPosition,
        image: ImageBitmap,
    ) {
        if (!isOver) drawn = Drawn(look, camera, image)
    }

    /** Hands over the picture for a map opening at [camera], if it's of just that, and forgets it. */
    fun take(
        look: MapLook,
        camera: CameraPosition,
    ): ImageBitmap? {
        val image = drawn?.image?.takeIf { isDrawn(look, camera) }
        drawn = null
        isOver = true
        return image
    }
}

/** Gets the live map ready for being opened at [start], in the background. Draws nothing itself. */
@Composable
fun PreloadLiveMap(start: MapStart?) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val look = mapLook()
    val window = LocalWindowInfo.current.containerSize
    LaunchedEffect(look, start, window, density) {
        val camera = start?.camera() ?: return@LaunchedEffect
        delay(PRELOAD_AFTER_MS)
        if (FirstView.isOver || FirstView.isDrawn(look, camera)) return@LaunchedEffect
        // The whole window: the map's middle is the picture's, however much of it a bar takes.
        val size = with(density) { DpSize(window.width.toDp(), window.height.toDp()) }
        capture(liveStyle(context, look), size, camera, density)?.let { FirstView.keep(look, camera, it.image) }
    }
}
