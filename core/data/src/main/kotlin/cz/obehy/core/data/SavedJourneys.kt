package cz.obehy.core.data

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import cz.obehy.core.model.Itinerary
import cz.obehy.core.model.Place
import cz.obehy.core.model.SavedJourney
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import java.time.Duration
import java.time.Instant
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

/** Where saved journeys are kept, per routing provider: only the server that planned one can refresh it. */
interface SavedJourneyStore {
    /** The provider's journeys, the earliest to leave first. */
    fun journeys(provider: String): Flow<List<SavedJourney>>

    /** Keeps [journey], in place of the one with its key if there is one. */
    suspend fun put(
        provider: String,
        journey: SavedJourney,
    )

    suspend fun remove(
        provider: String,
        key: String,
    )

    /** Drops every journey that was over before [arrivedBefore]. */
    suspend fun prune(arrivedBefore: Instant)
}

/**
 * The journeys the user saved, on this phone only, whole: they open without a connection, and a
 * refresh puts the latest times in their place. Switching server shows that server's journeys.
 * One that's been over for a week goes.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class SavedJourneyRepository
    @Inject
    constructor(
        private val store: SavedJourneyStore,
        private val settings: SettingsRepository,
    ) {
        val journeys: Flow<List<SavedJourney>> =
            settings.settings
                .map { it.routingServer }
                .distinctUntilChanged()
                .flatMapLatest { store.journeys(it) }

        /** Keeps [itinerary], searched [from] → [to], as it was at [fetchedAt]. */
        suspend fun save(
            itinerary: Itinerary,
            from: Place?,
            to: Place?,
            fetchedAt: Instant,
            at: Instant = Instant.now(),
        ) {
            store.put(settings.current().routingServer, SavedJourney(itinerary, from, to, at, fetchedAt))
            store.prune(at - KEPT_AFTER)
        }

        /** Puts back a [journey] that was removed, as it was. */
        suspend fun restore(journey: SavedJourney) = store.put(settings.current().routingServer, journey)

        suspend fun remove(key: String) = store.remove(settings.current().routingServer, key)

        /**
         * [fresh] is a saved journey with newer times, as of [at]: the saved copy takes them. Nothing
         * happens when it isn't saved.
         */
        suspend fun refreshed(
            fresh: Itinerary,
            at: Instant,
        ) {
            val saved = journeys.first().firstOrNull { it.key == fresh.key } ?: return
            if (saved.itinerary == fresh) return
            store.put(settings.current().routingServer, saved.copy(itinerary = fresh, fetchedAt = at))
        }

        /** Lets go of what's long over at [now]. */
        suspend fun prune(now: Instant = Instant.now()) = store.prune(now - KEPT_AFTER)

        private companion object {
            /** How long a journey stays after it's over: long enough to look back at last week's. */
            val KEPT_AFTER: Duration = Duration.ofDays(7)
        }
    }

@Entity(tableName = "saved_journey", primaryKeys = ["provider", "journey_key"])
internal data class SavedJourneyEntity(
    val provider: String,
    @ColumnInfo(name = "journey_key") val key: String,
    /** When it leaves and arrives by the timetable, epoch milliseconds. */
    val departs: Long,
    val arrives: Long,
    /** The whole [SavedJourney] as JSON. */
    val journey: String,
)

@Dao
internal interface SavedJourneyDao {
    @Query("SELECT * FROM saved_journey WHERE provider = :provider ORDER BY departs, journey_key")
    fun journeys(provider: String): Flow<List<SavedJourneyEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(journey: SavedJourneyEntity)

    @Query("DELETE FROM saved_journey WHERE provider = :provider AND journey_key = :key")
    suspend fun remove(
        provider: String,
        key: String,
    )

    @Query("DELETE FROM saved_journey WHERE arrives < :arrivedBefore")
    suspend fun prune(arrivedBefore: Long)
}

@Singleton
internal class RoomSavedJourneyStore
    @Inject
    constructor(
        private val dao: SavedJourneyDao,
        @param:Named("computation") private val computation: CoroutineDispatcher,
    ) : SavedJourneyStore {
        override fun journeys(provider: String): Flow<List<SavedJourney>> =
            dao.journeys(provider).map { rows -> rows.mapNotNull { it.toSaved() } }.flowOn(computation)

        override suspend fun put(
            provider: String,
            journey: SavedJourney,
        ) = dao.put(journey.toEntity(provider))

        override suspend fun remove(
            provider: String,
            key: String,
        ) = dao.remove(provider, key)

        override suspend fun prune(arrivedBefore: Instant) = dao.prune(arrivedBefore.toEpochMilli())
    }

internal fun SavedJourney.toEntity(provider: String) =
    SavedJourneyEntity(
        provider = provider,
        key = key,
        departs = itinerary.start.scheduled.toEpochMilli(),
        arrives = itinerary.end.scheduled.toEpochMilli(),
        journey = SavedJson.encodeToString(SavedJourney.serializer(), this),
    )

/** The journey in a row, or null when another version of the app wrote it in a way this one can't read. */
internal fun SavedJourneyEntity.toSaved(): SavedJourney? =
    try {
        SavedJson.decodeFromString(SavedJourney.serializer(), journey)
    } catch (_: IllegalArgumentException) {
        null
    }

/** "My location" may have no coordinates (NaN). */
private val SavedJson =
    Json {
        allowSpecialFloatingPointValues = true
        ignoreUnknownKeys = true
    }
