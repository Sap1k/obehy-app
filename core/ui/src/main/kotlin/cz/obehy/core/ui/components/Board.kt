package cz.obehy.core.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import cz.obehy.core.model.BoardSide
import cz.obehy.core.model.Mode
import cz.obehy.core.model.StopDeparture
import cz.obehy.core.ui.ObehyTheme
import cz.obehy.core.ui.R
import cz.obehy.core.ui.icon
import java.time.Duration
import java.time.Instant

// A stop's board, as the map's stop sheet and the departures tab both show it.

/** Departures or arrivals, as a connected pair: the one shown is Lime. */
@Composable
fun BoardSwitch(
    side: BoardSide,
    onSide: (BoardSide) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors =
        ToggleButtonDefaults.colors(
            checkedContainerColor = MaterialTheme.colorScheme.primaryContainer,
            checkedContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        )
    Row(
        modifier.fillMaxWidth().selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
    ) {
        BoardSide.entries.forEachIndexed { index, each ->
            ToggleButton(
                checked = side == each,
                onCheckedChange = { onSide(each) },
                modifier = Modifier.weight(1f).semantics { role = Role.RadioButton },
                shapes =
                    if (index == 0) {
                        ButtonGroupDefaults.connectedLeadingButtonShapes()
                    } else {
                        ButtonGroupDefaults.connectedTrailingButtonShapes()
                    },
                colors = colors,
            ) {
                Text(
                    stringResource(
                        if (each == BoardSide.Arrivals) R.string.board_arrivals else R.string.board_departures,
                    ),
                )
            }
        }
    }
}

/**
 * More rows, after the last shown; a loading indicator in it while they come. When they [failed]
 * to, a quiet word says so over it, and it asks again.
 */
@Composable
fun LaterButton(
    arrivals: Boolean,
    loading: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    failed: Boolean = false,
) {
    Column(
        modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(ObehyTheme.spacing.xs),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (failed && !loading) {
            Text(
                stringResource(R.string.board_more_failed),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        FilledTonalButton(onClick = onClick, shapes = ButtonDefaults.shapes(), enabled = !loading) {
            if (loading) {
                LoadingIndicator(Modifier.size(ButtonDefaults.IconSize))
            } else {
                Text(stringResource(if (arrivals) R.string.board_more_arrivals else R.string.board_more))
            }
        }
    }
}

/** A small sign for each kind of transport stopping somewhere, as at the kerb. */
@Composable
fun ModeSigns(
    modes: Set<Mode>,
    modifier: Modifier = Modifier,
) {
    val spacing = ObehyTheme.spacing
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(spacing.xs)) {
        modes
            .sortedBy { it.ordinal }
            .distinctBy { it.icon }
            .forEach { mode ->
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                ) {
                    Icon(
                        mode.icon,
                        contentDescription = null,
                        Modifier.padding(spacing.xs).size(ObehyTheme.sizes.iconSmall),
                    )
                }
            }
    }
}

/**
 * One row: its line, in a column [lineWidth] wide, then → where it goes (an arrival: where from),
 * then when, large, after the timetable time struck through when it has moved; within a quarter of
 * an hour of [now] it counts down instead of giving the clock. Under where it goes, on lines of
 * their own when it has them: its platform, train number and whether it's step-free, then by what
 * stops it goes.
 */
@Composable
fun DepartureRow(
    departure: StopDeparture,
    now: Instant,
    lineWidth: Dp,
    modifier: Modifier = Modifier,
) {
    val spacing = ObehyTheme.spacing
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val minutes = Duration.between(now, departure.time.expected).toMinutes()
    val soon = !departure.cancelled && minutes < SOON_MINUTES
    Column(
        modifier.fillMaxWidth().padding(horizontal = spacing.m, vertical = spacing.m),
        verticalArrangement = Arrangement.spacedBy(spacing.xs),
    ) {
        // The line, where it goes and when, level on one line.
        Row(
            horizontalArrangement = Arrangement.spacedBy(spacing.m),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.width(lineWidth)) {
                LineBadge(
                    departure.mode,
                    departure.line.orEmpty(),
                    departure.color,
                    departure.textColor,
                    cancelled = departure.cancelled,
                )
            }
            Row(
                Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // An arrival says where from, which no arrow points to.
                if (departure.origin == null) {
                    Icon(
                        Icons.AutoMirrored.Rounded.ArrowForward,
                        contentDescription = null,
                        Modifier.size(ObehyTheme.sizes.iconSmall),
                        tint = quiet,
                    )
                }
                Text(
                    (departure.origin ?: departure.headsign).orEmpty(),
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textDecoration = if (departure.cancelled) TextDecoration.LineThrough else null,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(spacing.xs)) {
                if (!departure.cancelled) PlannedTime(departure.time, Modifier.alignByBaseline())
                Text(
                    when {
                        departure.cancelled -> stringResource(R.string.board_cancelled)
                        minutes <= 0 -> stringResource(R.string.board_departure_now)
                        soon -> stringResource(R.string.board_departure_in, minutes)
                        else -> departure.time.expected.clock()
                    },
                    Modifier.alignByBaseline(),
                    style = MaterialTheme.typography.titleMedium,
                    // Its tone, as on the web's boards; the timetable's own time stays plain.
                    color =
                        if (departure.time.realtime || departure.cancelled) {
                            PunctualityTone.of(departure.time.delayMinutes, departure.cancelled).text
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                    maxLines = 1,
                )
            }
        }
        // Under where it goes: what else there is to say of it, then where it goes by (short as
        // Oběhy names them), each line only when it has something.
        val facts = departure.platform != null || departure.number != null || departure.stepFree
        if (facts || departure.via.isNotEmpty()) {
            Column(
                Modifier.padding(start = lineWidth + spacing.m),
                verticalArrangement = Arrangement.spacedBy(spacing.xs),
            ) {
                if (facts) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(spacing.s),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        departure.platformName?.let { PlatformLabel(it, departure.platformChanged) }
                        departure.number?.let {
                            Text(it, style = MaterialTheme.typography.labelMedium, color = quiet, maxLines = 1)
                        }
                        if (departure.stepFree) LowFloorIcon()
                    }
                }
                if (departure.via.isNotEmpty()) {
                    Text(
                        stringResource(R.string.board_via, departure.via.joinToString(" – ")),
                        style = MaterialTheme.typography.bodySmall,
                        color = quiet,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** Under this, a row says "in N min" rather than its clock time. */
private const val SOON_MINUTES = 15
