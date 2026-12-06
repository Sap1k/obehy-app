package cz.obehy.core.map

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import cz.obehy.core.model.Leg
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A journey's whole map as a picture, with the credits of the data it shows. */
class RoutePicture(
    val image: ImageBitmap,
    val credits: List<String>,
)

/**
 * Draws a journey's whole map off screen, for a picture of the journey: in the look of the theme
 * this is called in, at the size and density asked for. Null when it can't be drawn (no connection
 * and no tiles kept).
 */
@Composable
fun rememberRoutePictures(): suspend (legs: List<Leg>, size: DpSize, density: Density) -> RoutePicture? {
    val context = LocalContext.current.applicationContext
    val look = mapLook()
    return remember(context, look) {
        { legs, size, density ->
            val style = routeStyle(context, look, legs)
            val camera =
                withContext(Dispatchers.Default) {
                    MapFraming.Whole.camera(legs.flatMap { it.shape() }, size.width.value, size.height.value)
                }
            capture(style, size, camera, density)?.let { RoutePicture(it.image, it.credits) }
        }
    }
}
