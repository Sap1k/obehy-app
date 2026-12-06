package cz.obehy.core.data

import cz.obehy.core.model.InstantSerializer
import cz.obehy.core.model.Itinerary
import cz.obehy.core.model.Place
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Instant
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

/**
 * The journey the user asked to be told about as it goes: the [itinerary] as it was at [fetchedAt],
 * the places it was searched [from] and [to], and the routing [server] that can refresh it.
 */
@Serializable
data class FollowedJourney(
    val itinerary: Itinerary,
    val from: Place?,
    val to: Place?,
    @Serializable(InstantSerializer::class) val fetchedAt: Instant,
    val server: String,
) {
    /** [Itinerary.key]: the same journey whatever its times. */
    val key: String get() = itinerary.key
}

/**
 * The one journey being followed, if any, kept on this phone so that following survives the app
 * being killed. The notification that shows it is the `feature:follow` module's; screens only say
 * which journey to follow, and stop.
 */
@Singleton
class FollowedJourneyRepository
    @Inject
    constructor(
        @param:Named("follow") private val file: File,
        @param:Named("io") private val io: CoroutineDispatcher,
    ) {
        private val state = MutableStateFlow<FollowedJourney?>(null)
        private val lock = Mutex()
        private var read = false

        /** The journey followed now, null when there's none. */
        val followed: Flow<FollowedJourney?> =
            flow {
                current()
                emitAll(state)
            }

        suspend fun current(): FollowedJourney? =
            lock.withLock {
                if (!read) {
                    state.value = withContext(io) { read() }
                    read = true
                }
                state.value
            }

        /** Follows [journey] in place of any other. */
        suspend fun follow(journey: FollowedJourney) = put(journey)

        /** Stops following; only the journey with [key] when one is given. */
        suspend fun stop(key: String? = null) {
            val now = current() ?: return
            if (key == null || now.key == key) put(null)
        }

        /**
         * [fresh] has newer times, as of [at]: when it's the followed journey, that takes them, so
         * the notification says what the screen does.
         */
        suspend fun refreshed(
            fresh: Itinerary,
            at: Instant,
        ) {
            val now = current() ?: return
            if (now.key != fresh.key || at <= now.fetchedAt || !now.itinerary.isRefreshedBy(fresh)) return
            put(now.copy(itinerary = fresh, fetchedAt = at))
        }

        /**
         * The journey with the key [from] became [to], as of [at]: a ride of it was swapped for
         * another. When it's the followed one, following goes with it.
         */
        suspend fun moved(
            from: String,
            to: Itinerary,
            at: Instant,
        ) {
            val now = current() ?: return
            if (now.key != from || to.key == from) return
            put(now.copy(itinerary = to, fetchedAt = at))
        }

        private suspend fun put(journey: FollowedJourney?) {
            lock.withLock {
                read = true
                state.value = journey
                withContext(io) { write(journey) }
            }
        }

        private fun read(): FollowedJourney? =
            try {
                file
                    .takeIf(
                        File::exists,
                    )?.readText()
                    ?.let { FollowJson.decodeFromString(FollowedJourney.serializer(), it) }
            } catch (_: IOException) {
                null
            } catch (_: IllegalArgumentException) {
                // Written by another version of the app: nothing is followed.
                null
            }

        /** Whole or not at all: being killed halfway through leaves the last one in place. */
        private fun write(journey: FollowedJourney?) {
            try {
                if (journey == null) {
                    file.delete()
                    return
                }
                file.parentFile?.mkdirs()
                val partial = File(file.path + ".partial")
                partial.writeText(FollowJson.encodeToString(FollowedJourney.serializer(), journey))
                Files.move(
                    partial.toPath(),
                    file.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING,
                )
            } catch (_: IOException) {
                // A full disk costs only picking the journey up again after the app is killed.
            }
        }
    }

/** "My location" may have no coordinates (NaN). */
private val FollowJson =
    Json {
        allowSpecialFloatingPointValues = true
        ignoreUnknownKeys = true
    }
