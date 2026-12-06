package cz.obehy.core.data

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import cz.obehy.core.model.PinnedRoute
import cz.obehy.core.model.Place
import cz.obehy.core.model.PlaceKind
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/** Where pinned routes are kept, per routing provider: stop IDs mean nothing to another one. */
interface PinnedRouteStore {
    /** The provider's routes, in the order they were pinned. */
    fun routes(provider: String): Flow<List<PinnedRoute>>

    suspend fun put(
        provider: String,
        route: PinnedRoute,
        at: Instant,
    )

    suspend fun remove(
        provider: String,
        route: PinnedRoute,
    )
}

/** The routes the user pinned to the planner, on this phone only. */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class PinnedRouteRepository
    @Inject
    constructor(
        private val store: PinnedRouteStore,
        private val settings: SettingsRepository,
    ) {
        val routes: Flow<List<PinnedRoute>> =
            settings.settings
                .map { it.routingServer }
                .distinctUntilChanged()
                .flatMapLatest { store.routes(it) }

        suspend fun pin(
            from: Place,
            to: Place,
            at: Instant = Instant.now(),
        ) = store.put(settings.current().routingServer, PinnedRoute(from.pinned(), to.pinned()), at)

        suspend fun unpin(route: PinnedRoute) = store.remove(settings.current().routingServer, route)

        /** "My location" is wherever the phone is when the route is used, not where it was pinned. */
        private fun Place.pinned(): Place = if (kind == PlaceKind.MyLocation) Place.myLocation() else this
    }

@Entity(tableName = "pinned_route", primaryKeys = ["provider", "from_id", "to_id"])
internal data class PinnedRouteEntity(
    val provider: String,
    @Embedded(prefix = "from_") val from: PlaceColumns,
    @Embedded(prefix = "to_") val to: PlaceColumns,
    /** Epoch milliseconds. */
    val at: Long,
)

@Dao
internal interface PinnedRouteDao {
    @Query("SELECT * FROM pinned_route WHERE provider = :provider ORDER BY at, from_id, to_id")
    fun routes(provider: String): Flow<List<PinnedRouteEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(route: PinnedRouteEntity)

    @Query("DELETE FROM pinned_route WHERE provider = :provider AND from_id = :fromId AND to_id = :toId")
    suspend fun remove(
        provider: String,
        fromId: String,
        toId: String,
    )
}

@Singleton
internal class RoomPinnedRouteStore
    @Inject
    constructor(
        private val dao: PinnedRouteDao,
    ) : PinnedRouteStore {
        override fun routes(provider: String): Flow<List<PinnedRoute>> =
            dao.routes(provider).map { rows -> rows.mapNotNull { it.toRoute() } }

        override suspend fun put(
            provider: String,
            route: PinnedRoute,
            at: Instant,
        ) = dao.put(route.toEntity(provider, at))

        override suspend fun remove(
            provider: String,
            route: PinnedRoute,
        ) = dao.remove(provider, route.from.id, route.to.id)
    }

internal fun PinnedRoute.toEntity(
    provider: String,
    at: Instant,
) = PinnedRouteEntity(provider, from.stored().toColumns(), to.stored().toColumns(), at.toEpochMilli())

/** The route in a row, or null when a later version's kind of place isn't known here. */
internal fun PinnedRouteEntity.toRoute(): PinnedRoute? {
    val from = from.toPlace()?.read() ?: return null
    val to = to.toPlace()?.read() ?: return null
    return PinnedRoute(from, to)
}

/** A table can't hold the missing coordinates (NaN) of "My location". */
private fun Place.stored(): Place = if (kind == PlaceKind.MyLocation) copy(lat = 0.0, lon = 0.0) else this

private fun Place.read(): Place = if (kind == PlaceKind.MyLocation) Place.myLocation() else this
