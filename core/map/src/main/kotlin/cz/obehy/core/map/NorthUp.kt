package cz.obehy.core.map

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Navigation
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.launch
import org.maplibre.compose.camera.CameraUpdate
import org.maplibre.compose.map.MapState

/** Shows which way north is while the map is turned or tilted; a tap turns it back north up, flat. */
@Composable
internal fun NorthUp(
    state: MapState,
    modifier: Modifier = Modifier,
) {
    // Read as a yes or no, so a pan or a zoom doesn't draw it again for every frame.
    val turned by remember(state) {
        derivedStateOf {
            val position = state.cameraPosition
            val off = (position.bearing % FULL_TURN + FULL_TURN) % FULL_TURN
            minOf(off, FULL_TURN - off) > STRAIGHT || position.pitch > STRAIGHT
        }
    }
    val scope = rememberCoroutineScope()
    val motion = MaterialTheme.motionScheme
    AnimatedVisibility(
        turned,
        modifier,
        enter = fadeIn(motion.fastEffectsSpec()) + scaleIn(motion.fastSpatialSpec()),
        exit = fadeOut(motion.fastEffectsSpec()) + scaleOut(motion.fastSpatialSpec()),
    ) {
        SmallFloatingActionButton(
            onClick = {
                scope.launch {
                    state.animateCamera(CameraUpdate(bearing = 0.0, pitch = 0.0), reframing())
                }
            },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ) {
            Icon(
                Icons.Rounded.Navigation,
                contentDescription = stringResource(R.string.map_north_up),
                // Its point is north, wherever that is on the screen now.
                modifier = Modifier.graphicsLayer { rotationZ = -state.cameraPosition.bearing.toFloat() },
            )
        }
    }
}

/** Less than this (degrees) is still north up and flat. */
private const val STRAIGHT = 0.5
private const val FULL_TURN = 360.0
