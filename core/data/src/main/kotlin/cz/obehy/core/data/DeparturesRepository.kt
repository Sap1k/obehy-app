package cz.obehy.core.data

import cz.obehy.core.model.AppMode
import cz.obehy.core.model.AppSettings
import cz.obehy.core.model.BoardSide
import cz.obehy.core.model.BoardSource
import cz.obehy.core.model.BoardStop
import cz.obehy.core.model.LatLon
import cz.obehy.core.model.LiveMapSource
import cz.obehy.core.model.NearbyBoardStop
import cz.obehy.core.model.Place
import cz.obehy.core.model.StopBoard
import cz.obehy.core.network.motis.MotisApi
import cz.obehy.core.network.obehy.ObehyApi
import cz.obehy.core.network.obehy.ObehyStops
import cz.obehy.core.network.obehy.allModes
import cz.obehy.core.network.obehy.toBoardStops
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.time.Instant
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

/**
 * The departures tab's stops and boards, from the sources the mode has. With Oběhy, Czech stops
 * and their boards are Oběhy's; beside Transitous, stops abroad come from it too. Without Oběhy,
 * everything is the routing server's, and Oběhy is never asked. Favourite and recently opened
 * stops are kept on the phone, each with the source its ID belongs to.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class DeparturesRepository
    @Inject
    constructor(
        private val obehy: ObehyApi,
        private val motis: MotisApi,
        private val places: PlaceRepository,
        private val live: LiveMapRepository,
        private val settings: SettingsRepository,
        private val store: SavedStopStore,
        @param:Named("computation") private val computation: CoroutineDispatcher,
    ) {
        /** The starred stops of the sources in use, in the order they were starred. */
        val favourites: Flow<List<BoardStop>> =
            kept(SavedStopKind.Favourite).map { stops -> stops.sortedBy { it.at }.map { it.stop } }

        /** The stops whose boards were opened lately, the latest first, the starred ones left out. */
        val recents: Flow<List<BoardStop>> =
            combine(kept(SavedStopKind.Recent), favourites) { recent, starred ->
                val keys = starred.mapTo(mutableSetOf()) { it.source to it.id }
                recent.map { it.stop }.filter { (it.source to it.id) !in keys }
            }

        /** Whether [stop] is starred. */
        fun isFavourite(stop: BoardStop): Flow<Boolean> =
            favourites
                .map { stops ->
                    stops.any { it.source == stop.source && it.id == stop.id }
                }.distinctUntilChanged()

        suspend fun setFavourite(
            stop: BoardStop,
            favourite: Boolean,
            at: Instant = Instant.now(),
        ) {
            val provider = provider(stop.source, settings.current())
            if (favourite) {
                store.put(SavedStopKind.Favourite, provider, stop, at)
            } else {
                store.remove(SavedStopKind.Favourite, provider, stop.id)
            }
        }

        /** Remembers that [stop]'s board was opened. */
        suspend fun opened(
            stop: BoardStop,
            at: Instant = Instant.now(),
        ) {
            val provider = provider(stop.source, settings.current())
            store.put(SavedStopKind.Recent, provider, stop, at)
            store.trim(SavedStopKind.Recent, provider, KEPT_RECENTS)
        }

        suspend fun forgetRecent(stop: BoardStop) =
            store.remove(SavedStopKind.Recent, provider(stop.source, settings.current()), stop.id)

        suspend fun clearRecents() = store.clear(SavedStopKind.Recent, providers(settings.current()))

        /** Forgets every board opened, in whichever mode: what Settings' clearing of the history does. */
        suspend fun forgetRecents() = store.clearAll(SavedStopKind.Recent)

        /**
         * Stops matching [text]. Oběhy's come first, the bigger ones before the smaller (its search
         * has no order of its own beyond the name); beside Transitous, the stops abroad follow.
         * One source failing leaves the other's; both failing is a failure.
         */
        suspend fun search(
            text: String,
            near: LatLon? = null,
        ): Result<List<BoardStop>> =
            runCatchingNotCancelled {
                withContext(computation) {
                    val mode = settings.current().mode
                    coroutineScope {
                        val czech =
                            if (mode?.usesObehy == true) {
                                async { runCatchingNotCancelled { rankStops(obehy.searchStops(text.trim())) } }
                            } else {
                                null
                            }
                        val routed =
                            when (mode) {
                                AppMode.Obehy -> {
                                    null
                                }

                                AppMode.TransitousEnriched -> {
                                    async {
                                        runCatchingNotCancelled {
                                            motisStops(
                                                text,
                                                near,
                                                abroad = true,
                                            )
                                        }
                                    }
                                }

                                else -> {
                                    async { runCatchingNotCancelled { motisStops(text, near, abroad = false) } }
                                }
                            }
                        val answers = listOfNotNull(czech?.await(), routed?.await())
                        if (answers.all { it.isFailure }) throw answers.first().exceptionOrNull()!!
                        answers.flatMap { it.getOrDefault(emptyList()) }.take(MAX_RESULTS)
                    }
                }
            }

        /** The closest stops to [at], nearest first. */
        suspend fun nearby(at: LatLon): Result<List<NearbyBoardStop>> =
            runCatchingNotCancelled {
                withContext(computation) {
                    val czech =
                        if (settings.current().mode?.usesObehy == true) {
                            val near = at.rounded()
                            runCatchingNotCancelled {
                                obehy
                                    .stopsNear("${near.lat},${near.lon}", NEAR_METRES, MAX_NEARBY)
                                    .toBoardStops()
                                    .map { NearbyBoardStop(it, it.position.metresTo(at).toInt()) }
                                    .sortedBy { it.metres }
                            }
                        } else {
                            null
                        }
                    val found = czech?.getOrNull().orEmpty()
                    when {
                        found.isNotEmpty() -> {
                            found
                        }

                        // Nothing of Oběhy's here (abroad), or no Oběhy: the routing server's stops.
                        settings.current().mode != AppMode.Obehy -> {
                            places.nearby(at).getOrThrow().map { NearbyBoardStop(it.place.toBoardStop(), it.metres) }
                        }

                        else -> {
                            czech?.getOrThrow().orEmpty()
                        }
                    }
                }
            }

        /**
         * [stop]'s departures or arrivals ([side]): [rows] of them, from [cursor] on (a board's
         * `next`), else from [from], else from now. An Oběhy station and the stop in front of it
         * are one board.
         */
        suspend fun board(
            stop: BoardStop,
            side: BoardSide,
            from: Instant? = null,
            cursor: String? = null,
            rows: Int = PAGE_ROWS,
        ): StopBoard {
            // A stop kept from another mode: the mode without Oběhy never asks it anything.
            check(
                stop.source != BoardSource.Obehy || settings.current().mode?.usesObehy == true,
            ) { "no Oběhy in this mode" }
            return live.board(
                stop.toLiveStop(),
                if (stop.source == BoardSource.Obehy) LiveMapSource.Obehy else LiveMapSource.Railviz,
                side,
                cursor,
                rows,
                from,
                group = true,
            )
        }

        private fun kept(kind: SavedStopKind): Flow<List<SavedStop>> =
            settings.settings
                .map(::providers)
                .distinctUntilChanged()
                .flatMapLatest { store.stops(kind, it) }

        private suspend fun motisStops(
            text: String,
            near: LatLon?,
            abroad: Boolean,
        ): List<BoardStop> {
            val bias = near?.rounded()?.let { "${it.lat},${it.lon}" } ?: CZECHIA_CENTRE
            val matches = motis.geocode(text.trim(), appLanguage(), stopsOnly = true, bias)
            // Beside Oběhy, the Czech stops are Oběhy's.
            return mergeDuplicateStops(if (abroad) matches.filter { it.country?.uppercase() != CZECHIA } else matches)
                .map { it.toBoardStop() }
        }

        companion object {
            /** A board's page. */
            const val PAGE_ROWS = 30

            /** The longest board asked for in one go (Oběhy's limit). */
            const val MAX_ROWS = ObehyApi.DEPARTURES_LIMIT_MAX

            private const val KEPT_RECENTS = 8
            private const val MAX_RESULTS = 25
            private const val MAX_NEARBY = 6
            private const val NEAR_METRES = 1_500
            private const val CZECHIA = "CZ"
            private const val CZECHIA_CENTRE = "49.8,15.5"

            /** What Oběhy's stops are kept under, whichever routing server is in use. */
            internal const val OBEHY_PROVIDER = "obehy-api"

            /** The provider [source]'s stops are kept under. */
            internal fun provider(
                source: BoardSource,
                settings: AppSettings,
            ): String = if (source == BoardSource.Obehy) OBEHY_PROVIDER else settings.routingServer

            /** The providers whose stops the mode in use can open. */
            internal fun providers(settings: AppSettings): List<String> =
                when (settings.mode) {
                    AppMode.Obehy -> listOf(OBEHY_PROVIDER)
                    AppMode.TransitousEnriched -> listOf(OBEHY_PROVIDER, settings.routingServer)
                    else -> listOf(settings.routingServer)
                }
        }
    }

/**
 * Oběhy's matches, those serving more kinds of transport first (a station with the stop in front
 * of it counts whole): its search orders by name alone, and a hub is what is usually meant.
 */
internal fun rankStops(found: ObehyStops): List<BoardStop> {
    val weight = found.stops.associate { it.locationId to it.allModes().size }
    return found.toBoardStops().sortedByDescending { weight[it.id] ?: 0 }
}

private fun Place.toBoardStop(): BoardStop = BoardStop(BoardSource.Motis, id, name, area, lat, lon, modes)
