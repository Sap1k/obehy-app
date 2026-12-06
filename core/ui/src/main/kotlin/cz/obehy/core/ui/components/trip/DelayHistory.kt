package cz.obehy.core.ui.components.trip

import android.text.format.DateFormat
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import cz.obehy.core.model.HistoryLoad
import cz.obehy.core.model.PastDelay
import cz.obehy.core.model.PastRun
import cz.obehy.core.model.PastStop
import cz.obehy.core.model.Punctuality
import cz.obehy.core.model.TripHistory
import cz.obehy.core.ui.ObehyTheme
import cz.obehy.core.ui.R
import cz.obehy.core.ui.components.PunctualityTone
import cz.obehy.core.ui.components.ToneColors
import cz.obehy.core.ui.components.VehicleId
import cz.obehy.core.ui.components.colors
import cz.obehy.core.ui.components.delayCaption
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.roundToInt
import java.time.format.TextStyle as DayNames

/**
 * How the trip ran on the days before, over the stretch the journey rides: how often it left and
 * arrived on time, each day's delay, and how late it usually is stop by stop. Asked for
 * ([onReach]) only once it comes on screen; a trip with no history says so in a line.
 *
 * Still drawn three ways ([variant], `Experiment.DelayHistory`): A a calendar of the days, B a
 * chart of them with the stops as a profile, C the stops as bars with the days in a table.
 */
@Composable
fun DelayHistorySection(
    load: HistoryLoad,
    variant: String,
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
            DelayHistoryBody(load, variant, onRetry)
        }
    }
}

@Composable
private fun DelayHistoryBody(
    load: HistoryLoad,
    variant: String,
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
                if (history == null) Caption(stringResource(R.string.history_none)) else History(history, variant)
            }
        }
    }
}

@Composable
private fun History(
    history: TripHistory,
    variant: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(ObehyTheme.spacing.m)) {
        Summary(history)
        // The day looked at closer: the latest, until another is picked.
        var picked by rememberSaveable(history.until) { mutableStateOf<String?>(null) }
        val run = history.runs.firstOrNull { it.date.toString() == picked } ?: history.runs.first()
        val onPick = { day: PastRun -> picked = day.date.toString() }
        when (variant) {
            "B" -> {
                DayChart(history, run, onPick)
                DayDetail(run)
                if (history.stops.size > 2) StopProfile(history.stops)
            }

            "C" -> {
                if (history.stops.size > 2) StopBars(history.stops)
                Folded(stringResource(R.string.history_day_by_day)) { DayTable(history.runs) }
            }

            else -> {
                DayCalendar(history, run, onPick)
                DayDetail(run)
                if (history.stops.size > 2) {
                    Folded(stringResource(R.string.history_by_stop)) { StopTable(history.stops) }
                }
            }
        }
    }
}

// What every variant opens with.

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

/** The dates a history covers, oldest first, a run to each that had one. */
private fun TripHistory.calendar(): List<Pair<LocalDate, PastRun?>> {
    val byDate = runs.associateBy { it.date }
    val first = minOf(since, runs.lastOrNull()?.date ?: since)
    val days =
        ChronoUnit.DAYS
            .between(first, until)
            .toInt()
            .coerceIn(0, MAX_DAYS)
    return (0..days).map { first.plusDays(it.toLong()) }.map { it to byDate[it] }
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

// A: the days as a calendar, a week to a row, so the same weekday stands in one column.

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
    val weeks = history.calendar().chunked(DAYS_PER_WEEK)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
        Caption(stringResource(R.string.history_arrival_delays))
        Row(horizontalArrangement = Arrangement.spacedBy(spacing.xs)) {
            weeks.first().forEach { (date, _) ->
                Text(
                    date.dayOfWeek.getDisplayName(DayNames.SHORT_STANDALONE, locale),
                    Modifier.weight(1f).clearAndSetSemantics {},
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            repeat(DAYS_PER_WEEK - weeks.first().size) { Spacer(Modifier.weight(1f)) }
        }
        weeks.forEach { week ->
            Row(horizontalArrangement = Arrangement.spacedBy(spacing.xs)) {
                week.forEach { (date, run) ->
                    DayCell(date, run, picked = run != null && run == picked, onPick, spoken, Modifier.weight(1f))
                }
                repeat(DAYS_PER_WEEK - week.size) { Spacer(Modifier.weight(1f)) }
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

// B: the days as bars, each with its number; the stops as a line along the way.

/** What a chart is drawn in: taken from the theme, as a canvas can't ask for it. */
private class ChartInk(
    val tones: Map<PunctualityTone, ToneColors>,
    val quiet: Color,
    val line: Color,
    val picked: Color,
    val label: TextStyle,
    val strong: TextStyle,
)

@Composable
private fun chartInk(): ChartInk =
    ChartInk(
        tones = PunctualityTone.entries.associateWith { it.colors },
        quiet = MaterialTheme.colorScheme.outlineVariant,
        line = MaterialTheme.colorScheme.onSurfaceVariant,
        picked = MaterialTheme.colorScheme.primary,
        label = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant),
        strong = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
    )

private fun DrawScope.label(
    measurer: TextMeasurer,
    text: String,
    style: TextStyle,
    centre: Float,
    top: Float,
) {
    val laid = measurer.measure(text, style, maxLines = 1)
    val left = (centre - laid.size.width / 2f).coerceIn(0f, (size.width - laid.size.width).coerceAtLeast(0f))
    drawText(laid, topLeft = Offset(left, top))
}

@Composable
private fun DayChart(
    history: TripHistory,
    picked: PastRun,
    onPick: (PastRun) -> Unit,
    modifier: Modifier = Modifier,
) {
    val days = remember(history) { history.calendar() }
    val ink = chartInk()
    val measurer = rememberTextMeasurer()
    val sizes = ObehyTheme.sizes
    val numbers = days.map { (_, run) -> run?.takeUnless { it.cancelled }?.end?.number() }
    val spoken = rememberDateFormat("dMMMM")
    val words =
        days
            .mapNotNull { (date, run) -> run?.let { spoken.format(date) + " " + it.end.caption(it.cancelled) } }
            .joinToString(", ")
    val pick by rememberUpdatedState(onPick)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(ObehyTheme.spacing.xs)) {
        Caption(stringResource(R.string.history_arrival_delays))
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(sizes.historyChart)
                .semantics { contentDescription = words }
                .pointerInput(days) {
                    detectTapGestures { at ->
                        val slot = (at.x / (size.width.toFloat() / days.size)).toInt().coerceIn(days.indices)
                        // The day touched, or the nearest one that ran.
                        days
                            .indices
                            .filter { days[it].second != null }
                            .minByOrNull { abs(it - slot) }
                            ?.let { pick(days[it].second!!) }
                    }
                },
        ) {
            val slot = size.width / days.size
            val labelHeight =
                measurer
                    .measure("0", ink.label)
                    .size.height
                    .toFloat()
            val numberHeight =
                measurer
                    .measure("0", ink.strong)
                    .size.height
                    .toFloat()
            val base = size.height - labelHeight - sizes.historyBarLeast.toPx()
            val room = base - numberHeight - sizes.historyBarLeast.toPx()
            val most = days.maxOf { (_, run) -> run?.end?.minutes ?: 0 }.coerceAtLeast(LEAST_SCALE_MIN)
            val barWidth = minOf(slot * BAR_SHARE, sizes.historyBarWidth.toPx())
            val least = sizes.historyBarLeast.toPx()
            drawLine(ink.quiet, Offset(0f, base), Offset(size.width, base), strokeWidth = density)
            days.forEachIndexed { index, (date, run) ->
                val centre = slot * (index + HALF)
                val isPicked = run != null && run == picked
                label(
                    measurer,
                    date.dayOfMonth.toString(),
                    if (isPicked) ink.strong.copy(color = ink.picked) else ink.label,
                    centre,
                    size.height - labelHeight,
                )
                if (run == null) return@forEachIndexed
                val tone = ink.tones.getValue(run.end.tone(run.cancelled))
                if (run.cancelled) {
                    cross(Offset(centre, base - barWidth / 2 - least), barWidth / 2, tone.text)
                    return@forEachIndexed
                }
                val minutes = (run.end.minutes ?: 0).coerceAtLeast(0)
                val height = least + (room - least) * minutes / most
                if (isPicked) {
                    drawRoundRect(
                        ink.picked,
                        Offset(centre - barWidth / 2 - least, base - height - least),
                        Size(barWidth + 2 * least, height + least),
                        CornerRadius(least * 2),
                        style = Stroke(density * 2),
                    )
                }
                drawRoundRect(
                    tone.text,
                    Offset(centre - barWidth / 2, base - height),
                    Size(barWidth, height),
                    CornerRadius(least),
                )
                numbers[index]?.let {
                    label(
                        measurer,
                        it,
                        ink.strong.copy(color = tone.text),
                        centre,
                        base - height - numberHeight - least,
                    )
                }
            }
        }
    }
}

/** A cross for a day that didn't run. */
private fun DrawScope.cross(
    centre: Offset,
    arm: Float,
    color: Color,
) {
    val width = arm / 2
    drawLine(color, centre + Offset(-arm, -arm), centre + Offset(arm, arm), width, StrokeCap.Round)
    drawLine(color, centre + Offset(-arm, arm), centre + Offset(arm, -arm), width, StrokeCap.Round)
}

/** The usual delay stop by stop as a line, over a band up to what nine runs in ten kept within. */
@Composable
private fun StopProfile(
    stops: List<PastStop>,
    modifier: Modifier = Modifier,
) {
    val ink = chartInk()
    val measurer = rememberTextMeasurer()
    val sizes = ObehyTheme.sizes
    val spacing = ObehyTheme.spacing
    val worst = stops.maxBy { it.typical.minutes ?: Int.MIN_VALUE }
    val numbers = stops.map { it.typical.number() }
    val words =
        stops
            .map {
                stringResource(
                    R.string.history_stop_spoken,
                    it.name,
                    it.typical.caption(),
                )
            }.joinToString(". ")
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
        Text(stringResource(R.string.history_by_stop), style = MaterialTheme.typography.titleSmall)
        Caption(stringResource(R.string.history_profile_legend))
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(sizes.historyProfile)
                .semantics { contentDescription = words },
        ) {
            val numberHeight =
                measurer
                    .measure("0", ink.strong)
                    .size.height
                    .toFloat()
            val dot = sizes.historyBarLeast.toPx()
            val top = numberHeight + dot * 2
            val bottom = size.height - dot * 2
            val typical = stops.map { it.typical.minutes ?: 0 }
            val within = stops.mapIndexed { n, it -> maxOf(it.mostlyWithinMinutes ?: typical[n], typical[n]) }
            val low = minOf(typical.min(), 0)
            val high = maxOf(within.max(), low + LEAST_SCALE_MIN)

            fun x(index: Int) = dot * 2 + (size.width - dot * 4) * index / (stops.size - 1)

            fun y(minutes: Int) = bottom - (bottom - top) * (minutes - low) / (high - low)

            // On time's line, to read the rest against.
            drawLine(ink.quiet, Offset(0f, y(0)), Offset(size.width, y(0)), strokeWidth = density)
            val band = Path()
            stops.indices.forEach {
                if (it ==
                    0
                ) {
                    band.moveTo(x(it), y(within[it]))
                } else {
                    band.lineTo(x(it), y(within[it]))
                }
            }
            stops.indices.reversed().forEach { band.lineTo(x(it), y(typical[it])) }
            band.close()
            drawPath(band, ink.line.copy(alpha = BAND_ALPHA))
            val line = Path()
            stops.indices.forEach {
                if (it ==
                    0
                ) {
                    line.moveTo(x(it), y(typical[it]))
                } else {
                    line.lineTo(x(it), y(typical[it]))
                }
            }
            drawPath(line, ink.line, style = Stroke(dot * LINE_SHARE, cap = StrokeCap.Round, join = StrokeJoin.Round))
            stops.forEachIndexed { index, stop ->
                val tone = ink.tones.getValue(stop.typical.tone())
                drawCircle(tone.text, dot, Offset(x(index), y(typical[index])))
                // Numbered at the two ends and where it's latest; the dots between say the rest by height.
                if (index == 0 || index == stops.lastIndex || stop === worst) {
                    label(
                        measurer,
                        numbers[index],
                        ink.strong.copy(color = tone.text),
                        x(index),
                        y(typical[index]) - numberHeight - dot,
                    )
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(spacing.s)) {
            Caption(stops.first().name, Modifier.weight(1f))
            Text(
                stops.last().name,
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.End,
            )
        }
        if (worst.typical.punctuality?.late == true) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(spacing.s),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.history_latest_at, worst.name),
                    Modifier.weight(1f, fill = false),
                    style = MaterialTheme.typography.bodyMedium,
                )
                PastDelayChip(worst.typical)
            }
        }
    }
}

// C: the stops as bars, the days in a table.

/** Each stop's usual delay as a bar with its number, a lighter stretch on to what nine runs in ten kept within. */
@Composable
private fun StopBars(
    stops: List<PastStop>,
    modifier: Modifier = Modifier,
) {
    val spacing = ObehyTheme.spacing
    val sizes = ObehyTheme.sizes
    val most =
        stops
            .maxOf { maxOf(it.mostlyWithinMinutes ?: 0, it.typical.minutes ?: 0) }
            .coerceAtLeast(LEAST_SCALE_MIN)
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
        Text(stringResource(R.string.history_by_stop), style = MaterialTheme.typography.titleSmall)
        stops.forEach { stop ->
            val tone = stop.typical.tone().colors
            val words = stringResource(R.string.history_stop_spoken, stop.name, stop.typical.caption())
            Row(
                Modifier.clearAndSetSemantics { contentDescription = words },
                horizontalArrangement = Arrangement.spacedBy(spacing.s),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StopName(stop.name, Modifier.weight(1f))
                Canvas(Modifier.size(sizes.historyStopBar, sizes.historyStopBarHeight)) {
                    val round = CornerRadius(size.height / 2)
                    val typical = (stop.typical.minutes ?: 0).coerceAtLeast(0)
                    val within = maxOf(stop.mostlyWithinMinutes ?: typical, typical)
                    drawRoundRect(track, size = size, cornerRadius = round)
                    // Never less than a dot: on time still shows as something measured.
                    val solid = maxOf(size.width * typical / most, size.height)
                    val light = maxOf(size.width * within / most, solid)
                    drawRoundRect(
                        tone.text.copy(alpha = BAR_TAIL_ALPHA),
                        size = Size(light, size.height),
                        cornerRadius = round,
                    )
                    drawRoundRect(tone.text, size = Size(solid, size.height), cornerRadius = round)
                }
                DelayWords(stop.typical, Modifier.width(sizes.historyDelayColumn))
            }
        }
        Caption(stringResource(R.string.history_bar_legend))
    }
}

/** The days latest first, a row each: leaving, arriving, and what worked it. */
@Composable
private fun DayTable(
    runs: List<PastRun>,
    modifier: Modifier = Modifier,
) {
    val spacing = ObehyTheme.spacing
    val column = ObehyTheme.sizes.historyDelayColumn
    val date = rememberDateFormat("EEEdM")
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
        Row(horizontalArrangement = Arrangement.spacedBy(spacing.s)) {
            Spacer(Modifier.weight(1f))
            HeadCell(stringResource(R.string.history_departure), Modifier.width(column))
            HeadCell(stringResource(R.string.history_arrival), Modifier.width(column))
        }
        runs.forEach { run ->
            Row(
                horizontalArrangement = Arrangement.spacedBy(spacing.s),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(spacing.s),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(date.format(run.date), style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                    run.vehicles.firstOrNull()?.let { VehicleId(it) }
                }
                if (run.cancelled) {
                    DelayWords(run.end, Modifier.width(column * 2 + spacing.s), cancelled = true)
                } else {
                    DelayWords(run.start, Modifier.width(column))
                    DelayWords(run.end, Modifier.width(column))
                }
            }
        }
    }
}

private const val PERCENT = 100
private const val DAYS_PER_WEEK = 7

/** No history covers more days than the API keeps: a guard, should it ever answer with years. */
private const val MAX_DAYS = 41

/** A chart's scale never tops out below this many minutes, so a minute late doesn't tower. */
private const val LEAST_SCALE_MIN = 5

/** How much of its slot a day's bar takes. */
private const val BAR_SHARE = 0.6f
private const val HALF = 0.5f
private const val BAND_ALPHA = 0.16f
private const val BAR_TAIL_ALPHA = 0.35f
private const val LINE_SHARE = 0.6f
private const val FLIPPED = 180f
