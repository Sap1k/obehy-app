package cz.obehy.feature.map

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.DepartureBoard
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cz.obehy.core.model.BoardSide
import cz.obehy.core.model.StopBoard
import cz.obehy.core.model.StopDeparture
import cz.obehy.core.model.TripRef
import cz.obehy.core.ui.ObehyTheme
import cz.obehy.core.ui.components.BoardSwitch
import cz.obehy.core.ui.components.DepartureRow
import cz.obehy.core.ui.components.LaterButton
import cz.obehy.core.ui.components.ModeSigns
import cz.obehy.core.ui.components.NoticeCard
import cz.obehy.core.ui.components.StateMessage
import cz.obehy.core.ui.components.TappableRows
import cz.obehy.core.ui.components.rememberLineBadgeWidth

/**
 * A stop opened on the map, as its board: its name and modes up by close, departures or arrivals
 * to switch between, the stop's own notices, then the rows (each opening its trip on the map) and
 * a button for later ones. It peeks with its first few rows in view.
 */
@Composable
internal fun StopSheet(
    stop: StopState,
    actions: MapActions,
    maxHeight: Dp,
    peek: Dp,
    sheetPeek: SheetPeek,
    resting: Boolean,
    modifier: Modifier = Modifier,
) {
    val spacing = ObehyTheme.spacing
    val arrivals = stop.side == BoardSide.Arrivals
    SheetFrame(
        maxHeight,
        peek,
        resting,
        sheetPeek = sheetPeek,
        // Rows of one list sit close together: the peek ends with a row, not a sliver into the next.
        peekGap = 0.dp,
        top = {
            SheetTop(onClose = actions::closeAll, title = {
                ModeSigns(stop.stop.modes)
                Text(
                    stop.stop.name,
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            })
        },
        modifier = modifier,
    ) {
        BoardSwitch(stop.side, actions::showBoard)
        val board = stop.board
        board?.notices?.forEach { NoticeCard(it.title, text = it.text, severe = it.severe) }
        when {
            board != null && board.departures.isEmpty() -> {
                StateMessage(
                    Icons.Rounded.DepartureBoard,
                    stringResource(if (arrivals) R.string.map_board_empty_arrivals else R.string.map_board_empty),
                    sheetPeek.mark(stop.side to 0),
                )
            }

            board != null -> {
                Rows(board, stop.side, sheetPeek, onOpen = actions::selectTrip)
                if (board.next !=
                    null
                ) {
                    LaterButton(arrivals, stop.loadingMore, actions::moreBoard, failed = stop.moreFailed)
                }
            }

            stop.failed -> {
                StateMessage(
                    Icons.Rounded.CloudOff,
                    stringResource(if (arrivals) R.string.map_board_failed_arrivals else R.string.map_board_failed),
                    sheetPeek.mark(stop.side to FAILED),
                    action = stringResource(R.string.map_retry),
                    onAction = actions::loadBoard,
                )
            }

            else -> {
                Box(Modifier.fillMaxWidth().padding(spacing.l), Alignment.Center) { LoadingIndicator() }
            }
        }
    }
}

/** The board's rows, lined up on one width of line; the peek ends under the first few. */
@Composable
private fun Rows(
    board: StopBoard,
    side: BoardSide,
    sheetPeek: SheetPeek,
    onOpen: (TripRef) -> Unit,
    modifier: Modifier = Modifier,
) {
    val rows = board.departures
    val shown = minOf(PEEK_ROWS, rows.size)
    // One width for every line, so where they go lines up.
    val lineWidth = rememberLineBadgeWidth(rows.map { it.line.orEmpty() })
    val tile: @Composable (StopDeparture, Boolean) -> Unit = { row, peeking ->
        DepartureRow(
            row,
            board.at,
            lineWidth,
            if (peeking) sheetPeek.mark(side to shown) else Modifier,
        )
    }
    val open: (StopDeparture) -> Unit = { onOpen(it.trip) }
    val bar = sheetPeek.bar
    if (bar == 0.dp) {
        TappableRows(rows, open, modifier, card = false) { tile(it, it === rows[shown - 1]) }
    } else {
        // Where the sheet runs under the navigation bar (beside a rail), the peek ends that much
        // lower: the rows after the peek start below it, not as a sliver behind the bar.
        Column(modifier, verticalArrangement = Arrangement.spacedBy(bar)) {
            TappableRows(rows.take(shown), open, card = false) { tile(it, it === rows[shown - 1]) }
            if (rows.size > shown) {
                TappableRows(rows.drop(shown), open, card = false) { tile(it, false) }
            } else {
                Spacer(Modifier)
            }
        }
    }
}

/** How many rows the sheet peeks with. */
private const val PEEK_ROWS = 3

/** What the peek is measured for when the board couldn't be had. */
private const val FAILED = -1
