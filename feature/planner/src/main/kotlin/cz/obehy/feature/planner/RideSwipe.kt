package cz.obehy.feature.planner

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import cz.obehy.core.model.Leg
import cz.obehy.core.model.RideSwap
import cz.obehy.core.ui.ObehyTheme
import cz.obehy.core.ui.components.LineBadge
import cz.obehy.core.ui.components.PlatformLabel
import cz.obehy.core.ui.components.ScheduleTime
import cz.obehy.core.ui.components.clock
import cz.obehy.core.ui.components.limeFilterChipColors
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sign

/** How a journey's timeline offers its rides for swapping: [style] is the variant of the experiment. */
internal class RideSwaps(
    val style: String,
    val neighbours: Map<Int, RideNeighbours>,
    val onSwap: (Int, RideSwap) -> Unit,
    val onRetry: () -> Unit,
)

/** How far a ride has to be dragged, as a share of its width, for letting go to swap it. */
private const val COMMIT_AT = 0.35f

/** How far a ride with nothing on that side gives, and how much of the finger's way it follows. */
private const val END_GIVE = 0.3f
private const val END_DRAG = 0.7f

/** How much of the ride slides off what's behind it in variant B. */
private const val REVEAL = 0.55f

/** A flick this many times the slowest fling swaps without the distance. */
private const val FLICK = 12f

/** How long a swap swiped in waits for the journey to change before giving up on it. */
private const val SWAP_WAIT_MS = 1_500L

/**
 * A ride of the timeline that can be swapped for an earlier or a later one ([neighbours], null
 * when it can't be). Left is later, right is earlier: `RideSwapper` says what that means for the
 * rest of the journey. The [card] takes a modifier carrying the same two swaps as accessibility
 * actions, "Earlier ride" and "Later ride", for those who don't swipe. [journey] tells one journey
 * from the next, so a swap swiped in knows when it has arrived.
 *
 * Three ways of offering it are being tried ([style]):
 * - A: the ride is a page among its neighbours. It follows the finger, the next ride comes in
 *   beside it, and past a third of the way letting go brings it in; otherwise it springs back;
 * - B: the ride slides off a pane behind it that says what a swap would bring, and springs back
 *   over it with the new ride once let go far enough;
 * - C: no gesture: the departures to swap to are chips under the ride, to scroll through and tap.
 */
@Composable
internal fun SwappableRide(
    ride: Leg.Transit,
    journey: String,
    neighbours: RideNeighbours?,
    style: String,
    onSwap: (RideSwap) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable (Modifier) -> Unit,
) {
    val card = content
    if (neighbours == null) {
        Box(modifier) { card(Modifier) }
        return
    }
    val earlier = neighbours.next(later = false)
    val later = neighbours.next(later = true)
    val earlierLabel = stringResource(R.string.swap_earlier)
    val laterLabel = stringResource(R.string.swap_later)
    val actions =
        Modifier.semantics {
            customActions =
                listOfNotNull(
                    earlier?.let { swap ->
                        CustomAccessibilityAction(earlierLabel) {
                            onSwap(swap)
                            true
                        }
                    },
                    later?.let { swap ->
                        CustomAccessibilityAction(laterLabel) {
                            onSwap(swap)
                            true
                        }
                    },
                )
        }
    if (style == "C") {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(ObehyTheme.spacing.xs)) {
            card(actions)
            DepartureChips(ride, neighbours, onSwap, onRetry)
        }
    } else {
        SwipedRide(ride, journey, neighbours, paged = style != "B", onSwap, onRetry, modifier) { card(actions) }
    }
}

/**
 * Variants A and B: the ride dragged sideways, moved in its layer alone. A drag starts only once
 * the finger has clearly gone sideways, so the timeline still scrolls, and never from the screen's
 * edges, which belong to the back gesture.
 */
@Composable
private fun SwipedRide(
    ride: Leg.Transit,
    journey: String,
    neighbours: RideNeighbours,
    paged: Boolean,
    onSwap: (RideSwap) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    card: @Composable () -> Unit,
) {
    val offset = remember { Animatable(0f) }
    var width by remember { mutableIntStateOf(0) }
    var left by remember { mutableFloatStateOf(0f) }
    // The ride swiped to, shown until the journey has become the one with it.
    var arriving by remember { mutableStateOf<SwapSide?>(null) }
    var busy by remember { mutableStateOf(false) }
    // The ride swiped in, left lying over the real one for a moment once that has taken its place.
    var landing by remember { mutableStateOf<Landing?>(null) }
    val landed = remember { Animatable(0f) }
    val fade = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val shownRide by rememberUpdatedState(ride)
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val spring = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val density = LocalDensity.current
    val gap = with(density) { ObehyTheme.spacing.s.toPx() }
    val flick = LocalViewConfiguration.current.minimumFlingVelocity * FLICK
    val direction = LocalLayoutDirection.current
    val gestures = WindowInsets.systemGestures
    val window = LocalWindowInfo.current.containerSize.width
    val edges =
        gestures.getLeft(density, direction).toFloat()..(window - gestures.getRight(density, direction)).toFloat()
    val current by rememberUpdatedState(neighbours)
    val swap by rememberUpdatedState(onSwap)
    val retry by rememberUpdatedState(onRetry)
    val free by rememberUpdatedState(edges)

    LaunchedEffect(journey) {
        if (busy) {
            // The glance that came in fades into the ride as the timeline has it, rather than popping to it.
            val was = landing?.takeIf { paged }
            landed.snapTo(if (was != null) 1f else 0f)
            offset.snapTo(0f)
            arriving = null
            busy = false
            try {
                landed.animateTo(0f, fade)
            } finally {
                landing = null
            }
        }
    }

    /** Where the ride is drawn for a finger [dragged] this far: all the way where there's a ride to bring, a little where not. */
    fun shown(dragged: Float): Float {
        val open =
            when (current.side(later = dragged < 0)) {
                is SwapSide.Found, SwapSide.Loading -> true
                SwapSide.None, SwapSide.Failed -> false
            }
        val limit = if (paged) width + gap else width * REVEAL
        return if (open) {
            dragged.coerceIn(-limit, limit)
        } else {
            (dragged * END_DRAG).coerceIn(
                -width * END_GIVE,
                width * END_GIVE,
            )
        }
    }

    suspend fun release(velocity: Float) {
        val at = offset.value
        val later = at < 0
        val side = current.side(later)
        val far = abs(at) > width * COMMIT_AT || (abs(velocity) > flick && sign(velocity) == sign(at) && at != 0f)
        val next = current.next(later).takeIf { far }
        when {
            next != null && paged -> {
                haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                busy = true
                arriving = side
                landing = Landing(side, shownRide, later)
                try {
                    offset.animateTo(if (later) -(width + gap) else width + gap, spring, velocity)
                    swap(next)
                    delay(SWAP_WAIT_MS)
                } finally {
                    // Still here: the journey didn't change.
                    if (busy) {
                        busy = false
                        arriving = null
                        landing = null
                        scope.launch { offset.animateTo(0f, spring) }
                    }
                }
            }

            next != null -> {
                haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                arriving = side
                swap(next)
                try {
                    offset.animateTo(0f, spring, velocity)
                } finally {
                    arriving = null
                }
            }

            else -> {
                if (far && side == SwapSide.Failed) retry()
                offset.animateTo(0f, spring, velocity)
            }
        }
    }

    val pointing by remember { derivedStateOf { offset.value.sign } }
    Box(
        modifier
            .onSizeChanged { width = it.width }
            .onGloballyPositioned { left = it.positionInWindow().x }
            // Only while it's off its place: a ride at rest grows into its trip, past these bounds.
            // Square, as the window the rides pass through: a rounded one cuts corners out of them.
            .graphicsLayer { clip = offset.value != 0f }
            .pointerInput(paged) {
                val tracker = VelocityTracker()
                var settling: Job? = null
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (busy || left + down.position.x !in free) return@awaitEachGesture
                    tracker.resetTracking()
                    // Caught on its way back, the ride goes on from where it is.
                    var dragged = offset.value

                    fun follow(by: Float) {
                        dragged += by
                        scope.launch { offset.snapTo(shown(dragged)) }
                    }
                    val drag =
                        awaitHorizontalTouchSlopOrCancellation(down.id) { change, over ->
                            change.consume()
                            settling?.cancel()
                            follow(over)
                        } ?: return@awaitEachGesture
                    tracker.addPosition(drag.uptimeMillis, drag.position)
                    horizontalDrag(drag.id) { change ->
                        tracker.addPosition(change.uptimeMillis, change.position)
                        follow(change.positionChange().x)
                        change.consume()
                    }
                    val velocity = tracker.calculateVelocity().x
                    settling = scope.launch { release(velocity) }
                }
            },
    ) {
        if (pointing != 0f) {
            val later = pointing < 0
            val side = arriving ?: neighbours.side(later)
            when {
                side is SwapSide.None || side is SwapSide.Failed -> {
                    EndHint(
                        side,
                        later,
                        Modifier.matchParentSize().graphicsLayer {
                            alpha =
                                abs(offset.value) / (size.width * END_GIVE)
                        },
                    )
                }

                !paged -> {
                    SwapPane(side, later, Modifier.matchParentSize()) { abs(offset.value) > width * COMMIT_AT }
                }
            }
        }
        Box(
            Modifier.graphicsLayer {
                translationX = offset.value
                // On its way out it gives the stage to the ride coming in.
                if (paged && size.width > 0f) {
                    alpha = 1f - LEAVING_FADE * (abs(offset.value) / (size.width + gap)).coerceIn(0f, 1f)
                }
            },
        ) {
            card()
            SwipeHints(neighbours, Modifier.matchParentSize())
        }
        if (paged && pointing != 0f) {
            val later = pointing < 0
            val side = arriving ?: neighbours.side(later)
            if (side is SwapSide.Found || side is SwapSide.Loading) {
                val from = if (later) 1 else -1
                NextRide(
                    side,
                    ride,
                    later,
                    Modifier.matchParentSize().graphicsLayer {
                        translationX = offset.value + from * (size.width + gap)
                    },
                )
            }
        }
        landing?.takeIf { !busy }?.let { was ->
            NextRide(
                was.side,
                was.instead,
                was.later,
                Modifier.matchParentSize().clearAndSetSemantics {}.graphicsLayer { alpha = landed.value },
            )
        }
    }
}

/** How much of itself a ride loses on its way out. */
private const val LEAVING_FADE = 0.7f

/** The glance of the ride swiped in ([side], [later]) in place of [instead], kept to fade out over the real thing. */
private class Landing(
    val side: SwapSide,
    val instead: Leg.Transit,
    val later: Boolean,
)

/** Small arrows at the sides of a ride that has a neighbour there: it can be swiped that way. */
@Composable
private fun SwipeHints(
    neighbours: RideNeighbours,
    modifier: Modifier = Modifier,
) {
    val tint = MaterialTheme.colorScheme.onSurfaceVariant
    Box(modifier.clearAndSetSemantics {}) {
        if (neighbours.next(later = false) != null) {
            Icon(
                Icons.Rounded.ChevronLeft,
                contentDescription = null,
                modifier = Modifier.align(Alignment.CenterStart).size(ObehyTheme.sizes.iconSmall).alpha(HINT_ALPHA),
                tint = tint,
            )
        }
        if (neighbours.next(later = true) != null) {
            Icon(
                Icons.Rounded.ChevronRight,
                contentDescription = null,
                modifier = Modifier.align(Alignment.CenterEnd).size(ObehyTheme.sizes.iconSmall).alpha(HINT_ALPHA),
                tint = tint,
            )
        }
    }
}

private const val HINT_ALPHA = 0.6f

/** Variant A: the ride coming in beside the one being swiped, laid out like it, or a sign that it's being looked for. */
@Composable
private fun NextRide(
    side: SwapSide,
    instead: Leg.Transit,
    later: Boolean,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(horizontal = ObehyTheme.spacing.m, vertical = ObehyTheme.spacing.s),
    ) {
        val ride = (side as? SwapSide.Found)?.options?.firstOrNull()?.ride
        if (ride == null) {
            LoadingIndicator(Modifier.align(Alignment.Center).size(ObehyTheme.sizes.icon))
        } else if (later) {
            RideGlance(ride, instead)
        } else {
            // An earlier ride comes in from the left: what says which it is has to be at the end that shows first.
            RideGlance(ride, instead, Modifier.align(Alignment.TopEnd), Alignment.End)
        }
    }
}

/**
 * A ride at a glance: its line, when it leaves and arrives, live times as anywhere else, and its
 * platform. [brief] where there's little room: when it leaves, and no more.
 */
@Composable
private fun RideGlance(
    ride: Leg.Transit,
    instead: Leg.Transit,
    modifier: Modifier = Modifier,
    alignment: Alignment.Horizontal = Alignment.Start,
    brief: Boolean = false,
) {
    Column(modifier, Arrangement.spacedBy(ObehyTheme.spacing.xs), alignment) {
        LineBadge(ride)
        Row(
            horizontalArrangement = Arrangement.spacedBy(ObehyTheme.spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ScheduleTime(ride.start)
            if (!brief) {
                Icon(
                    Icons.AutoMirrored.Rounded.ArrowForward,
                    contentDescription = null,
                    modifier = Modifier.size(ObehyTheme.sizes.iconSmall),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                ScheduleTime(ride.end)
            }
            ride.from.track?.let { PlatformLabel(it, ride.from.trackChanged) }
        }
        // MOTIS may offer a ride from the stop next door, or to one: say so before it's taken.
        if (ride.from.name != instead.from.name || ride.to.name != instead.to.name) {
            Text(
                stringResource(R.string.times, ride.from.name, ride.to.name),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Behind a ride with nothing more on that side: a quiet word in the gap it leaves when pulled. */
@Composable
private fun EndHint(
    side: SwapSide,
    later: Boolean,
    modifier: Modifier = Modifier,
) {
    Box(modifier, if (later) Alignment.CenterEnd else Alignment.CenterStart) {
        Text(
            stringResource(
                when {
                    side is SwapSide.Failed -> R.string.swap_failed
                    later -> R.string.swap_none_later
                    else -> R.string.swap_none_earlier
                },
            ),
            Modifier.fillMaxWidth(END_GIVE).padding(horizontal = ObehyTheme.spacing.xs),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

/** Variant B: what lies behind the ride, saying what letting go would bring; it comes forward once that's [armed]. */
@Composable
private fun SwapPane(
    side: SwapSide,
    later: Boolean,
    modifier: Modifier = Modifier,
    armed: () -> Boolean,
) {
    Box(
        modifier
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        if (later) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Column(
            Modifier
                .fillMaxWidth(REVEAL)
                .fillMaxHeight()
                .graphicsLayer { alpha = if (armed()) 1f else PANE_ALPHA }
                .padding(horizontal = ObehyTheme.spacing.m, vertical = ObehyTheme.spacing.s),
            Arrangement.spacedBy(ObehyTheme.spacing.xs, Alignment.CenterVertically),
            if (later) Alignment.End else Alignment.Start,
        ) {
            val ride = (side as? SwapSide.Found)?.options?.firstOrNull()?.ride
            Text(
                stringResource(if (later) R.string.swap_later else R.string.swap_earlier),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (ride == null) {
                LoadingIndicator(Modifier.size(ObehyTheme.sizes.icon))
            } else {
                // Only its own stops are worth a line here: the ride it would replace is right beside it.
                RideGlance(ride, ride, alignment = if (later) Alignment.End else Alignment.Start, brief = true)
            }
        }
    }
}

private const val PANE_ALPHA = 0.6f

/**
 * Variant C: the departures a ride can be swapped for, as chips in the order they leave, this
 * ride's among them and marked. A chip names its line when that's another one.
 */
@Composable
private fun DepartureChips(
    ride: Leg.Transit,
    neighbours: RideNeighbours,
    onSwap: (RideSwap) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scroll = rememberScrollState()
    var own by remember { mutableIntStateOf(0) }
    val lead = with(LocalDensity.current) { ObehyTheme.spacing.xl.roundToPx() }
    // This ride's chip stays in sight, with a bit of the earlier one before it to show there's more.
    LaunchedEffect(own) { scroll.scrollTo((own - lead).coerceAtLeast(0)) }
    Row(
        modifier.fillMaxWidth().horizontalScroll(scroll),
        horizontalArrangement = Arrangement.spacedBy(ObehyTheme.spacing.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SideChips(neighbours.earlier, ride, reversed = true, onSwap, onRetry)
        FilterChip(
            selected = true,
            onClick = {},
            label = { Text(ride.start.expected.clock()) },
            modifier = Modifier.onPlaced { own = it.positionInParent().x.toInt() },
            colors = limeFilterChipColors(),
        )
        SideChips(neighbours.later, ride, reversed = false, onSwap, onRetry)
    }
}

/** The chips of one side of [DepartureChips]; [reversed] for the earlier ones, which are kept nearest first. */
@Composable
private fun SideChips(
    side: SwapSide,
    instead: Leg.Transit,
    reversed: Boolean,
    onSwap: (RideSwap) -> Unit,
    onRetry: () -> Unit,
) {
    when (side) {
        SwapSide.None -> {
            Unit
        }

        SwapSide.Loading -> {
            LoadingIndicator(Modifier.size(ObehyTheme.sizes.icon))
        }

        SwapSide.Failed -> {
            AssistChip(
                onClick = onRetry,
                label = { Text(stringResource(R.string.retry)) },
                leadingIcon = {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, Modifier.size(AssistChipDefaults.IconSize))
                },
            )
        }

        is SwapSide.Found -> {
            (if (reversed) side.options.asReversed() else side.options).forEach { option ->
                val ride = option.ride
                val time = ride.start.expected.clock()
                val spoken = stringResource(R.string.swap_option, ride.line ?: ride.name, time)
                FilterChip(
                    selected = false,
                    onClick = { onSwap(option) },
                    label = {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(ObehyTheme.spacing.xs),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(time)
                            if (ride.name != instead.name) LineBadge(ride)
                        }
                    },
                    modifier = Modifier.semantics { contentDescription = spoken },
                )
            }
        }
    }
}

/**
 * On a journey with a ride swapped ([swapped]): the way back to how it was opened. It makes room for
 * itself and gives it back with a spring, so the timeline under it glides rather than jumps.
 */
@Composable
internal fun OriginalJourneyChip(
    swapped: Boolean,
    onRestore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val motion = MaterialTheme.motionScheme
    AnimatedVisibility(
        swapped,
        modifier,
        enter = expandVertically(motion.defaultSpatialSpec()) + fadeIn(motion.defaultEffectsSpec()),
        exit = shrinkVertically(motion.defaultSpatialSpec()) + fadeOut(motion.defaultEffectsSpec()),
    ) {
        AssistChip(
            onClick = onRestore,
            label = { Text(stringResource(R.string.swap_restore)) },
            leadingIcon = {
                Icon(
                    Icons.AutoMirrored.Rounded.Undo,
                    contentDescription = null,
                    Modifier.size(AssistChipDefaults.IconSize),
                )
            },
        )
    }
}
