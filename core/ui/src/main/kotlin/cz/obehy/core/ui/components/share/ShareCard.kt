package cz.obehy.core.ui.components.share

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cz.obehy.core.model.Itinerary
import cz.obehy.core.model.Leg
import cz.obehy.core.model.TimePoint
import cz.obehy.core.ui.ObehyLogo
import cz.obehy.core.ui.ObehyTheme
import cz.obehy.core.ui.R
import cz.obehy.core.ui.components.LineBadge
import cz.obehy.core.ui.components.PlatformLabel
import cz.obehy.core.ui.components.PunctualityTone
import cz.obehy.core.ui.components.clock
import cz.obehy.core.ui.components.rememberTimeColumnWidth
import cz.obehy.core.ui.components.routeLineColor
import cz.obehy.core.ui.components.text

/** What a journey's picture says beyond the journey itself, in the app's language. */
data class ShareCardText(
    val from: String,
    val to: String,
    val date: String,
    val duration: String,
    val changes: String,
    /** What comes before the leg at an index of the journey ("Change 7 min"), or is that leg ("Walk 5 min"). */
    val notes: Map<Int, String>,
)

/**
 * A journey as a picture to send to someone: the logo, where and when, and the rides with their
 * lines in their own colours. Always in the light brand look, whatever the phone's theme; as wide
 * as it's given and as tall as the journey needs.
 */
@Composable
fun ShareCard(
    itinerary: Itinerary,
    text: ShareCardText,
    modifier: Modifier = Modifier,
) {
    ObehyTheme(dark = false) {
        // The phone's theme reaches in through the content colour too: on a dark phone it's light.
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
            Box(modifier.background(MaterialTheme.colorScheme.surface)) {
                Journey(itinerary, text)
            }
        }
    }
}

/**
 * The frame a journey's picture is drawn in, the same on every phone: 1080 px wide, laid out as a
 * 360 dp card at the default text size, whatever the phone's screen and settings.
 */
object ShareCardFrame {
    const val WIDTH_PX = 1080
    val density = Density(density = 3f, fontScale = 1f)
}

private val Edge = 16.dp
private val LogoHeight = 28.dp
private val Gutter = 24.dp
private val RouteWidth = 4.dp
private val StopRadius = 5.dp

@Composable
private fun Journey(
    itinerary: Itinerary,
    text: ShareCardText,
    modifier: Modifier = Modifier,
) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Column(modifier.padding(Edge), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ObehyLogo(height = LogoHeight)
            Spacer(Modifier.weight(1f))
            Column(horizontalAlignment = Alignment.End) {
                Text(text.date, style = MaterialTheme.typography.labelLarge, color = quiet)
                Text(stringResource(R.string.brand_site), style = MaterialTheme.typography.labelSmall, color = quiet)
            }
        }
        Ends(text)
        Summary(text)
        Column(Modifier.fillMaxWidth()) {
            // As expected now, and nothing beside it: every bit of the width goes to the names.
            val times = rememberTimeColumnWidth(itinerary.rides.flatMap { listOf(it.start.alone(), it.end.alone()) })
            itinerary.legs.forEachIndexed { index, leg ->
                text.notes[index]?.let { NoteRow(it, times) }
                if (leg is Leg.Transit) RideOnLine(leg, times)
            }
        }
    }
}

/** Only the time that holds now, without the timetable's. */
private fun TimePoint.alone(): TimePoint = copy(scheduled = expected)

/** Where from and where to, the destination led by an arrow on its own line. */
@Composable
private fun Ends(
    text: ShareCardText,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.onSurface,
) {
    val style = MaterialTheme.typography.titleLargeEmphasized
    Column(modifier) {
        Text(text.from, style = style, color = color, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = null, tint = color)
            Text(text.to, style = style, color = color, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** How long it takes, on Lime, and the changes. */
@Composable
private fun Summary(
    text: ShareCardText,
    modifier: Modifier = Modifier,
) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        DurationPill(text.duration)
        Text(
            text.changes,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun DurationPill(
    duration: String,
    modifier: Modifier = Modifier,
) {
    Text(
        duration,
        modifier
            .clip(MaterialTheme.shapes.small)
            .background(MaterialTheme.colorScheme.primaryContainer)
            .padding(horizontal = 10.dp, vertical = 3.dp),
        style = MaterialTheme.typography.labelLargeEmphasized,
        color = MaterialTheme.colorScheme.onPrimaryContainer,
        maxLines = 1,
    )
}

/** One ride on its route line: the times before it, the stops and the line beside it. */
@Composable
private fun RideOnLine(
    ride: Leg.Transit,
    times: Dp,
    modifier: Modifier = Modifier,
) {
    val color = routeLineColor(ride.color)
    val paper = MaterialTheme.colorScheme.surface
    Row(modifier.height(IntrinsicSize.Min)) {
        Column(
            Modifier.width(times).fillMaxHeight(),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.End,
        ) {
            CardTime(ride.start)
            CardTime(ride.end)
        }
        Box(
            Modifier.width(Gutter).fillMaxHeight().drawBehind {
                val x = size.width / 2
                val top = 10.dp.toPx()
                val bottom = size.height - 10.dp.toPx()
                drawLine(color, Offset(x, top), Offset(x, bottom), RouteWidth.toPx(), StrokeCap.Round)
                for (y in listOf(top, bottom)) {
                    drawCircle(color, StopRadius.toPx() + 1.5.dp.toPx(), Offset(x, y))
                    drawCircle(paper, StopRadius.toPx() - 1.5.dp.toPx(), Offset(x, y))
                }
            },
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                StopName(ride.from.name, Modifier.weight(1f, fill = false))
                ride.from.track?.let { PlatformLabel(it, changed = false) }
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                LineBadge(ride)
                ride.headsign?.let { Headsign(it) }
                val late = maxOf(ride.start.delayMinutes ?: 0, ride.end.delayMinutes ?: 0)
                if (ride.cancelled) {
                    Trouble(stringResource(R.string.delay_cancelled), PunctualityTone.Cancelled)
                } else if (late > 0) {
                    Trouble(stringResource(R.string.delay_late, late), PunctualityTone.of(late))
                }
            }
            StopName(ride.to.name)
        }
    }
}

/** What's wrong with a ride, in words. */
@Composable
private fun Trouble(
    words: String,
    tone: PunctualityTone,
    modifier: Modifier = Modifier,
) {
    Text(words, modifier, style = MaterialTheme.typography.labelLarge, color = tone.text)
}

@Composable
private fun StopName(
    name: String,
    modifier: Modifier = Modifier,
) {
    Text(
        name,
        modifier,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun Headsign(
    headsign: String,
    modifier: Modifier = Modifier,
) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = null, Modifier.size(14.dp), tint = quiet)
        Text(
            headsign,
            style = MaterialTheme.typography.bodyMedium,
            color = quiet,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** A change or a walk between the rides, beside a dotted stretch of the line. */
@Composable
private fun NoteRow(
    note: String,
    times: Dp,
    modifier: Modifier = Modifier,
) {
    val dots = MaterialTheme.colorScheme.outline
    Row(modifier.height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
        Spacer(Modifier.width(times))
        Box(
            Modifier.width(Gutter).fillMaxHeight().drawBehind {
                val x = size.width / 2
                drawLine(
                    dots,
                    Offset(x, 4.dp.toPx()),
                    Offset(x, size.height - 4.dp.toPx()),
                    RouteWidth.toPx(),
                    StrokeCap.Round,
                    PathEffect.dashPathEffect(floatArrayOf(0f, 8.dp.toPx())),
                )
            },
        )
        Text(
            note,
            Modifier.padding(vertical = 6.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** A time as it's expected now. */
@Composable
private fun CardTime(
    time: TimePoint,
    modifier: Modifier = Modifier,
) {
    Text(
        time.expected.clock(),
        modifier,
        style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
        color =
            if (time.realtime) PunctualityTone.of(time.delayMinutes).text else MaterialTheme.colorScheme.onSurface,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        softWrap = false,
    )
}
