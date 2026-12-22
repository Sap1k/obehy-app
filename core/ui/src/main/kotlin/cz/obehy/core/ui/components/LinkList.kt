package cz.obehy.core.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import cz.obehy.core.ui.ObehyTheme

/** One row of a [LinkList], with its texts already resolved. */
@Immutable
data class LinkItem(
    val title: String,
    val icon: ImageVector? = null,
    val description: String? = null,
    /** A short fact under the description, e.g. the licence something is under. */
    val note: String? = null,
    /** Leaves the app, for the browser or a mail app. */
    val external: Boolean = false,
    val onClick: () -> Unit,
)

/**
 * Rows that each lead somewhere: the [ChoiceList]'s segmented tiles, which round off under the
 * finger, with an arrow at the end for another screen or out of the app.
 */
@Composable
fun LinkList(
    items: List<LinkItem>,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
        items.forEachIndexed { index, item ->
            SegmentedListItem(
                onClick = item.onClick,
                shapes = ListItemDefaults.segmentedShapes(index, items.size),
                colors = ListItemDefaults.segmentedColors(containerColor = ObehyTheme.cardColor),
                leadingContent = item.icon?.let { { LinkBadge(it) } },
                trailingContent = {
                    Icon(
                        if (item.external) Icons.AutoMirrored.Rounded.OpenInNew else Icons.Rounded.ChevronRight,
                        contentDescription = null,
                    )
                },
                supportingContent =
                    if (item.description == null && item.note == null) {
                        null
                    } else {
                        { Supporting(item) }
                    },
            ) {
                Text(item.title, style = MaterialTheme.typography.titleMediumEmphasized)
            }
        }
    }
}

@Composable
private fun Supporting(
    item: LinkItem,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(ObehyTheme.spacing.xs)) {
        item.description?.let { Text(it) }
        item.note?.let {
            Text(
                it,
                style = MaterialTheme.typography.labelMediumEmphasized,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun LinkBadge(
    icon: ImageVector,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .size(ObehyTheme.sizes.iconBadge)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.secondaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
    }
}
