package cz.obehy.feature.follow

import android.app.Notification
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import cz.obehy.core.data.FollowedJourney
import cz.obehy.core.data.FollowedJourneyRepository
import cz.obehy.core.data.JourneyRepository
import cz.obehy.core.data.SettingsRepository
import cz.obehy.core.model.JourneyMoment
import cz.obehy.core.model.momentAt
import cz.obehy.core.model.tellableAt
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant
import javax.inject.Inject

/**
 * Keeps the followed journey's notification true while the journey is near or under way: the
 * words move on with the clock, and the times are asked for again from the routing server.
 *
 * Why a foreground service, and why `dataSync`:
 * - The notification has to change by the minute ("in 2 stops", "change: 3 min") and nobody pushes
 *   to us. Without a service the process is killed in the background; inexact alarms and
 *   WorkManager are held back for many minutes in Doze, and exact alarms need a permission Play
 *   keeps for alarm clocks and calendars. So: a service, for as long as the journey lasts.
 * - Of the types Android 14+ offers, `dataSync` is the one that says what this does: it fetches
 *   the journey's times over the network to show them. No location is used (so not `location`),
 *   and `specialUse` would need a case made to Play for something `dataSync` already covers.
 * - `dataSync` is bounded by the platform, and so is this: it can only start while the app is in
 *   sight (the user taps Follow, or opens the app again), a journey can only be followed from an
 *   hour before it leaves, and it stops itself on arrival. Android 15+ allows 6 hours a day; when
 *   that runs out ([onTimeout]) the service stops and the notification stays as it last was until
 *   the app is opened.
 * - The phone sleeps between two askings with the screen off, and is woken for each ([Waker]): a
 *   coroutine's `delay` stands still while it sleeps, and the times would grow old unnoticed. The
 *   notification also catches up the moment the screen comes on ([Intent.ACTION_SCREEN_ON]).
 *
 * Android restarts the service after killing the process ([Service.START_STICKY]); if it may not
 * come to the foreground then, it carries on as it can and the app's next start puts it right.
 */
@AndroidEntryPoint
class FollowService : Service() {
    @Inject internal lateinit var followed: FollowedJourneyRepository

    @Inject internal lateinit var journeys: JourneyRepository

    @Inject internal lateinit var settings: SettingsRepository

    @Inject internal lateinit var notifier: FollowNotifier

    private val waker by lazy { Waker(this) }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** Bumped to look at the clock again right away: the screen came on, or the service was started again. */
    private val poke = MutableStateFlow(0)

    /** Debug builds only: how far ahead of the real clock to pretend to be, to see a journey through. */
    private val ahead = MutableStateFlow(Duration.ZERO)

    /** The journey has ended and said so: its last notification stays behind the service. */
    private var arrived = false

    /** Started as a foreground service, and not yet in the foreground: Android wants that answered. */
    private var owed = false

    private var lastAsked: Instant = Instant.EPOCH

    private val screenOn =
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context,
                intent: Intent,
            ) {
                poke.update { it + 1 }
            }
        }

    private val pretend =
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context,
                intent: Intent,
            ) {
                ahead.value = Duration.ofSeconds(intent.getIntExtra(EXTRA_SECONDS, 0).toLong())
            }
        }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        notifier.createChannel()
        registerReceiver(screenOn, IntentFilter(Intent.ACTION_SCREEN_ON))
        if (debuggable) {
            // `adb shell am broadcast -p cz.obehy.app -a cz.obehy.feature.follow.PRETEND --ei seconds 600`
            ContextCompat.registerReceiver(this, pretend, IntentFilter(ACTION_PRETEND), ContextCompat.RECEIVER_EXPORTED)
        }
        scope.launch { show() }
        scope.launch { keepFresh() }
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        if (intent?.action == ACTION_STOP) {
            scope.launch { followed.stop() }
        } else {
            // Started as a foreground service: Android wants the notification up within seconds.
            owed = true
            poke.update { it + 1 }
        }
        return START_STICKY
    }

    /** Android 15+: the day's time for `dataSync` has run out. The notification stays as it is. */
    override fun onTimeout(
        startId: Int,
        fgsType: Int,
    ) {
        arrived = true
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_DETACH)
        stopSelf()
    }

    override fun onDestroy() {
        unregisterReceiver(screenOn)
        if (debuggable) unregisterReceiver(pretend)
        scope.cancel()
        super.onDestroy()
    }

    private val debuggable: Boolean get() = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0

    private fun now(): Instant = Instant.now() + ahead.value

    /** The notification, redrawn as the clock, the journey's times or what's followed change. */
    private suspend fun show() {
        combine(followed.followed, poke, ahead) { journey, _, _ -> journey }.collectLatest { journey ->
            if (journey == null || !notifier.allowed) {
                finish()
                return@collectLatest
            }
            while (true) {
                // By the real clock, as that's when its times were asked for, whatever time it pretends to be.
                val now = journey.itinerary.legs.tellableAt(now(), journey.fetchedAt + ahead.value)
                val held = now < now()
                val moment = journey.itinerary.legs.momentAt(now)
                val near = moment.isNear(now)
                val asOf =
                    journey.fetchedAt.takeIf { held }
                        ?: staleSince(journey.fetchedAt, Instant.now(), if (near) REFRESH_NEAR else REFRESH_FAR)
                val notification = notifier.notification(journey, now, asOf)
                if (moment is JourneyMoment.Over) {
                    arrive(journey, notification)
                    return@collectLatest
                }
                foreground(notification)
                delay((if (near) NEAR_EVERY else FAR_EVERY).toMillis())
            }
        }
    }

    /** Fresh times from the routing server, more often once the journey is near. */
    private suspend fun keepFresh() {
        combine(followed.followed, poke) { journey, _ -> journey }.collectLatest { journey ->
            if (journey == null) return@collectLatest
            while (true) {
                val every =
                    if (journey.itinerary.legs
                            .momentAt(now())
                            .isNear(now())
                    ) {
                        REFRESH_NEAR
                    } else {
                        REFRESH_FAR
                    }
                val due = maxOf(journey.fetchedAt, lastAsked) + every
                waker.sleep(Duration.between(Instant.now(), due))
                lastAsked = Instant.now()
                // Asked for apart from this loop, which starts over when the answer arrives.
                scope.launch {
                    waker.awake {
                        refresh(journey)
                        // Unanswered too, the clock has moved on while the phone slept.
                        poke.update { it + 1 }
                    }
                }
            }
        }
    }

    /** Under way, or leaving soon: every look at the clock may change what's said. */
    private fun JourneyMoment.isNear(now: Instant): Boolean =
        this !is JourneyMoment.Ahead || Duration.between(now, leaveAt) <= NEAR_AHEAD

    private suspend fun refresh(journey: FollowedJourney) {
        // Only the server that planned a journey can look it up again.
        if (settings.current().routingServer != journey.server) return
        val fresh = journeys.refresh(listOf(journey.itinerary), settings.searchOptions.first()).getOrNull()
        fresh?.get(journey.key)?.let { followed.refreshed(it, Instant.now()) }
    }

    private fun foreground(notification: Notification) {
        owed = false
        try {
            ServiceCompat.startForeground(
                this,
                FollowNotifier.ID,
                notification,
                // Before Android 10 a service has no type to give.
                if (Build.VERSION.SDK_INT >=
                    Build.VERSION_CODES.Q
                ) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                } else {
                    0
                },
            )
        } catch (_: IllegalStateException) {
            // Restarted out of sight, where a service may not come to the foreground: shown all the same.
            notifier.show(notification)
        }
    }

    /** The journey is over: its end stays for a while on its own, and following stops. */
    private suspend fun arrive(
        journey: FollowedJourney,
        notification: Notification,
    ) {
        arrived = true
        foreground(notification)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_DETACH)
        notifier.show(notification)
        followed.stop(journey.key)
        stopSelf()
    }

    private fun finish() {
        if (!arrived) {
            if (owed) {
                // Even a start with nothing to show.
                foreground(
                    NotificationCompat
                        .Builder(this, FollowNotifier.CHANNEL)
                        .setSmallIcon(R.drawable.ic_follow_symbol)
                        .setContentTitle(getString(R.string.follow_channel))
                        .setSilent(true)
                        .build(),
                )
            }
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            notifier.cancel()
        }
        stopSelf()
    }

    internal companion object {
        const val ACTION_STOP = "cz.obehy.feature.follow.STOP"
        private const val ACTION_PRETEND = "cz.obehy.feature.follow.PRETEND"
        private const val EXTRA_SECONDS = "seconds"

        /** How often the notification looks at the clock once the journey is near, and before that. */
        private val NEAR_EVERY: Duration = Duration.ofSeconds(15)
        private val FAR_EVERY: Duration = Duration.ofMinutes(1)

        /** How long before leaving a journey counts as near. */
        private val NEAR_AHEAD: Duration = Duration.ofMinutes(15)

        /** How old its times may get: a minute as on its screen, and less keenly well before it leaves. */
        private val REFRESH_NEAR: Duration = Duration.ofMinutes(1)
        private val REFRESH_FAR: Duration = Duration.ofMinutes(5)
    }
}
