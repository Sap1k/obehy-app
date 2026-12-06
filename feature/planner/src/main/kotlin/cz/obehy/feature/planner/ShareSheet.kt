package cz.obehy.feature.planner

import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Constraints
import androidx.core.text.HtmlCompat
import cz.obehy.core.map.rememberRoutePictures
import cz.obehy.core.model.JourneyQuery
import cz.obehy.core.ui.ObehyTheme
import cz.obehy.core.ui.components.share.ShareCard
import cz.obehy.core.ui.components.share.ShareCardFrame
import cz.obehy.core.ui.components.share.ShareCardMap
import cz.obehy.core.ui.components.share.ShareCardStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The ways a journey can be shared. */
internal enum class ShareWay(
    val label: Int,
    val icon: ImageVector,
) {
    Text(R.string.share_text, Icons.AutoMirrored.Rounded.Notes),
    Picture(R.string.share_picture, Icons.Rounded.Image),
    Calendar(R.string.share_calendar, Icons.Rounded.Event),
}

/** Frames given to the picture to lay itself out and draw before it's taken. */
private const val FRAMES_TO_DRAW = 2

/** The [Experiment.ShareCard][cz.obehy.core.model.Experiment.ShareCard] variant as a layout. */
private fun cardStyle(variant: String): ShareCardStyle =
    when (variant) {
        "B" -> ShareCardStyle.Ticket
        "C" -> ShareCardStyle.Map
        else -> ShareCardStyle.Timeline
    }

/**
 * Shares the [open] journey: a sheet asks how (as text, as a picture, into the calendar), then the
 * phone's own chooser or calendar takes over. [onClose] once that's done or the sheet is dismissed.
 */
@Composable
internal fun ShareJourney(
    open: OpenJourney,
    query: JourneyQuery,
    variant: String,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val itinerary = open.itinerary
    val from =
        query.from?.label() ?: itinerary.legs
            .first()
            .from.name
    val to =
        query.to?.label() ?: itinerary.legs
            .last()
            .to.name
    val journey = remember(resources, itinerary, from, to) { sharedJourney(resources, itinerary, from, to) }
    var drawing by remember { mutableStateOf(false) }
    val close by rememberUpdatedState(onClose)
    ShareSheet(
        busy = ShareWay.Picture.takeIf { drawing },
        onPick = { way ->
            when (way) {
                ShareWay.Text -> {
                    context.shareText(journey)
                    close()
                }

                ShareWay.Picture -> {
                    drawing = true
                }

                ShareWay.Calendar -> {
                    if (!context.addToCalendar(journey)) {
                        Toast.makeText(context, R.string.share_no_calendar, Toast.LENGTH_LONG).show()
                    }
                    close()
                }
            }
        },
        onDismiss = onClose,
    )
    if (drawing) {
        JourneyPicture(journey, cardStyle(variant)) { picture ->
            val file = picture?.let { withContext(Dispatchers.IO) { context.writeSharedPicture(it.toBitmap()) } }
            if (file != null) {
                context.sharePicture(file, journey)
            } else {
                Toast.makeText(context, R.string.share_no_picture, Toast.LENGTH_LONG).show()
            }
            close()
        }
    }
}

/** A bitmap that can be written to a file: one drawn by the GPU can't be. */
private fun ImageBitmap.toBitmap(): Bitmap =
    asAndroidBitmap().let { if (it.config == Bitmap.Config.HARDWARE) it.copy(Bitmap.Config.ARGB_8888, false) else it }

@Composable
private fun ShareSheet(
    busy: ShareWay?,
    onPick: (ShareWay) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = ObehyTheme.spacing
    ModalBottomSheet(onDismissRequest = onDismiss, modifier = modifier) {
        Column(
            Modifier.padding(horizontal = spacing.l).padding(bottom = spacing.xl),
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
        ) {
            Text(
                stringResource(R.string.share),
                Modifier.padding(bottom = spacing.m),
                style = MaterialTheme.typography.titleLargeEmphasized,
            )
            ShareWay.entries.forEachIndexed { index, way ->
                SegmentedListItem(
                    onClick = { if (busy == null) onPick(way) },
                    shapes = ListItemDefaults.segmentedShapes(index, ShareWay.entries.size),
                    leadingContent = { Icon(way.icon, contentDescription = null) },
                    trailingContent = if (busy == way) ({ LoadingIndicator() }) else null,
                    colors = ListItemDefaults.segmentedColors(containerColor = ObehyTheme.cardColor),
                ) { Text(stringResource(way.label)) }
            }
        }
    }
}

/**
 * Draws [journey]'s picture without showing it, and hands it to [onPicture]: null when it couldn't be
 * drawn. It takes no room on screen and draws nothing there; its own fixed width and density make the
 * same picture on every phone.
 */
@Composable
private fun JourneyPicture(
    journey: SharedJourney,
    style: ShareCardStyle,
    onPicture: suspend (ImageBitmap?) -> Unit,
) {
    val layer = rememberGraphicsLayer()
    var map by remember { mutableStateOf<ShareCardMap?>(null) }
    var ready by remember { mutableStateOf(style != ShareCardStyle.Map) }
    if (style == ShareCardStyle.Map) {
        // The card is light whatever the phone's theme, and so is its map.
        ObehyTheme(dark = false) {
            val pictures = rememberRoutePictures()
            LaunchedEffect(journey) {
                val drawn = pictures(journey.itinerary.legs, ShareCardFrame.map, ShareCardFrame.density)
                map = drawn?.let { ShareCardMap(it.image, it.credits.joinToString(", ") { credit -> credit.plain() }) }
                ready = true
            }
        }
    }
    if (!ready) return
    CompositionLocalProvider(LocalDensity provides ShareCardFrame.density) {
        ShareCard(
            journey.itinerary,
            journey.card,
            style,
            Modifier
                .layout { measurable, _ ->
                    val card = measurable.measure(Constraints.fixedWidth(ShareCardFrame.WIDTH_PX))
                    layout(0, 0) { card.place(0, 0) }
                }.drawWithContent {
                    // Into the layer only: the picture is taken from it, and the screen stays as it is.
                    layer.record { this@drawWithContent.drawContent() }
                },
            map,
        )
    }
    val deliver by rememberUpdatedState(onPicture)
    LaunchedEffect(layer) {
        repeat(FRAMES_TO_DRAW) { withFrameNanos {} }
        val picture =
            try {
                layer.toImageBitmap().takeIf { it.width > 0 && it.height > 0 }
            } catch (_: IllegalStateException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
        deliver(picture)
    }
}

/** A map credit without its markup. */
private fun String.plain(): String = HtmlCompat.fromHtml(this, HtmlCompat.FROM_HTML_MODE_COMPACT).toString().trim()
