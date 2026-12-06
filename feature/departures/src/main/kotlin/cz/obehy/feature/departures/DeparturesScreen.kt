package cz.obehy.feature.departures

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.DepartureBoard
import androidx.compose.material.icons.rounded.NearMe
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.core.app.ActivityCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cz.obehy.core.model.BoardStop
import cz.obehy.core.ui.ObehyScreen
import cz.obehy.core.ui.ObehyTheme
import cz.obehy.core.ui.components.ModeSigns
import cz.obehy.core.ui.components.SegmentedRow
import cz.obehy.core.ui.components.StateMessage

@Composable
internal fun DeparturesDestination(
    onOpen: (BoardStop) -> Unit,
    viewModel: DeparturesViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // Back leaves the search first, then the tab.
    BackHandler(state.isSearching) { viewModel.type("") }
    LifecycleResumeEffect(Unit) {
        viewModel.shown()
        onPauseOrDispose {}
    }
    DeparturesScreen(
        state,
        onType = viewModel::type,
        onOpen = onOpen,
        onUnfavourite = viewModel::unfavourite,
        onForget = viewModel::forget,
        onClearRecents = viewModel::clearRecents,
        onRetry = viewModel::retrySearch,
        onLocationAnswer = viewModel::shown,
    )
}

/**
 * The departures tab: a stop to look up, and until something is typed, the stops the user starred,
 * the ones around, and the ones opened lately. Typing swaps them for what was found.
 */
@Composable
internal fun DeparturesScreen(
    state: DeparturesState,
    onType: (String) -> Unit,
    onOpen: (BoardStop) -> Unit,
    onUnfavourite: (BoardStop) -> Unit,
    onForget: (BoardStop) -> Unit,
    onClearRecents: () -> Unit,
    onRetry: () -> Unit,
    onLocationAnswer: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val location = rememberLocationAsk(onLocationAnswer)
    val list = rememberLazyListState()
    // A list keeps its place by item, so it would stay on an old result as new ones come in above.
    LaunchedEffect(state.query, state.results) { if (state.isSearching) list.requestScrollToItem(0) }
    ObehyScreen(
        stringResource(R.string.departures_title),
        modifier = modifier,
        scrollable = false,
        verticalArrangement = Arrangement.spacedBy(ObehyTheme.spacing.s),
    ) {
        SearchField(state.query, onType)
        // Only for a wait worth showing; the space is kept, so the list doesn't jump.
        Column(Modifier.fillMaxWidth()) {
            if (state.searching) LinearWavyProgressIndicator(Modifier.fillMaxWidth())
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            state = list,
            // The list ends above the keyboard, so every result can be scrolled into view.
            contentPadding = bottomRoom(),
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
        ) {
            if (state.isSearching) {
                results(state, onOpen, onRetry)
            } else {
                ownStops(state, location, onOpen, onUnfavourite, onForget, onClearRecents)
            }
        }
    }
}

@Composable
private fun bottomRoom(): PaddingValues {
    val ime = WindowInsets.ime.asPaddingValues().calculateBottomPadding()
    return PaddingValues(bottom = ime + ObehyTheme.spacing.l)
}

/** The stop being looked for: a field that stays put above the list. */
@Composable
private fun SearchField(
    query: String,
    onType: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val focus = LocalFocusManager.current
    // Text that's already there, back from the app being killed, is carried on from its end.
    var typing by remember { mutableStateOf(TextFieldValue()) }
    val field = typing.takeIf { it.text == query } ?: TextFieldValue(query, TextRange(query.length))
    TextField(
        value = field,
        onValueChange = {
            typing = it
            // The cursor moving alone is no new search.
            if (it.text != query) onType(it.text)
        },
        modifier = modifier.fillMaxWidth(),
        placeholder = { Text(stringResource(R.string.departures_search_hint)) },
        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(
                    onClick = {
                        onType("")
                        focus.clearFocus()
                    },
                    shapes = IconButtonDefaults.shapes(),
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.departures_search_clear))
                }
            }
        },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        shape = MaterialTheme.shapes.extraLarge,
        colors =
            TextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
            ),
    )
}

/** What was found for what's typed, or why there is nothing. */
private fun LazyListScope.results(
    state: DeparturesState,
    onOpen: (BoardStop) -> Unit,
    onRetry: () -> Unit,
) {
    val found = state.results
    when {
        state.searchFailed && found.isNullOrEmpty() -> {
            item(key = "failed") {
                StateMessage(
                    Icons.Rounded.CloudOff,
                    stringResource(R.string.departures_search_failed),
                    action = stringResource(R.string.departures_retry),
                    onAction = onRetry,
                )
            }
        }

        found != null && found.isEmpty() && !state.searching -> {
            item(key = "none") {
                StateMessage(Icons.Rounded.SearchOff, stringResource(R.string.departures_none))
            }
        }

        found != null -> {
            itemsIndexed(found, key = { _, it -> "found-${it.source}-${it.id}" }) { index, stop ->
                SegmentedRow(index, found.size, card = true) { StopRow(stop, onClick = { onOpen(stop) }) }
            }
        }
    }
}

/** What the tab offers before anything is typed. */
private fun LazyListScope.ownStops(
    state: DeparturesState,
    location: LocationAsk,
    onOpen: (BoardStop) -> Unit,
    onUnfavourite: (BoardStop) -> Unit,
    onForget: (BoardStop) -> Unit,
    onClearRecents: () -> Unit,
) {
    val nothingKept = state.favourites.isEmpty() && state.recents.isEmpty()
    if (state.favourites.isNotEmpty()) {
        item(key = "favourites") { SectionTitle(R.string.departures_favourites) }
        itemsIndexed(state.favourites, key = { _, it -> "favourite-${it.source}-${it.id}" }) { index, stop ->
            SegmentedRow(index, state.favourites.size, Modifier.animateItem(), card = true) {
                StopRow(stop, onClick = { onOpen(stop) }) {
                    IconButton(onClick = { onUnfavourite(stop) }, shapes = IconButtonDefaults.shapes()) {
                        Icon(
                            Icons.Rounded.Star,
                            contentDescription = stringResource(R.string.departures_favourite_remove),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }
    }
    nearby(state, location, onOpen)
    if (state.recents.isNotEmpty()) {
        item(key = "recents") {
            SectionTitle(R.string.departures_recent) {
                TextButton(onClick = onClearRecents, shapes = ButtonDefaults.shapes()) {
                    Text(stringResource(R.string.departures_recent_clear))
                }
            }
        }
        itemsIndexed(state.recents, key = { _, it -> "recent-${it.source}-${it.id}" }) { index, stop ->
            SegmentedRow(index, state.recents.size, Modifier.animateItem(), card = true) {
                StopRow(stop, onClick = { onOpen(stop) }, onLongClick = { onForget(stop) })
            }
        }
    }
    if (state.loaded && nothingKept && state.nearby.isEmpty() && state.nearbyStatus != NearbyStatus.Loading) {
        item(key = "empty") {
            StateMessage(Icons.Rounded.DepartureBoard, stringResource(R.string.departures_empty))
        }
    }
}

private fun LazyListScope.nearby(
    state: DeparturesState,
    location: LocationAsk,
    onOpen: (BoardStop) -> Unit,
) {
    when (state.nearbyStatus) {
        NearbyStatus.Hidden -> {
            Unit
        }

        // Nothing while they're looked for: with no fix to be had, a title and a bar that sit there
        // for seconds and then go were all there ever was. The stops come in when they're found.
        NearbyStatus.Loading -> {
            Unit
        }

        NearbyStatus.NeedsPermission -> {
            item(key = "near-ask") {
                HintRow(
                    Icons.Rounded.NearMe,
                    stringResource(R.string.departures_nearby_ask),
                    stringResource(
                        if (location.blocked) {
                            R.string.departures_nearby_blocked_body
                        } else {
                            R.string.departures_nearby_ask_body
                        },
                    ),
                    onClick = location.ask,
                    Modifier.padding(top = ObehyTheme.spacing.m),
                )
            }
        }

        NearbyStatus.Off -> {
            item(key = "near-off") {
                val context = LocalContext.current
                HintRow(
                    Icons.Rounded.NearMe,
                    stringResource(R.string.departures_nearby_off),
                    stringResource(R.string.departures_nearby_off_body),
                    onClick = { context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) },
                    Modifier.padding(top = ObehyTheme.spacing.m),
                )
            }
        }

        NearbyStatus.Ready -> {
            if (state.nearby.isNotEmpty()) item(key = "near-title") { SectionTitle(R.string.departures_nearby) }
            itemsIndexed(state.nearby, key = { _, it -> "near-${it.stop.source}-${it.stop.id}" }) { index, near ->
                SegmentedRow(index, state.nearby.size, Modifier.animateItem(), card = true) {
                    StopRow(near.stop, onClick = { onOpen(near.stop) }, detail = distanceText(near.metres))
                }
            }
        }
    }
}

/** The title over a group of rows, with what can be done to the whole group at its end. */
@Composable
private fun SectionTitle(
    @StringRes title: Int,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier
            .fillMaxWidth()
            .padding(
                start = ObehyTheme.spacing.l,
                top =
                    if (action ==
                        null
                    ) {
                        ObehyTheme.spacing.m
                    } else {
                        ObehyTheme.spacing.xs
                    },
            ).padding(bottom = if (action == null) ObehyTheme.spacing.xs else ObehyTheme.spacing.xs / 2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(title),
            Modifier.weight(1f),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        action?.invoke()
    }
}

/**
 * A stop in a list: what stops there, its name with where it is (or [detail]) under it, and
 * [trailing] at the end.
 */
@Composable
private fun StopRow(
    stop: BoardStop,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    detail: String? = stop.area,
    onLongClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val haptics = LocalHapticFeedback.current
    val spacing = ObehyTheme.spacing
    Row(
        modifier
            .fillMaxWidth()
            .combinedClickable(
                onLongClickLabel = onLongClick?.let { stringResource(R.string.departures_forget) },
                onLongClick =
                    onLongClick?.let { forget ->
                        {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            forget()
                        }
                    },
                onClick = onClick,
            ).padding(start = spacing.l, end = if (trailing == null) spacing.l else spacing.xs)
            .padding(vertical = if (trailing == null) spacing.m else spacing.xs),
        horizontalArrangement = Arrangement.spacedBy(spacing.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(stop.name, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            detail?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (stop.modes.isNotEmpty()) ModeSigns(stop.modes)
        trailing?.invoke()
    }
}

/** A row that offers something rather than naming a stop. */
@Composable
private fun HintRow(
    icon: ImageVector,
    title: String,
    body: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = ObehyTheme.spacing
    SegmentedRow(0, 1, modifier, card = true) {
        Row(
            Modifier.fillMaxWidth().combinedClickable(onClick = onClick).padding(spacing.l),
            horizontalArrangement = Arrangement.spacedBy(spacing.l),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, Modifier.size(ObehyTheme.sizes.icon))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                Text(
                    body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun distanceText(metres: Int): String =
    if (metres < METRES_PER_KM) {
        stringResource(R.string.departures_distance_metres, metres / 10 * 10)
    } else {
        stringResource(R.string.departures_distance_kilometres, metres / METRES_PER_KM.toDouble())
    }

private const val METRES_PER_KM = 1_000

/** Asks for the location, only ever when the user taps the row that offers it. */
private class LocationAsk(
    /** Android won't ask again, so the system settings are the only way left. */
    val blocked: Boolean,
    val ask: () -> Unit,
)

@Composable
private fun rememberLocationAsk(onAnswer: () -> Unit): LocationAsk {
    val context = LocalContext.current
    val activity = LocalActivity.current
    var blocked by rememberSaveable { mutableStateOf(false) }
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { answers ->
            onAnswer()
            if (answers.values.none { it }) {
                blocked = activity != null &&
                    !ActivityCompat.shouldShowRequestPermissionRationale(
                        activity,
                        Manifest.permission.ACCESS_FINE_LOCATION,
                    )
            }
        }
    return LocationAsk(blocked) {
        if (blocked) {
            context.startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", context.packageName, null),
                ),
            )
        } else {
            launcher.launch(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
            )
        }
    }
}
