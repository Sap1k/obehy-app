package cz.obehy.feature.planner

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.graphics.Bitmap
import android.provider.CalendarContract
import androidx.core.content.FileProvider
import cz.obehy.core.model.Itinerary
import cz.obehy.core.model.Leg
import cz.obehy.core.ui.components.share.ShareCardText
import java.io.File
import java.io.IOException
import java.time.Duration
import java.time.ZoneId
import java.util.Locale

/** A journey ready to be shared: the journey, what its ends are called, and itself as a message. */
internal class SharedJourney(
    val itinerary: Itinerary,
    val from: String,
    val to: String,
    val title: String,
    val text: String,
    val card: ShareCardText,
)

/** [itinerary], searched [from] → [to], put into the words of [resources]' language. */
internal fun sharedJourney(
    resources: Resources,
    itinerary: Itinerary,
    from: String,
    to: String,
    locale: Locale = Locale.getDefault(Locale.Category.FORMAT),
    zone: ZoneId = ZoneId.systemDefault(),
): SharedJourney {
    val words = shareWords(resources)
    val clock = ShareClock(words, locale, zone)
    val changes =
        if (itinerary.transfers == 0) {
            resources.getString(R.string.direct)
        } else {
            resources.getQuantityString(R.plurals.transfers, itinerary.transfers, itinerary.transfers)
        }
    val card =
        ShareCardText(
            from = from,
            to = to,
            date = clock.day(itinerary.start.expected),
            duration = clock.length(itinerary.duration),
            changes = changes,
            notes =
                cardNotes(
                    itinerary.legs,
                    change = { words.change.format(locale, clock.length(it)) },
                    walk = { resources.getString(R.string.share_card_walk, clock.length(it)) },
                ),
        )
    return SharedJourney(
        itinerary,
        from,
        to,
        title = words.journey.format(locale, from, to),
        text = journeyShareText(itinerary, from, to, words, locale, zone),
        card = card,
    )
}

/**
 * What a picture of [legs] says between the rides, by the index of the leg it goes before: a
 * [change] with how long there is for it, or a [walk] to the first stop and from the last. A ride
 * that goes on as another without a change says nothing.
 */
internal fun cardNotes(
    legs: List<Leg>,
    change: (Duration) -> String,
    walk: (Duration) -> String,
): Map<Int, String> =
    buildMap {
        var arrived: Leg.Transit? = null
        legs.forEachIndexed { index, leg ->
            when (leg) {
                is Leg.Walk -> {
                    val atAnEnd = arrived == null || legs.drop(index + 1).none { it is Leg.Transit }
                    if (atAnEnd && leg.duration >= SHORTEST_WALK) put(index, walk(leg.duration))
                }

                is Leg.Transit -> {
                    val from = arrived
                    if (from != null && !leg.staySeated) {
                        put(index, change(Duration.between(from.end.expected, leg.start.expected)))
                    }
                    arrived = leg
                }
            }
        }
    }

/** A walk shorter than this isn't worth a line. */
internal val SHORTEST_WALK: Duration = Duration.ofMinutes(1)

/** Offers [journey] as a message to whatever can send one. */
internal fun Context.shareText(journey: SharedJourney) {
    val send =
        Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, journey.title)
            .putExtra(Intent.EXTRA_TEXT, journey.text)
    startActivity(Intent.createChooser(send, null))
}

/**
 * [journey] as an event for a calendar: from when it leaves to when it arrives, as they're
 * expected now, at the stop where it's boarded. The times are instants (milliseconds since 1970
 * UTC), so the event lands at the right moment whatever zone the phone or the calendar is in.
 */
internal data class CalendarEvent(
    val title: String,
    val beginMillis: Long,
    val endMillis: Long,
    val location: String,
    val description: String,
)

internal fun calendarEvent(journey: SharedJourney): CalendarEvent {
    val itinerary = journey.itinerary
    return CalendarEvent(
        title = journey.title,
        beginMillis = itinerary.start.expected.toEpochMilli(),
        endMillis = itinerary.end.expected.toEpochMilli(),
        location =
            itinerary.rides
                .firstOrNull()
                ?.from
                ?.name ?: journey.from,
        description = journey.text,
    )
}

/**
 * Puts [journey] into a new event of the phone's calendar app, for the user to save there: no
 * permission needed. False when there's no calendar app.
 */
internal fun Context.addToCalendar(journey: SharedJourney): Boolean {
    val event = calendarEvent(journey)
    val insert =
        Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
            .putExtra(CalendarContract.Events.TITLE, event.title)
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, event.beginMillis)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, event.endMillis)
            .putExtra(CalendarContract.Events.EVENT_LOCATION, event.location)
            .putExtra(CalendarContract.Events.DESCRIPTION, event.description)
    return try {
        startActivity(insert)
        true
    } catch (_: ActivityNotFoundException) {
        false
    }
}

/**
 * Writes [picture] where other apps can be handed it, in place of the one shared before, and
 * returns its file; null when it can't be written. Not for the main thread.
 */
internal fun Context.writeSharedPicture(picture: Bitmap): File? =
    try {
        val folder = File(cacheDir, SHARE_FOLDER)
        folder.mkdirs()
        folder.listFiles()?.forEach(File::delete)
        // A name of its own: apps keep what they were given under a name they've seen.
        val file = File(folder, "obehy-${System.currentTimeMillis()}.png")
        file.outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, PNG_QUALITY, it) }
        file
    } catch (_: IOException) {
        null
    }

/** Offers the picture in [file] to whatever can send one, which may read that file and nothing else. */
internal fun Context.sharePicture(
    file: File,
    journey: SharedJourney,
) {
    val uri = FileProvider.getUriForFile(this, "$packageName.share", file)
    val send =
        Intent(Intent.ACTION_SEND)
            .setType("image/png")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_TITLE, journey.title)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    // The chooser shows the picture from here, and passes the grant on.
    send.clipData = ClipData.newUri(contentResolver, journey.title, uri)
    startActivity(Intent.createChooser(send, null))
}

/** The folder in the cache named in `res/xml/share_paths.xml`. */
private const val SHARE_FOLDER = "share"
private const val PNG_QUALITY = 100
