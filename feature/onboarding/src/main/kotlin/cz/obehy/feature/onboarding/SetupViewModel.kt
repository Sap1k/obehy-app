package cz.obehy.feature.onboarding

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.obehy.core.data.DeparturesRepository
import cz.obehy.core.data.SearchHistoryRepository
import cz.obehy.core.data.SettingsRepository
import cz.obehy.core.model.AppMode
import cz.obehy.core.model.AppSettings
import cz.obehy.core.model.Experiment
import cz.obehy.core.model.ThemeMode
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** The mode, chosen at first start, and what the settings change. */
@HiltViewModel
class SetupViewModel
    @Inject
    constructor(
        private val settings: SettingsRepository,
        private val history: SearchHistoryRepository,
        private val departures: DeparturesRepository,
    ) : ViewModel() {
        val state: StateFlow<AppSettings> =
            settings.settings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())

        fun choose(mode: AppMode) {
            viewModelScope.launch { settings.setMode(mode) }
        }

        fun choose(theme: ThemeMode) {
            viewModelScope.launch { settings.setTheme(theme) }
        }

        fun choose(
            experiment: Experiment,
            variant: String,
        ) {
            viewModelScope.launch { settings.setVariant(experiment, variant) }
        }

        /**
         * Forgets what was looked for: journey searches (recent places, suggested journeys) and the
         * stops whose boards were opened. What the user kept on purpose stays: saved journeys,
         * pinned routes and favourite stops.
         */
        fun clearHistory() {
            viewModelScope.launch {
                history.clear()
                departures.forgetRecents()
            }
        }

        /** Ends onboarding; the app then shows its main screens. */
        fun finishOnboarding() {
            viewModelScope.launch { settings.finishOnboarding() }
        }
    }
