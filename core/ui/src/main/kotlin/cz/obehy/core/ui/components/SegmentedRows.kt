package cz.obehy.core.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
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

/**
 * One tile of a group of [count], the [index]th: for a list that lays its rows out itself (a lazy
 * one), [SegmentedGap][ListItemDefaults.SegmentedGap] apart. A [card] is a row of a screen's own
 * list, to be tapped, standing off the page like the planner's; otherwise it's a quiet tile of
 * information inside a section or a sheet.
 */
@Composable
fun SegmentedRow(
    index: Int,
    count: Int,
    modifier: Modifier = Modifier,
    card: Boolean = false,
    content: @Composable () -> Unit,
) {
    Box(
        modifier
            .fillMaxWidth()
            .clip(ListItemDefaults.segmentedShapes(index, count).shape)
            .background(if (card) ObehyTheme.cardColor else MaterialTheme.colorScheme.surfaceContainer),
    ) { content() }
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
