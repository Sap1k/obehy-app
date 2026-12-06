package cz.obehy.feature.trip

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import cz.obehy.core.data.SettingsRepository
import cz.obehy.core.data.TripRepository
import cz.obehy.core.data.TripRequest
import cz.obehy.core.model.Composition
import cz.obehy.core.model.CompositionStatus
import cz.obehy.core.model.Experiment
import cz.obehy.core.model.HistoryLoad
import cz.obehy.core.model.TripDetail
import cz.obehy.core.model.TripInfo
import cz.obehy.core.model.TripRef
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

/** How many pending answers to wait through, about a minute at the API's pace, as the web does. */
private const val COMPOSITION_PATIENCE = 20
private const val COMPOSITION_DEFAULT_WAIT_S = 3L
private const val MILLIS_PER_SECOND = 1_000L

/** How long a trip opening with nothing to show waits for Oběhy's details before showing without them. */
private const val DETAILS_GRACE_MS = 1_500L

internal data class TripState(
    /** What tells this trip from any other: its shared elements are keyed by it. */
    val key: String,
    val title: String,
    val trip: TripDetail? = null,
    val composition: Composition? = null,
    /** The user asked for fresh times and they're on their way. */
    val refreshing: Boolean = false,
    val failed: Boolean = false,
    /** The maps stay on the vehicle. */
    val following: Boolean = false,
    val history: HistoryLoad = HistoryLoad.NotAsked,
    /** How the history is drawn (`Experiment.DelayHistory`). */
    val historyVariant: String = Experiment.DelayHistory.variants.first(),
)

@HiltViewModel
internal class TripViewModel
    @Inject
    constructor(
        saved: SavedStateHandle,
        private val trips: TripRepository,
        settings: SettingsRepository,
    ) : ViewModel() {
        private val route = saved.toRoute<TripRoute>()

        /** A ride on a journey: MOTIS's trip, Oběhy's details on top. Null for a trip a board named. */
        private val request =
            route.motisTripId
                ?.takeIf {
                    route.near == null
                }?.let { TripRequest(it, route.fromStopId, route.toStopId) }
        private val ahead = request?.let(trips::fetchedAhead)
        private val local = MutableStateFlow(TripState(route.key, route.title, trip = ahead))
        private var composition: Job? = null
        private var updating = false

        val state: StateFlow<TripState> = local.asStateFlow()

        init {
            load()
            viewModelScope.launch {
                settings.settings.collect { now ->
                    local.update { it.copy(historyVariant = now.variant(Experiment.DelayHistory)) }
                }
            }
        }

        /** The plain trip unless it's here already, then what's only known once a trip is opened. */
        fun load() {
            local.update { it.copy(failed = false) }
            if (request == null) {
                loadOpened()
                return
            }
            viewModelScope.launch {
                val plain = trips.plain(request).getOrNull()
                if (plain == null) {
                    local.update { it.copy(failed = true) }
                    return@launch
                }
                val detailed =
                    if (local.value.trip == null) {
                        // Nothing on screen yet: Oběhy's details get a moment to come, so the trip
                        // opens once, whole, rather than jumping about as they land in it.
                        val details = async { trips.withDetails(plain, request) }
                        withTimeoutOrNull(DETAILS_GRACE_MS) { details.await() }
                            ?: run {
                                local.update { it.copy(trip = plain) }
                                details.await()
                            }
                    } else {
                        local.update { it.copy(trip = plain) }
                        trips.withDetails(plain, request)
                    }
                local.update { it.copy(trip = detailed) }
                val info = detailed.info
                when {
                    info == null -> if (plain === ahead) refresh(asked = false)
                    info.hasComposition -> watchComposition(info)
                }
            }
        }

        /** A trip a board named, whole from the board's own source, ridden from the board's stop. */
        private fun loadOpened() {
            val ref = route.ref
            viewModelScope.launch {
                val opened = ref?.let { trips.opened(it).getOrNull() }?.boardingAt(route.nearPosition)
                local.update { it.copy(trip = opened ?: it.trip, failed = opened == null && it.trip == null) }
                opened?.info?.takeIf { it.hasComposition }?.let(::watchComposition)
            }
        }

        /** Fresh times; [asked] when the user pulled for them, not the screen's own timer. */
        fun refresh(asked: Boolean = true) {
            val trip = local.value.trip ?: return
            if (updating) return
            updating = true
            local.update { it.copy(refreshing = asked) }
            viewModelScope.launch {
                val fresh =
                    if (request != null) {
                        trips.refresh(trip, request.motisTripId).getOrNull()
                    } else {
                        route.ref?.let { trips.opened(it).getOrNull() }?.boardingAt(route.nearPosition)
                    }
                updating = false
                local.update { it.copy(trip = fresh ?: it.trip, refreshing = false) }
            }
        }

        /** Where the vehicles are, on its own: a map following one wants this more often than fresh times. */
        fun refreshPositions() {
            val trip = local.value.trip ?: return
            viewModelScope.launch {
                val fresh = trips.positions(trip)
                local.update { state -> state.copy(trip = state.trip?.copy(info = fresh.info)) }
            }
        }

        /** The trip's past delays, once its history comes on screen; asked again after a failure. */
        fun loadHistory() {
            val trip = local.value.trip ?: return
            val info = trip.info ?: return
            if (local.value.history is HistoryLoad.Loading || local.value.history is HistoryLoad.Loaded) return
            local.update { it.copy(history = HistoryLoad.Loading) }
            // A trip a board named is ridden from the board's stop, so that's where its history starts
            // too. Only Oběhy's own trips name their stops the way the history is asked for.
            val boarding =
                info.boardingLocationId
                    ?: trip.boarded
                        ?.first
                        ?.takeIf { it > 0 && route.ref is TripRef.Obehy }
                        ?.let {
                            trip.stops
                                .getOrNull(it)
                                ?.call
                                ?.stopId
                        }
            viewModelScope.launch {
                val asked = info.copy(boardingLocationId = boarding)
                val load = trips.history(asked).fold({ HistoryLoad.Loaded(it) }, { HistoryLoad.Failed })
                local.update { it.copy(history = load) }
            }
        }

        fun follow(following: Boolean) = local.update { it.copy(following = following) }

        /** The API asks its source lazily: an answer on its way is asked for again at its pace. */
        private fun watchComposition(info: TripInfo) {
            composition?.cancel()
            composition =
                viewModelScope.launch {
                    repeat(COMPOSITION_PATIENCE) {
                        val answer = trips.composition(info).getOrNull()
                        local.update { it.copy(composition = answer ?: it.composition) }
                        if (answer == null || !answer.checking) return@launch
                        delay((answer.retryAfterSeconds?.toLong() ?: COMPOSITION_DEFAULT_WAIT_S) * MILLIS_PER_SECOND)
                    }
                    // Given up: an older answer still shows, a mere placeholder doesn't.
                    local.update { state ->
                        state.copy(
                            composition = state.composition?.takeUnless { it.status == CompositionStatus.Pending },
                        )
                    }
                }
        }
    }
