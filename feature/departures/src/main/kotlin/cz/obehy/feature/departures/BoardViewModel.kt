package cz.obehy.feature.departures

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.obehy.core.data.DeparturesRepository
import cz.obehy.core.model.BoardSide
import cz.obehy.core.model.BoardStop
import cz.obehy.core.model.MapMode
import cz.obehy.core.model.StopBoard
import cz.obehy.core.model.StopDeparture
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import java.time.Instant
import javax.inject.Inject

/** A stop's board as its screen shows it: which way it looks, from when, and what is picked out of it. */
internal data class BoardState(
    val stop: BoardStop,
    val favourite: Boolean = false,
    val side: BoardSide = BoardSide.Departures,
    /** When the board starts; null: now. */
    val from: Instant? = null,
    val board: StopBoard? = null,
    val failed: Boolean = false,
    /** The user pulled for fresh rows and they're on their way. */
    val refreshing: Boolean = false,
    val loadingMore: Boolean = false,
    /** The rows after the last were asked for and didn't come. */
    val moreFailed: Boolean = false,
    /** The kinds of transport picked; none: all of them. */
    val modes: Set<MapMode> = emptySet(),
    /** The platform or stand picked; null: all of them. */
    val platform: String? = null,
) {
    /** The kinds of transport on the board, when there is more than one to pick from. */
    val modeChoices: List<MapMode> =
        board
            ?.departures
            ?.mapTo(sortedSetOf()) { MapMode.of(it.mode) }
            ?.takeIf { it.size > 1 }
            ?.toList()
            .orEmpty()

    private val pickedModes: Set<MapMode> = modes.intersect(modeChoices.toSet())

    private val ofModes: List<StopDeparture> =
        board?.departures.orEmpty().filter { pickedModes.isEmpty() || MapMode.of(it.mode) in pickedModes }

    /** The platforms or stands of the rows of the picked kinds, when they are few enough to pick from. */
    val platformChoices: List<String> =
        ofModes
            .mapNotNullTo(mutableSetOf()) { it.platform }
            .takeIf { it.size in 2..MAX_PLATFORM_CHOICES }
            ?.sortedWith(compareBy({ it.toIntOrNull() ?: Int.MAX_VALUE }, { it }))
            .orEmpty()

    val pickedPlatform: String? = platform?.takeIf { it in platformChoices }

    val pickedModeSet: Set<MapMode> get() = pickedModes

    /** The rows to show: the board's, less what the filters leave out. */
    val rows: List<StopDeparture> = ofModes.filter { pickedPlatform == null || it.platform == pickedPlatform }

    val filtered: Boolean get() = pickedModes.isNotEmpty() || pickedPlatform != null

    /** Whether there is anything after the last row to ask for. */
    val hasLater: Boolean get() = board?.next != null || board?.until != null

    private companion object {
        /** More platforms than this (a big station) and the chips would be a board of their own. */
        const val MAX_PLATFORM_CHOICES = 6
    }
}

@HiltViewModel
internal class BoardViewModel
    @Inject
    constructor(
        private val saved: SavedStateHandle,
        private val departures: DeparturesRepository,
    ) : ViewModel() {
        private val stop = BoardRoute.stopOf(requireNotNull(saved[BoardRoute.STOP]) { "a board without its stop" })
        private val local =
            MutableStateFlow(
                BoardState(
                    stop,
                    side = BoardSide.entries.firstOrNull { it.name == saved[SIDE] } ?: BoardSide.Departures,
                    from = saved.get<Long>(FROM)?.let(Instant::ofEpochMilli),
                    modes =
                        saved
                            .get<String>(MODES)
                            .orEmpty()
                            .split(",")
                            .mapNotNullTo(mutableSetOf()) { name -> MapMode.entries.firstOrNull { it.name == name } },
                    platform = saved[PLATFORM],
                ),
            )
        private var loading: Job? = null

        val state: StateFlow<BoardState> = local.asStateFlow()

        init {
            viewModelScope.launch { departures.opened(stop) }
            viewModelScope.launch {
                departures.isFavourite(stop).collect { on ->
                    local.update { it.copy(favourite = on) }
                }
            }
            load()
        }

        /** The board from its start, in place of whatever is shown. */
        fun load() {
            loading?.cancel()
            local.update { it.copy(failed = false, loadingMore = false, moreFailed = false) }
            loading =
                viewModelScope.launch {
                    val asked = local.value
                    val board = runCatchingNotCancelled { departures.board(stop, asked.side, asked.from) }
                    local.update {
                        it.copy(
                            board = board.getOrNull()?.tidy() ?: it.board,
                            failed = board.isFailure,
                            refreshing = false,
                        )
                    }
                }
        }

        /**
         * The rows shown, asked again; [asked] when the user pulled for them, not the screen's own
         * timer. A board that failed to come is tried again; a failed refresh leaves the rows be.
         */
        fun refresh(asked: Boolean = true) {
            val shown = local.value.board
            if (shown == null) {
                if (asked || local.value.failed) load()
                return
            }
            if (loading?.isActive == true) return
            local.update { it.copy(refreshing = asked) }
            loading =
                viewModelScope.launch {
                    val now = local.value
                    val rows =
                        shown.departures.size.coerceIn(
                            DeparturesRepository.PAGE_ROWS,
                            DeparturesRepository.MAX_ROWS,
                        )
                    val fresh = runCatchingNotCancelled { departures.board(stop, now.side, now.from, rows = rows) }
                    local.update { it.copy(board = fresh.getOrNull()?.tidy() ?: it.board, refreshing = false) }
                }
        }

        fun show(side: BoardSide) {
            if (side == local.value.side) return
            saved[SIDE] = side.name
            local.update { it.copy(side = side, board = null) }
            load()
        }

        /** Starts the board at [time]; null: now. */
        fun startAt(time: Instant?) {
            saved[FROM] = time?.toEpochMilli()
            local.update { it.copy(from = time, board = null) }
            load()
        }

        /**
         * The rows after the last: more of this board while it may grow, then (or where the source
         * has no more for this stretch) the board moves on to start where it ended.
         */
        fun later() {
            val board = local.value.board ?: return
            if (loading?.isActive == true) return
            val cursor = board.next
            if (cursor == null ||
                board.departures.size + DeparturesRepository.PAGE_ROWS > DeparturesRepository.MAX_ROWS
            ) {
                val start =
                    if (cursor != null) {
                        board.departures
                            .lastOrNull()
                            ?.time
                            ?.scheduled
                    } else {
                        board.until
                    }
                start?.let(::startAt)
                return
            }
            local.update { it.copy(loadingMore = true, moreFailed = false) }
            loading =
                viewModelScope.launch {
                    var from: String = cursor
                    while (true) {
                        val now = local.value
                        val more =
                            runCatchingNotCancelled {
                                departures.board(
                                    stop,
                                    now.side,
                                    now.from,
                                    from,
                                )
                            }.getOrNull()
                        val joined =
                            local.updateAndGet { state ->
                                val shown = state.board ?: return@updateAndGet state
                                val board =
                                    more?.let {
                                        shown.copy(
                                            departures = shown.departures + it.departures,
                                            next = it.next,
                                            until = it.until,
                                        )
                                    }
                                state.copy(board = board?.tidy() ?: shown, moreFailed = more == null)
                            }
                        // A page may hold nothing the filters let through: the next is asked for, so
                        // asking for later rows always brings some while the board may still grow.
                        val board = joined.board
                        val next = board?.next
                        val quiet = more != null && joined.filtered && joined.rows.size == now.rows.size
                        val grows =
                            board != null &&
                                board.departures.size + DeparturesRepository.PAGE_ROWS <= DeparturesRepository.MAX_ROWS
                        if (!quiet || next == null || !grows) break
                        from = next
                    }
                    local.update { it.copy(loadingMore = false) }
                }
        }

        fun toggle(mode: MapMode) {
            local.update { state ->
                val picked = state.pickedModeSet
                state.copy(modes = if (mode in picked) picked - mode else picked + mode)
            }
            saved[MODES] = local.value.modes.joinToString(",") { it.name }
        }

        fun pick(platform: String?) {
            saved[PLATFORM] = platform
            local.update { it.copy(platform = platform) }
        }

        fun showAll() {
            saved[MODES] = ""
            saved[PLATFORM] = null
            local.update { it.copy(modes = emptySet(), platform = null) }
        }

        fun toggleFavourite() {
            val on = !local.value.favourite
            viewModelScope.launch { departures.setFavourite(stop, on) }
        }

        private companion object {
            const val SIDE = "side"
            const val FROM = "from"
            const val MODES = "modes"
            const val PLATFORM = "platform"
        }
    }

/** This board with each row once: pages can overlap by a row, and a list needs every key to be its own. */
internal fun StopBoard.tidy(): StopBoard {
    val seen = mutableSetOf<String>()
    return copy(departures = departures.filter { it.key.isEmpty() || seen.add(it.key) })
}

private inline fun <T> runCatchingNotCancelled(block: () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }
