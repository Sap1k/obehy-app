package cz.obehy.feature.planner

import cz.obehy.core.model.Itinerary
import cz.obehy.core.model.Leg
import cz.obehy.core.model.Mode
import cz.obehy.core.model.StopCall
import cz.obehy.core.model.TimePoint
import cz.obehy.core.ui.components.share.ShareCardText
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import java.util.TimeZone

class ShareTextTest {
    private val prague = ZoneId.of("Europe/Prague")

    @Test
    fun `a journey with a change reads like a message, in English`() {
        val text = journeyShareText(JOURNEY, "Praha hl.n.", "Brno hl.n.", words(""), Locale.UK, prague)
        assertEquals(
            """
            Praha hl.n. → Brno hl.n.
            Mon 7 Dec, 08:17 → 11:02 (2 h 45 min)

            Train R 9 Vysočina → Brno hl.n.
            08:17 Praha hl.n. (platform 3)
            09:45 Havlíčkův Brod
            5 min late, timetable 08:12 → 09:40

            Change 7 min

            Train Os 4821
            09:52 Havlíčkův Brod
            11:02 Brno hl.n.
            """.trimIndent(),
            text,
        )
    }

    @Test
    fun `and in Czech`() {
        val text =
            journeyShareText(JOURNEY, "Praha hl.n.", "Brno hl.n.", words("-cs"), Locale.forLanguageTag("cs-CZ"), prague)
        assertEquals(
            """
            Praha hl.n. → Brno hl.n.
            po 7. 12., 8:17 → 11:02 (2 h 45 min)

            Vlak R 9 Vysočina → Brno hl.n.
            8:17 Praha hl.n. (nást. 3)
            9:45 Havlíčkův Brod
            Zpoždění 5 min, podle jízdního řádu 8:12 → 9:40

            Přestup 7 min

            Vlak Os 4821
            9:52 Havlíčkův Brod
            11:02 Brno hl.n.
            """.trimIndent(),
            text,
        )
    }

    @Test
    fun `walks at the ends and between stops are said, a cancelled ride too, and staying on board`() {
        val journey =
            Itinerary(
                listOf(
                    walk("START", "Anděl", "07:50", "07:56"),
                    ride("9", "Spojovací", "Anděl", "07:56", "Hlavní nádraží", "08:08", cancelled = true),
                    walk("Hlavní nádraží", "Praha hl.n.", "08:08", "08:12"),
                    ride("R 9", "Brno hl.n.", "Praha hl.n.", "08:20", "Kolín", "09:00"),
                    ride("R 19", null, "Kolín", "09:02", "Brno hl.n.", "11:02", staySeated = true),
                    walk("Brno hl.n.", "END", "11:02", "11:10"),
                ),
                transfers = 1,
            )
        val text = journeyShareText(journey, "My location", "Zelný trh", words(""), Locale.UK, prague)
        assertEquals(
            """
            My location → Zelný trh
            Mon 7 Dec, 07:50 → 11:10 (3 h 20 min)

            Walk 6 min → Anděl

            Train 9 → Spojovací
            07:56 Anděl
            08:08 Hlavní nádraží
            Cancelled

            Walk 4 min → Praha hl.n.

            Change 12 min

            Train R 9 → Brno hl.n.
            08:20 Praha hl.n.
            09:00 Kolín

            No change, continues as
            Train R 19
            09:02 Kolín
            11:02 Brno hl.n.

            Walk 8 min → Zelný trh
            """.trimIndent(),
            text,
        )
    }

    @Test
    fun `a calendar event is the journey's instants, whatever zone the phone is in`() {
        val device = TimeZone.getDefault()
        try {
            val events =
                listOf("GMT", "Europe/Prague", "America/Los_Angeles", "Asia/Tokyo").map { zone ->
                    TimeZone.setDefault(TimeZone.getTimeZone(zone))
                    calendarEvent(shared(JOURNEY, "Praha", "Brno", ZoneId.of(zone)))
                }
            events.forEach { event ->
                // 08:17 and 11:02 in Prague in winter, as expected now: the first ride runs 5 min late.
                assertEquals(Instant.parse("2026-12-07T07:17:00Z").toEpochMilli(), event.beginMillis)
                assertEquals(Instant.parse("2026-12-07T10:02:00Z").toEpochMilli(), event.endMillis)
                assertEquals("Praha → Brno", event.title)
                assertEquals("Praha hl.n.", event.location)
            }
            // What it says is written on the reader's clock, the one their calendar shows the event on.
            assertEquals(
                journeyShareText(JOURNEY, "Praha", "Brno", words(""), Locale.UK, prague),
                events[1].description,
            )
            assertEquals(true, events[0].description.contains("07:17 → 10:02"))
        } finally {
            TimeZone.setDefault(device)
        }
    }

    @Test
    fun `a calendar event is at the stop where the journey is boarded, or where it starts on foot`() {
        val walkFirst =
            Itinerary(
                listOf(
                    walk("START", "Anděl", "07:50", "07:56"),
                    ride("9", "Spojovací", "Anděl", "07:56", "Hlavní nádraží", "08:08"),
                ),
                transfers = 0,
            )
        assertEquals("Anděl", calendarEvent(shared(walkFirst, "My location", "Hlavní nádraží", prague)).location)
        val onFoot = Itinerary(listOf(walk("START", "END", "07:50", "07:56")), transfers = 0)
        val event = calendarEvent(shared(onFoot, "Anděl", "Smíchov", prague))
        assertEquals("Anděl", event.location)
        assertEquals(Instant.parse("2026-12-07T06:50:00Z").toEpochMilli(), event.beginMillis)
        assertEquals(Instant.parse("2026-12-07T06:56:00Z").toEpochMilli(), event.endMillis)
    }

    private fun shared(
        itinerary: Itinerary,
        from: String,
        to: String,
        zone: ZoneId,
    ): SharedJourney {
        val words = words("")
        return SharedJourney(
            itinerary,
            from,
            to,
            title = words.journey.format(Locale.UK, from, to),
            text = journeyShareText(itinerary, from, to, words, Locale.UK, zone),
            card = ShareCardText(from, to, date = "", duration = "", changes = "", notes = emptyMap()),
        )
    }

    /** The app's own words, read from its resources ([folder] is the suffix of `values`). */
    private fun words(folder: String): ShareWords {
        val strings =
            listOf("strings.xml", "strings_share.xml")
                .flatMap { STRING.findAll(File("src/main/res/values$folder/$it").readText()) }
                .associate { it.groupValues[1] to it.groupValues[2] }
        return ShareWords(
            journey = strings.getValue("share_text_journey"),
            summary = strings.getValue("share_text_summary"),
            line = strings.getValue("share_text_line"),
            platform = strings.getValue("share_text_platform"),
            towards = strings.getValue("share_text_towards"),
            late = strings.getValue("share_text_late"),
            cancelled = strings.getValue("share_text_cancelled"),
            change = strings.getValue("share_text_change"),
            walk = strings.getValue("share_text_walk"),
            stop = strings.getValue("share_text_stop"),
            mode = { if (folder.isEmpty()) "Train" else "Vlak" },
            stay = strings.getValue("share_text_stay"),
            hours = strings.getValue("duration_hours"),
            minutes = strings.getValue("duration_minutes"),
            datePattern = strings.getValue("date_pattern"),
        )
    }

    private companion object {
        val STRING = Regex("""<string name="(\w+)">(.*?)</string>""")

        val JOURNEY =
            Itinerary(
                listOf(
                    ride(
                        "R 9 Vysočina",
                        "Brno hl.n.",
                        "Praha hl.n.",
                        "08:12",
                        "Havlíčkův Brod",
                        "09:40",
                        track = "3",
                        late = 5,
                    ),
                    walk("Havlíčkův Brod", "Havlíčkův Brod", "09:45", "09:47"),
                    ride("Os 4821", null, "Havlíčkův Brod", "09:52", "Brno hl.n.", "11:02"),
                ),
                transfers = 1,
            )

        fun at(
            time: String,
            late: Long = 0,
        ): TimePoint {
            val scheduled = Instant.parse("2026-12-07T$time:00+01:00")
            return TimePoint(scheduled, scheduled.plusSeconds(late * 60), realtime = late != 0L)
        }

        fun stop(
            name: String,
            track: String? = null,
        ) = StopCall(name, name, null, null, track, track)

        fun walk(
            from: String,
            to: String,
            start: String,
            end: String,
        ) = Leg.Walk(stop(from), stop(to), at(start), at(end), distanceMeters = null)

        fun ride(
            name: String,
            headsign: String?,
            from: String,
            start: String,
            to: String,
            end: String,
            track: String? = null,
            late: Long = 0,
            cancelled: Boolean = false,
            staySeated: Boolean = false,
        ) = Leg.Transit(
            mode = Mode.RegionalRail,
            from = stop(from, track),
            to = stop(to),
            start = at(start, late),
            end = at(end, late),
            name = name,
            line = null,
            headsign = headsign,
            agency = null,
            color = null,
            textColor = null,
            accessible = null,
            cancelled = cancelled,
            tripId = "$name-$start",
            staySeated = staySeated,
        )
    }
}
