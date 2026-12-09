package cz.obehy.feature.planner

import cz.obehy.core.data.JourneyRepository
import cz.obehy.core.model.Itinerary
import cz.obehy.core.model.JourneyPage
import cz.obehy.core.model.JourneyQuery
import cz.obehy.core.model.Leg
import cz.obehy.core.model.RideSwap
import cz.obehy.core.model.SearchOptions
import cz.obehy.core.model.boardings
import cz.obehy.core.model.changedOnto
import cz.obehy.core.model.earlierSearch
import cz.obehy.core.model.goingOnWith
import cz.obehy.core.model.keepsWayTo
import cz.obehy.core.model.laterSearch
import cz.obehy.core.model.reachedBy
import cz.obehy.core.model.withAlternative
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant

/** What a ride could be swapped for on one side, earlier or later. */
sealed interface SwapSide {
    /** Still being looked for. */
    data object Loading : SwapSide

    /** The routing engine knows of nothing earlier, or later. */
    data object None : SwapSide

    /** Looking for them didn't work. */
    data object Failed : SwapSide

    /** The rides to swap to, the nearest first, each with the whole journey as it would then be. */
    data class Found(
        val options: List<RideSwap>,
    ) : SwapSide
}

/** The neighbours of one ride of the open journey: what a swipe either way would bring. */
data class RideNeighbours(
    val earlier: SwapSide = SwapSide.Loading,
    val later: SwapSide = SwapSide.Loading,
) {
    fun side(later: Boolean): SwapSide = if (later) this.later else earlier

    /** The nearest ride on that side, if there is one. */
    fun next(later: Boolean): RideSwap? = (side(later) as? SwapSide.Found)?.options?.firstOrNull()
}

/**
 * Finds what each ride of the open journey could be swapped for, and swaps them.
 *
 * What a swipe means: on a ride, LEFT brings the next LATER ride from the stop where it's boarded,
 * RIGHT the next EARLIER one to the stop where it's left (the rides lie side by side in the order
 * they run). Where the neighbours come from, and what happens to the rest of the journey, is told in
 * `RideSwap.kt` of `core:model`: MOTIS's own alternatives for the leg when it has them, which leave
 * the rest as it is; otherwise a MOTIS search on from the stop, so the changes after it are planned
 * again rather than hoped for. The rides before the one swapped are how you got there: no swap,
 * whatever it came from, changes them. Only the first ride can be reached another way.
 *
 * Every neighbour is worked out ahead with the journey it leads to, as soon as a journey opens, so
 * a swipe shows the ride it would bring and the swap itself is instant. The journey swiped away from
 * is the nearest neighbour on the way back, so swiping back always returns to it, and the journey
 * first opened stays in [OpenJourney.original] to go back to in one step, also after the app was killed.
 */
internal class RideSwapper(
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<PlannerState>,
    private val journeys: JourneyRepository,
    private val options: suspend () -> SearchOptions,
    private val now: () -> Instant,
) {
    /** A swap made: on [to], the ride at [at] has [back] as its nearest neighbour on the [later] side. */
    private class Step(
        val to: Itinerary,
        val at: Int,
        val later: Boolean,
        val back: RideSwap,
    )

    private var job: Job? = null
    private var trail = listOf<Step>()

    /** The searches already answered for the journey first opened and those swapped to from it. */
    private val pages = mutableMapOf<JourneyQuery, JourneyPage>()

    /** A journey was opened afresh: look for the neighbours of its rides. */
    fun opened(journey: Itinerary) {
        trail = emptyList()
        pages.clear()
        load(journey)
    }

    /** Looks again where it [SwapSide.Failed]. */
    fun retry() {
        state.value.open?.let { load(it.itinerary) }
    }

    /**
     * Makes [swap], one of the neighbours of the ride at [index], the open journey; the journey it
     * becomes, or null if that isn't on offer (any more).
     */
    fun swap(
        index: Int,
        swap: RideSwap,
    ): Itinerary? {
        val open = state.value.open ?: return null
        val neighbours = state.value.neighbours[index] ?: return null
        val later = listOf(true, false).firstOrNull { swap in neighbours.options(it) } ?: return null
        val current = open.itinerary
        val last = trail.lastOrNull()
        trail =
            if (last != null && last.to.key == current.key && last.back.journey.key == swap.journey.key) {
                trail.dropLast(1)
            } else {
                trail + Step(swap.journey, swap.index, !later, RideSwap(current, index))
            }
        show(open.copy(original = (open.original ?: current).takeUnless { it.key == swap.journey.key }), swap.journey)
        return swap.journey
    }

    /** Back to the journey first opened; null when that's the one open. */
    fun restore(): Itinerary? {
        val open = state.value.open ?: return null
        val original = open.original ?: return null
        trail = emptyList()
        show(open.copy(original = null), original)
        return original
    }

    private fun show(
        open: OpenJourney,
        journey: Itinerary,
    ) {
        state.update {
            it.copy(open = open.copy(itinerary = journey, fetchedAt = now(), refreshing = false, failed = false))
        }
        load(journey)
    }

    private fun RideNeighbours.options(later: Boolean): List<RideSwap> =
        (side(later) as? SwapSide.Found)?.options.orEmpty()

    private fun load(journey: Itinerary) {
        job?.cancel()
        val rides = journey.boardings
        state.update { state ->
            state.copy(
                neighbours =
                    rides.associateWith { index ->
                        RideNeighbours(
                            earlier = back(journey, index, later = false, SwapSide.Loading),
                            later = back(journey, index, later = true, SwapSide.Loading),
                        )
                    },
            )
        }
        job =
            scope.launch {
                val options = options()
                val own = journeys.rideAlternatives(journey, options)
                rides.forEach { index ->
                    listOf(false, true).forEach { later ->
                        launch {
                            val side = side(journey, index, later, own[index].orEmpty(), options)
                            put(journey, index, later, side)
                        }
                    }
                }
            }
    }

    /** [side] with the journey swiped away from in front, where this is the way back to it. */
    private fun back(
        journey: Itinerary,
        index: Int,
        later: Boolean,
        side: SwapSide,
    ): SwapSide {
        val step =
            trail.lastOrNull()?.takeIf {
                it.to.key == journey.key && it.at == index && it.later == later && journey.leaves(index, it.back)
            }
        step ?: return side
        val further = (side as? SwapSide.Found)?.options.orEmpty().filter { it.ride.tripId != step.back.ride.tripId }
        return SwapSide.Found(listOf(step.back) + further)
    }

    /** [keepsWayTo], which the first ride is free of. */
    private fun Itinerary.leaves(
        index: Int,
        swap: RideSwap,
    ): Boolean = !changedOnto(index) || keepsWayTo(index, swap)

    private fun put(
        journey: Itinerary,
        index: Int,
        later: Boolean,
        side: SwapSide,
    ) {
        state.update { state ->
            val neighbours = state.neighbours[index]
            if (state.open?.itinerary?.key != journey.key || neighbours == null) return@update state
            val found = back(journey, index, later, side)
            val changed = if (later) neighbours.copy(later = found) else neighbours.copy(earlier = found)
            state.copy(neighbours = state.neighbours + (index to changed))
        }
    }

    /**
     * One side of the ride at [index]: MOTIS's [own] alternatives for it that lie on this side, in
     * its order, or else the answers to a search for the journey with a later, or earlier, ride there.
     * Only what really is another ride on that side counts as a neighbour, one that hasn't left and
     * keeps the rides before it, and an earlier one only while its journey can still be set off on: MOTIS, asked to be somewhere by a time not far off,
     * will happily answer with a journey that left an hour ago.
     */
    private suspend fun side(
        journey: Itinerary,
        index: Int,
        later: Boolean,
        own: List<List<Leg>>,
        options: SearchOptions,
    ): SwapSide {
        val ride = journey.legs[index] as Leg.Transit

        // A journey already under way is held to its own start instead: nothing before that either.
        val now = now()
        val earliest = minOf(now, journey.start.expected)

        fun List<RideSwap>.onThisSide() =
            filter {
                it.ride.tripId != ride.tripId &&
                    (it.ride.start.scheduled >= ride.start.scheduled) == later &&
                    it.ride.start.expected >= now &&
                    journey.leaves(index, it) &&
                    (later || it.journey.start.expected >= earliest)
            }
        val offered = own.mapNotNull { journey.withAlternative(index, it) }.onThisSide()
        if (offered.isNotEmpty()) return SwapSide.Found(offered)

        val search =
            (if (later) journey.laterSearch(index, now) else journey.earlierSearch(index, now)) ?: return SwapSide.None
        val asked = state.value.query
        // A stop in between asked for may be behind a search from halfway, or beyond one to halfway.
        val whole = search.from == null && search.to == null
        val query =
            JourneyQuery(
                from = search.from ?: asked.from,
                to = search.to ?: asked.to,
                vias = if (whole) asked.vias else emptyList(),
                time = search.time,
                arriveBy = search.arriveBy,
            )
        if (!query.isComplete) return SwapSide.None
        val page =
            pages[query]
                ?: journeys.search(query, options).getOrNull()?.also { pages[query] = it }
                ?: return SwapSide.Failed
        val onward = later || journey.changedOnto(index)
        // MOTIS lists journeys as they leave: the ones nearest in time are last when looking back.
        val answers = if (later) page.itineraries else page.itineraries.asReversed()
        val found =
            answers
                .mapNotNull { if (onward) journey.goingOnWith(index, it) else journey.reachedBy(index, it) }
                .onThisSide()
                .distinctBy { it.ride.tripId ?: it.ride.start }
        return if (found.isEmpty()) SwapSide.None else SwapSide.Found(found)
    }
}
