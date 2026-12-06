package cz.obehy.feature.planner

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.FilledIconToggleButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxDefaults
import androidx.compose.material3.SwipeToDismissBoxState
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import cz.obehy.core.model.JourneyQuery
import cz.obehy.core.model.PinnedRoute
import cz.obehy.core.model.Place
import cz.obehy.core.model.SavedJourney
import cz.obehy.core.model.Suggestion
import cz.obehy.core.ui.ObehyTheme
import cz.obehy.core.ui.components.JourneyBar
import cz.obehy.core.ui.components.TimeLabel
import cz.obehy.core.ui.components.rememberNow
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/** What the user can do with what they've kept. */
internal class SavedActions(
    val open: (SavedJourney) -> Unit,
    /** Lets go of a saved journey, offering to take that back. */
    val remove: (SavedJourney) -> Unit,
    /** Saves the open journey, or lets go of it. */
    val toggleSaved: (OpenJourney, JourneyQuery) -> Unit,
    val use: (PinnedRoute) -> Unit,
    /** Pins a route, or unpins it. */
    val togglePin: (Place, Place) -> Unit,
    val unpin: (PinnedRoute) -> Unit,
)

/** How often "Today" on a saved journey is checked against the clock. */
private const val DAY_EVERY_MS = 60_000L

/** Saved [journeys] under a [title]: tap to open, swipe away or long-press to remove. */
internal fun LazyListScope.savedJourneys(
    @StringRes title: Int,
    journeys: List<SavedJourney>,
    measurer: TextMeasurer,
    actions: SavedActions,
) {
    if (journeys.isEmpty()) return
    item(key = "saved-title-$title") { SectionTitle(title, Modifier.animateItem()) }
    itemsIndexed(journeys, key = { _, it -> "saved-${it.key}" }) { index, journey ->
        SavedJourneyRow(
            journey,
            index,
            journeys.size,
            measurer,
            onClick = { actions.open(journey) },
            onRemove = { actions.remove(journey) },
            Modifier.animateItem(),
        )
    }
}

/** The pinned [routes], above the suggestions: tap to search, the star unpins. */
internal fun LazyListScope.pinnedRoutes(
    routes: List<PinnedRoute>,
    actions: SavedActions,
) {
    if (routes.isEmpty()) return
    item(key = "pinned-title") { SectionTitle(R.string.pinned, Modifier.animateItem()) }
    itemsIndexed(routes, key = { _, it -> "pinned-${it.from.id}>${it.to.id}" }) { index, route ->
        SegmentedListItem(
            onClick = { actions.use(route) },
            shapes = ListItemDefaults.segmentedShapes(index, routes.size),
            modifier = Modifier.animateItem(),
            // The star that pinned it, where a suggestion has it and a favourite stop does.
            trailingContent = { PinButton(pinned = true, onClick = { actions.unpin(route) }) },
            colors = ListItemDefaults.segmentedColors(containerColor = ObehyTheme.cardColor),
        ) {
            Text(
                stringResource(R.string.suggested_journey, route.from.label(), route.to.label()),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * A saved journey in a list of [count]: where, which day, when, and its rides as a bar. Swiping it
 * away removes it, as a long press does.
 */
@Composable
private fun SavedJourneyRow(
    journey: SavedJourney,
    index: Int,
    count: Int,
    measurer: TextMeasurer,
    onClick: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val itinerary = journey.itinerary
    val haptics = LocalHapticFeedback.current
    val shapes = ListItemDefaults.segmentedShapes(index, count)
    // Not saved with the list: a row that Undo brings back must come back at rest, not swiped away.
    val threshold = SwipeToDismissBoxDefaults.positionalThreshold
    val swipe = remember { SwipeToDismissBoxState(SwipeToDismissBoxValue.Settled, threshold) }
    SwipeToDismissBox(
        swipe,
        backgroundContent = { RemoveBackground(swipe.dismissDirection) },
        modifier = modifier.clip(shapes.shape),
        onDismiss = { onRemove() },
    ) {
        SegmentedListItem(
            onClick = onClick,
            shapes = shapes,
            onLongClick = {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                onRemove()
            },
            onLongClickLabel = stringResource(R.string.unsave_journey),
            colors = ListItemDefaults.segmentedColors(containerColor = ObehyTheme.cardColor),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(ObehyTheme.spacing.s)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(ObehyTheme.spacing.s),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(
                            R.string.suggested_journey,
                            journey.from?.label() ?: itinerary.legs
                                .first()
                                .from.name,
                            journey.to?.label() ?: itinerary.legs
                                .last()
                                .to.name,
                        ),
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.titleSmallEmphasized,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        dayLabel(itinerary.start.expected),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                    )
                }
                // Live times beside the timetable's can fill the line: how long it takes then goes
                // under them whole, rather than breaking in two beside them.
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalArrangement = Arrangement.spacedBy(ObehyTheme.spacing.xs),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        Modifier.padding(end = ObehyTheme.spacing.s),
                        horizontalArrangement = Arrangement.spacedBy(ObehyTheme.spacing.s),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TimeLabel(itinerary.start)
                        Icon(
                            Icons.AutoMirrored.Rounded.ArrowForward,
                            contentDescription = null,
                            modifier = Modifier.size(ObehyTheme.sizes.iconSmall),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TimeLabel(itinerary.end)
                    }
                    Text(
                        itinerary.duration.spoken(),
                        style = MaterialTheme.typography.labelLargeEmphasized,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                JourneyBar(itinerary.legs, measurer = measurer)
            }
        }
    }
}

/** What shows behind a row being swiped away: that it's being removed, on the side it comes from. */
@Composable
private fun RowScope.RemoveBackground(direction: SwipeToDismissBoxValue) {
    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.errorContainer)
            .padding(horizontal = ObehyTheme.spacing.xl),
        contentAlignment =
            if (direction == SwipeToDismissBoxValue.StartToEnd) Alignment.CenterStart else Alignment.CenterEnd,
    ) {
        Icon(Icons.Rounded.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer)
    }
}

/** "Today", "Tomorrow", "Yesterday", or the date. */
@Composable
private fun dayLabel(at: Instant): String {
    val now by rememberNow(DAY_EVERY_MS)
    val zone = ZoneId.systemDefault()
    val day = at.atZone(zone).toLocalDate()
    return when (ChronoUnit.DAYS.between(now.atZone(zone).toLocalDate(), day)) {
        0L -> stringResource(R.string.today)
        1L -> stringResource(R.string.tomorrow)
        -1L -> stringResource(R.string.yesterday)
        else -> DateTimeFormatter.ofPattern(stringResource(R.string.date_pattern)).format(day)
    }
}

/** Over a journey's map: keep it, and share it. Kept, the bookmark is Lime like anything else that's on. */
@Composable
internal fun JourneyActions(
    saved: Boolean,
    onSave: () -> Unit,
    onShare: () -> Unit,
    modifier: Modifier = Modifier,
    following: Boolean? = null,
    onFollow: () -> Unit = {},
) {
    val haptics = LocalHapticFeedback.current
    Row(modifier) {
        if (following != null) FollowButton(following, onFollow)
        FilledIconToggleButton(
            saved,
            {
                haptics.performHapticFeedback(if (it) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)
                onSave()
            },
            shapes = IconButtonDefaults.toggleableShapes(),
            colors =
                IconButtonDefaults.filledIconToggleButtonColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    checkedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    checkedContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ),
        ) {
            Icon(
                if (saved) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                contentDescription = stringResource(if (saved) R.string.unsave_journey else R.string.save_journey),
            )
        }
        FilledTonalIconButton(onClick = onShare, shapes = IconButtonDefaults.shapes()) {
            Icon(Icons.Rounded.Share, contentDescription = stringResource(R.string.share))
        }
    }
}

/** In the planner's bar while a route is in the search: pins it to the start, or unpins it. */
@Composable
internal fun PinButton(
    pinned: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    IconButton(
        onClick = {
            haptics.performHapticFeedback(if (pinned) HapticFeedbackType.ToggleOff else HapticFeedbackType.ToggleOn)
            onClick()
        },
        modifier = modifier,
        shapes = IconButtonDefaults.shapes(),
    ) {
        Icon(
            if (pinned) Icons.Rounded.Star else Icons.Rounded.StarBorder,
            contentDescription = stringResource(if (pinned) R.string.unpin_route else R.string.pin_route),
            tint = MaterialTheme.colorScheme.run { if (pinned) primary else onSurface },
        )
    }
}

/**
 * What the planner's screens do with what's kept: a saved journey opens on its own screen (beside
 * the list when [wide]), and removing one can be undone from the [snackbar] for a while.
 */
@Composable
internal fun rememberSavedActions(
    planner: PlannerViewModel,
    saved: SavedViewModel,
    snackbar: SnackbarHostState,
    wide: Boolean,
    onOpen: () -> Unit,
): SavedActions {
    val scope = rememberCoroutineScope()
    val removed = stringResource(R.string.saved_removed)
    val undo = stringResource(R.string.undo)
    val open by rememberUpdatedState(onOpen)
    return remember(planner, saved, snackbar, wide, removed, undo) {
        SavedActions(
            open = { journey ->
                planner.act(PlannerAction.OpenSaved(journey))
                if (!wide) open()
            },
            remove = { journey ->
                saved.remove(journey)
                scope.launch {
                    // One at a time: the latest removal is the one to undo.
                    snackbar.currentSnackbarData?.dismiss()
                    val answer = snackbar.showSnackbar(removed, undo, duration = SnackbarDuration.Long)
                    if (answer == SnackbarResult.ActionPerformed) saved.restore(journey)
                }
            },
            toggleSaved = saved::toggle,
            use = { route -> planner.act(PlannerAction.UseSuggestion(Suggestion(route.from, route.to, emptySet()))) },
            togglePin = saved::togglePin,
            unpin = saved::unpin,
        )
    }
}
