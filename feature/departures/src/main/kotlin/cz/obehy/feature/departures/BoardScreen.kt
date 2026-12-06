package cz.obehy.feature.departures

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.DepartureBoard
import androidx.compose.material.icons.rounded.FilterAltOff
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import cz.obehy.core.model.BoardSide
import cz.obehy.core.model.LatLon
import cz.obehy.core.model.MapMode
import cz.obehy.core.model.Mode
import cz.obehy.core.model.StopDeparture
import cz.obehy.core.model.TripRef
import cz.obehy.core.ui.ObehyScreen
import cz.obehy.core.ui.ObehyTheme
import cz.obehy.core.ui.components.BoardSwitch
import cz.obehy.core.ui.components.DepartureRow
import cz.obehy.core.ui.components.LaterButton
import cz.obehy.core.ui.components.NoticeCard
import cz.obehy.core.ui.components.ObehyPullToRefresh
import cz.obehy.core.ui.components.ScrollingChipRow
import cz.obehy.core.ui.components.SegmentedRow
import cz.obehy.core.ui.components.StateMessage
import cz.obehy.core.ui.components.clock
import cz.obehy.core.ui.components.limeFilterChipColors
import cz.obehy.core.ui.components.rememberLineBadgeWidth
import cz.obehy.core.ui.components.rememberNow
import cz.obehy.core.ui.icon
import cz.obehy.core.ui.label
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** How often a board on screen asks for fresh rows, as the web's does. */
private const val REFRESH_EVERY_MS = 20_000L

/** How often the countdowns move on. */
private const val CLOCK_EVERY_MS = 10_000L

/** What a board's screen can ask for. */
internal interface BoardActions {
    fun load()

    fun refresh(asked: Boolean = true)

    fun show(side: BoardSide)

    fun startAt(time: Instant?)

    fun later()

    fun toggle(mode: MapMode)

    fun pick(platform: String?)

    fun showAll()

    fun toggleFavourite()
}

@Composable
internal fun BoardDestination(
    onBack: () -> Unit,
    onOpenTrip: (trip: TripRef, title: String, from: LatLon?) -> Unit,
    viewModel: BoardViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // Quietly kept fresh while it's in front, and caught up as soon as it comes back there.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                delay(REFRESH_EVERY_MS)
                viewModel.refresh(asked = false)
            }
        }
    }
    val actions =
        remember(viewModel) {
            object : BoardActions {
                override fun load() = viewModel.load()

                override fun refresh(asked: Boolean) = viewModel.refresh(asked)

                override fun show(side: BoardSide) = viewModel.show(side)

                override fun startAt(time: Instant?) = viewModel.startAt(time)

                override fun later() = viewModel.later()

                override fun toggle(mode: MapMode) = viewModel.toggle(mode)

                override fun pick(platform: String?) = viewModel.pick(platform)

                override fun showAll() = viewModel.showAll()

                override fun toggleFavourite() = viewModel.toggleFavourite()
            }
        }
    val open by rememberUpdatedState(onOpenTrip)
    BoardScreen(
        state,
        actions,
        onBack,
        onOpen = { row ->
            open(
                row.trip,
                listOfNotNull(row.line, row.number).joinToString(" ").ifEmpty { row.headsign.orEmpty() },
                // A departure is ridden from here on; an arrival is the whole trip that got here.
                state.stop.position.takeIf { state.side == BoardSide.Departures },
            )
        },
    )
}

/**
 * One stop's board: departures or arrivals, from now or a picked time, the rows of some kinds of
 * transport or one platform picked out, each row opening its trip. The star keeps the stop.
 */
@Composable
internal fun BoardScreen(
    state: BoardState,
    actions: BoardActions,
    onBack: () -> Unit,
    onOpen: (StopDeparture) -> Unit,
    modifier: Modifier = Modifier,
) {
    var pickingTime by rememberSaveable { mutableStateOf(false) }
    val now by rememberNow(CLOCK_EVERY_MS)
    ObehyScreen(
        state.stop.name,
        modifier = modifier,
        onBack = onBack,
        scrollable = false,
        verticalArrangement = Arrangement.Top,
        actions = {
            val haptics = LocalHapticFeedback.current
            IconButton(
                onClick = {
                    haptics.performHapticFeedback(
                        if (state.favourite) HapticFeedbackType.ToggleOff else HapticFeedbackType.ToggleOn,
                    )
                    actions.toggleFavourite()
                },
                shapes = IconButtonDefaults.shapes(),
            ) {
                Icon(
                    if (state.favourite) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                    contentDescription =
                        stringResource(
                            if (state.favourite) {
                                R.string.departures_favourite_remove
                            } else {
                                R.string.departures_favourite_add
                            },
                        ),
                    tint = MaterialTheme.colorScheme.run { if (state.favourite) primary else onSurface },
                )
            }
        },
    ) {
        // One width for every line, so where they go lines up.
        val lineWidth = rememberLineBadgeWidth(state.rows.map { it.line.orEmpty() })
        ObehyPullToRefresh(state.refreshing, { actions.refresh() }) {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = ObehyTheme.spacing.xl),
                verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
            ) {
                item(key = "controls") { Controls(state, actions, onTime = { pickingTime = true }) }
                state.board?.notices?.let { notices ->
                    itemsIndexed(notices, key = { index, _ -> "notice-$index" }) { _, notice ->
                        NoticeCard(
                            notice.title,
                            Modifier.padding(bottom = ObehyTheme.spacing.s),
                            text = notice.text,
                            severe = notice.severe,
                        )
                    }
                }
                body(state, actions, now, lineWidth, onOpen)
            }
        }
    }
    if (pickingTime) {
        BoardTimeSheet(
            state.from,
            onDone = {
                pickingTime = false
                actions.startAt(it)
            },
            onDismiss = { pickingTime = false },
        )
    }
}

/** The rows, or what stands in their place. */
private fun LazyListScope.body(
    state: BoardState,
    actions: BoardActions,
    now: Instant,
    lineWidth: Dp,
    onOpen: (StopDeparture) -> Unit,
) {
    val board = state.board
    val arrivals = state.side == BoardSide.Arrivals
    when {
        board == null && state.failed -> {
            item(key = "failed") {
                StateMessage(
                    Icons.Rounded.CloudOff,
                    stringResource(
                        if (arrivals) R.string.departures_board_failed_arrivals else R.string.departures_board_failed,
                    ),
                    action = stringResource(R.string.departures_retry),
                    onAction = actions::load,
                )
            }
        }

        board == null -> {
            item(key = "loading") {
                Box(Modifier.fillMaxWidth().padding(ObehyTheme.spacing.xl), Alignment.Center) { LoadingIndicator() }
            }
        }

        board.departures.isEmpty() -> {
            item(key = "empty") {
                // Oběhy looked only so far ahead: later rows may be a tap away.
                StateMessage(
                    Icons.Rounded.DepartureBoard,
                    stringResource(
                        if (arrivals) R.string.departures_board_empty_arrivals else R.string.departures_board_empty,
                    ),
                    action =
                        stringResource(
                            if (arrivals) R.string.departures_board_later_arrivals else R.string.departures_board_later,
                        ).takeIf { state.hasLater },
                    onAction = actions::later,
                )
            }
        }

        state.rows.isEmpty() -> {
            item(key = "filtered") {
                StateMessage(
                    Icons.Rounded.FilterAltOff,
                    stringResource(R.string.departures_board_filtered_empty),
                    action = stringResource(R.string.departures_board_show_all),
                    onAction = actions::showAll,
                )
            }
        }

        else -> {
            rows(state.rows, state.from ?: now, now, lineWidth, onOpen)
        }
    }
    if (board != null && board.departures.isNotEmpty() && state.hasLater) {
        item(key = "later") {
            LaterButton(
                arrivals,
                state.loadingMore,
                actions::later,
                Modifier.padding(top = ObehyTheme.spacing.m),
                failed = state.moreFailed,
            )
        }
    }
}

/** The rows as tiles, a day's together, each later day under its date. */
private fun LazyListScope.rows(
    rows: List<StopDeparture>,
    start: Instant,
    now: Instant,
    lineWidth: Dp,
    onOpen: (StopDeparture) -> Unit,
) {
    val zone = ZoneId.systemDefault()
    val days =
        rows.groupBy {
            it.time.expected
                .atZone(zone)
                .toLocalDate()
        }
    val startDay = start.atZone(zone).toLocalDate()
    days.forEach { (day, ofDay) ->
        if (day != startDay) item(key = "day-$day") { DayTitle(day, now.atZone(zone).toLocalDate()) }
        itemsIndexed(ofDay, key = { index, row -> row.key.ifEmpty { "$day-$index" } }) { index, row ->
            SegmentedRow(index, ofDay.size, Modifier.animateItem(), card = true) {
                DepartureRow(row, now, lineWidth, Modifier.clickable { onOpen(row) })
            }
        }
    }
}

/** The date over the rows of a day other than the board's first. */
@Composable
private fun DayTitle(
    day: LocalDate,
    today: LocalDate,
    modifier: Modifier = Modifier,
) {
    Text(
        dayLabel(day, today),
        modifier.padding(start = ObehyTheme.spacing.xs, top = ObehyTheme.spacing.m, bottom = ObehyTheme.spacing.xs),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
    )
}

/** "Today", "Tomorrow", or the date. */
@Composable
internal fun dayLabel(
    day: LocalDate,
    today: LocalDate,
): String =
    when (day) {
        today -> stringResource(R.string.departures_board_today)
        today.plusDays(1) -> stringResource(R.string.departures_board_tomorrow)
        else -> DateTimeFormatter.ofPattern(stringResource(R.string.departures_board_date_pattern)).format(day)
    }

/** Which way the board looks, then when it starts and what is picked out of it, as chips. */
@Composable
private fun Controls(
    state: BoardState,
    actions: BoardActions,
    onTime: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.fillMaxWidth().padding(bottom = ObehyTheme.spacing.s),
        verticalArrangement = Arrangement.spacedBy(ObehyTheme.spacing.s),
    ) {
        BoardSwitch(state.side, actions::show)
        ScrollingChipRow {
            val from = state.from
            val zone = ZoneId.systemDefault()
            FilterChip(
                selected = from != null,
                onClick = onTime,
                label = {
                    Text(
                        if (from == null) {
                            stringResource(R.string.departures_board_now)
                        } else {
                            val day = dayLabel(from.atZone(zone).toLocalDate(), LocalDate.now(zone))
                            stringResource(R.string.departures_board_from, day, from.clock())
                        },
                    )
                },
                leadingIcon = { Icon(Icons.Rounded.Schedule, null, Modifier.size(FilterChipDefaults.IconSize)) },
                colors = limeFilterChipColors(),
            )
            state.modeChoices.forEach { mode ->
                val name = stringResource(mode.mode.label)
                FilterChip(
                    selected = mode in state.pickedModeSet,
                    onClick = { actions.toggle(mode) },
                    label = { Text(name) },
                    leadingIcon = { Icon(mode.mode.icon, null, Modifier.size(FilterChipDefaults.IconSize)) },
                    colors = limeFilterChipColors(),
                )
            }
            state.platformChoices.forEach { platform ->
                val spoken = stringResource(R.string.departures_board_platform, platform)
                FilterChip(
                    selected = platform == state.pickedPlatform,
                    onClick = { actions.pick(platform.takeIf { it != state.pickedPlatform }) },
                    // The bare platform, as on the rows; said whole to a screen reader.
                    label = { Text(platform, Modifier.semantics { contentDescription = spoken }) },
                    colors = limeFilterChipColors(),
                )
            }
        }
    }
}

/** The mode that stands for a kind of transport on a board. */
private val MapMode.mode: Mode
    get() =
        when (this) {
            MapMode.Rail -> Mode.RegionalRail
            MapMode.Metro -> Mode.Subway
            MapMode.Tram -> Mode.Tram
            MapMode.Bus -> Mode.Bus
            MapMode.Other -> Mode.Other
        }
