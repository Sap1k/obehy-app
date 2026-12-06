package cz.obehy.feature.follow

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import cz.obehy.core.data.FollowedJourneyRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The app's side of following a journey: it starts the notification's service, and knows the
 * intent the notification opens the app with. Which journey is followed is
 * [FollowedJourneyRepository]'s to say; any screen can set it.
 */
@Singleton
class JourneyFollower
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
        private val followed: FollowedJourneyRepository,
    ) {
        /**
         * Shows the followed journey whenever there is one. Call it while the app is in sight: that
         * is when Android lets a foreground service start, and it covers both a journey followed
         * just now and one still followed from before the app was killed.
         */
        suspend fun keepShown() {
            followed.followed.map { it?.key }.distinctUntilChanged().collect { key ->
                if (key != null) start()
            }
        }

        private fun start() {
            try {
                ContextCompat.startForegroundService(context, Intent(context, FollowService::class.java))
            } catch (_: IllegalStateException) {
                // The app went out of sight this very moment: the next time it's opened will do.
            }
        }

        companion object {
            private const val ACTION_OPEN = "cz.obehy.feature.follow.OPEN"

            /** Whether the app was opened with [intent] from the followed journey's notification. */
            fun opens(intent: Intent?): Boolean = intent?.action == ACTION_OPEN

            /** Opens the app at the followed journey. */
            internal fun openIntent(context: Context): PendingIntent? {
                val launch = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return null
                launch.action = ACTION_OPEN
                launch.flags =
                    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                return PendingIntent.getActivity(
                    context,
                    0,
                    launch,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            }
        }
    }
