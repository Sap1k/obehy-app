package cz.obehy.feature.follow

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import androidx.annotation.DrawableRes
import androidx.compose.ui.graphics.toArgb
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.IconCompat
import cz.obehy.core.data.FollowedJourney
import cz.obehy.core.model.JourneyMoment
import cz.obehy.core.model.Leg
import cz.obehy.core.model.Mode
import cz.obehy.core.model.PlaceKind
import cz.obehy.core.model.RideProgress
import cz.obehy.core.model.momentAt
import cz.obehy.core.model.rideProgress
import cz.obehy.core.ui.components.ownRouteColors
import cz.obehy.core.ui.label
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject
import cz.obehy.core.ui.R as UiR

/** Draws a followed journey as a notification: the words of [followContent] beside a badge of its line. */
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
         * is since when its times stand, when they couldn't be brought up to date. On board it also has
         * the ride's bar, on the Android that draws one.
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
                    .setSubText(listOfNotNull(content.about, content.note).joinToString(", ").ifEmpty { null })
                    .setLargeIcon(badge(content))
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
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
                // A Live Update only once it matters now: Android asks that one isn't a plan for later.
                val imminent = moment !is JourneyMoment.Ahead || Duration.between(now, moment.leaveAt) <= PROMOTED_AHEAD
                builder.setShortCriticalText(content.chip).setRequestPromotedOngoing(imminent)
                val progress = legs.rideProgress(now)
                if (progress != null) return builder.setStyle(progressStyle(progress, content)).build()
            }
            builder.setStyle(NotificationCompat.BigTextStyle().bigText(content.opened))
            return builder.build()
        }

        /** The bar of the ride on board, in its line's colour, with the line's badge getting along it. */
        private fun progressStyle(
            progress: RideProgress,
            content: FollowContent,
        ): NotificationCompat.ProgressStyle =
            NotificationCompat
                .ProgressStyle()
                .addProgressSegment(
                    NotificationCompat.ProgressStyle.Segment(progress.seconds).setColor(colors(content.ride).first),
                ).setProgress(progress.done)
                .setProgressTrackerIcon(IconCompat.createWithBitmap(tracker(content)))

        /** The badge on the bar: a disc in the line's colour with the mode's icon, as the app's own timeline has it. */
        private fun tracker(content: FollowContent): Bitmap {
            val size = context.resources.getDimensionPixelSize(android.R.dimen.notification_large_icon_width)
            val (fill, ink) = colors(content.ride)
            val bitmap = createBitmap(size, size)
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fill }
            canvas.drawCircle(size / 2f, size / 2f, size / 2f, paint)
            val icon = (size * TRACKER_ICON).toInt()
            val edge = (size - icon) / 2
            ContextCompat.getDrawable(context, content.sign.icon)?.mutate()?.let {
                it.setTint(ink)
                it.setBounds(edge, edge, edge + icon, edge + icon)
                it.draw(canvas)
            }
            return bitmap
        }

        /** Route colours are data: as the feed gives them, the brand's only where it gives none. The fill, and what's on it. */
        private fun colors(ride: Leg.Transit?): Pair<Int, Int> =
            ownRouteColors(ride?.color, ride?.textColor)?.let { it.container.toArgb() to it.content.toArgb() }
                ?: (
                    ContextCompat.getColor(context, UiR.color.notification_accent) to
                        ContextCompat.getColor(context, UiR.color.notification_on_accent)
                )

        /**
         * The picture beside the words: the line to catch or to ride, its mode's icon over its name in
         * its colours, or with no line in sight what to do, in the brand's.
         */
        private fun badge(content: FollowContent): Bitmap {
            val size = context.resources.getDimensionPixelSize(android.R.dimen.notification_large_icon_width)
            val (fill, ink) = colors(content.ride)
            val sign = content.ride?.let { FollowSign.Moving(it.mode) } ?: content.sign
            val name = content.ride?.badge
            val bitmap = createBitmap(size, size)
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fill }
            val round = size * BADGE_ROUND
            canvas.drawRoundRect(0f, 0f, size.toFloat(), size.toFloat(), round, round, paint)
            val icon = (size * if (name == null) BADGE_ICON_ALONE else BADGE_ICON).toInt()
            val left = (size - icon) / 2
            val top = if (name == null) left else (size * BADGE_ICON_TOP).toInt()
            ContextCompat.getDrawable(context, sign.icon)?.mutate()?.let {
                it.setTint(ink)
                it.setBounds(left, top, left + icon, top + icon)
                it.draw(canvas)
            }
            if (name != null) {
                paint.color = ink
                paint.textAlign = Paint.Align.CENTER
                paint.typeface = Typeface.DEFAULT_BOLD
                paint.textSize = size * BADGE_TEXT
                val room = size * BADGE_TEXT_ROOM
                val width = paint.measureText(name)
                if (width > room) paint.textSize *= room / width
                canvas.drawText(name, size / 2f, size * BADGE_BASELINE, paint)
            }
            return bitmap
        }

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
                within = resources.getString(R.string.follow_within),
                platform = resources.getString(R.string.follow_platform),
                late = resources.getString(R.string.follow_late),
                walkTo = resources.getString(R.string.follow_walk_to),
                walkToEnd = resources.getString(R.string.follow_walk_to_end),
                arrive = resources.getString(R.string.follow_arrive),
                getOff = resources.getString(R.string.follow_get_off),
                arrived = resources.getString(R.string.follow_arrived),
                cancelled = resources.getString(R.string.follow_cancelled),
                missed = resources.getString(R.string.follow_missed),
                missedBy = resources.getString(R.string.follow_missed_by),
                tight = resources.getString(R.string.follow_tight),
                ride = resources.getString(R.string.follow_ride),
                then = resources.getString(R.string.follow_then),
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

            // The badge's parts, as shares of its side.
            private const val TRACKER_ICON = 0.66f
            private const val BADGE_ROUND = 0.22f
            private const val BADGE_ICON_ALONE = 0.6f
            private const val BADGE_ICON = 0.4f
            private const val BADGE_ICON_TOP = 0.1f
            private const val BADGE_TEXT = 0.38f
            private const val BADGE_TEXT_ROOM = 0.84f
            private const val BADGE_BASELINE = 0.86f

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
