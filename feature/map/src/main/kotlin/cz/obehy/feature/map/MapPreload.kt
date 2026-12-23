package cz.obehy.feature.map

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import cz.obehy.core.data.LocationRepository
import cz.obehy.core.map.MapStart
import cz.obehy.core.map.PreloadLiveMap
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
internal class MapPreloadViewModel
    @Inject
    constructor(
        location: LocationRepository,
        starts: MapStarts,
    ) : ViewModel() {
        private val found = MutableStateFlow<MapStart?>(null)
        val start: StateFlow<MapStart?> = found.asStateFlow()

        init {
            viewModelScope.launch { found.value = starts.around(location.lastKnown()) }
        }
    }

/** Gets the map ready while the user is elsewhere in the app, so that its tab opens with it in place. */
@Composable
fun PreloadMap() {
    PreloadMap(hiltViewModel())
}

@Composable
private fun PreloadMap(viewModel: MapPreloadViewModel) {
    val start by viewModel.start.collectAsStateWithLifecycle()
    PreloadLiveMap(start)
}
