package cz.obehy.feature.departures

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.obehy.core.data.DeparturesRepository
import cz.obehy.core.data.LocationRepository
import cz.obehy.core.data.SettingsRepository
import cz.obehy.core.model.BoardStop
import cz.obehy.core.model.NearbyBoardStop
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/** What stands where the stops around would be. */
internal enum class NearbyStatus {
    /** Nothing to say: not asked yet, or nothing was found. */
    Hidden,
    Loading,
    Ready,

    /** The app may not read the location: a row offers to allow it. */
    NeedsPermission,

    /** The phone's location is switched off. */
    Off,
}

internal data class DeparturesState(
    val query: String = "",
    /** The stops found for [query]; null until an answer is in. */
    val results: List<BoardStop>? = null,
    val searching: Boolean = false,
    val searchFailed: Boolean = false,
    val favourites: List<BoardStop> = emptyList(),
    val recents: List<BoardStop> = emptyList(),
    val nearby: List<NearbyBoardStop> = emptyList(),
    val nearbyStatus: NearbyStatus = NearbyStatus.Hidden,
    /** The user's stops have been read: an empty screen before that says nothing yet. */
    val loaded: Boolean = false,
) {
    /** Whether the search has taken the screen over from the user's stops. */
    val isSearching: Boolean get() = query.isNotBlank()
}

@HiltViewModel
internal class DeparturesViewModel
    @Inject
    constructor(
        private val saved: SavedStateHandle,
        private val departures: DeparturesRepository,
        private val location: LocationRepository,
        settings: SettingsRepository,
    ) : ViewModel() {
        private val local = MutableStateFlow(DeparturesState(query = saved[QUERY] ?: ""))
        private var searchJob: Job? = null
        private var nearbyJob: Job? = null

        val state: StateFlow<DeparturesState> =
            combine(local, departures.favourites, departures.recents) { state, favourites, recents ->
                state.copy(favourites = favourites, recents = recents, loaded = true)
            }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_AFTER_MS), local.value)

        init {
            if (local.value.isSearching) search(delayed = false)
            viewModelScope.launch { location.allowed.drop(1).collect { loadNearby() } }
            // Another mode's stops come from another source: what was found belongs to the old one.
            viewModelScope.launch {
                settings.settings
                    .map { it.mode to it.routingServer }
                    .distinctUntilChanged()
                    .drop(1)
                    .collect {
                        local.update { it.copy(results = null, nearby = emptyList()) }
                        if (local.value.isSearching) search(delayed = false)
                        loadNearby()
                    }
            }
        }

        fun type(text: String) {
            saved[QUERY] = text
            local.update { it.copy(query = text, searchFailed = false) }
            search(delayed = true)
        }

        fun retrySearch() = search(delayed = false)

        /** The screen is in front: the location may have been allowed or switched on meanwhile. */
        fun shown() {
            location.recheck()
            loadNearby()
        }

        fun unfavourite(stop: BoardStop) {
            viewModelScope.launch { departures.setFavourite(stop, false) }
        }

        fun forget(stop: BoardStop) {
            viewModelScope.launch { departures.forgetRecent(stop) }
        }

        fun clearRecents() {
            viewModelScope.launch { departures.clearRecents() }
        }

        private fun search(delayed: Boolean) {
            searchJob?.cancel()
            val text = local.value.query.trim()
            if (text.length < MIN_QUERY) {
                local.update { it.copy(results = null, searching = false, searchFailed = false) }
                return
            }
            searchJob =
                viewModelScope.launch {
                    if (delayed) delay(TYPING_PAUSE_MS)
                    local.update { it.copy(searching = true, searchFailed = false) }
                    val found = departures.search(text, location.lastKnown())
                    local.update {
                        it.copy(
                            results = found.getOrNull() ?: it.results,
                            searching = false,
                            searchFailed = found.isFailure,
                        )
                    }
                }
        }

        private fun loadNearby() {
            nearbyJob?.cancel()
            nearbyJob =
                viewModelScope.launch {
                    val status =
                        when {
                            !location.allowed.value -> NearbyStatus.NeedsPermission
                            !location.isEnabled() -> NearbyStatus.Off
                            else -> null
                        }
                    if (status != null) {
                        local.update { it.copy(nearbyStatus = status, nearby = emptyList()) }
                        return@launch
                    }
                    // Stops already shown stay while fresher ones come.
                    if (local.value.nearby.isEmpty()) local.update { it.copy(nearbyStatus = NearbyStatus.Loading) }
                    val stops = location.current()?.let { departures.nearby(it).getOrNull() }
                    local.update {
                        when {
                            stops == null && it.nearby.isNotEmpty() -> it
                            stops.isNullOrEmpty() -> it.copy(nearbyStatus = NearbyStatus.Hidden, nearby = emptyList())
                            else -> it.copy(nearbyStatus = NearbyStatus.Ready, nearby = stops)
                        }
                    }
                }
        }

        private companion object {
            const val QUERY = "query"
            const val MIN_QUERY = 2
            const val TYPING_PAUSE_MS = 250L
            const val STOP_AFTER_MS = 5_000L
        }
    }
