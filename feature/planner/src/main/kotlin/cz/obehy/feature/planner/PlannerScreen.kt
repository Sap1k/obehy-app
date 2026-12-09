package cz.obehy.feature.planner

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Directions
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.LocationOff
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cz.obehy.core.map.RouteMap
import cz.obehy.core.model.Itinerary
import cz.obehy.core.model.JourneyQuery
import cz.obehy.core.model.Leg
import cz.obehy.core.model.Suggestion
import cz.obehy.core.ui.ContentWidth
import cz.obehy.core.ui.ObehyScreen
import cz.obehy.core.ui.ObehyTheme
import cz.obehy.core.ui.SharedBounds
import cz.obehy.core.ui.TitleBar
import cz.obehy.core.ui.components.ObehyPullToRefresh
import cz.obehy.core.ui.components.StaggeredEntry
import cz.obehy.core.ui.components.StateMessage
import cz.obehy.core.ui.isWideWindow
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant

@Composable
internal fun PlannerDestination(
    viewModel: PlannerViewModel,
    saved: SavedViewModel,
    follow: FollowViewModel,
    openFollowed: Boolean,
    onFollowedOpen: () -> Unit,
    onOpen: () -> Unit,
    onOpenTrip: (Leg.Transit) -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // The list comes back to its place only if it first appears with its results.
    if (state.restoring) return
    val wide = isWideWindow()
    // Its notification was tapped: the followed journey opens as a saved one does.
    val openJourney by rememberUpdatedState(onOpen)
    val opened by rememberUpdatedState(onFollowedOpen)
    LaunchedEffect(openFollowed) {
        if (!openFollowed) return@LaunchedEffect
        follow.journey()?.let {
            viewModel.act(PlannerAction.OpenSaved(it))
            if (!wide) openJourney()
        }
        opened()
    }
    val search = state.placeSearch
    // Back from the journeys found is back to the search as it was typed, not out of the app.
    BackHandler(enabled = state.results != Results.Idle) { viewModel.act(PlannerAction.CloseResults) }
    BackHandler(enabled = search != null) { viewModel.act(PlannerAction.ClosePlaceSearch) }
    val kept by saved.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val savedActions = rememberSavedActions(viewModel, saved, snackbar, wide, onOpen)
    LifecycleResumeEffect(viewModel) {
        saved.tick()
        viewModel.act(PlannerAction.CheckLocation)
        onPauseOrDispose {}
    }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(search == null) { if (search == null) keyboard?.hide() }
    // The picker comes in over the planner, which stays as it is underneath: rebuilding the results
    // for every pick shows as a stutter. It moves as a whole picture, so no frame lays anything out.
    val picker = remember { MutableTransitionState(false) }
    picker.targetState = search != null
    var shown by remember { mutableStateOf(search) }
    if (search != null) shown = search
    val covered = picker.isIdle && picker.currentState
    // Beside the results the journey has no screen of its own: it's followed from here.
    val following = state.open?.takeIf { wide }?.let { rememberJourneyFollow(follow, it, state.query) }
    Box(Modifier.fillMaxSize()) {
        PlannerScreen(
            state,
            wide = wide,
            onAction = viewModel::act,
            onOpen = {
                viewModel.act(PlannerAction.Select(it))
                if (!wide) onOpen()
            },
            onOpenTrip = onOpenTrip,
            saved = kept,
            savedActions = savedActions,
            following = following?.following,
            onFollow = following?.onToggle ?: {},
            modifier =
                Modifier
                    .graphicsLayer { alpha = if (covered) 0f else 1f }
                    .then(if (covered) Modifier.clearAndSetSemantics {} else Modifier),
        )
        val motion = MaterialTheme.motionScheme
        AnimatedVisibility(
            picker,
            enter =
                fadeIn(motion.defaultEffectsSpec()) +
                    scaleIn(motion.defaultSpatialSpec(), PICKER_SCALE, PICKER_ORIGIN),
            exit =
                fadeOut(motion.fastEffectsSpec()) +
                    scaleOut(motion.fastSpatialSpec(), PICKER_SCALE, PICKER_ORIGIN),
        ) {
            shown?.let {
                PlaceSearchScreen(
                    it,
                    onType = { text -> viewModel.act(PlannerAction.Type(text)) },
                    onChoose = { place -> viewModel.act(PlannerAction.Choose(place)) },
                    onForget = { place -> viewModel.act(PlannerAction.ForgetPlace(place)) },
                    onClose = { viewModel.act(PlannerAction.ClosePlaceSearch) },
                    onLocationAnswer = { viewModel.act(PlannerAction.CheckLocation) },
                )
            }
        }
        // Clear of the gesture bar where no bottom bar stands between them (beside a rail).
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
    }
}

private const val PICKER_SCALE = 0.94f

/** The picker grows out of the top of the screen, where the search form is. */
private val PICKER_ORIGIN = TransformOrigin(0.5f, 0.2f)

private enum class Sheet { Time, Options }

/** Line names kept measured for the results list. */
private const val MEASURED_NAMES = 64

/** How soon after a search its results may still animate in. */
private val ARRIVAL: Duration = Duration.ofSeconds(1)

/**
 * The search form with the results under it. On a wide window the journey picked from the
 * results opens beside them.
 */
@Composable
internal fun PlannerScreen(
    state: PlannerState,
    wide: Boolean,
    onAction: (PlannerAction) -> Unit,
    onOpen: (Itinerary) -> Unit,
    onOpenTrip: (Leg.Transit) -> Unit,
    saved: SavedState,
    savedActions: SavedActions,
    modifier: Modifier = Modifier,
    /** Whether the journey open beside the results is followed; null when it can't be. */
    following: Boolean? = null,
    onFollow: () -> Unit = {},
) {
    var sheet by rememberSaveable { mutableStateOf<Sheet?>(null) }
    var sharing by rememberSaveable { mutableStateOf(false) }
    ObehyScreen(
        stringResource(R.string.planner_title),
        modifier = modifier,
        titleBar = TitleBar.Logo,
        width = if (wide) ContentWidth.Full else ContentWidth.Readable,
        scrollable = false,
        verticalArrangement = Arrangement.Top,
        actions = {
            val from = state.query.from
            val to = state.query.to
            if (from != null && to != null) {
                PinButton(saved.pinOf(state.query) != null, onClick = { savedActions.togglePin(from, to) })
            }
            if (state.canReset) {
                IconButton(onClick = { onAction(PlannerAction.Reset) }, shapes = IconButtonDefaults.shapes()) {
                    Icon(Icons.Rounded.RestartAlt, contentDescription = stringResource(R.string.new_search))
                }
            }
        },
    ) {
        val results: @Composable (Modifier) -> Unit = { paneModifier ->
            ResultsList(state, wide, onAction, onOpen, onTime = {
                sheet = Sheet.Time
            }, onOptions = { sheet = Sheet.Options }, saved, savedActions, paneModifier)
        }
        if (wide) {
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(ObehyTheme.spacing.xl)) {
                results(Modifier.width(ObehyTheme.sizes.listPane))
                DetailPane(
                    state.open,
                    state.query,
                    onOpenTrip,
                    onReplan = { onAction(PlannerAction.Replan) },
                    swaps =
                        RideSwaps(
                            state.neighbours,
                            onSwap = { index, swap -> onAction(PlannerAction.SwapRide(index, swap)) },
                            onRetry = { onAction(PlannerAction.RetrySwaps) },
                        ),
                    onRestore = { onAction(PlannerAction.RestoreOriginal) },
                    actions = { open ->
                        JourneyActions(
                            saved.isSaved(open.itinerary),
                            onSave = { savedActions.toggleSaved(open, state.query) },
                            onShare = { sharing = true },
                            following = following,
                            onFollow = onFollow,
                        )
                    },
                    Modifier.weight(1f),
                )
            }
            val open = state.open
            if (sharing && open != null) ShareJourney(open, state.query) { sharing = false }
            // Beside the journey on a wide screen; on a narrow one, the journey's own screen shows them.
            state.alternatives?.let { alternatives ->
                AlternativesSheet(
                    alternatives,
                    onTake = { onAction(PlannerAction.TakeAlternative(it)) },
                    onRetry = { onAction(PlannerAction.Replan) },
                    onDismiss = { onAction(PlannerAction.CloseAlternatives) },
                )
            }
        } else {
            results(Modifier.fillMaxSize())
        }
    }
    when (sheet) {
        Sheet.Time -> {
            TimeSheet(
                state.query,
                onDone = { time, arriveBy ->
                    onAction(PlannerAction.SetTime(time, arriveBy))
                    sheet = null
                },
                onDismiss = { sheet = null },
            )
        }

        Sheet.Options -> {
            OptionsSheet(state.options, onChange = { onAction(PlannerAction.SetOptions(it)) }, onDismiss = {
                sheet =
                    null
            })
        }

        null -> {
            Unit
        }
    }
}

@Composable
private fun ResultsList(
    state: PlannerState,
    wide: Boolean,
    onAction: (PlannerAction) -> Unit,
    onOpen: (Itinerary) -> Unit,
    onTime: () -> Unit,
    onOptions: () -> Unit,
    saved: SavedState,
    savedActions: SavedActions,
    modifier: Modifier = Modifier,
) {
    val loaded = state.results as? Results.Loaded
    // The detail pane of a wide screen has its own size, and is open anyway.
    val list = rememberLazyListState()
    // Lines repeat from one result to the next, so the rows share their measurements.
    val measurer = rememberTextMeasurer(cacheSize = MEASURED_NAMES)
    if (loaded != null && !wide) PreloadResultMaps(loaded.itineraries, list, paused = state.placeSearch != null)
    SearchOutcomeHaptics(state.results)
    val scope = rememberCoroutineScope()
    val pastForm by remember(list) { derivedStateOf { list.firstVisibleItemIndex > 0 } }
    ObehyPullToRefresh(loaded?.refreshing == true, { onAction(PlannerAction.RefreshResults) }, modifier) {
        LazyColumn(
            Modifier.fillMaxSize(),
            state = list,
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
        ) {
            item(key = "form") {
                SearchForm(
                    state.query,
                    state.options,
                    searching = state.results is Results.Loading,
                    onAction,
                    onTime,
                    onOptions,
                    Modifier.padding(bottom = ObehyTheme.spacing.m),
                )
            }
            when (val results = state.results) {
                Results.Idle -> {
                    savedJourneys(R.string.saved, saved.upcoming, measurer, savedActions)
                    pinnedRoutes(saved.pinned, savedActions)
                    val suggested = saved.notPinned(state.suggestions)
                    if (suggested.isNotEmpty()) {
                        item(key = "suggested") { SectionTitle(R.string.suggested) }
                    }
                    itemsIndexed(suggested, key = {
                        _,
                        it,
                        ->
                        "${it.from.id}>${it.to.id}"
                    }) { index, suggestion ->
                        SuggestionRow(
                            suggestion,
                            index,
                            suggested.size,
                            onClick = { onAction(PlannerAction.UseSuggestion(suggestion)) },
                            onLongClick = { onAction(PlannerAction.ForgetSuggestion(suggestion)) },
                            onPin = { savedActions.togglePin(suggestion.from, suggestion.to) },
                        )
                    }
                    savedJourneys(R.string.saved_earlier, saved.earlier, measurer, savedActions)
                }

                Results.Loading -> {
                    Unit
                }

                Results.Failed -> {
                    item(key = "failed") {
                        Note(R.string.results_error, Icons.Rounded.CloudOff) { onAction(PlannerAction.Search) }
                    }
                }

                Results.NoLocation -> {
                    item(key = "no-location") {
                        Note(R.string.results_no_location, Icons.Rounded.LocationOff) {
                            onAction(PlannerAction.Search)
                        }
                    }
                }

                is Results.Loaded -> {
                    if (results.itineraries.isEmpty()) {
                        item(key = "none") { Note(R.string.results_none, Icons.Rounded.SearchOff) }
                    } else {
                        item(key = "fresh") {
                            Row(
                                Modifier.padding(bottom = ObehyTheme.spacing.xs),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                FlowRow(
                                    Modifier.weight(1f),
                                    horizontalArrangement = Arrangement.spacedBy(ObehyTheme.spacing.s),
                                ) {
                                    if (results.moreFailed && results.moreEarlier) {
                                        Text(
                                            stringResource(R.string.more_failed),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.error,
                                        )
                                    } else if (results.failed) {
                                        Text(
                                            stringResource(R.string.refresh_failed),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.error,
                                        )
                                    }
                                    Text(
                                        updatedAgo(results.fetchedAt),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (results.loadingMore && results.moreEarlier) {
                                    LoadingIndicator(Modifier.size(ObehyTheme.sizes.iconBadge))
                                } else if (results.earlierCursor != null) {
                                    TextButton(
                                        onClick = { onAction(PlannerAction.Earlier) },
                                        shapes = ButtonDefaults.shapes(),
                                    ) { Text(stringResource(R.string.earlier)) }
                                }
                            }
                        }
                    }
                    itemsIndexed(results.itineraries, key = { _, it -> it.key }) { index, itinerary ->
                        // Only a search that just landed arrives; coming back to the list doesn't replay it.
                        val arriving = remember { Duration.between(results.fetchedAt, Instant.now()) < ARRIVAL }
                        StaggeredEntry(
                            index,
                            enabled = arriving,
                            Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null),
                        ) {
                            SharedBounds(itinerary.key) {
                                ResultCard(
                                    itinerary,
                                    index,
                                    results.itineraries.size,
                                    // Only beside the list is the open journey still in view to point at.
                                    selected = wide && itinerary.key == state.open?.morphKey,
                                    measurer = measurer,
                                    onClick = { onOpen(itinerary) },
                                )
                            }
                        }
                    }
                    if (results.loadingMore && !results.moreEarlier) {
                        item(key = "more") { Centered { LoadingIndicator() } }
                    } else if (results.laterCursor != null && results.itineraries.isNotEmpty()) {
                        item(key = "later") {
                            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                                if (results.moreFailed && !results.moreEarlier) {
                                    Text(
                                        stringResource(R.string.more_failed),
                                        Modifier.padding(top = ObehyTheme.spacing.s),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                }
                                TextButton(
                                    onClick = { onAction(PlannerAction.Later) },
                                    shapes = ButtonDefaults.shapes(),
                                ) { Text(stringResource(R.string.later)) }
                            }
                        }
                    }
                }
            }
        }
        val motion = MaterialTheme.motionScheme
        AnimatedVisibility(
            pastForm && state.query.isComplete,
            Modifier.align(Alignment.TopCenter).fillMaxWidth(),
            enter = fadeIn(motion.defaultEffectsSpec()) + slideInVertically(motion.defaultSpatialSpec()) { -it },
            exit = fadeOut(motion.fastEffectsSpec()) + slideOutVertically(motion.fastSpatialSpec()) { -it },
        ) {
            QuerySummary(state.query, onClick = { scope.launch { list.animateScrollToItem(0) } })
        }
    }
}

/** A short buzz when a search the user is waiting on lands, or fails. */
@Composable
private fun SearchOutcomeHaptics(results: Results) {
    val haptics = LocalHapticFeedback.current
    var waiting by remember { mutableStateOf(false) }
    LaunchedEffect(results) {
        when {
            results is Results.Loading -> {
                waiting = true
            }

            !waiting -> {
                Unit
            }

            results is Results.Loaded -> {
                haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                waiting = false
            }

            else -> {
                haptics.performHapticFeedback(HapticFeedbackType.Reject)
                waiting = false
            }
        }
    }
}

/** The search form folded down to what's being searched for, over the results; a tap goes back up to it. */
@Composable
private fun QuerySummary(
    query: JourneyQuery,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val from = query.from?.label().orEmpty()
    val to = query.to?.label().orEmpty()
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        shadowElevation = ObehyTheme.spacing.xs,
    ) {
        Row(
            Modifier.padding(horizontal = ObehyTheme.spacing.l, vertical = ObehyTheme.spacing.s),
            horizontalArrangement = Arrangement.spacedBy(ObehyTheme.spacing.s),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.suggested_journey, from, to),
                    style = MaterialTheme.typography.titleSmallEmphasized,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    query.timeLabel(),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = null)
        }
    }
}

/** A journey to search for with one tap; a long press stops offering it. */
@Composable
private fun SuggestionRow(
    suggestion: Suggestion,
    index: Int,
    count: Int,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onPin: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    SegmentedListItem(
        onClick = onClick,
        shapes = ListItemDefaults.segmentedShapes(index, count),
        modifier = modifier,
        leadingContent = { Icon(Icons.Rounded.History, contentDescription = null) },
        trailingContent = { PinButton(pinned = false, onClick = onPin) },
        onLongClick = {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            onLongClick()
        },
        onLongClickLabel = stringResource(R.string.forget),
        colors = ListItemDefaults.segmentedColors(containerColor = ObehyTheme.cardColor),
    ) {
        Text(
            stringResource(R.string.suggested_journey, suggestion.from.label(), suggestion.to.label()),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun Centered(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { content() }
}

@Composable
private fun Note(
    text: Int,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    onRetry: (() -> Unit)? = null,
) {
    StateMessage(
        icon,
        stringResource(text),
        modifier,
        action = onRetry?.let { stringResource(R.string.retry) },
        onAction = { onRetry?.invoke() },
    )
}

/** The journey open beside the results on a wide window: its map, then its timeline. */
@Composable
private fun DetailPane(
    open: OpenJourney?,
    query: JourneyQuery,
    onOpenTrip: (Leg.Transit) -> Unit,
    onReplan: () -> Unit,
    swaps: RideSwaps,
    onRestore: () -> Unit,
    actions: @Composable (OpenJourney) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (open == null) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            StateMessage(Icons.Rounded.Directions, stringResource(R.string.pick_journey))
        }
        return
    }
    val scroll = rememberScrollState()
    Box(modifier) {
        Column(
            Modifier.fillMaxSize().verticalScroll(scroll),
            verticalArrangement = Arrangement.spacedBy(ObehyTheme.spacing.m),
        ) {
            RouteMap(open.itinerary.legs, Modifier.fillMaxWidth().height(ObehyTheme.sizes.heroMap), interactive = true)
            Row(verticalAlignment = Alignment.CenterVertically) {
                JourneySummary(open, Modifier.weight(1f))
                actions(open)
            }
            JourneyBanner(open.itinerary, query.to?.label(), onReplan)
            ItineraryTimeline(
                open.itinerary,
                query.from?.label(),
                query.to?.label(),
                onOpenTrip,
                swaps = swaps,
                scroll = scroll,
            )
            // Room to scroll the end of the journey clear of the chip over it.
            Spacer(Modifier.height(ObehyTheme.spacing.xxxl))
        }
        OriginalJourneyChip(
            open.original != null,
            onRestore,
            Modifier.align(Alignment.BottomCenter).padding(ObehyTheme.spacing.m),
        )
    }
}
