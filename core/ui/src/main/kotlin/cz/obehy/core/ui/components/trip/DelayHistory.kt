package cz.obehy.core.ui.components.trip

import android.text.format.DateFormat
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import cz.obehy.core.model.HistoryLoad
import cz.obehy.core.model.PastDelay
import cz.obehy.core.model.PastRun
import cz.obehy.core.model.PastStop
import cz.obehy.core.model.Punctuality
import cz.obehy.core.model.TripHistory
import cz.obehy.core.model.weeks
import cz.obehy.core.ui.ObehyTheme
import cz.obehy.core.ui.R
import cz.obehy.core.ui.components.PunctualityTone
import cz.obehy.core.ui.components.VehicleId
import cz.obehy.core.ui.components.colors
import cz.obehy.core.ui.components.delayCaption
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.roundToInt
import java.time.format.TextStyle as DayNames

/**
 * How the trip ran on the days before, over the stretch the journey rides: how often it left and
 * arrived on time, each day's delay, and how late it usually is stop by stop. Asked for
 * ([onReach]) only once it comes on screen; a trip with no history says so in a line.
 */
@Composable
fun DelayHistorySection(
    load: HistoryLoad,
    onReach: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val reach by rememberUpdatedState(onReach)
    val waiting = load == HistoryLoad.NotAsked
    Section(
        stringResource(R.string.history_title),
        modifier.onGloballyPositioned {
            // Cut to what its scrolling parents show of it: anything left is on screen.
            if (waiting && it.isAttached && !it.boundsInWindow().isEmpty) reach()
        },
    ) {
        // It comes while the screen is being read: what's under it is pushed down gently, not at once.
        Box(Modifier.animateContentSize(MaterialTheme.motionScheme.defaultSpatialSpec())) {
            DelayHistoryBody(load, onRetry)
        }
    }
}

@Composable
private fun DelayHistoryBody(
    load: HistoryLoad,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier) {
        when (load) {
            HistoryLoad.NotAsked, HistoryLoad.Loading -> {
                LinearWavyProgressIndicator(Modifier.fillMaxWidth())
            }

            HistoryLoad.Failed -> {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(ObehyTheme.spacing.s),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Caption(stringResource(R.string.history_failed), Modifier.weight(1f, fill = false))
                    TextButton(onClick = onRetry, shapes = ButtonDefaults.shapes()) {
                        Text(stringResource(R.string.history_retry))
                    }
                }
            }

            is HistoryLoad.Loaded -> {
                val history = load.history?.takeUnless { it.isEmpty }
                if (history == null) Caption(stringResource(R.string.history_none)) else History(history)
            }
        }
    }
}

@Composable
private fun History(
    history: TripHistory,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(ObehyTheme.spacing.m)) {
        Summary(history)
        // The day looked at closer: the latest, until another is picked.
        var picked by rememberSaveable(history.until) { mutableStateOf<String?>(null) }
        val run = history.runs.firstOrNull { it.date.toString() == picked } ?: history.runs.first()
        val onPick = { day: PastRun -> picked = day.date.toString() }
        DayCalendar(history, run, onPick)
        DayDetail(run)
        if (history.stops.size > 2) {
            Folded(stringResource(R.string.history_by_stop)) { StopTable(history.stops) }
        }
    }
}

/** The stretch and how many runs are told of, then the few numbers that answer "is it usually late?". */
@Composable
private fun Summary(
    history: TripHistory,
    modifier: Modifier = Modifier,
) {
    val spacing = ObehyTheme.spacing
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(spacing.s)) {
        val from = history.fromName
        val to = history.toName
        if (from != null && to != null && history.stops.size > 1) {
            Text(
                stringResource(R.string.history_stretch, from, to),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val told = history.runs.count { !it.cancelled }
        Caption(pluralStringResource(R.plurals.history_runs, told, told))
        Row(
            Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.large)
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .padding(horizontal = spacing.m, vertical = spacing.m),
            horizontalArrangement = Arrangement.spacedBy(spacing.s),
        ) {
            val neutral = MaterialTheme.colorScheme.onSurface
            history.leaving?.onTimeShare?.let {
                Figure(share(it), stringResource(R.string.history_left_on_time), neutral, Modifier.weight(1f))
            }
            history.arriving?.let { arriving ->
                arriving.onTimeShare?.let {
                    Figure(share(it), stringResource(R.string.history_arrived_on_time), neutral, Modifier.weight(1f))
                }
                if (arriving.typical.minutes != null) {
                    Figure(
                        arriving.typical.caption(),
                        stringResource(R.string.history_usual_arrival),
                        arriving.typical
                            .tone()
                            .colors.text,
                        Modifier.weight(1f),
                    )
                }
            }
            if (history.cancelled > 0) {
                Figure(
                    stringResource(R.string.history_times, history.cancelled),
                    stringResource(R.string.history_cancelled),
                    PunctualityTone.Cancelled.colors.text,
                    Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun share(share: Double): String = stringResource(R.string.history_share, (share * PERCENT).roundToInt())

/** One number of the summary, with what it counts under it. */
@Composable
private fun Figure(
    value: String,
    label: String,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Column(modifier.clearAndSetSemantics { contentDescription = "$label: $value" }) {
        Text(
            value,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = color,
            maxLines = 1,
        )
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// Words and colours for a past delay.

private fun PastDelay.tone(cancelled: Boolean = false): PunctualityTone =
    when {
        cancelled -> {
            PunctualityTone.Cancelled
        }

        minutes == null -> {
            PunctualityTone.Unknown
        }

        else -> {
            when (punctuality) {
                Punctuality.Early -> PunctualityTone.Early
                Punctuality.OnTime -> PunctualityTone.OnTime
                Punctuality.Late -> PunctualityTone.Late
                Punctuality.VeryLate -> PunctualityTone.VeryLate
                null -> PunctualityTone.Unknown
            }
        }
    }

/** "On time", "+3 min", "−2 min"; "~" before one that was only inferred, a dash for one nobody saw. */
@Composable
private fun PastDelay.caption(cancelled: Boolean = false): String {
    val minutes = minutes
    return when {
        cancelled -> stringResource(R.string.history_cancelled)
        minutes == null -> stringResource(R.string.history_unknown)
        estimated -> stringResource(R.string.history_estimated, delayCaption(minutes.toLong()))
        else -> delayCaption(minutes.toLong())
    }
}

/** The bare number, for where there's no room for more and a heading says they're minutes. */
@Composable
private fun PastDelay.number(): String {
    val minutes = minutes
    return when {
        minutes == null -> stringResource(R.string.history_unknown)
        minutes > 0 -> stringResource(R.string.delay_marker, minutes)
        minutes < 0 -> stringResource(R.string.history_early_marker, -minutes)
        else -> minutes.toString()
    }
}

/** A past delay on its tone's tint. */
@Composable
private fun PastDelayChip(
    delay: PastDelay,
    modifier: Modifier = Modifier,
    cancelled: Boolean = false,
) {
    val tone = delay.tone(cancelled).colors
    Text(
        delay.caption(cancelled),
        modifier
            .clip(MaterialTheme.shapes.small)
            .background(tone.fill)
            .padding(horizontal = ObehyTheme.spacing.s, vertical = ObehyTheme.spacing.xs / 2),
        style = MaterialTheme.typography.labelLarge,
        color = tone.text,
        maxLines = 1,
    )
}

/**
 * A date in the user's own order, by a skeleton (`EEEdM`: "Sat, 12/5", "so 5. 12."). The system's
 * pattern for it is in ICU's letters, a few of which java.time doesn't read: then its own medium date.
 */
@Composable
private fun rememberDateFormat(skeleton: String): DateTimeFormatter {
    val locale = LocalConfiguration.current.locales[0]
    return remember(locale, skeleton) {
        try {
            DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale)
        } catch (_: IllegalArgumentException) {
            DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)
        }
    }
}

/** The closer look at one day: leaving, arriving, the latest it was on the way, and what worked it. */
@Composable
private fun DayDetail(
    run: PastRun,
    modifier: Modifier = Modifier,
) {
    val spacing = ObehyTheme.spacing
    val date = rememberDateFormat("EEEEdMMMM")
    Column(
        modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(spacing.m),
        verticalArrangement = Arrangement.spacedBy(spacing.s),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(spacing.s),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                date.format(run.date).replaceFirstChar { it.titlecase() },
                Modifier.weight(1f),
                style = MaterialTheme.typography.titleSmall,
            )
            run.vehicles.forEach { VehicleId(it) }
        }
        if (run.cancelled) {
            PastDelayChip(run.end, cancelled = true)
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(spacing.s)) {
                Labelled(stringResource(R.string.history_departure), run.start, Modifier.weight(1f))
                Labelled(stringResource(R.string.history_arrival), run.end, Modifier.weight(1f))
                Labelled(stringResource(R.string.history_worst), run.worst, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun Labelled(
    label: String,
    delay: PastDelay,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(ObehyTheme.spacing.xs)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        PastDelayChip(delay)
    }
}

/** A part folded away under a button with its [title]. */
@Composable
private fun Folded(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    val motion = MaterialTheme.motionScheme
    val chevron by animateFloatAsState(if (open) FLIPPED else 0f, motion.defaultSpatialSpec())
    Column(modifier.fillMaxWidth()) {
        TextButton(onClick = { open = !open }, shapes = ButtonDefaults.shapes()) {
            Text(title)
            Icon(
                Icons.Rounded.ExpandMore,
                contentDescription = null,
                modifier = Modifier.size(ObehyTheme.sizes.iconSmall).rotate(chevron),
            )
        }
        AnimatedVisibility(
            open,
            enter = expandVertically(motion.defaultSpatialSpec()) + fadeIn(motion.defaultEffectsSpec()),
            exit = shrinkVertically(motion.defaultSpatialSpec()) + fadeOut(motion.defaultEffectsSpec()),
        ) {
            content()
        }
    }
}

/** The days as a calendar, a week to a row from Monday to Sunday. */
@Composable
private fun DayCalendar(
    history: TripHistory,
    picked: PastRun,
    onPick: (PastRun) -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = ObehyTheme.spacing
    val locale = LocalConfiguration.current.locales[0]
    val spoken = rememberDateFormat("EEEEdMMMM")
    val weeks = remember(history) { history.weeks() }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
        Caption(stringResource(R.string.history_arrival_delays))
        Row(horizontalArrangement = Arrangement.spacedBy(spacing.xs)) {
            DayOfWeek.entries.forEach { day ->
                Text(
                    day.getDisplayName(DayNames.SHORT_STANDALONE, locale),
                    Modifier.weight(1f).clearAndSetSemantics {},
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
        weeks.forEach { week ->
            Row(horizontalArrangement = Arrangement.spacedBy(spacing.xs)) {
                week.forEach { day ->
                    if (day == null) {
                        Spacer(Modifier.weight(1f))
                    } else {
                        val run = day.run
                        DayCell(day.date, run, run != null && run == picked, onPick, spoken, Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

/** A day: its date small, and under it how late the trip arrived, on that delay's tint. An empty one had no run to tell of. */
@Composable
private fun DayCell(
    date: LocalDate,
    run: PastRun?,
    picked: Boolean,
    onPick: (PastRun) -> Unit,
    spoken: DateTimeFormatter,
    modifier: Modifier = Modifier,
) {
    val shape = MaterialTheme.shapes.small
    val tone = run?.end?.tone(run.cancelled)?.colors
    val words =
        run?.let {
            stringResource(
                R.string.history_day_spoken,
                spoken.format(date),
                it.end.caption(it.cancelled),
            )
        }
    Column(
        modifier
            .height(ObehyTheme.sizes.historyDay)
            .clip(shape)
            .then(if (tone != null) Modifier.background(tone.fill) else Modifier)
            .then(
                if (picked) {
                    Modifier.border(ObehyTheme.sizes.historyRing, MaterialTheme.colorScheme.primary, shape)
                } else {
                    Modifier
                },
            ).then(if (run != null) Modifier.clickable { onPick(run) } else Modifier)
            .clearAndSetSemantics {
                if (words != null) {
                    contentDescription = words
                    selected = picked
                }
            },
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            date.dayOfMonth.toString(),
            style = MaterialTheme.typography.labelSmall,
            color = tone?.text ?: MaterialTheme.colorScheme.outline,
        )
        when {
            run == null -> {
                Unit
            }

            run.cancelled -> {
                Icon(
                    Icons.Rounded.Close,
                    contentDescription = null,
                    Modifier.size(ObehyTheme.sizes.iconSmall),
                    tint = tone?.text ?: MaterialTheme.colorScheme.error,
                )
            }

            else -> {
                Text(
                    run.end.number(),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = tone?.text ?: MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                )
            }
        }
    }
}

/** How late the trip usually is at each stop of the stretch, and how often on time there. */
@Composable
private fun StopTable(
    stops: List<PastStop>,
    modifier: Modifier = Modifier,
) {
    val spacing = ObehyTheme.spacing
    val column = ObehyTheme.sizes.historyDelayColumn
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
        Row(horizontalArrangement = Arrangement.spacedBy(spacing.s)) {
            Spacer(Modifier.weight(1f))
            HeadCell(stringResource(R.string.history_on_time), Modifier.width(column))
            HeadCell(stringResource(R.string.history_usually), Modifier.width(column))
        }
        stops.forEach { stop ->
            Row(
                horizontalArrangement = Arrangement.spacedBy(spacing.s),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StopName(stop.name, Modifier.weight(1f))
                Text(
                    stop.onTimeShare?.let { share(it) } ?: stringResource(R.string.history_unknown),
                    Modifier.width(column),
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.End,
                )
                DelayWords(stop.typical, Modifier.width(column))
            }
        }
    }
}

@Composable
private fun HeadCell(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text,
        modifier,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.End,
        maxLines = 1,
    )
}

@Composable
private fun StopName(
    name: String,
    modifier: Modifier = Modifier,
) {
    Text(name, modifier, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** A delay in words, in its tone's colour, at the end of a row. */
@Composable
private fun DelayWords(
    delay: PastDelay,
    modifier: Modifier = Modifier,
    cancelled: Boolean = false,
) {
    Text(
        delay.caption(cancelled),
        modifier,
        style = MaterialTheme.typography.labelLarge,
        color = delay.tone(cancelled).colors.text,
        textAlign = TextAlign.End,
        maxLines = 1,
    )
}

private const val PERCENT = 100
private const val FLIPPED = 180f
