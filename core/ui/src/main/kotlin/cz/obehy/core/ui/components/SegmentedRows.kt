package cz.obehy.core.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import cz.obehy.core.ui.ObehyTheme

/** A short list as one group of tiles: the ends rounded, the tiles between them close together. */
@Composable
fun <T> SegmentedRows(
    items: List<T>,
    modifier: Modifier = Modifier,
    row: @Composable (T) -> Unit,
) {
    Column(
        modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
    ) {
        items.forEachIndexed { index, item -> SegmentedRow(index, items.size) { row(item) } }
    }
}

/** One tile of a group of [count], the [index]th: information, not to be tapped (that's a [TappableRow]). */
@Composable
private fun SegmentedRow(
    index: Int,
    count: Int,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Box(
        modifier
            .fillMaxWidth()
            .clip(ListItemDefaults.segmentedShapes(index, count).shape)
            .background(MaterialTheme.colorScheme.surfaceContainer),
    ) { content() }
}

/** A short list as [SegmentedRows], each to be tapped. A longer one lays out its own [TappableRow]s. */
@Composable
fun <T> TappableRows(
    items: List<T>,
    onClick: (T) -> Unit,
    modifier: Modifier = Modifier,
    card: Boolean = true,
    row: @Composable (T) -> Unit,
) {
    Column(
        modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
    ) {
        items.forEachIndexed { index, item ->
            TappableRow(index, items.size, onClick = { onClick(item) }, card = card) { row(item) }
        }
    }
}

/**
 * One tile of a group of [count], the [index]th, to be tapped: Material's segmented list item, which
 * rounds off under the finger, around a row that brings its own layout and padding. Lazy lists put
 * them [SegmentedGap][ListItemDefaults.SegmentedGap] apart. A [card] stands off the page like the
 * planner's; inside a sheet it's a quieter tile.
 */
@Composable
fun TappableRow(
    index: Int,
    count: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    card: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    content: @Composable () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    SegmentedListItem(
        onClick = onClick,
        shapes = ListItemDefaults.segmentedShapes(index, count),
        modifier = modifier.fillMaxWidth(),
        onLongClick =
            onLongClick?.let {
                {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    it()
                }
            },
        onLongClickLabel = onLongClickLabel,
        colors =
            ListItemDefaults.segmentedColors(
                containerColor = if (card) ObehyTheme.cardColor else MaterialTheme.colorScheme.surfaceContainer,
            ),
        contentPadding = PaddingValues(0.dp),
        content = content,
    )
}

/** A line of information in a [SegmentedRows]: a small icon on a cookie, the text beside it. */
@Composable
fun InfoRow(
    icon: ImageVector,
    text: String,
    modifier: Modifier = Modifier,
    supporting: String? = null,
) = InfoRow(
    sign = {
        Icon(
            icon,
            contentDescription = null,
            modifier = Modifier.size(ObehyTheme.sizes.iconSmall),
            tint = MaterialTheme.colorScheme.onSecondaryContainer,
        )
    },
    text = text,
    modifier = modifier,
    supporting = supporting,
)

/** A line of information with its own [sign] in the cookie at its start. */
@Composable
fun InfoRow(
    sign: @Composable () -> Unit,
    text: String,
    modifier: Modifier = Modifier,
    supporting: String? = null,
) {
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = ObehyTheme.spacing.m, vertical = ObehyTheme.spacing.s),
        horizontalArrangement = Arrangement.spacedBy(ObehyTheme.spacing.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(ObehyTheme.sizes.iconCookie)
                .clip(MaterialShapes.Cookie6Sided.toShape())
                .background(MaterialTheme.colorScheme.secondaryContainer),
            Alignment.Center,
        ) {
            CompositionLocalProvider(
                LocalContentColor provides MaterialTheme.colorScheme.onSecondaryContainer,
            ) { sign() }
        }
        Column(Modifier.weight(1f)) {
            Text(text, style = MaterialTheme.typography.bodyMedium)
            supporting?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
