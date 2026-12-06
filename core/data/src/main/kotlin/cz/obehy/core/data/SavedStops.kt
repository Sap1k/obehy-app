package cz.obehy.core.data

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import cz.obehy.core.model.BoardSource
import cz.obehy.core.model.BoardStop
import cz.obehy.core.model.Mode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/** Why a stop is kept: the user starred it, or opened its board lately. */
enum class SavedStopKind { Favourite, Recent }

/** A kept stop, and when it was starred or last opened. */
data class SavedStop(
    val stop: BoardStop,
    val at: Instant,
)

/**
 * The stops kept for the departures tab, per provider: a stop's ID means something only to the
 * source that gave it (Oběhy, or one routing server).
 */
interface SavedStopStore {
    /** The [kind] stops of [providers], latest first. */
    fun stops(
        kind: SavedStopKind,
        providers: List<String>,
    ): Flow<List<SavedStop>>

    /** Keeps [stop], or moves it to [at] if it's kept already. */
    suspend fun put(
        kind: SavedStopKind,
        provider: String,
        stop: BoardStop,
        at: Instant,
    )

    suspend fun remove(
        kind: SavedStopKind,
        provider: String,
        stopId: String,
    )

    /** Drops all of [provider]'s [kind] stops but the latest [keep]. */
    suspend fun trim(
        kind: SavedStopKind,
        provider: String,
        keep: Int,
    )

    suspend fun clear(
        kind: SavedStopKind,
        providers: List<String>,
    )

    /** Drops every [kind] stop, whichever provider's it is. */
    suspend fun clearAll(kind: SavedStopKind)
}

@Entity(tableName = "saved_stop", primaryKeys = ["kind", "provider", "stop_id"])
internal data class SavedStopEntity(
    val kind: String,
    val provider: String,
    @ColumnInfo(name = "stop_id") val stopId: String,
    val source: String,
    val name: String,
    val area: String?,
    val lat: Double,
    val lon: Double,
    /** Mode names, comma-separated. */
    val modes: String,
    /** Epoch milliseconds. */
    val at: Long,
)

@Dao
internal interface SavedStopDao {
    @Query("SELECT * FROM saved_stop WHERE kind = :kind AND provider IN (:providers) ORDER BY at DESC, stop_id")
    fun stops(
        kind: String,
        providers: List<String>,
    ): Flow<List<SavedStopEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(stop: SavedStopEntity)

    @Query("DELETE FROM saved_stop WHERE kind = :kind AND provider = :provider AND stop_id = :stopId")
    suspend fun remove(
        kind: String,
        provider: String,
        stopId: String,
    )

    @Query(
        "DELETE FROM saved_stop WHERE kind = :kind AND provider = :provider AND stop_id NOT IN " +
            "(SELECT stop_id FROM saved_stop WHERE kind = :kind AND provider = :provider ORDER BY at DESC LIMIT :keep)",
    )
    suspend fun trim(
        kind: String,
        provider: String,
        keep: Int,
    )

    @Query("DELETE FROM saved_stop WHERE kind = :kind AND provider IN (:providers)")
    suspend fun clear(
        kind: String,
        providers: List<String>,
    )

    @Query("DELETE FROM saved_stop WHERE kind = :kind")
    suspend fun clearAll(kind: String)
}

@Singleton
internal class RoomSavedStopStore
    @Inject
    constructor(
        private val dao: SavedStopDao,
    ) : SavedStopStore {
        override fun stops(
            kind: SavedStopKind,
            providers: List<String>,
        ): Flow<List<SavedStop>> = dao.stops(kind.name, providers).map { rows -> rows.mapNotNull { it.toSaved() } }

        override suspend fun put(
            kind: SavedStopKind,
            provider: String,
            stop: BoardStop,
            at: Instant,
        ) = dao.put(
            SavedStopEntity(
                kind = kind.name,
                provider = provider,
                stopId = stop.id,
                source = stop.source.name,
                name = stop.name,
                area = stop.area,
                lat = stop.lat,
                lon = stop.lon,
                modes = stop.modes.joinToString(",") { it.name },
                at = at.toEpochMilli(),
            ),
        )

        override suspend fun remove(
            kind: SavedStopKind,
            provider: String,
            stopId: String,
        ) = dao.remove(kind.name, provider, stopId)

        override suspend fun trim(
            kind: SavedStopKind,
            provider: String,
            keep: Int,
        ) = dao.trim(kind.name, provider, keep)

        override suspend fun clear(
            kind: SavedStopKind,
            providers: List<String>,
        ) = dao.clear(kind.name, providers)

        override suspend fun clearAll(kind: SavedStopKind) = dao.clearAll(kind.name)
    }

/** A stop from the table, or null when a later version's source isn't known here. */
private fun SavedStopEntity.toSaved(): SavedStop? {
    val source = BoardSource.entries.firstOrNull { it.name == source } ?: return null
    val modes = modes.split(",").mapNotNullTo(mutableSetOf()) { name -> Mode.entries.firstOrNull { it.name == name } }
    return SavedStop(BoardStop(source, stopId, name, area, lat, lon, modes), Instant.ofEpochMilli(at))
}
