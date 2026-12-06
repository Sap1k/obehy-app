package cz.obehy.core.data

import cz.obehy.core.model.Itinerary
import cz.obehy.core.model.JourneyPage
import cz.obehy.core.model.JourneyQuery
import cz.obehy.core.model.Leg
import cz.obehy.core.model.Place
import cz.obehy.core.model.PlaceKind
import cz.obehy.core.model.SearchOptions
import cz.obehy.core.model.refreshedFrom
import cz.obehy.core.network.motis.MotisApi
import cz.obehy.core.network.motis.legAlternatives
import cz.obehy.core.network.motis.motisPlanRequest
import cz.obehy.core.network.motis.toDomain
import cz.obehy.core.network.motis.toJourneyPage
import cz.obehy.core.network.motis.toRouting
import cz.obehy.core.network.motis.toTrip
import io.ktor.client.plugins.ClientRequestException
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

/** Journey search through the current routing provider. */
@Singleton
class JourneyRepository
    @Inject
    constructor(
        private val motis: MotisApi,
        @param:Named("computation") private val computation: CoroutineDispatcher,
    ) {
        /**
         * Itineraries for [query] (from and to set) with [options]. [cursor] pages to earlier or
         * later results of the same search. A stop the timetable no longer knows (one remembered
         * from an older search) is searched again by its coordinates.
         */
        suspend fun search(
            query: JourneyQuery,
            options: SearchOptions,
            cursor: String? = null,
        ): Result<JourneyPage> =
            withContext(computation) {
                runCatching { plan(query, options, cursor) }.recoverCatching { failure ->
                    val byPosition = query.byPosition()
                    val unknownStop =
                        failure is ClientRequestException &&
                            failure.response.status == HttpStatusCode.NotFound &&
                            byPosition != query
                    if (unknownStop) plan(byPosition, options, cursor) else throw failure
                }
            }

        private suspend fun plan(
            query: JourneyQuery,
            options: SearchOptions,
            cursor: String?,
        ): JourneyPage = motis.plan(motisPlanRequest(query, options, appLanguage(), cursor)).toJourneyPage()

        /** The ends of this search as coordinates; stops in between have to stay stops. */
        private fun JourneyQuery.byPosition(): JourneyQuery = copy(from = from?.asPosition(), to = to?.asPosition())

        private fun Place.asPosition(): Place = if (kind == PlaceKind.Stop) copy(kind = PlaceKind.Address) else this

        /**
         * The latest times of [journeys], by [Itinerary.key], each looked up again (in parallel).
         * A journey whose answer isn't the same journey ([Itinerary.isRefreshedBy]) or that can't
         * be looked up is left out, keeping what it had; the refresh fails only when none worked.
         */
        suspend fun refresh(
            journeys: List<Itinerary>,
            options: SearchOptions,
        ): Result<Map<String, Itinerary>> =
            runCatching {
                withContext(computation) { refreshed(journeys, options) }
            }

        private suspend fun refreshed(
            journeys: List<Itinerary>,
            options: SearchOptions,
        ): Map<String, Itinerary> {
            val language = appLanguage()
            val limit = Semaphore(PARALLEL_REFRESHES)
            val answers =
                coroutineScope {
                    journeys
                        .map { journey ->
                            async {
                                journey to
                                    runCatching {
                                        val id = journey.refreshId
                                        limit.withPermit {
                                            if (id != null) {
                                                motis.refreshItinerary(id, options.toRouting(), language).toDomain()
                                            } else {
                                                rideByRide(journey, language)
                                            }
                                        }
                                    }
                            }
                        }.awaitAll()
                }
            val fresh =
                answers.mapNotNull { (old, new) ->
                    new.getOrNull()?.takeIf(old::isRefreshedBy)?.let {
                        old.key to
                            it
                    }
                }
            if (fresh.isEmpty()) {
                // The server saying no (4xx) to a journey it gave before means it has it no more.
                throw answers.firstNotNullOfOrNull { it.second.exceptionOrNull() }?.takeUnless {
                    it is ClientRequestException
                } ?: NotRefreshable()
            }
            return fresh.toMap()
        }

        /**
         * A journey MOTIS gave no id for (one with a ride swapped, put together from two of its
         * answers) with fresh times all the same: each ride from its trip, looked up again. The walks
         * stay as they were. It fails when a trip no longer calls where it is ridden.
         */
        private suspend fun rideByRide(
            journey: Itinerary,
            language: String?,
        ): Itinerary =
            journey.copy(
                legs =
                    journey.legs.map { leg ->
                        if (leg is Leg.Transit) {
                            val tripId = requireNotNull(leg.tripId) { "no trip to refresh with" }
                            motis.trip(tripId, language).toTrip(tripId)?.let(leg::refreshedFrom)
                                ?: throw NotRefreshable()
                        } else {
                            leg
                        }
                    },
            )

        /**
         * What MOTIS itself offers in place of each ride of [journey], by where the ride is among its
         * legs: rides that fit between the ones around them, as its web app shows under a ride. Each
         * is the legs to put in ([Itinerary.withAlternative]). Empty when the journey can't be looked
         * up again, or comes back as another one.
         */
        suspend fun rideAlternatives(
            journey: Itinerary,
            options: SearchOptions,
        ): Map<Int, List<List<Leg>>> {
            val id = journey.refreshId ?: return emptyMap()
            return runCatching {
                withContext(computation) {
                    val answer = motis.refreshItinerary(id, options.toRouting(), appLanguage(), LEG_ALTERNATIVES)
                    val fresh = answer.toDomain()
                    if (journey.isRefreshedBy(fresh)) {
                        answer.legAlternatives().filterKeys { index ->
                            val ride = journey.legs.getOrNull(index) as? Leg.Transit
                            ride != null && ride.tripId == (fresh.legs[index] as? Leg.Transit)?.tripId
                        }
                    } else {
                        emptyMap()
                    }
                }
            }.getOrDefault(emptyMap())
        }

        /** Every journey came back as something else, or isn't there any more. */
        class NotRefreshable : Exception("the refresh answered with different journeys")

        private companion object {
            /** Journeys looked up at once when refreshing. */
            const val PARALLEL_REFRESHES = 6

            /** Rides offered in place of one, as many as the MOTIS web app shows. */
            const val LEG_ALTERNATIVES = 3
        }
    }
