package cz.obehy.feature.planner

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.NearMe
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.core.app.ActivityCompat
import cz.obehy.core.model.Place
import cz.obehy.core.model.PlaceKind
import cz.obehy.core.ui.ObehyTheme
import cz.obehy.core.ui.components.SearchField
import cz.obehy.core.ui.components.StaggeredEntry
import cz.obehy.core.ui.distinctModeIcons
import cz.obehy.core.ui.icon
import kotlinx.coroutines.delay

/**
 * Picking a place: type, and stops, addresses and places appear as you do. Before anything is
 * typed it offers "My location", the stops around you when picking a start, and your own places. A search view takes the whole screen
 * like Material's search, so it has its own frame instead of ObehyScreen.
 */
@Composable
internal fun PlaceSearchScreen(
    search: PlaceSearch,
    onType: (String) -> Unit,
    onChoose: (Place) -> Unit,
    onForget: (Place) -> Unit,
    onClose: () -> Unit,
    onLocationAnswer: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val list = rememberLazyListState()
    // A list keeps its place by item, so it would stay on an old result as new ones come in above.
    LaunchedEffect(search.text, search.results) { list.requestScrollToItem(0) }
    val location = rememberLocationAsk(onAnswer = onLocationAnswer, onAllow = { onChoose(Place.myLocation()) })
    Scaffold(
        modifier = modifier,
        topBar = {
            SearchField(
                search.text,
                onType,
                stringResource(if (search.target.stopsOnly) R.string.place_hint_stop else R.string.place_hint),
                Modifier
                    .windowInsetsPadding(TopAppBarDefaults.windowInsets)
                    .padding(horizontal = ObehyTheme.spacing.l, vertical = ObehyTheme.spacing.s)
                    .focusRequester(focus),
                onBack = onClose,
            )
        },
    ) { padding ->
        // The list ends above the keyboard, so every result can be scrolled into view.
        LazyColumn(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding)
                .padding(horizontal = ObehyTheme.spacing.l),
            state = list,
            contentPadding = WindowInsets.ime.asPaddingValues(),
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
        ) {
            if (search.loading) item { SearchProgress() }
            val note =
                when {
                    search.failed -> R.string.place_error
                    !search.loading && search.results.isEmpty() && search.text.trim().length >= 2 -> R.string.place_none
                    else -> null
                }
            note?.let {
                item {
                    Text(
                        stringResource(it),
                        Modifier.padding(ObehyTheme.spacing.l),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (search.text.isBlank()) {
                startingPoints(search, location, onChoose, onForget)
            }
            itemsIndexed(search.results, key = { _, it -> it.id }) { index, place ->
                PlaceRow(place, index, search.results.size, onClick = { onChoose(place) })
            }
        }
    }
}

/** What the picker offers before anything is typed. */
private fun LazyListScope.startingPoints(
    search: PlaceSearch,
    location: LocationAsk,
    onChoose: (Place) -> Unit,
    onForget: (Place) -> Unit,
) {
    // My location, and under it what would bring the stops nearby, are one group.
    val myLocation = !search.target.stopsOnly
    val hinted =
        search.target == PlaceTarget.From &&
            (search.nearbyStatus == NearbyStatus.NeedsPermission || search.nearbyStatus == NearbyStatus.Off)
    val before = if (myLocation) 1 else 0
    if (myLocation) {
        item(key = "my-location") {
            OfferRow(
                Icons.Rounded.MyLocation,
                stringResource(R.string.my_location),
                index = 0,
                count = if (hinted) 2 else 1,
                onClick = {
                    if (search.nearbyStatus == NearbyStatus.NeedsPermission) {
                        location.askFor(true)
                    } else {
                        onChoose(Place.myLocation())
                    }
                },
            )
        }
    }
    // Where you are going, or going through, is rarely right here.
    if (search.target == PlaceTarget.From) nearby(search, location, before, onChoose)
    recents(search, onChoose, onForget)
}

private fun LazyListScope.recents(
    search: PlaceSearch,
    onChoose: (Place) -> Unit,
    onForget: (Place) -> Unit,
) {
    if (search.recents.isNotEmpty()) item(key = "recent-title") { SectionTitle(R.string.recent) }
    itemsIndexed(search.recents, key = { _, it -> "recent-${it.id}" }) { index, place ->
        StaggeredEntry(index, enabled = true) {
            PlaceRow(
                place,
                index,
                search.recents.size,
                onClick = { onChoose(place) },
                onLongClick = { onForget(place) },
            )
        }
    }
}

/** The stops nearby, or an offer to find them, after the [before] rows of its group. */
private fun LazyListScope.nearby(
    search: PlaceSearch,
    location: LocationAsk,
    before: Int,
    onChoose: (Place) -> Unit,
) {
    when (search.nearbyStatus) {
        NearbyStatus.Unknown -> {
            Unit
        }

        // Nothing while they're looked for: with no fix to be had, a title and a bar that sit there
        // for seconds and then go were all there ever was. The stops rise in when they come.
        NearbyStatus.Loading -> {
            Unit
        }

        NearbyStatus.NeedsPermission -> {
            item(key = "near-ask") {
                OfferRow(
                    Icons.Rounded.NearMe,
                    stringResource(R.string.near_you_ask),
                    index = before,
                    count = before + 1,
                    onClick = { location.askFor(false) },
                    body =
                        stringResource(
                            if (location.blocked) R.string.near_you_blocked_body else R.string.near_you_ask_body,
                        ),
                )
            }
        }

        NearbyStatus.Off -> {
            item(key = "near-off") {
                val context = LocalContext.current
                OfferRow(
                    Icons.Rounded.NearMe,
                    stringResource(R.string.near_you_off),
                    index = before,
                    count = before + 1,
                    onClick = { context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) },
                    body = stringResource(R.string.near_you_off_body),
                )
            }
        }

        NearbyStatus.Ready -> {
            if (search.nearby.isNotEmpty()) item(key = "near-title") { SectionTitle(R.string.near_you) }
            itemsIndexed(search.nearby, key = { _, it -> "near-${it.place.id}" }) { index, stop ->
                StaggeredEntry(index, enabled = true) {
                    PlaceRow(
                        stop.place,
                        index,
                        search.nearby.size,
                        onClick = { onChoose(stop.place) },
                        detail = distanceText(stop.metres),
                    )
                }
            }
        }
    }
}

/** Only for a wait worth showing: an answer in a moment shouldn't flash a bar on its way. */
@Composable
private fun SearchProgress(modifier: Modifier = Modifier) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(NOTICEABLE_WAIT_MS)
        shown = true
    }
    if (shown) LinearWavyProgressIndicator(modifier.fillMaxWidth().padding(horizontal = ObehyTheme.spacing.l))
}

private const val NOTICEABLE_WAIT_MS = 200L

/** The title over a group of rows. */
@Composable
internal fun SectionTitle(
    @StringRes title: Int,
    modifier: Modifier = Modifier,
) {
    Text(
        stringResource(title),
        modifier.padding(
            start = ObehyTheme.spacing.l,
            end = ObehyTheme.spacing.l,
            top = ObehyTheme.spacing.l,
            bottom = ObehyTheme.spacing.xs,
        ),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
    )
}

/** A row that offers something rather than naming a place. */
@Composable
private fun OfferRow(
    icon: ImageVector,
    title: String,
    index: Int,
    count: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    body: String? = null,
) {
    SegmentedListItem(
        onClick = onClick,
        shapes = ListItemDefaults.segmentedShapes(index, count),
        modifier = modifier,
        leadingContent = { Icon(icon, contentDescription = null) },
        supportingContent = body?.let { { Text(it) } },
        colors = ListItemDefaults.segmentedColors(containerColor = ObehyTheme.cardColor),
    ) { Text(title) }
}

/** A place in the list: what it is, where, and what serves it. [detail] says more than its area. */
@Composable
private fun PlaceRow(
    place: Place,
    index: Int,
    count: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    detail: String? = place.area,
    onLongClick: (() -> Unit)? = null,
) {
    val haptics = LocalHapticFeedback.current
    SegmentedListItem(
        onClick = onClick,
        shapes = ListItemDefaults.segmentedShapes(index, count),
        modifier = modifier,
        supportingContent = detail?.let { { Text(it) } },
        leadingContent = { Icon(place.icon(), contentDescription = null) },
        trailingContent =
            place.modes.takeIf { it.isNotEmpty() }?.let { modes ->
                {
                    Row(horizontalArrangement = Arrangement.spacedBy(ObehyTheme.spacing.xs)) {
                        distinctModeIcons(modes).take(4).forEach { icon ->
                            Icon(
                                icon,
                                null,
                                Modifier.size(ObehyTheme.sizes.iconSmall),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            },
        onLongClick =
            onLongClick?.let { forget ->
                {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    forget()
                }
            },
        onLongClickLabel = onLongClick?.let { stringResource(R.string.forget) },
        colors = ListItemDefaults.segmentedColors(containerColor = ObehyTheme.cardColor),
    ) { Text(place.label()) }
}

/** Asks for the location, only ever when the user taps something that needs it. */
private class LocationAsk(
    /** Android won't ask again, so the system settings are the only way left. */
    val blocked: Boolean,
    val askFor: (choosing: Boolean) -> Unit,
)

@Composable
private fun rememberLocationAsk(
    onAnswer: () -> Unit,
    onAllow: () -> Unit,
): LocationAsk {
    val context = LocalContext.current
    val activity = LocalActivity.current
    var blocked by rememberSaveable { mutableStateOf(false) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    val ask =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { answers ->
            onAnswer()
            if (answers.values.any { it }) {
                if (choosing) onAllow()
            } else {
                blocked = activity != null &&
                    !ActivityCompat.shouldShowRequestPermissionRationale(
                        activity,
                        Manifest.permission.ACCESS_FINE_LOCATION,
                    )
            }
            choosing = false
        }
    return LocationAsk(blocked) { choose ->
        if (blocked) {
            context.startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", context.packageName, null),
                ),
            )
        } else {
            choosing = choose
            ask.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        }
    }
}

private fun Place.icon(): ImageVector =
    when (kind) {
        PlaceKind.Stop -> modes.minByOrNull { it.ordinal }?.icon ?: Icons.Rounded.Place
        PlaceKind.Address -> Icons.Rounded.Home
        PlaceKind.Poi -> Icons.Rounded.Place
        PlaceKind.MyLocation -> Icons.Rounded.MyLocation
    }
