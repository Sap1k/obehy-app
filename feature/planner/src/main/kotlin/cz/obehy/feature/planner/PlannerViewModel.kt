package cz.obehy.feature.planner

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.obehy.core.data.JourneyEnd
import cz.obehy.core.data.JourneyRepository
import cz.obehy.core.data.JourneySuggester
import cz.obehy.core.data.LocationRepository
import cz.obehy.core.data.PlaceRepository
import cz.obehy.core.data.SearchHistoryRepository
import cz.obehy.core.data.SessionStore
import cz.obehy.core.data.SettingsRepository
import cz.obehy.core.data.TripRepository
import cz.obehy.core.data.tripRequest
import cz.obehy.core.model.Experiment
import cz.obehy.core.model.InstantSerializer
import cz.obehy.core.model.Itinerary
import cz.obehy.core.model.JourneyPage
import cz.obehy.core.model.JourneyQuery
import cz.obehy.core.model.LatLon
import cz.obehy.core.model.Leg
import cz.obehy.core.model.NearbyStop
import cz.obehy.core.model.Place
import cz.obehy.core.model.PlaceKind
import cz.obehy.core.model.RideSwap
import cz.obehy.core.model.SavedJourney
import cz.obehy.core.model.SearchOptions
import cz.obehy.core.model.Suggestion
import cz.obehy.core.model.TripDetail
import cz.obehy.core.model.TripMap
import cz.obehy.core.model.replanStart
import cz.obehy.core.model.troubleAt
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Named

/** Which place of the search is being picked. */
@Serializable
sealed interface PlaceTarget {
    @Serializable
    data object From : PlaceTarget

    @Serializable
    data object To : PlaceTarget

    /** The via at [index], or a new one at the end. */
    @Serializable
    data class Via(
        val index: Int,
    ) : PlaceTarget

    val stopsOnly: Boolean get() = this is Via
}

/** Whether nearby stops can be shown, and if not, what would make them appear. */
enum class NearbyStatus { Unknown, Loading, Ready, NeedsPermission, Off }

/** How often the ride that matters on an open journey asks where its vehicle is, as a map following one does. */
private const val POSITIONS_EVERY_MS = 10_000L

/** Every how many of those it asks for fresh times too: every half minute, as an open trip does. */
private const val TIMES_EVERY_ROUNDS = 3

/** Nearby stops fetched ahead of the picker opening. */
private class PreloadedStops(
    val stops: List<NearbyStop>,
    val at: Instant,
)

/** The place search while a place is being picked. */
data class PlaceSearch(
    val target: PlaceTarget,
    val text: String = "",
    val results: List<Place> = emptyList(),
    val loading: Boolean = false,
    val failed: Boolean = false,
    /** Shown while nothing has been typed. */
    val nearby: List<NearbyStop> = emptyList(),
    val nearbyStatus: NearbyStatus = NearbyStatus.Unknown,
    val recents: List<Place> = emptyList(),
)

/** The journeys found for the current search. */
sealed interface Results {
    data object Idle : Results

    data object Loading : Results

    data object Failed : Results

    /** The search starts or ends at "My location", and the phone can't tell where that is. */
    data object NoLocation : Results

    @Serializable
    data class Loaded(
        val itineraries: List<Itinerary>,
        val earlierCursor: String?,
        val laterCursor: String?,
        /** When these journeys were asked for: how old their times are. */
        @Serializable(InstantSerializer::class) val fetchedAt: Instant,
        val loadingMore: Boolean = false,
        /** Which way more were last asked for, and whether that didn't work: said beside the button, which asks again. */
        val moreEarlier: Boolean = false,
        val moreFailed: Boolean = false,
        val refreshing: Boolean = false,
        /** The last refresh didn't work; the times are as of [fetchedAt]. */
        val failed: Boolean = false,
    ) : Results
}

/** The journey being looked at, and how fresh its times are. */
@Serializable
data class OpenJourney(
    val itinerary: Itinerary,
    @Serializable(InstantSerializer::class) val fetchedAt: Instant,
    val refreshing: Boolean = false,
    /** The last refresh didn't work; the times are as of [fetchedAt]. */
    val failed: Boolean = false,
    /** The journey this was opened as, when a ride of it has since been swapped for another. */
    val original: Itinerary? = null,
    /** It didn't work because the timetable no longer has this journey as it was. */
    val gone: Boolean = false,
) {
    /** What stays the same about it while its rides are swapped: what it morphs from and back to. */
    val morphKey: String get() = (original ?: itinerary).key
}

/**
 * Other ways on, for when the open journey isn't working out: from where it would leave you
 * ([from], a stop of it, or null for its start) after [after], each to be set against when the
 * journey would have got there ([arriving]). [found] is null while they're being looked for.
 */
data class Alternatives(
    val from: String?,
    val after: Instant?,
    val arriving: Instant,
    val query: JourneyQuery,
    val found: JourneyPage? = null,
    val failed: Boolean = false,
)

data class PlannerState(
    val query: JourneyQuery = JourneyQuery(),
    val options: SearchOptions = SearchOptions(),
    val results: Results = Results.Idle,
    val placeSearch: PlaceSearch? = null,
    /** The journey open in the detail (beside the results on wide screens). */
    val open: OpenJourney? = null,
    /** The maps of the trips ridden on the [open] journey, fetched ahead. */
    val tripMaps: List<TripMap> = emptyList(),
    /** The ride of the [open] journey that matters now, kept up to date while it's on screen. */
    val watched: TripDetail? = null,
    /** The user asked to see the whole of the [open] journey rather than the part that matters now. */
    val wholeJourney: Boolean = false,
    /** Journeys to offer before a search. */
    val suggestions: List<Suggestion> = emptyList(),
    /** Other ways on, offered over the [open] journey that isn't working out. */
    val alternatives: Alternatives? = null,
    /** What each ride of the [open] journey could be swapped for, by where the ride is among its legs. */
    val neighbours: Map<Int, RideNeighbours> = emptyMap(),
    /** How swapping a ride is offered: the variant of [Experiment.AlternativesSwipe]. */
    val swapStyle: String = Experiment.AlternativesSwipe.variants.first(),
    /** The app was killed and is reading back where the user was: nothing to show or act on yet. */
    val restoring: Boolean = false,
) {
    /** Whether there is anything to clear with a new search. */
    val canReset: Boolean
        get() {
            val typed = query.copy(from = query.from?.takeUnless { it.kind == PlaceKind.MyLocation })
            return typed != JourneyQuery() || results != Results.Idle
        }
}

/** Everything the user can do on the planner. */
sealed interface PlannerAction {
    data class Pick(
        val target: PlaceTarget,
    ) : PlannerAction

    data class Type(
        val text: String,
    ) : PlannerAction

    data class Choose(
        val place: Place,
    ) : PlannerAction

    /** Fills the search with this journey and searches. */
    data class UseSuggestion(
        val suggestion: Suggestion,
    ) : PlannerAction

    data class ForgetSuggestion(
        val suggestion: Suggestion,
    ) : PlannerAction

    data class ForgetPlace(
        val place: Place,
    ) : PlannerAction

    data class ShowWholeJourney(
        val whole: Boolean,
    ) : PlannerAction

    /** The app came back, or the permission was answered: the location's status may have changed. */
    data object CheckLocation : PlannerAction

    data object ClosePlaceSearch : PlannerAction

    data class RemoveVia(
        val index: Int,
    ) : PlannerAction

    data object Swap : PlannerAction

    /** [time] null means now. */
    data class SetTime(
        val time: Instant?,
        val arriveBy: Boolean,
    ) : PlannerAction

    data class SetOptions(
        val options: SearchOptions,
    ) : PlannerAction

    data object Search : PlannerAction

    data object Earlier : PlannerAction

    data object Later : PlannerAction

    data class Select(
        val itinerary: Itinerary,
    ) : PlannerAction

    /** Opens a journey kept on the phone as it was saved, its ends filled in; its screen then refreshes it. */
    data class OpenSaved(
        val journey: SavedJourney,
    ) : PlannerAction

    /** The open journey's times again. */
    data object Refresh : PlannerAction

    /** Fresh times for the journeys found. */
    data object RefreshResults : PlannerAction

    /** The open journey isn't working out: look for other ways on from where it leaves you. */
    data object Replan : PlannerAction

    /** Go on with this of the [PlannerState.alternatives] instead. */
    data class TakeAlternative(
        val itinerary: Itinerary,
    ) : PlannerAction

    /** Keep the journey as it is after all. */
    data object CloseAlternatives : PlannerAction

    /** Take [swap], a neighbour of the ride at [index] of the open journey's legs, in its place. */
    data class SwapRide(
        val index: Int,
        val swap: RideSwap,
    ) : PlannerAction

    /** Look again for the rides to swap to, where that failed. */
    data object RetrySwaps : PlannerAction

    /** Back to the journey as it was opened, before any ride was swapped. */
    data object RestoreOriginal : PlannerAction

    /** Back from the results to the search as it was typed. */
    data object CloseResults : PlannerAction

    /** A new, empty search; the remembered options stay. */
    data object Reset : PlannerAction
}

/** The journey search: the places and time, the remembered options, and the results. */
@OptIn(FlowPreview::class)
@HiltViewModel
class PlannerViewModel
    @Inject
    constructor(
        saved: SavedStateHandle,
        private val session: SessionStore,
        private val settings: SettingsRepository,
        private val places: PlaceRepository,
        private val journeys: JourneyRepository,
        private val trips: TripRepository,
        private val location: LocationRepository,
        private val history: SearchHistoryRepository,
        @param:Named("computation") private val computation: CoroutineDispatcher,
    ) : ViewModel() {
        /** Android kept this screen for us, so the app was killed rather than closed: see [PlannerSnapshot]. */
        private val returning = saved.contains(SESSION)
        private val local = MutableStateFlow(PlannerState(restoring = returning))
        private var searchJob: Job? = null
        private var refreshJob: Job? = null
        private var nearbyJob: Job? = null
        private var preloadJob: Job? = null
        private var preloaded: PreloadedStops? = null
        private var tripsJob: Job? = null
        private var alternativesJob: Job? = null

        /** The clock; tests set their own. */
        internal var now: () -> Instant = Instant::now

        private val swapper = RideSwapper(viewModelScope, local, journeys, { settings.searchOptions.first() }) { now() }

        /** Bumped when the app comes back: the time, and perhaps the place, have moved on. */
        private val moment = MutableStateFlow(0)

        private val suggestions =
            combine(history.searches, moment) { searches, _ ->
                val fix = location.lastKnown()
                val at = now().atZone(ZoneId.systemDefault())
                withContext(computation) { JourneySuggester.suggestions(searches, at, fix) }
            }.onStart { emit(emptyList()) }

        val state: StateFlow<PlannerState> =
            combine(
                local,
                settings.searchOptions,
                suggestions,
                settings.settings.map { it.variant(Experiment.AlternativesSwipe) }.distinctUntilChanged(),
            ) { state, options, suggested, swapStyle ->
                state.copy(options = options, suggestions = suggested, swapStyle = swapStyle)
            }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PlannerState(restoring = returning))

        init {
            saved[SESSION] = true
            viewModelScope.launch {
                if (returning) restore() else session.clear()
                keepSession()
            }
            viewModelScope.launch { location.allowed.collect { startFromHere() } }
            viewModelScope.launch {
                // Stop IDs mean nothing to another server, and it can't look up journeys it didn't
                // plan: left on screen they'd soon say they're no longer in the timetable. The
                // search stays as it was typed, to be run again.
                settings.settings.map { it.routingServer }.distinctUntilChanged().drop(1).collect {
                    preloadJob?.cancel()
                    preloaded = null
                    searchJob?.cancel()
                    refreshJob?.cancel()
                    local.update { it.copy(results = Results.Idle, open = null, alternatives = null) }
                }
            }
            viewModelScope.launch {
                local
                    .map { state -> state.placeSearch?.let { it.target to it.text } }
                    .distinctUntilChanged()
                    .debounce(PLACE_SEARCH_DELAY_MS)
                    .collectLatest { typed ->
                        val (target, text) = typed ?: return@collectLatest
                        if (text.trim().length < MIN_PLACE_TEXT) return@collectLatest
                        val found = places.search(text, target.stopsOnly, location.lastKnown())
                        local.update {
                            val search = it.placeSearch
                            if (search?.text != text) {
                                it
                            } else {
                                it.copy(
                                    placeSearch =
                                        search.copy(
                                            results = found.getOrDefault(search.results),
                                            loading = false,
                                            failed = found.isFailure,
                                        ),
                                )
                            }
                        }
                    }
            }
        }

        fun act(action: PlannerAction) {
            when (action) {
                is PlannerAction.Pick -> {
                    local.update { it.copy(placeSearch = PlaceSearch(action.target)) }
                    loadNearby()
                    loadRecents(action.target)
                }

                is PlannerAction.Type -> {
                    local.update {
                        val search = it.placeSearch ?: return@update it
                        val searching = action.text.trim().length >= MIN_PLACE_TEXT
                        it.copy(
                            placeSearch =
                                search.copy(
                                    text = action.text,
                                    loading = searching,
                                    failed = false,
                                    results = if (searching) search.results else emptyList(),
                                ),
                        )
                    }
                }

                is PlannerAction.Choose -> {
                    choose(action.place)
                }

                is PlannerAction.UseSuggestion -> {
                    val (from, to) = action.suggestion
                    local.update { it.copy(query = it.query.copy(from = from, to = to, vias = emptyList())) }
                    search()
                }

                is PlannerAction.ForgetSuggestion -> {
                    viewModelScope.launch { history.forget(action.suggestion) }
                }

                is PlannerAction.ForgetPlace -> {
                    local.update { state ->
                        val search = state.placeSearch ?: return@update state
                        state.copy(placeSearch = search.copy(recents = search.recents - action.place))
                    }
                    viewModelScope.launch { history.forget(action.place) }
                }

                PlannerAction.CheckLocation -> {
                    location.recheck()
                    moment.update { it + 1 }
                    if (location.allowed.value && freshStops() == null) preloadStops()
                    val status = local.value.placeSearch?.nearbyStatus
                    if (status != null && status != NearbyStatus.Ready && status != NearbyStatus.Loading) loadNearby()
                }

                PlannerAction.ClosePlaceSearch -> {
                    nearbyJob?.cancel()
                    local.update { it.copy(placeSearch = null) }
                }

                is PlannerAction.RemoveVia -> {
                    changeQuery { it.copy(vias = it.vias.filterIndexed { i, _ -> i != action.index }) }
                }

                PlannerAction.Swap -> {
                    changeQuery { it.reversed() }
                }

                is PlannerAction.SetTime -> {
                    changeQuery { it.copy(time = action.time, arriveBy = action.arriveBy) }
                }

                is PlannerAction.SetOptions -> {
                    viewModelScope.launch {
                        settings.setSearchOptions(action.options)
                        researchIfShown()
                    }
                }

                PlannerAction.Search -> {
                    search()
                }

                PlannerAction.Earlier -> {
                    loadMore(earlier = true)
                }

                PlannerAction.Later -> {
                    loadMore(earlier = false)
                }

                is PlannerAction.Select -> {
                    val fetchedAt = (local.value.results as? Results.Loaded)?.fetchedAt ?: now()
                    local.update {
                        it.copy(
                            open = OpenJourney(action.itinerary, fetchedAt),
                            tripMaps = emptyList(),
                            watched = null,
                            wholeJourney = false,
                        )
                    }
                    fetchTripsAhead(action.itinerary)
                    swapper.opened(action.itinerary)
                }

                is PlannerAction.SwapRide -> {
                    swapper.swap(action.index, action.swap)?.let(::fetchTripsAhead)
                }

                PlannerAction.RetrySwaps -> {
                    swapper.retry()
                }

                PlannerAction.RestoreOriginal -> {
                    swapper.restore()?.let(::fetchTripsAhead)
                }

                is PlannerAction.OpenSaved -> {
                    val saved = action.journey
                    searchJob?.cancel()
                    refreshJob?.cancel()
                    local.update {
                        it.copy(
                            query = JourneyQuery(from = saved.from, to = saved.to),
                            results = Results.Idle,
                            open = OpenJourney(saved.itinerary, saved.fetchedAt),
                            tripMaps = emptyList(),
                            watched = null,
                            wholeJourney = false,
                            alternatives = null,
                        )
                    }
                    fetchTripsAhead(saved.itinerary)
                    swapper.opened(saved.itinerary)
                }

                PlannerAction.Refresh -> {
                    refresh()
                }

                is PlannerAction.ShowWholeJourney -> {
                    local.update { it.copy(wholeJourney = action.whole) }
                }

                PlannerAction.RefreshResults -> {
                    refreshResults()
                }

                PlannerAction.Replan -> {
                    replan()
                }

                is PlannerAction.TakeAlternative -> {
                    takeAlternative(action.itinerary)
                }

                PlannerAction.CloseAlternatives -> {
                    alternativesJob?.cancel()
                    local.update { it.copy(alternatives = null) }
                }

                PlannerAction.CloseResults -> {
                    searchJob?.cancel()
                    refreshJob?.cancel()
                    local.update { it.copy(results = Results.Idle, open = null, alternatives = null) }
                }

                PlannerAction.Reset -> {
                    searchJob?.cancel()
                    refreshJob?.cancel()
                    local.update { PlannerState() }
                    startFromHere()
                }
            }
        }

        /** Back to where the user was when the app was killed, or to a new search if that's gone. */
        private suspend fun restore() {
            val snapshot = session.load(SESSION, PlannerSnapshot.serializer())
            local.update { state ->
                if (snapshot == null) {
                    state.copy(restoring = false)
                } else {
                    state.copy(
                        query = snapshot.query,
                        results = snapshot.loaded ?: Results.Idle,
                        open = snapshot.open,
                        restoring = false,
                    )
                }
            }
            startFromHere()
            if (snapshot == null) return
            snapshot.open?.let {
                fetchTripsAhead(it.itinerary)
                swapper.opened(it.itinerary)
            }
            if (snapshot.searchAgain) search()
            snapshot.picking?.let { target ->
                act(PlannerAction.Pick(target))
                if (snapshot.pickingText.isNotEmpty()) act(PlannerAction.Type(snapshot.pickingText))
            }
        }

        /** Saves as things change: nothing gets to run when the app is killed. */
        private suspend fun keepSession() {
            local
                .map { it.toSnapshot() }
                .distinctUntilChanged()
                .flowOn(computation)
                .debounce(SAVE_DELAY_MS)
                .collectLatest { session.save(SESSION, PlannerSnapshot.serializer(), it) }
        }

        /** A search with no start begins here, once the user has let the app know where that is. */
        private fun startFromHere() {
            if (!location.allowed.value) return
            local.update { state ->
                val query = state.query
                if (query.from == null && query.to?.kind != PlaceKind.MyLocation) {
                    state.copy(query = query.copy(from = Place.myLocation()))
                } else {
                    state
                }
            }
        }

        /** The stops around the phone, for picking a start before anything is typed. */
        private fun loadNearby() {
            nearbyJob?.cancel()
            val fromHere = location.allowed.value && local.value.placeSearch?.target == PlaceTarget.From
            val ready = freshStops()?.takeIf { fromHere }
            if (ready != null) {
                updateNearby(NearbyStatus.Ready, ready)
                return
            }
            nearbyJob =
                viewModelScope.launch {
                    val status =
                        when {
                            !location.allowed.value -> NearbyStatus.NeedsPermission
                            !location.isEnabled() -> NearbyStatus.Off
                            local.value.placeSearch?.target == PlaceTarget.From -> NearbyStatus.Loading
                            else -> NearbyStatus.Unknown
                        }
                    updateNearby(status)
                    if (status != NearbyStatus.Loading) return@launch
                    preloadStops().join()
                    val stops = freshStops()
                    updateNearby(if (stops != null) NearbyStatus.Ready else NearbyStatus.Unknown, stops.orEmpty())
                }
        }

        /** Gets the stops ready for the picker, joining a fetch already under way. */
        private fun preloadStops(): Job =
            preloadJob?.takeIf { it.isActive } ?: viewModelScope
                .launch {
                    val stops = location.current()?.let { places.nearby(it).getOrNull() }
                    preloaded = stops?.let { PreloadedStops(it, now()) }
                }.also { preloadJob = it }

        private fun freshStops(): List<NearbyStop>? =
            preloaded?.takeIf { Duration.between(it.at, now()) < STOPS_STAY_FRESH }?.stops

        private fun updateNearby(
            status: NearbyStatus,
            stops: List<NearbyStop> = emptyList(),
        ) {
            local.update { state ->
                state.copy(placeSearch = state.placeSearch?.copy(nearbyStatus = status, nearby = stops))
            }
        }

        /** The user's own places for the picker, those that go with the other end first. */
        private fun loadRecents(target: PlaceTarget) {
            viewModelScope.launch {
                val query = local.value.query
                val searches = history.searches.first()
                val fix = location.lastKnown()
                val at = now().atZone(ZoneId.systemDefault())
                val other =
                    when (target) {
                        PlaceTarget.From -> query.to
                        PlaceTarget.To -> query.from
                        is PlaceTarget.Via -> null
                    }
                val end = if (target == PlaceTarget.From) JourneyEnd.From else JourneyEnd.To
                val recents =
                    withContext(computation) {
                        JourneySuggester.places(searches, at, fix, end, other, target.stopsOnly)
                    }
                local.update { state ->
                    val search = state.placeSearch?.takeIf { it.target == target } ?: return@update state
                    state.copy(placeSearch = search.copy(recents = recents))
                }
            }
        }

        /** So a ride opens with its trip and map in place; Oběhy is only asked once it does. */
        private fun fetchTripsAhead(itinerary: Itinerary) {
            tripsJob?.cancel()
            tripsJob =
                viewModelScope.launch {
                    val fetched = trips.fetchAhead(itinerary.legs.filterIsInstance<Leg.Transit>())
                    local.update { state -> state.copy(tripMaps = fetched.map { it.map }) }
                }
        }

        /**
         * Keeps [PlannerState.watched] on [ride], its trip and where its vehicle is, until cancelled.
         * Where its vehicle is gets asked for often; its times less often, and at once when the trip was
         * fetched ahead, as that may be minutes old, and where the vehicle should be is worked out from them.
         */
        suspend fun watchRide(ride: Leg.Transit) {
            val request = ride.tripRequest ?: return
            val ahead = trips.fetchedAhead(request)
            val plain = trips.plain(request).getOrNull() ?: return
            var trip = trips.withDetails(plain, request)
            local.update { it.copy(watched = trip) }
            var round = if (plain === ahead) 0 else 1
            while (true) {
                if (round > 0) delay(POSITIONS_EVERY_MS)
                trip =
                    if (round++ % TIMES_EVERY_ROUNDS == 0) {
                        trips.refresh(trip, request.motisTripId).getOrNull() ?: trips.positions(trip)
                    } else {
                        trips.positions(trip)
                    }
                local.update { it.copy(watched = trip) }
            }
        }

        /** The open journey's times again; it stays as it was when it can't be found again. */
        private fun refresh() {
            val open = local.value.open ?: return
            if (open.refreshing) return
            local.update { it.copy(open = open.copy(refreshing = true)) }
            refreshJob =
                viewModelScope.launch {
                    val fresh = journeys.refresh(listOf(open.itinerary), settings.searchOptions.first())
                    apply(fresh)
                }
        }

        /** Fresh times for every journey on screen. */
        private fun refreshResults() {
            val shown = local.value.results as? Results.Loaded ?: return
            if (shown.refreshing || shown.itineraries.isEmpty()) return
            local.update { it.copy(results = shown.copy(refreshing = true)) }
            refreshJob =
                viewModelScope.launch {
                    val fresh = journeys.refresh(shown.itineraries, settings.searchOptions.first())
                    apply(fresh)
                }
        }

        /** Puts [fresh] journeys in place of their stale selves, in the results and the detail. */
        private fun apply(fresh: Result<Map<String, Itinerary>>) {
            val at = now()
            val found = fresh.getOrNull().orEmpty()
            local.update { state ->
                val results =
                    (state.results as? Results.Loaded)?.let { loaded ->
                        if (!loaded.refreshing && found.isEmpty()) {
                            loaded
                        } else {
                            loaded.copy(
                                itineraries = loaded.itineraries.map { found[it.key] ?: it },
                                fetchedAt = if (loaded.refreshing && fresh.isSuccess) at else loaded.fetchedAt,
                                refreshing = false,
                                failed = loaded.refreshing && fresh.isFailure,
                            )
                        }
                    } ?: state.results
                val open =
                    state.open?.let { open ->
                        when {
                            found[open.itinerary.key] != null -> {
                                open.copy(
                                    itinerary = found.getValue(open.itinerary.key),
                                    fetchedAt = at,
                                    refreshing = false,
                                    failed = false,
                                    gone = false,
                                )
                            }

                            open.refreshing -> {
                                val gone = fresh.exceptionOrNull() is JourneyRepository.NotRefreshable
                                open.copy(refreshing = false, failed = true, gone = gone)
                            }

                            else -> {
                                open
                            }
                        }
                    }
                state.copy(results = results, open = open)
            }
        }

        private fun choose(place: Place) {
            val target = local.value.placeSearch?.target ?: return
            nearbyJob?.cancel()
            local.update { it.copy(placeSearch = null) }
            changeQuery { query ->
                when (target) {
                    PlaceTarget.From -> {
                        query.copy(from = place)
                    }

                    PlaceTarget.To -> {
                        query.copy(to = place)
                    }

                    is PlaceTarget.Via -> {
                        val vias = query.vias.toMutableList()
                        if (target.index < vias.size) vias[target.index] = place else vias += place
                        query.copy(vias = vias.take(JourneyQuery.MAX_VIAS))
                    }
                }
            }
        }

        /** Changes the search; journeys already on screen are searched again to match. */
        private fun changeQuery(change: (JourneyQuery) -> JourneyQuery) {
            local.update { it.copy(query = change(it.query)) }
            researchIfShown()
        }

        private fun researchIfShown() {
            if (local.value.results != Results.Idle) search()
        }

        /**
         * Looks for other ways on from where the open journey would leave you, to show over it, each
         * set against when it would have got there: the journey stays open, and the search as it was,
         * until one is taken. A via may be behind you by now, so they go.
         */
        private fun replan() {
            val itinerary = local.value.open?.itinerary ?: return
            val at = now()
            val trouble = itinerary.troubleAt(at) ?: return
            val start = itinerary.replanStart(trouble, at)
            val from = start?.stop?.toPlace()
            val query =
                local.value.query.copy(
                    from = from ?: local.value.query.from,
                    vias = emptyList(),
                    time = start?.at?.takeIf { from != null },
                    arriveBy = false,
                )
            val asked =
                Alternatives(
                    from = start?.stop?.name?.takeIf { from != null },
                    after = start?.at?.takeIf { from != null },
                    arriving = itinerary.end.expected,
                    query = query,
                )
            local.update { it.copy(alternatives = asked) }
            alternativesJob?.cancel()
            alternativesJob =
                viewModelScope.launch {
                    val located = locate(query)
                    val page = located?.let { journeys.search(it, settings.searchOptions.first()).getOrNull() }
                    local.update { state ->
                        val still = state.alternatives?.takeIf { it.query == query } ?: return@update state
                        state.copy(
                            alternatives =
                                if (page != null && located != null) {
                                    still.copy(query = located, found = page)
                                } else {
                                    still.copy(failed = true)
                                },
                        )
                    }
                }
        }

        /** Goes on with [itinerary], one of the alternatives: it opens, among the rest of them as results. */
        private fun takeAlternative(itinerary: Itinerary) {
            val alternatives = local.value.alternatives ?: return
            val page = alternatives.found ?: return
            val at = now()
            local.update {
                it.copy(
                    query = alternatives.query,
                    results = Results.Loaded(page.itineraries, page.earlierCursor, page.laterCursor, at),
                    open = OpenJourney(itinerary, at),
                    alternatives = null,
                    tripMaps = emptyList(),
                    watched = null,
                    wholeJourney = false,
                )
            }
            fetchTripsAhead(itinerary)
            swapper.opened(itinerary)
        }

        /** [remembered] puts it in the search history, which a search from halfway along shouldn't be. */
        private fun search(remembered: Boolean = true) {
            val query = local.value.query
            if (!query.isComplete) return
            searchJob?.cancel()
            refreshJob?.cancel()
            local.update { it.copy(results = Results.Loading, open = null) }
            searchJob =
                viewModelScope.launch {
                    val located = locate(query)
                    if (located == null) {
                        local.update { it.copy(results = Results.NoLocation) }
                        return@launch
                    }
                    local.update { it.copy(query = located) }
                    val page = journeys.search(located, settings.searchOptions.first())
                    val at = now()
                    local.update { state ->
                        state.copy(
                            results =
                                page.fold(
                                    { Results.Loaded(it.itineraries, it.earlierCursor, it.laterCursor, at) },
                                    { Results.Failed },
                                ),
                        )
                    }
                    val from = located.from
                    val to = located.to
                    if (remembered && from != null && to != null && !page.getOrNull()?.itineraries.isNullOrEmpty()) {
                        history.record(from, to, at)
                    }
                }
        }

        /** [query] with "My location" put on the map; null when the phone can't tell where it is. */
        private suspend fun locate(query: JourneyQuery): JourneyQuery? {
            if (query.from?.kind != PlaceKind.MyLocation && query.to?.kind != PlaceKind.MyLocation) return query
            val fix = location.current() ?: return null
            return query.copy(from = query.from?.located(fix), to = query.to?.located(fix))
        }

        private fun Place.located(fix: LatLon): Place =
            if (kind ==
                PlaceKind.MyLocation
            ) {
                Place.myLocation(fix)
            } else {
                this
            }

        private fun loadMore(earlier: Boolean) {
            val shown = local.value.results as? Results.Loaded ?: return
            val cursor = (if (earlier) shown.earlierCursor else shown.laterCursor) ?: return
            if (shown.loadingMore) return
            local.update {
                it.copy(results = shown.copy(loadingMore = true, moreEarlier = earlier, moreFailed = false))
            }
            searchJob =
                viewModelScope.launch {
                    val page = journeys.search(local.value.query, settings.searchOptions.first(), cursor)
                    local.update { state ->
                        val current = state.results as? Results.Loaded ?: return@update state
                        val more = page.getOrNull()
                        val merged =
                            when {
                                more == null -> {
                                    current.copy(loadingMore = false, moreFailed = true)
                                }

                                earlier -> {
                                    current.copy(
                                        itineraries = (more.itineraries + current.itineraries).distinctBy { it.key },
                                        earlierCursor = more.earlierCursor,
                                        loadingMore = false,
                                    )
                                }

                                else -> {
                                    current.copy(
                                        itineraries = (current.itineraries + more.itineraries).distinctBy { it.key },
                                        laterCursor = more.laterCursor,
                                        loadingMore = false,
                                    )
                                }
                            }
                        state.copy(results = merged)
                    }
                }
        }

        private companion object {
            const val SESSION = "planner"
            const val SAVE_DELAY_MS = 1_000L
            const val PLACE_SEARCH_DELAY_MS = 250L
            const val MIN_PLACE_TEXT = 2
            val STOPS_STAY_FRESH: Duration = Duration.ofMinutes(2)
        }
    }
