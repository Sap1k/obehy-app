package cz.obehy.core.data.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.room.Room
import cz.obehy.core.data.AndroidLocalNetwork
import cz.obehy.core.data.AndroidLocationRepository
import cz.obehy.core.data.HISTORY_DATABASE
import cz.obehy.core.data.HistoryDatabase
import cz.obehy.core.data.JourneySearchDao
import cz.obehy.core.data.LocalNetwork
import cz.obehy.core.data.LocationRepository
import cz.obehy.core.data.MotisServerChecker
import cz.obehy.core.data.OwnServerAccess
import cz.obehy.core.data.PinnedRouteDao
import cz.obehy.core.data.PinnedRouteStore
import cz.obehy.core.data.RoomPinnedRouteStore
import cz.obehy.core.data.RoomSavedJourneyStore
import cz.obehy.core.data.RoomSavedStopStore
import cz.obehy.core.data.RoomSearchHistoryStore
import cz.obehy.core.data.SavedJourneyDao
import cz.obehy.core.data.SavedJourneyStore
import cz.obehy.core.data.SavedStopDao
import cz.obehy.core.data.SavedStopStore
import cz.obehy.core.data.SearchHistoryStore
import cz.obehy.core.data.SettingsRepository
import cz.obehy.core.network.MotisJson
import cz.obehy.core.network.ObehyJson
import cz.obehy.core.network.apiClient
import cz.obehy.core.network.motis.MotisApi
import cz.obehy.core.network.obehy.ObehyApi
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpResponseValidator
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import java.io.File
import javax.inject.Named
import javax.inject.Singleton

/** `@Named("userAgent")` comes from the app module (BuildConfig), e.g. `Obehy-Android/0.1.0`. */
@Module
@InstallIn(SingletonComponent::class)
object DataModule {
    @Provides
    @Singleton
    fun dataStore(
        @ApplicationContext context: Context,
    ): DataStore<Preferences> = PreferenceDataStoreFactory.create { context.preferencesDataStoreFile("settings") }

    @Provides
    @Singleton
    internal fun historyDatabase(
        @ApplicationContext context: Context,
    ): HistoryDatabase = Room.databaseBuilder(context, HistoryDatabase::class.java, HISTORY_DATABASE).build()

    @Provides
    internal fun journeySearches(database: HistoryDatabase): JourneySearchDao = database.searches()

    @Provides
    internal fun savedStops(database: HistoryDatabase): SavedStopDao = database.stops()

    @Provides
    internal fun savedJourneys(database: HistoryDatabase): SavedJourneyDao = database.journeys()

    @Provides
    internal fun pinnedRoutes(database: HistoryDatabase): PinnedRouteDao = database.routes()

    /** Where answers are decoded and worked through, so a screen's animations keep their frames. */
    @Provides
    @Named("computation")
    fun computation(): CoroutineDispatcher = Dispatchers.Default

    /** Where files are read and written. */
    @Provides
    @Named("io")
    fun io(): CoroutineDispatcher = Dispatchers.IO

    /** Left out of backups by being here: where someone travels stays on their phone. */
    @Provides
    @Named("session")
    fun sessionDirectory(
        @ApplicationContext context: Context,
    ): File = File(context.noBackupFilesDir, "session")

    /** The journey being followed; like the session, it stays on this phone. */
    @Provides
    @Named("follow")
    fun followedJourneyFile(
        @ApplicationContext context: Context,
    ): File = File(context.noBackupFilesDir, "followed-journey.json")

    @Provides
    @Singleton
    fun motisApi(
        settings: SettingsRepository,
        access: OwnServerAccess,
        @Named("userAgent") userAgent: String,
    ): MotisApi {
        val client =
            apiClient(OkHttp.create(), MotisJson, userAgent).config {
                HttpResponseValidator {
                    handleResponseExceptionWithRequest { cause, _ -> access.requestFailed(cause) }
                }
            }
        return MotisApi(client) { settings.current().motisUrl }
    }

    /** Talks to the server being checked, not to the one in the settings. */
    @Provides
    @Singleton
    fun motisServerChecker(
        @Named("userAgent") userAgent: String,
        @Named("computation") computation: CoroutineDispatcher,
    ): MotisServerChecker {
        val client = apiClient(OkHttp.create(), MotisJson, userAgent)
        return MotisServerChecker(computation) { url -> MotisApi(client) { url } }
    }

    @Provides
    @Singleton
    fun obehyApi(
        @Named("userAgent") userAgent: String,
    ): ObehyApi = ObehyApi(apiClient(OkHttp.create(), ObehyJson, userAgent))
}

@Module
@InstallIn(SingletonComponent::class)
internal interface LocationModule {
    @Binds
    fun location(repository: AndroidLocationRepository): LocationRepository

    @Binds
    fun localNetwork(network: AndroidLocalNetwork): LocalNetwork

    @Binds
    fun searchHistory(store: RoomSearchHistoryStore): SearchHistoryStore

    @Binds
    fun savedStops(store: RoomSavedStopStore): SavedStopStore

    @Binds
    fun savedJourneys(store: RoomSavedJourneyStore): SavedJourneyStore

    @Binds
    fun pinnedRoutes(store: RoomPinnedRouteStore): PinnedRouteStore
}
