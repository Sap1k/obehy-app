package cz.obehy.feature.planner

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.obehy.core.data.PinnedRouteRepository
import cz.obehy.core.data.SavedJourneyRepository
import cz.obehy.core.data.SettingsRepository
import cz.obehy.core.model.Experiment
import cz.obehy.core.model.Itinerary
import cz.obehy.core.model.JourneyQuery
import cz.obehy.core.model.PinnedRoute
import cz.obehy.core.model.Place
import cz.obehy.core.model.SavedJourney
import cz.obehy.core.model.Suggestion
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant
import javax.inject.Inject

/** What the user kept for the planner: journeys and routes. */
data class SavedState(
    /** Saved journeys still ahead or under way, the next to leave first. */
    val upcoming: List<SavedJourney> = emptyList(),
    /** The last few that are over, the latest first. */
    val earlier: List<SavedJourney> = emptyList(),
    /** Routes pinned above the suggestions, in the order they were pinned. */
    val pinned: List<PinnedRoute> = emptyList(),
    /** The keys of every saved journey, those over and no longer listed too. */
    val keys: Set<String> = emptySet(),
    /** Which of [Experiment.ShareCard]'s pictures a journey is shared as. */
    val shareCard: String = Experiment.ShareCard.variants.first(),
) {
    fun isSaved(itinerary: Itinerary): Boolean = itinerary.key in keys

    /** The pinned route this search is for, if it is one. */
    fun pinOf(query: JourneyQuery): PinnedRoute? = pinned.firstOrNull { it.joins(query.from, query.to) }

    /** [suggestions] without the routes already pinned above them. */
    fun notPinned(suggestions: List<Suggestion>): List<Suggestion> =
        suggestions.filter { suggestion -> pinned.none { it.joins(suggestion.from, suggestion.to) } }
}

/** The journeys saved and the routes pinned, for the planner's start and a journey's screen. */
@HiltViewModel
class SavedViewModel
    @Inject
    constructor(
        private val journeys: SavedJourneyRepository,
        private val routes: PinnedRouteRepository,
        settings: SettingsRepository,
    ) : ViewModel() {
        /** The clock; tests set their own. */
        internal var now: () -> Instant = Instant::now

        /** Bumped when the app comes back: journeys end as time goes by. */
        private val moment = MutableStateFlow(0)

        val state: StateFlow<SavedState> =
            combine(journeys.journeys, routes.routes, settings.settings, moment) { saved, pinned, settings, _ ->
                val at = now()
                val (over, ahead) = saved.partition { it.isOver(at) }
                SavedState(
                    upcoming = ahead.sortedBy { it.itinerary.start.expected },
                    earlier = over.sortedByDescending { it.itinerary.end.expected }.take(EARLIER_SHOWN),
                    pinned = pinned,
                    keys = saved.mapTo(mutableSetOf()) { it.key },
                    shareCard = settings.variant(Experiment.ShareCard),
                )
            }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_AFTER_MS), SavedState())

        init {
            viewModelScope.launch { journeys.prune(now()) }
        }

        /** The app came back: what was ahead may be over by now. */
        fun tick() = moment.update { it + 1 }

        /** Saves the open journey, or lets go of it if it's saved. */
        fun toggle(
            open: OpenJourney,
            query: JourneyQuery,
        ) {
            viewModelScope.launch {
                if (journeys.journeys.first().any { it.key == open.itinerary.key }) {
                    journeys.remove(open.itinerary.key)
                } else {
                    journeys.save(open.itinerary, query.from, query.to, open.fetchedAt, now())
                }
            }
        }

        fun remove(journey: SavedJourney) {
            viewModelScope.launch { journeys.remove(journey.key) }
        }

        /** Undoes [remove]. */
        fun restore(journey: SavedJourney) {
            viewModelScope.launch { journeys.restore(journey) }
        }

        /** The open journey as it is now: if it's saved, the saved copy keeps up with it. */
        fun keep(open: OpenJourney) {
            viewModelScope.launch { journeys.refreshed(open.itinerary, open.fetchedAt) }
        }

        /** Pins the route [from] → [to], or unpins it if it's pinned. */
        fun togglePin(
            from: Place,
            to: Place,
        ) {
            viewModelScope.launch {
                val pinned = routes.routes.first().firstOrNull { it.joins(from, to) }
                if (pinned != null) routes.unpin(pinned) else routes.pin(from, to, now())
            }
        }

        fun unpin(route: PinnedRoute) {
            viewModelScope.launch { routes.unpin(route) }
        }

        private companion object {
            const val STOP_AFTER_MS = 5_000L

            /** Journeys that are over still shown: enough to find yesterday's again. */
            const val EARLIER_SHOWN = 3
        }
    }
