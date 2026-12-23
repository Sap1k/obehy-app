package cz.obehy.core.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import cz.obehy.core.model.AppMode
import cz.obehy.core.model.AppSettings
import cz.obehy.core.model.Experiment
import cz.obehy.core.model.SearchOptions
import cz.obehy.core.model.ThemeMode
import cz.obehy.core.model.TransportType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/** The user's mode and search options (by enum name), their own server, and whether onboarding is done. */
@Singleton
class SettingsRepository
    @Inject
    constructor(
        private val store: DataStore<Preferences>,
    ) {
        val settings: Flow<AppSettings> =
            store.data.map { prefs ->
                AppSettings(
                    mode = prefs.mode(),
                    customMotisUrl = prefs[MOTIS_URL],
                    onboardingFinished = prefs[ONBOARDED] ?: false,
                    theme = ThemeMode.entries.firstOrNull { it.name == prefs[THEME] } ?: ThemeMode.System,
                    experiments =
                        Experiment.entries
                            .mapNotNull { e -> prefs[e.key]?.takeIf { it in e.variants }?.let { e to it } }
                            .toMap(),
                )
            }

        suspend fun current(): AppSettings = settings.first()

        suspend fun setMode(mode: AppMode) {
            store.edit { it[MODE] = mode.name }
        }

        /** A [url] that has passed [MotisServerChecker], or null to go back to Transitous. */
        suspend fun setCustomMotisUrl(url: String?) {
            store.edit { if (url != null) it[MOTIS_URL] = url else it.remove(MOTIS_URL) }
        }

        suspend fun setTheme(theme: ThemeMode) {
            store.edit { it[THEME] = theme.name }
        }

        suspend fun setVariant(
            experiment: Experiment,
            variant: String,
        ) {
            store.edit { it[experiment.key] = variant }
        }

        /** Settles on the mode that was shown as picked, if the user left it at that. */
        suspend fun finishOnboarding() {
            store.edit {
                if (it.mode() == null) it[MODE] = AppMode.Default.name
                it[ONBOARDED] = true
            }
        }

        /** The MOTIS servers (base URLs) found to answer railviz, for the map in the mode without Oběhy. */
        val railvizServers: Flow<Set<String>> = store.data.map { it[RAILVIZ_SERVERS].orEmpty() }

        /** Remembers whether the server at [url] answers railviz. */
        suspend fun setRailviz(
            url: String,
            answers: Boolean,
        ) {
            store.edit {
                val known = it[RAILVIZ_SERVERS].orEmpty()
                it[RAILVIZ_SERVERS] = if (answers) known + url else known - url
            }
        }

        /** Whether the message [id] from Oběhy was put off [since] then. */
        suspend fun isNoticePutOff(
            id: String,
            since: Instant,
        ): Boolean = store.data.first().let { it[NOTICE] == id && (it[NOTICE_PUT_OFF] ?: 0) > since.toEpochMilli() }

        suspend fun putOffNotice(
            id: String,
            at: Instant,
        ) {
            store.edit {
                it[NOTICE] = id
                it[NOTICE_PUT_OFF] = at.toEpochMilli()
            }
        }

        /** The journey search options, remembered between searches. */
        val searchOptions: Flow<SearchOptions> =
            store.data.map { prefs ->
                SearchOptions(
                    lowFloor = prefs[LOW_FLOOR] ?: false,
                    routedTransfers = prefs[ROUTED_TRANSFERS] ?: false,
                    types =
                        prefs[TRANSPORT_TYPES]
                            ?.mapNotNullTo(
                                mutableSetOf(),
                            ) { name -> TransportType.entries.firstOrNull { it.name == name } }
                            ?.takeIf { it.isNotEmpty() }
                            ?: TransportType.entries.toSet(),
                )
            }

        suspend fun setSearchOptions(options: SearchOptions) {
            store.edit {
                it[LOW_FLOOR] = options.lowFloor
                it[ROUTED_TRANSFERS] = options.routedTransfers
                it[TRANSPORT_TYPES] = options.types.mapTo(mutableSetOf()) { type -> type.name }
            }
        }

        private fun Preferences.mode(): AppMode? =
            AppMode.entries.firstOrNull { it.name == this[MODE] } ?: modeFromBefore()

        /** The mode was once two choices: how much to show, and which server to ask. */
        private fun Preferences.modeFromBefore(): AppMode? =
            when {
                this[OLD_PROVIDER] == "Obehy" -> AppMode.Obehy
                this[MODE] == "Enhanced" -> AppMode.TransitousEnriched
                this[MODE] == "Transitous" -> AppMode.MotisOnly
                else -> null
            }

        private val Experiment.key get() = stringPreferencesKey("experiment_$name")

        private companion object {
            val MODE = stringPreferencesKey("mode")
            val OLD_PROVIDER = stringPreferencesKey("routing_provider")
            val MOTIS_URL = stringPreferencesKey("custom_motis_url")
            val ONBOARDED = booleanPreferencesKey("onboarding_finished")
            val THEME = stringPreferencesKey("theme")
            val LOW_FLOOR = booleanPreferencesKey("search_low_floor")
            val ROUTED_TRANSFERS = booleanPreferencesKey("search_routed_transfers")
            val TRANSPORT_TYPES = stringSetPreferencesKey("search_transport_types")
            val RAILVIZ_SERVERS = stringSetPreferencesKey("railviz_servers")
            val NOTICE = stringPreferencesKey("notice")
            val NOTICE_PUT_OFF = longPreferencesKey("notice_put_off")
        }
    }
