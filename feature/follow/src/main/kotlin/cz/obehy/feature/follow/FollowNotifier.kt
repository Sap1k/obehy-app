package cz.obehy.feature.follow

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.annotation.DrawableRes
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.core.graphics.toColorInt
import cz.obehy.core.data.FollowedJourney
import cz.obehy.core.model.JourneyBar
import cz.obehy.core.model.JourneyMoment
import cz.obehy.core.model.Leg
import cz.obehy.core.model.Mode
import cz.obehy.core.model.PlaceKind
import cz.obehy.core.model.barAt
import cz.obehy.core.model.momentAt
import cz.obehy.core.ui.label
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject
import cz.obehy.core.ui.R as UiR

/** Draws a followed journey as a notification: the words of [followContent] and its bar of time. */
internal class FollowNotifier
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
    ) {
        private val manager = NotificationManagerCompat.from(context)

        /** Whether the user lets the app show notifications at all. */
        val allowed: Boolean get() = manager.areNotificationsEnabled()

        /** The quiet channel the journey is shown on; safe to call again and again. */
        fun createChannel() {
            manager.createNotificationChannel(
                NotificationChannelCompat
                    .Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_LOW)
                    .setName(context.getString(R.string.follow_channel))
                    .setDescription(context.getString(R.string.follow_channel_about))
                    .setShowBadge(false)
                    .build(),
            )
        }

        /**
         * [followed] as it stands at [now]: under way, or with the end of it once it's over. [asOf]
         * is since when its times stand, when they couldn't be brought up to date.
         */
        fun notification(
            followed: FollowedJourney,
            now: Instant,
            asOf: Instant? = null,
        ): Notification {
            val legs = followed.itinerary.legs
            val moment = legs.momentAt(now)
            val content =
                followContent(
                    followed.itinerary,
                    followed.to?.takeUnless { it.kind == PlaceKind.MyLocation }?.name,
                    now,
                    words(),
                    context.resources.configuration.locales[0],
                    ZoneId.systemDefault(),
                    asOf,
                )
            val builder =
                NotificationCompat
                    .Builder(context, CHANNEL)
                    .setSmallIcon(R.drawable.ic_follow_symbol)
                    .setColor(ContextCompat.getColor(context, UiR.color.notification_accent))
                    .setContentTitle(content.title)
                    .setContentText(content.text)
                    .setSubText(content.note)
                    .setContentIntent(JourneyFollower.openIntent(context))
                    .setCategory(NotificationCompat.CATEGORY_NAVIGATION)
                    .setShowWhen(false)
                    .setOnlyAlertOnce(true)
                    .setSilent(true)
            if (moment is JourneyMoment.Over) {
                // The end of it: said once, then gone on its own.
                return builder.setAutoCancel(true).setTimeoutAfter(ARRIVED_SHOWN.toMillis()).build()
            }
            builder
                .setOngoing(true)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                .addAction(0, context.getString(R.string.follow_stop), stopIntent())
            val bar = legs.barAt(now)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
                // A Live Update only once it matters now: Android asks that one isn't a plan for later.
                val imminent = moment !is JourneyMoment.Ahead || Duration.between(now, moment.leaveAt) <= PROMOTED_AHEAD
                builder
                    .setStyle(progressStyle(bar, content.sign))
                    .setShortCriticalText(content.chip)
                    .setRequestPromotedOngoing(imminent)
            } else {
                builder
                    .setProgress(bar.seconds, bar.done, false)
                    .setStyle(
                        NotificationCompat.BigTextStyle().bigText(
                            (listOfNotNull(content.text) + content.steps).joinToString("\n"),
                        ),
                    )
            }
            return builder.build()
        }

        /** The journey's bar: each ride in its line's colour, a point at each change, the way of travel on it. */
        private fun progressStyle(
            bar: JourneyBar,
            sign: FollowSign,
        ): NotificationCompat.ProgressStyle {
            val onFoot = ContextCompat.getColor(context, UiR.color.notification_on_foot)
            val style =
                NotificationCompat
                    .ProgressStyle()
                    .setProgressSegments(
                        bar.parts.map { part ->
                            NotificationCompat.ProgressStyle
                                .Segment(part.seconds)
                                .setColor(part.ride?.let(::lineColor) ?: onFoot)
                        },
                    ).setProgressPoints(
                        bar.changes.filter { it in 1 until bar.seconds }.map { at ->
                            NotificationCompat.ProgressStyle.Point(at).setColor(onFoot)
                        },
                    ).setProgress(bar.done)
                    .setProgressTrackerIcon(IconCompat.createWithResource(context, sign.icon))
            return style
        }

        /** Route colours are data: as the feed gives them, the brand's only where it gives none. */
        private fun lineColor(ride: Leg.Transit): Int =
            ride.color
                ?.let {
                    try {
                        "#$it".toColorInt()
                    } catch (_: IllegalArgumentException) {
                        null
                    }
                } ?: ContextCompat.getColor(context, UiR.color.notification_accent)

        /** Shows [notification] without a service behind it; nothing when the user turned notifications off. */
        fun show(notification: Notification) {
            try {
                if (allowed) manager.notify(ID, notification)
            } catch (_: SecurityException) {
                // The permission went between the check and the call.
            }
        }

        fun cancel() = manager.cancel(ID)

        private fun stopIntent(): PendingIntent =
            PendingIntent.getService(
                context,
                0,
                Intent(context, FollowService::class.java).setAction(FollowService.ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )

        private fun words(): FollowWords {
            val resources = context.resources
            return FollowWords(
                leave = resources.getString(R.string.follow_leave),
                rideAt = resources.getString(R.string.follow_ride_at),
                rideFromAt = resources.getString(R.string.follow_ride_from_at),
                from = resources.getString(R.string.follow_from),
                platform = resources.getString(R.string.follow_platform),
                late = resources.getString(R.string.follow_late),
                walkTo = resources.getString(R.string.follow_walk_to),
                walkToEnd = resources.getString(R.string.follow_walk_to_end),
                arrive = resources.getString(R.string.follow_arrive),
                getOff = resources.getString(R.string.follow_get_off),
                arrives = resources.getString(R.string.follow_arrives),
                change = resources.getString(R.string.follow_change),
                arrived = resources.getString(R.string.follow_arrived),
                cancelled = resources.getString(R.string.follow_cancelled),
                missed = resources.getString(R.string.follow_missed),
                ride = resources.getString(R.string.follow_ride),
                stepRide = resources.getString(R.string.follow_step_ride),
                stepWalk = resources.getString(R.string.follow_step_walk),
                hours = resources.getString(R.string.follow_hours),
                minutes = resources.getString(R.string.follow_minutes),
                asOf = resources.getString(R.string.follow_as_of),
                inStops = { resources.getQuantityString(R.plurals.follow_in_stops, it, it) },
                mode = { mode ->
                    mode.takeUnless { it.label == UiR.string.mode_other }?.let { resources.getString(it.label) }
                },
            )
        }

        companion object {
            const val ID = 4201
            const val CHANNEL = "follow"

            /** How long "You've arrived" stays. */
            private val ARRIVED_SHOWN: Duration = Duration.ofMinutes(3)

            /** How long before leaving the journey becomes a Live Update. */
            private val PROMOTED_AHEAD: Duration = Duration.ofMinutes(15)
        }
    }

/** The app's own icon for each way of travel (core:ui ModeIcons), as a drawable. */
@get:DrawableRes
private val FollowSign.icon: Int
    get() =
        when (this) {
            FollowSign.Waiting -> {
                R.drawable.ic_follow_wait
            }

            FollowSign.Arrived -> {
                R.drawable.ic_follow_arrived
            }

            is FollowSign.Moving -> {
                when (mode) {
                    Mode.Walk -> R.drawable.ic_follow_walk

                    Mode.Subway -> R.drawable.ic_follow_subway

                    Mode.Tram -> R.drawable.ic_follow_tram

                    Mode.RegionalRail,
                    Mode.SuburbanRail,
                    Mode.LongDistanceRail,
                    Mode.HighSpeedRail,
                    Mode.NightRail,
                    -> R.drawable.ic_follow_train

                    Mode.Bus -> R.drawable.ic_follow_bus

                    Mode.Coach -> R.drawable.ic_follow_coach

                    Mode.Ferry -> R.drawable.ic_follow_ferry

                    Mode.Funicular, Mode.AerialLift, Mode.Other -> R.drawable.ic_follow_other
                }
            }
        }
