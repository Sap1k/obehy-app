package cz.obehy.core.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Notices when the user's own server can't be reached because the app isn't allowed on the local
 * network: the permission was refused or taken back, or the server was set up before Android 17.
 */
@Singleton
class OwnServerAccess
    @Inject
    constructor(
        private val settings: SettingsRepository,
        private val network: LocalNetwork,
    ) {
        private val current = MutableStateFlow(false)
        private var dismissed = false

        /** Whether to tell the user. */
        val isBlocked: StateFlow<Boolean> = current.asStateFlow()

        /** A request to the server in use failed with [cause]. */
        internal suspend fun requestFailed(cause: Throwable) {
            if (cause !is IOException || dismissed || network.isAllowed) return
            val url = settings.current().ownServer ?: return
            if (network.isKeptFrom(url)) current.value = true
        }

        /** The permission may have been given meanwhile. */
        fun recheck() {
            if (network.isAllowed) current.value = false
        }

        /** The user knows; not again until the app next starts. */
        fun dismiss() {
            dismissed = true
            current.value = false
        }
    }
