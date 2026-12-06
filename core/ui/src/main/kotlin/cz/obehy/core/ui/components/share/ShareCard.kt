package cz.obehy.core.ui.components.share

import androidx.compose.foundation.Image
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
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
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
import cz.obehy.core.ui.components.rememberLineBadgeWidth
import cz.obehy.core.ui.components.rememberTimeColumnWidth
import cz.obehy.core.ui.components.routeLineColor
import cz.obehy.core.ui.components.text
import java.time.temporal.ChronoUnit

/** How a journey's picture is laid out. */
enum class ShareCardStyle {
    /** The rides down a route line, like the journey's own screen. */
    Timeline,

    /** A ticket: the two times large, the rides under the perforation. */
    Ticket,

    /** The journey's map on top, the rides under it. */
    Map,
}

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

/** A map for the [ShareCardStyle.Map] picture, and whose data it shows. */
class ShareCardMap(
    val image: ImageBitmap,
    val credits: String,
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
    style: ShareCardStyle,
    modifier: Modifier = Modifier,
    map: ShareCardMap? = null,
) {
    ObehyTheme(dark = false) {
        // The phone's theme reaches in through the content colour too: on a dark phone it's light.
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
            Box(modifier.background(MaterialTheme.colorScheme.surface)) {
                when (style) {
                    ShareCardStyle.Timeline -> TimelineCard(itinerary, text)
                    ShareCardStyle.Ticket -> TicketCard(itinerary, text)
                    ShareCardStyle.Map -> MapCard(itinerary, text, map)
                }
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

    /** The room the [ShareCardStyle.Map] picture has for its map. */
    val map = DpSize(360.dp, MapHeight)
}

private val Edge = 20.dp
private val CardShape = RoundedCornerShape(20.dp)
private val LogoHeight = 30.dp
private val Gutter = 24.dp
private val RouteWidth = 4.dp
private val StopRadius = 5.dp
private val NotchRadius = 10.dp
private val MapHeight = 190.dp

@Composable
private fun TimelineCard(
    itinerary: Itinerary,
    text: ShareCardText,
    modifier: Modifier = Modifier,
) {
    Column(modifier.padding(Edge), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ObehyLogo(height = LogoHeight)
            Spacer(Modifier.weight(1f))
            Text(
                text.date,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Ends(text)
        Summary(text)
        Column(
            Modifier
                .fillMaxWidth()
                .clip(CardShape)
                .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                .padding(16.dp),
        ) {
            val times = rememberTimeColumnWidth(itinerary.rides.flatMap { listOf(it.start, it.end) })
            itinerary.legs.forEachIndexed { index, leg ->
                text.notes[index]?.let { NoteRow(it, times) }
                if (leg is Leg.Transit) RideOnLine(leg, times)
            }
        }
        Site()
    }
}

/** Where from and where to, the destination led by an arrow on its own line. */
@Composable
private fun Ends(
    text: ShareCardText,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.onSurface,
) {
    val style = MaterialTheme.typography.headlineSmallEmphasized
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
    times: String? = null,
) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (times != null) Text(times, style = MaterialTheme.typography.titleMediumEmphasized.tabular)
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

@Composable
private fun Site(modifier: Modifier = Modifier) {
    Text(
        stringResource(R.string.brand_site),
        modifier.fillMaxWidth(),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.End,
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
    val paper = MaterialTheme.colorScheme.surfaceContainerLowest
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
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                StopName(ride.from.name, Modifier.weight(1f, fill = false))
                ride.from.track?.let { PlatformLabel(it, changed = false) }
            }
            // A long headsign goes under the line rather than being cut short beside it. Told by its
            // length: the row's height is asked for before it's laid out, so nothing here can wrap.
            val headsign = ride.headsign
            if (headsign != null && ride.name.length + headsign.length > BESIDE_BADGE) {
                LineBadge(ride)
                Headsign(headsign)
            } else {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LineBadge(ride)
                    headsign?.let { Headsign(it, Modifier.weight(1f)) }
                }
            }
            StopName(ride.to.name)
        }
    }
}

/** As many letters of a line's name and its headsign as fit side by side on the card. */
private const val BESIDE_BADGE = 24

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
            Modifier.padding(vertical = 10.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** A time as it's expected now; moved off the timetable, the timetable's small and struck through before it. */
@Composable
private fun CardTime(
    time: TimePoint,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.titleMedium,
    plannedStyle: TextStyle = MaterialTheme.typography.labelMedium,
    color: Color = MaterialTheme.colorScheme.onSurface,
) {
    val moved =
        time.realtime &&
            time.expected.truncatedTo(ChronoUnit.MINUTES) != time.scheduled.truncatedTo(ChronoUnit.MINUTES)
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (moved) {
            Text(
                time.scheduled.clock(),
                Modifier.alignByBaseline(),
                style = plannedStyle.tabular,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textDecoration = TextDecoration.LineThrough,
                maxLines = 1,
                softWrap = false,
            )
        }
        Text(
            time.expected.clock(),
            Modifier.alignByBaseline(),
            style = style.tabular,
            color = if (time.realtime) PunctualityTone.of(time.delayMinutes).text else color,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
        )
    }
}

private val TextStyle.tabular: TextStyle get() = copy(fontFeatureSettings = "tnum")

@Composable
private fun TicketCard(
    itinerary: Itinerary,
    text: ShareCardText,
    modifier: Modifier = Modifier,
) {
    val paper = MaterialTheme.colorScheme.surface
    val petrol = MaterialTheme.colorScheme.primary
    val white = MaterialTheme.colorScheme.surfaceContainerLowest
    // Two twelve-hour times leave no room between them: the duration moves down to the changes.
    val long =
        itinerary.start.expected
            .clock()
            .length > SHORT_CLOCK
    Column(modifier.padding(Edge)) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                .background(petrol)
                .padding(start = Edge, end = Edge, top = Edge, bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ObehyLogo(height = LogoHeight, color = MaterialTheme.colorScheme.primaryContainer)
                Spacer(Modifier.weight(1f))
                Text(
                    text.date,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                BigTime(itinerary.start)
                Box(Modifier.weight(1f).padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
                    val line = MaterialTheme.colorScheme.primaryContainer
                    Box(
                        Modifier.fillMaxWidth().height(RouteWidth).drawBehind {
                            val y = size.height / 2
                            drawLine(line, Offset(0f, y), Offset(size.width, y), 2.dp.toPx(), StrokeCap.Round)
                        },
                    )
                    if (!long) DurationPill(text.duration)
                }
                BigTime(itinerary.end)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val name = MaterialTheme.typography.titleMedium
                val ink = MaterialTheme.colorScheme.onPrimary
                Text(
                    text.from,
                    Modifier.weight(1f),
                    style = name,
                    color = ink,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text.to,
                    Modifier.weight(1f),
                    style = name,
                    color = ink,
                    textAlign = TextAlign.End,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        // The perforation: a notch bitten out of each side, a dashed line between them.
        val dashes = MaterialTheme.colorScheme.outlineVariant
        Box(
            Modifier.fillMaxWidth().height(NotchRadius * 2).background(white).drawBehind {
                val y = size.height / 2
                drawRect(petrol, size = size.copy(height = y))
                drawCircle(paper, NotchRadius.toPx(), Offset(0f, y))
                drawCircle(paper, NotchRadius.toPx(), Offset(size.width, y))
                drawLine(
                    dashes,
                    Offset(NotchRadius.toPx() * 2, y),
                    Offset(size.width - NotchRadius.toPx() * 2, y),
                    2.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 6.dp.toPx())),
                )
            },
        )
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(bottomStart = 20.dp, bottomEnd = 20.dp))
                .background(white)
                .padding(start = Edge, end = Edge, top = 6.dp, bottom = Edge),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RideRows(itinerary, text)
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (long) DurationPill(text.duration)
                Text(
                    text.changes,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Site(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun BigTime(
    time: TimePoint,
    modifier: Modifier = Modifier,
) {
    // A twelve-hour clock is too long for two big times side by side.
    val long = time.expected.clock().length > SHORT_CLOCK
    // On Petrol a delay's colour wouldn't read: the struck timetable time says it.
    CardTime(
        time.copy(realtime = false),
        modifier,
        style = MaterialTheme.typography.run { if (long) headlineSmallEmphasized else displaySmallEmphasized },
        color = MaterialTheme.colorScheme.onPrimary,
    )
}

/** As long as a clock without AM or PM gets: "23:59". */
private const val SHORT_CLOCK = 5

/** The rides as rows: each line's badge, then where and when, with what comes between them. */
@Composable
private fun RideRows(
    itinerary: Itinerary,
    text: ShareCardText,
    modifier: Modifier = Modifier,
) {
    val badges = rememberLineBadgeWidth(itinerary.rides.map { it.name }, most = MaxBadge)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        itinerary.legs.forEachIndexed { index, leg ->
            text.notes[index]?.let {
                Text(
                    it,
                    Modifier.padding(start = badges + 12.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (leg is Leg.Transit) RideRow(leg, badges)
        }
    }
}

private val MaxBadge = 132.dp

@Composable
private fun RideRow(
    ride: Leg.Transit,
    badges: Dp,
    modifier: Modifier = Modifier,
) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.width(badges)) { LineBadge(ride) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            for ((time, stop, track) in listOf(
                Triple(ride.start, ride.from.name, ride.from.track),
                Triple(ride.end, ride.to.name, null),
            )) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CardTime(time, style = MaterialTheme.typography.titleSmall)
                    StopNameSmall(stop, Modifier.weight(1f, fill = false))
                    track?.let { PlatformLabel(it, changed = false) }
                }
            }
        }
    }
}

@Composable
private fun StopNameSmall(
    name: String,
    modifier: Modifier = Modifier,
) {
    // Beside a wide badge and a twelve-hour clock, a station's full name takes three lines.
    Text(name, modifier, style = MaterialTheme.typography.titleSmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun MapCard(
    itinerary: Itinerary,
    text: ShareCardText,
    map: ShareCardMap?,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        if (map != null) {
            Box(Modifier.fillMaxWidth().height(MapHeight)) {
                Image(
                    map.image,
                    contentDescription = null,
                    Modifier.fillMaxWidth().height(MapHeight),
                    contentScale = ContentScale.Crop,
                )
                Text(
                    map.credits,
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp)
                        .clip(MaterialTheme.shapes.extraSmall)
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.8f))
                        .padding(horizontal = 4.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Column(Modifier.padding(Edge), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ObehyLogo(height = LogoHeight)
                Spacer(Modifier.weight(1f))
                Text(
                    text.date,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Ends(text)
            Summary(
                text,
                times = itinerary.start.expected.clock() + " → " + itinerary.end.expected.clock(),
            )
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(CardShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                    .padding(16.dp),
            ) { RideRows(itinerary, text) }
            Site()
        }
    }
}
