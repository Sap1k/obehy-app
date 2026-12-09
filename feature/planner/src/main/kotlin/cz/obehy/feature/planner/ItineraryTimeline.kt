package cz.obehy.feature.planner

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.DirectionsWalk
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.HourglassTop
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.graphics.shapes.RoundedPolygon
import cz.obehy.core.model.Itinerary
import cz.obehy.core.model.JourneyStage
import cz.obehy.core.model.JourneyTrouble
import cz.obehy.core.model.Leg
import cz.obehy.core.model.Mode
import cz.obehy.core.model.StopCall
import cz.obehy.core.model.TimePoint
import cz.obehy.core.model.spareAfterWalk
import cz.obehy.core.model.stageAt
import cz.obehy.core.model.timelineSpans
import cz.obehy.core.model.troubleAt
import cz.obehy.core.ui.HeroTitle
import cz.obehy.core.ui.MorphingBadge
import cz.obehy.core.ui.ObehyTheme
import cz.obehy.core.ui.SharedBounds
import cz.obehy.core.ui.components.LineBadge
import cz.obehy.core.ui.components.LowFloorIcon
import cz.obehy.core.ui.components.NoticeCard
import cz.obehy.core.ui.components.PlatformLabel
import cz.obehy.core.ui.components.RollingText
import cz.obehy.core.ui.components.RouteHere
import cz.obehy.core.ui.components.RouteHereBadge
import cz.obehy.core.ui.components.RouteMark
import cz.obehy.core.ui.components.RouteProgress
import cz.obehy.core.ui.components.RouteRow
import cz.obehy.core.ui.components.RouteStroke
import cz.obehy.core.ui.components.TimeBasis
import cz.obehy.core.ui.components.TimeColumn
import cz.obehy.core.ui.components.clock
import cz.obehy.core.ui.components.passedLabel
import cz.obehy.core.ui.components.rememberNow
import cz.obehy.core.ui.components.rememberPassed
import cz.obehy.core.ui.components.rememberSmoothNow
import cz.obehy.core.ui.components.rememberTimeColumnWidth
import cz.obehy.core.ui.components.rideHere
import cz.obehy.core.ui.components.routeLineColor
import cz.obehy.core.ui.components.walkHere
import cz.obehy.core.ui.components.walkStroke
import cz.obehy.core.ui.icon
import cz.obehy.core.ui.pressScale
import cz.obehy.core.ui.rideMorphKey
import cz.obehy.core.ui.scaledBy
import kotlinx.coroutines.delay
import java.time.Duration
import java.time.Instant
import kotlin.math.abs

/** How often a journey is checked for what has gone wrong, and its stage brought up to date. */
private const val PROGRESS_EVERY_MS = 10_000L

/**
 * A journey as one continuous line: each ride in its route's colour between the stops where you
 * board and alight, walks dotted with the time to spare, the stops in between folded away. Once
 * under way, what's gone by is muted. [fromName] and [toName] name the ends when they are an
 * address rather than a stop. [scroll] is what the screen scrolls by, for a swapped ride to stay put.
 */
@Composable
internal fun ItineraryTimeline(
    itinerary: Itinerary,
    fromName: String?,
    toName: String?,
    onOpenTrip: (Leg.Transit) -> Unit,
    modifier: Modifier = Modifier,
    swaps: RideSwaps? = null,
    scroll: ScrollState? = null,
) {
    val walk = walkStroke()
    val legs = itinerary.legs
    // Wide enough for every time, and for how long each ride and walk takes, which go under them.
    val needed = maxOf(rememberTimeColumnWidth(legs.flatMap { it.times() }), rememberDurationWidth(legs))
    // Never narrower than it was: swapping a late ride for one on time mustn't move everything sideways.
    val widest = remember(LocalDensity.current) { mutableStateOf(0.dp) }
    val width = maxOf(needed, widest.value)
    SideEffect { widest.value = width }
    val clock = rememberSmoothNow()
    val now = remember(clock) { { clock.value } }
    val checkedAt = rememberNow(PROGRESS_EVERY_MS)
    val trouble by remember(itinerary) { derivedStateOf { itinerary.troubleAt(checkedAt.value) } }
    // By trip: a swap leaves the other rides' stops as they are.
    var unfolded by rememberSaveable { mutableStateOf(listOf<String>()) }
    val spans =
        remember(legs, unfolded) { legs.timelineSpans(legs.indices.filter { legs.foldKey(it) in unfolded }.toSet()) }
    val anchor = remember { SwapAnchor() }
    // Long enough for the rows above a swapped ride, and the header over them, to settle.
    LaunchedEffect(itinerary.key) {
        delay(ANCHOR_MS)
        anchor.release()
    }
    Column(modifier) {
        // One span for each row, handed out in the order the rows are laid out.
        val rows = spans.iterator()

        fun progress(here: RouteHere) = RouteProgress(rows.next(), now, here)
        val onFoot = walkHere()
        val missed = trouble as? JourneyTrouble.MissedChange
        legs.forEachIndexed { index, leg ->
            val previous = legs.getOrNull(index - 1)
            val next = legs.getOrNull(index + 1)
            when (leg) {
                is Leg.Walk -> {
                    if (previous == null) {
                        StopRow(
                            fromName ?: leg.from.name,
                            leg.start,
                            null,
                            RouteMark.Stop,
                            null,
                            walk,
                            width,
                            progress(onFoot),
                        )
                    }
                    WalkRow(
                        leg,
                        spare = legs.spareAfterWalk(index),
                        shortBy = missed?.takeIf { it.departing === next }?.shortBy,
                        walk,
                        width,
                        progress(onFoot),
                    )
                    if (next == null) {
                        StopRow(
                            toName ?: leg.to.name,
                            leg.end,
                            null,
                            RouteMark.End,
                            walk,
                            null,
                            width,
                            progress(onFoot),
                        )
                    }
                }

                is Leg.Transit -> {
                    val ride = RouteStroke(routeLineColor(leg.color))
                    val riding = rideHere(leg)
                    // Straight off one ride onto the next: no walk row to say it won't work.
                    if (previous is Leg.Transit && missed?.departing === leg) ShortNote(missed.shortBy, width)
                    // When the vehicle just goes on as this ride, the previous ride's last stop is this one's first.
                    if (!leg.staySeated) {
                        StopRow(
                            leg.from.name,
                            leg.start,
                            leg.from,
                            RouteMark.Stop,
                            above = walk.takeIf { previous is Leg.Walk },
                            below = ride,
                            width = width,
                            progress = progress(riding),
                        )
                    }
                    val fold = legs.foldKey(index)
                    val open = fold in unfolded
                    val card = progress(riding)
                    val stops = List(if (open) leg.intermediateStops.size else 0) { progress(riding) }
                    RideRow(
                        leg,
                        ride,
                        width,
                        open,
                        card,
                        stops,
                        onOpenTrip,
                        onToggle = { unfolded = if (open) unfolded - fold else unfolded + fold },
                        steady = swaps != null && !leg.staySeated,
                        swap = { card ->
                            SwappableRide(
                                swaps?.neighbours?.get(index),
                                onSwap = {
                                    anchor.hold(index, it.index, itinerary.key)
                                    swaps?.onSwap?.invoke(index, it)
                                },
                                onRetry = { swaps?.onRetry?.invoke() },
                                modifier =
                                    Modifier.onGloballyPositioned {
                                        anchor.placed(index, itinerary.key, it.positionInWindow().y, scroll)
                                    },
                                content = card,
                            )
                        },
                    )
                    val continues = (next as? Leg.Transit)?.takeIf { it.staySeated }
                    StopRow(
                        leg.to.name,
                        leg.end,
                        leg.to,
                        when {
                            next == null -> RouteMark.End
                            continues != null -> RouteMark.Through
                            else -> RouteMark.Stop
                        },
                        above = ride,
                        below =
                            continues?.let {
                                RouteStroke(
                                    routeLineColor(it.color),
                                )
                            } ?: walk.takeIf { next is Leg.Walk },
                        width = width,
                        progress = progress(riding),
                    )
                }
            }
        }
    }
}

/** What tells the ride at [index] from any other for folding its stops. */
private fun List<Leg>.foldKey(index: Int): String = (get(index) as? Leg.Transit)?.tripId ?: index.toString()

/** How long a swapped ride is held where it was while the journey around it changes. */
private const val ANCHOR_MS = 700L

/**
 * Keeps a ride that was swapped where it was on screen. A swap can change what's above it (another
 * ride and walk before an earlier one, the way back to the original in the header), and the ride
 * under the finger would jump away with it; the screen scrolls by as much instead.
 */
private class SwapAnchor {
    private class Held(
        val index: Int,
        val top: Float,
        val from: String,
    )

    private val tops = mutableMapOf<Int, Float>()
    private var held: Held? = null

    /** The ride at [index] of the [journey] is being swapped, to be found at [next] in the one it becomes. */
    fun hold(
        index: Int,
        next: Int,
        journey: String,
    ) {
        held = tops[index]?.let { Held(next, it, journey) }
    }

    fun release() {
        held = null
    }

    /** The ride at [index] of the [journey] has its [top] here in the window now. */
    fun placed(
        index: Int,
        journey: String,
        top: Float,
        scroll: ScrollState?,
    ) {
        val held = held
        if (held == null || journey == held.from) {
            tops[index] = top
        } else if (index == held.index && scroll != null && !scroll.isScrollInProgress) {
            val moved = top - held.top
            if (abs(moved) >= 1f) scroll.dispatchRawDelta(moved)
        }
    }
}

/** What has gone wrong with the journey, and the way out of it. */
@Composable
private fun TroubleCard(
    trouble: JourneyTrouble,
    onReplan: () -> Unit,
    modifier: Modifier = Modifier,
) {
    NoticeCard(
        when (trouble) {
            is JourneyTrouble.Cancelled -> {
                stringResource(R.string.trouble_cancelled, trouble.ride.shortName)
            }

            is JourneyTrouble.MissedChange -> {
                stringResource(
                    R.string.trouble_missed,
                    trouble.departing.shortName,
                    trouble.arriving.to.name,
                    trouble.shortBy.roundedUp().spoken(),
                )
            }
        },
        modifier,
        action = stringResource(R.string.find_another_way),
        onAction = onReplan,
    )
}

private val Leg.Transit.shortName: String get() = line ?: name

/** Times are told in whole minutes, and a part of one is still a minute to wait or to find. */
private fun Duration.roundedUp(): Duration = plusSeconds(SECONDS_TO_ROUND_UP)

private const val SECONDS_TO_ROUND_UP = 59L

/**
 * What matters most on a journey under way, kept in sight above its timeline: what has gone wrong,
 * and the way out of it, or else where you should be by now. Before and after the journey, nothing.
 */
@Composable
internal fun JourneyBanner(
    itinerary: Itinerary,
    toName: String?,
    onReplan: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val clock by rememberNow(PROGRESS_EVERY_MS)
    val trouble = remember(itinerary, clock) { itinerary.troubleAt(clock) }
    if (trouble != null) {
        TroubleCard(trouble, onReplan, modifier)
    } else {
        Stage(itinerary.legs, toName, clock, modifier)
    }
}

/**
 * The top of a journey's sheet. Once it's under way the stage takes over from the [title], whose
 * times are all in the timeline, with the summary as a quiet line under it. When it has gone wrong,
 * the title stays and what happened goes under it.
 */
@Composable
internal fun JourneyHeader(
    open: OpenJourney,
    title: String,
    toName: String?,
    onReplan: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val itinerary = open.itinerary
    val clock by rememberNow(PROGRESS_EVERY_MS)
    val trouble = remember(itinerary, clock) { itinerary.troubleAt(clock) }
    val under = trouble == null && itinerary.legs.stageAt(clock) != null
    Column(modifier, verticalArrangement = Arrangement.spacedBy(ObehyTheme.spacing.s)) {
        if (under) {
            Stage(itinerary.legs, toName, clock)
            JourneySummary(open)
        } else {
            HeroTitle(title)
            JourneySummary(open)
            trouble?.let { TroubleCard(it, onReplan) }
        }
    }
}

/** The shape under each stage. They only mark the change from one to the next. */
private val JourneyStage.shape: RoundedPolygon
    get() =
        when (this) {
            is JourneyStage.Walking -> MaterialShapes.Circle
            is JourneyStage.Waiting -> MaterialShapes.Cookie9Sided
            is JourneyStage.Riding -> MaterialShapes.Clover4Leaf
        }

/**
 * Where you should be by now, the journey's big moment: how long this stage still has to go, large
 * enough to read at a glance, and what it's leading to. It's read out as a sentence, as the line
 * says the same to those who can't see it.
 */
@Composable
private fun Stage(
    legs: List<Leg>,
    toName: String?,
    time: Instant,
    modifier: Modifier = Modifier,
) {
    val stage = legs.stageAt(time) ?: return
    val left =
        Duration
            .between(
                time,
                when (stage) {
                    is JourneyStage.Walking -> stage.walk.end.expected
                    is JourneyStage.Waiting -> stage.ride.start.expected
                    is JourneyStage.Riding -> stage.ride.end.expected
                },
            ).roundedUp()
            .spoken()
    val walkingTo =
        (stage as? JourneyStage.Walking)?.walk?.let { walk ->
            if (walk === legs.last()) toName ?: walk.to.name else walk.to.name
        }
    val spoken =
        when (stage) {
            is JourneyStage.Walking -> {
                stringResource(R.string.stage_walking, walkingTo.orEmpty(), left)
            }

            is JourneyStage.Waiting -> {
                stringResource(R.string.stage_waiting, stage.ride.shortName, left, stage.ride.from.name)
            }

            is JourneyStage.Riding -> {
                val ride = stage.ride
                stringResource(R.string.stage_riding, ride.shortName, ride.to.name, ride.end.expected.clock())
            }
        }
    val ink = MaterialTheme.colorScheme.onPrimaryContainer
    Row(
        modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.largeIncreased)
            .background(MaterialTheme.colorScheme.primaryContainer)
            .clearAndSetSemantics { contentDescription = spoken }
            .padding(horizontal = ObehyTheme.spacing.m, vertical = ObehyTheme.spacing.s),
        horizontalArrangement = Arrangement.spacedBy(ObehyTheme.spacing.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MorphingBadge(stage.shape, ink, Modifier.size(ObehyTheme.sizes.iconBadge)) {
            Icon(
                when (stage) {
                    is JourneyStage.Walking -> Mode.Walk.icon
                    is JourneyStage.Waiting -> Icons.Rounded.HourglassTop
                    is JourneyStage.Riding -> stage.ride.mode.icon
                },
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primaryContainer,
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(ObehyTheme.spacing.xs / 2)) {
            RollingText(left, MaterialTheme.typography.headlineMediumEmphasized, ink)
            CompositionLocalProvider(LocalContentColor provides ink) {
                when (stage) {
                    is JourneyStage.Walking -> {
                        Text(
                            stringResource(R.string.stage_walking_to, walkingTo.orEmpty()),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }

                    is JourneyStage.Waiting -> {
                        StageRide(stage.ride) { Headsign(stage.ride.headsign ?: stage.ride.to.name, tint = ink) }
                    }

                    is JourneyStage.Riding -> {
                        // Where to get off, which is not always as far as the vehicle goes.
                        StageRide(stage.ride) {
                            Row(horizontalArrangement = Arrangement.spacedBy(ObehyTheme.spacing.xs)) {
                                Text(
                                    stringResource(R.string.stage_riding_to),
                                    Modifier.alignByBaseline(),
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                Text(
                                    stage.ride.to.name,
                                    Modifier.alignByBaseline(),
                                    style = MaterialTheme.typography.titleSmallEmphasized,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The [ride]'s badge and where it's going; a long pair folds onto a second line rather than being cut short. */
@Composable
private fun StageRide(
    ride: Leg.Transit,
    modifier: Modifier = Modifier,
    whereTo: @Composable () -> Unit,
) {
    FlowRow(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(ObehyTheme.spacing.s),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        LineBadge(ride)
        whereTo()
    }
}

/** Says by how much a change can't be made, in place of the time to spare. */
@Composable
private fun ShortBy(
    shortBy: Duration,
    modifier: Modifier = Modifier,
) {
    val color = MaterialTheme.colorScheme.error
    Row(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(ObehyTheme.spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Rounded.WarningAmber,
            contentDescription = null,
            modifier = Modifier.size(ObehyTheme.sizes.iconSmall),
            tint = color,
        )
        Text(
            stringResource(R.string.short_by, shortBy.roundedUp().spoken()),
            style = MaterialTheme.typography.bodySmall,
            color = color,
        )
    }
}

/** [ShortBy] between two rides with no walk to show it on. */
@Composable
private fun ShortNote(
    shortBy: Duration,
    width: Dp,
    modifier: Modifier = Modifier,
) {
    RouteRow(RouteMark.None, modifier, leading = { Spacer(Modifier.width(width)) }) {
        ShortBy(shortBy, Modifier.padding(start = ObehyTheme.spacing.m, top = ObehyTheme.spacing.xs))
    }
}

private fun Leg.times(): List<TimePoint> =
    buildList {
        add(start)
        add(end)
        if (this@times is Leg.Transit) {
            intermediateStops.forEach { stop ->
                (stop.departure ?: stop.arrival)?.let(::add)
            }
        }
    }

/** How long a part of the journey takes, small and quiet; read out as [spoken]. */
@Composable
private fun DurationNote(
    text: String,
    spoken: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
) {
    Row(
        modifier.clearAndSetSemantics { contentDescription = spoken },
        horizontalArrangement = Arrangement.spacedBy(ObehyTheme.spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon?.let {
            Icon(
                it,
                contentDescription = null,
                modifier = Modifier.size(ObehyTheme.sizes.iconSmall),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** A [DurationNote] in the time column, [width] wide, right-aligned under the times. */
@Composable
private fun DurationColumn(
    text: String,
    spoken: String,
    width: Dp,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
) {
    Box(modifier.width(width).padding(end = ObehyTheme.spacing.xs), Alignment.CenterEnd) {
        DurationNote(text, spoken, icon = icon)
    }
}

/** How wide the time column must be for the [DurationColumn]s of [legs]: walks have their icon in front. */
@Composable
private fun rememberDurationWidth(legs: List<Leg>): Dp {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val style = MaterialTheme.typography.bodySmall
    val gap = ObehyTheme.spacing.xs
    val icon = ObehyTheme.sizes.iconSmall
    val texts = legs.map { it.duration.spoken() to (it is Leg.Walk) }
    return remember(texts, density, style, gap, icon) {
        texts
            .maxOfOrNull { (text, walking) ->
                with(density) {
                    measurer
                        .measure(text, style)
                        .size.width
                        .toDp()
                } + if (walking) icon + gap else 0.dp
            }?.plus(gap) ?: 0.dp
    }
}

/** How far down a row the middle of its first line of [style] text sits. */
@Composable
private fun firstLine(style: TextStyle): Dp =
    ObehyTheme.spacing.xs + with(LocalDensity.current) { style.lineHeight.toDp() } / 2

@Composable
private fun StopRow(
    name: String,
    time: TimePoint,
    call: StopCall?,
    mark: RouteMark,
    above: RouteStroke?,
    below: RouteStroke?,
    width: Dp,
    progress: RouteProgress,
    modifier: Modifier = Modifier,
) {
    val style = MaterialTheme.typography.titleMedium
    val gap = ObehyTheme.spacing.xs
    val passed = rememberPassed(progress)
    val spoken = passedLabel()
    RouteRow(mark, modifier, above = above, below = below, markAt = firstLine(style), progress = progress, leading = {
        TimeColumn(time, width, Modifier.padding(top = gap), passed = passed)
    }) {
        Row(
            Modifier.weight(1f).padding(start = ObehyTheme.spacing.m, top = gap, bottom = gap),
            horizontalArrangement = Arrangement.spacedBy(ObehyTheme.spacing.s),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                name,
                Modifier.weight(1f).semantics { if (passed) stateDescription = spoken },
                style = style,
                color = if (passed) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            )
            TimeBasis(time)
            call?.track?.let { PlatformLabel(it, call.trackChanged) }
        }
    }
}

@Composable
private fun RideRow(
    ride: Leg.Transit,
    stroke: RouteStroke,
    width: Dp,
    open: Boolean,
    progress: RouteProgress,
    stops: List<RouteProgress>,
    onOpenTrip: (Leg.Transit) -> Unit,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    steady: Boolean = false,
    swap: @Composable (card: @Composable (Modifier) -> Unit) -> Unit = { it(Modifier) },
) {
    val motion = MaterialTheme.motionScheme
    RouteRow(RouteMark.None, modifier, above = stroke, below = stroke, progress = progress, leading = {
        val duration = ride.duration.spoken()
        DurationColumn(duration, duration, width)
    }) {
        // The whole ride opens the trip, growing into it; the stops have their own row to fold out on.
        Box(
            Modifier.weight(1f).padding(
                start = ObehyTheme.spacing.m,
                top = ObehyTheme.spacing.xs,
                bottom = ObehyTheme.spacing.xs,
            ),
        ) {
            swap { actions ->
                SharedBounds(ride.tripId?.let(::rideMorphKey) ?: "ride", inPlace = true) {
                    RideCard(ride, open, onOpenTrip, onToggle, actions, steady)
                }
            }
        }
    }
    val unfolding = remember { MutableTransitionState(open) }
    unfolding.targetState = open
    val settled = unfolding.isIdle
    val holding by remember(stops) { derivedStateOf { stops.any { it.span.holds(it.now()) } } }
    AnimatedVisibility(
        unfolding,
        // The rows lift the badge above their neighbours only within this block, so the block has to
        // lift it above the row after it, and may cut it off only for as long as it's folding.
        Modifier
            .zIndex(if (holding) 1f else 0f)
            .then(if (settled) Modifier else Modifier.clipToBounds()),
        enter = expandVertically(motion.defaultSpatialSpec(), clip = false) + fadeIn(motion.defaultEffectsSpec()),
        exit = shrinkVertically(motion.defaultSpatialSpec(), clip = false) + fadeOut(motion.defaultEffectsSpec()),
    ) {
        Column {
            ride.intermediateStops.forEachIndexed { index, stop ->
                PassedStop(stop, stroke, width, stops.getOrNull(index))
            }
        }
    }
}

/**
 * A ride: its line up top, where it's heading, and the way to fold out its stops. A [steady] one is
 * as tall whichever ride it is, so that swapping it for another moves nothing under it.
 */
@Composable
private fun RideCard(
    ride: Leg.Transit,
    open: Boolean,
    onOpenTrip: (Leg.Transit) -> Unit,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    steady: Boolean = false,
) {
    val details = stringResource(R.string.open_trip)
    val press = remember { MutableInteractionSource() }
    Column(
        modifier
            .fillMaxWidth()
            .scaledBy(pressScale(press))
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .then(
                if (ride.tripId != null) {
                    Modifier.clickable(press, LocalIndication.current, onClickLabel = details) { onOpenTrip(ride) }
                } else {
                    Modifier
                },
            ),
    ) {
        if (ride.staySeated) SameVehicle(ride.mode)
        val stops = ride.intermediateStops.size
        Column(
            Modifier.padding(
                start = ObehyTheme.spacing.m,
                end = ObehyTheme.spacing.m,
                top = ObehyTheme.spacing.s,
                // The button's tap target already leaves room under it.
                bottom = if (stops > 0 || steady) 0.dp else ObehyTheme.spacing.s,
            ),
            verticalArrangement = Arrangement.spacedBy(ObehyTheme.spacing.xs),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LineBadge(ride, Modifier.weight(1f, fill = false))
                if (ride.accessible == true) LowFloorIcon()
            }
            if (ride.cancelled) {
                Text(
                    stringResource(R.string.ride_cancelled),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            // On its own line, so a long train name can never squeeze it.
            val headsign = ride.headsign
            if (headsign != null) {
                Headsign(headsign, maxLines = if (steady) 1 else Int.MAX_VALUE)
            } else if (steady) {
                Box(Modifier.alpha(0f).clearAndSetSemantics {}) { Headsign("") }
            }
            if (stops > 0) {
                StopsToggle(stops, open, onToggle)
            } else if (steady) {
                Box(
                    Modifier.height(LocalMinimumInteractiveComponentSize.current),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(
                        stringResource(R.string.no_stops_between),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/** How many stops a ride passes, as a tonal button that changes shape and flips its chevron when open. */
@Composable
private fun StopsToggle(
    stops: Int,
    open: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val chevron by animateFloatAsState(if (open) 180f else 0f, MaterialTheme.motionScheme.fastSpatialSpec())
    val spoken = stringResource(if (open) R.string.hide_stops else R.string.show_stops)
    val height = ButtonDefaults.ExtraSmallContainerHeight
    ToggleButton(
        checked = open,
        onCheckedChange = { onToggle() },
        modifier =
            modifier
                .heightIn(min = height)
                .semantics { onClick(label = spoken, action = null) },
        shapes = ToggleButtonDefaults.shapesFor(height),
        colors =
            ToggleButtonDefaults.colors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                checkedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                checkedContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ),
        contentPadding = ButtonDefaults.contentPaddingFor(height),
    ) {
        Text(
            pluralStringResource(R.plurals.stops_between, stops, stops),
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
        )
        Icon(
            Icons.Rounded.ExpandMore,
            contentDescription = null,
            modifier = Modifier.size(ObehyTheme.sizes.iconSmall).rotate(chevron),
        )
    }
}

/** The top of a ride that needs no change. It runs on into the line's badge right below it. */
@Composable
private fun SameVehicle(
    mode: Mode,
    modifier: Modifier = Modifier,
) {
    val color = MaterialTheme.colorScheme.onSecondaryContainer
    Row(
        modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.secondaryContainer)
            .padding(horizontal = ObehyTheme.spacing.m, vertical = ObehyTheme.spacing.xs),
        horizontalArrangement = Arrangement.spacedBy(ObehyTheme.spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            mode.icon,
            contentDescription = null,
            modifier = Modifier.size(ObehyTheme.sizes.iconSmall),
            tint = color,
        )
        Text(stringResource(mode.sameVehicle), style = MaterialTheme.typography.labelMedium, color = color)
    }
}

@get:StringRes
private val Mode.sameVehicle: Int
    get() =
        when (this) {
            Mode.Subway -> {
                R.string.same_subway
            }

            Mode.Tram -> {
                R.string.same_tram
            }

            Mode.RegionalRail, Mode.SuburbanRail, Mode.LongDistanceRail, Mode.HighSpeedRail, Mode.NightRail -> {
                R.string.same_train
            }

            Mode.Bus, Mode.Coach -> {
                R.string.same_bus
            }

            Mode.Ferry -> {
                R.string.same_boat
            }

            Mode.Walk, Mode.Funicular, Mode.AerialLift, Mode.Other -> {
                R.string.same_service
            }
        }

@Composable
private fun PassedStop(
    stop: StopCall,
    stroke: RouteStroke,
    width: Dp,
    progress: RouteProgress?,
    modifier: Modifier = Modifier,
) {
    val style = MaterialTheme.typography.bodySmall
    val gap = ObehyTheme.spacing.xs
    val time = stop.departure ?: stop.arrival
    val passed = rememberPassed(progress)
    val spoken = passedLabel()
    RouteRow(
        RouteMark.Pass,
        modifier,
        above = stroke,
        below = stroke,
        markAt = firstLine(style),
        progress = progress,
        leading = {
            if (time != null) {
                TimeColumn(time, width, Modifier.padding(top = gap), small = true, passed = passed)
            } else {
                Spacer(Modifier.width(width))
            }
        },
    ) {
        Row(
            Modifier.weight(1f).padding(start = ObehyTheme.spacing.m, top = gap, bottom = gap),
            horizontalArrangement = Arrangement.spacedBy(ObehyTheme.spacing.s),
        ) {
            Text(
                stop.name,
                Modifier.weight(1f).semantics { if (passed) stateDescription = spoken },
                style = style,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            time?.let { TimeBasis(it, small = true) }
        }
    }
}

/** Where a ride goes: an arrow and its destination, spoken as "towards …". */
@Composable
private fun Headsign(
    destination: String,
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    maxLines: Int = Int.MAX_VALUE,
) {
    val spoken = stringResource(R.string.towards, destination)
    Row(
        modifier.clearAndSetSemantics { contentDescription = spoken },
        horizontalArrangement = Arrangement.spacedBy(ObehyTheme.spacing.xs),
    ) {
        Icon(
            Icons.AutoMirrored.Rounded.ArrowForward,
            contentDescription = null,
            // Level with the first line when a long destination wraps.
            modifier = Modifier.padding(top = ObehyTheme.spacing.xs / 2).size(ObehyTheme.sizes.iconSmall),
            tint = tint,
        )
        Text(
            destination,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun WalkRow(
    walk: Leg.Walk,
    spare: Duration?,
    shortBy: Duration?,
    stroke: RouteStroke,
    width: Dp,
    progress: RouteProgress,
    modifier: Modifier = Modifier,
) {
    val duration = walk.duration.spoken()
    RouteRow(RouteMark.None, modifier, above = stroke, below = stroke, progress = progress, leading = {
        DurationColumn(
            duration,
            stringResource(R.string.walk, duration),
            width,
            icon = Icons.AutoMirrored.Rounded.DirectionsWalk,
        )
    }) {
        // How the walk fits: short of time, or with some to spare.
        Box(
            Modifier
                .heightIn(min = ObehyTheme.sizes.iconSmall)
                .padding(start = ObehyTheme.spacing.m, top = ObehyTheme.spacing.xs, bottom = ObehyTheme.spacing.xs),
            Alignment.CenterStart,
        ) {
            if (shortBy != null) {
                ShortBy(shortBy)
            } else {
                spare?.takeIf { it.toMinutes() > 0 }?.let {
                    Text(
                        stringResource(R.string.spare, it.spoken()),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
