package cz.obehy.feature.follow

import cz.obehy.core.data.JourneyRepository
import cz.obehy.core.model.Itinerary
import cz.obehy.core.model.JourneyQuery
import cz.obehy.core.model.Leg
import cz.obehy.core.model.Mode
import cz.obehy.core.model.Place
import cz.obehy.core.model.PlaceKind
import cz.obehy.core.model.SearchOptions
import cz.obehy.core.model.TimePoint
import cz.obehy.core.network.MotisJson
import cz.obehy.core.network.apiClient
import cz.obehy.core.network.motis.MotisApi
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

/**
 * A recorded journey across Prague (walk, tram 22, change at Malostranská, tram 18, walk) told at
 * each moment of it, in both languages.
 */
class FollowTextTest {
    private val prague = ZoneId.of("Europe/Prague")
    private val english = Locale.UK
    private val czech = Locale.forLanguageTag("cs-CZ")

    private fun at(clock: String) = Instant.parse("2026-11-03T${clock}Z")

    private fun told(
        clock: String,
        folder: String = "",
        journey: Itinerary = JOURNEY,
        destination: String? = "Dejvická",
        asOf: String? = null,
    ): FollowContent {
        val locale = if (folder.isEmpty()) english else czech
        return followContent(journey, destination, at(clock), words(folder, locale), locale, prague, asOf?.let(::at))
    }

    private fun FollowContent.lines() = "$title\n$text"

    @Test
    fun `before leaving it says when to go and what to catch`() {
        val english = told("08:00:00")
        assertEquals("Walk to Náměstí Míru\nLeave 09:10", english.lines())
        assertEquals("09:10", english.chip)
        assertEquals(FollowSign.Moving(Mode.Walk), english.sign)
        assertEquals(
            "Pěšky: Náměstí Míru\nVyjděte v 9:10",
            told("08:00:00", "-cs").lines(),
        )
    }

    @Test
    fun `opened out it says the ride after the one it is about`() {
        val then = "Then Tram 18 at 09:36"
        assertEquals("Leave 09:10\nTram 22 at 09:15, platform A", told("08:00:00").opened)
        assertEquals(then, told("08:16:00").next)
        assertEquals("Potom: Tramvaj 18 v 9:36", told("08:16:00", "-cs").next)
        // The last ride, the last walk and the end have none.
        assertNull(told("08:35:00").next)
        assertEquals("Arrive 09:56", told("08:50:00").opened)
        assertEquals("Dejvická", told("09:00:00").opened)
    }

    @Test
    fun `the badge is the line to catch or ride, or how a long name starts`() {
        fun badge(clock: String) = told(clock).ride?.badge
        assertEquals(
            listOf("22", "22", "22", "18", "18"),
            listOf("08:00", "08:12", "08:16", "08:34", "08:40").map {
                badge("$it:00")
            },
        )
        assertNull(told("08:50:00").ride)

        fun named(name: String) = (JOURNEY.legs[1] as Leg.Transit).copy(mode = Mode.RegionalRail, name = name).badge
        assertEquals("RJ 384", named("RJ 384"))
        assertEquals("Os", named("Os 25647"))
        assertNull(named("Regionalexpress"))
    }

    @Test
    fun `on the way to the first stop it names the stop and the ride`() {
        val english = told("08:12:00")
        assertEquals("Tram 22\nWalk to Náměstí Míru, platform A", english.lines())
        assertEquals("09:15", english.chip)
        assertEquals("in 3 min", english.about)
        assertEquals("Tramvaj 22\nPěšky: Náměstí Míru, nástupiště A", told("08:12:00", "-cs").lines())
    }

    @Test
    fun `on a ride it says where to get off, when, and in how many stops`() {
        val english = told("08:16:00")
        assertEquals("Malostranská\nGet off 09:34", english.lines())
        assertEquals("09:34", english.chip)
        assertEquals(FollowSign.Moving(Mode.Tram), english.sign)
        assertEquals("Malostranská\nVýstup v 9:34", told("08:16:00", "-cs").lines())
        assertEquals("in 10 stops", english.about)
        assertEquals("za 3 zastávky", told("08:28:00", "-cs").about)
    }

    @Test
    fun `the last stop before getting off is the next stop`() {
        assertEquals("next stop", told("08:31:00").about)
        assertEquals("příští zastávka", told("08:31:00", "-cs").about)
    }

    @Test
    fun `a change says how long there is and what to catch, on foot and at the stop alike`() {
        val walking = told("08:34:10")
        assertEquals("Tram 18\nMalostranská, platform B", walking.lines())
        assertEquals("09:36", walking.chip)
        assertEquals("in 2 min", walking.about)
        assertEquals("za 2 min", told("08:34:10", "-cs").about)
        assertEquals(FollowSign.Moving(Mode.Walk), walking.sign)
        assertEquals("Tramvaj 18\nMalostranská, nástupiště B", told("08:34:10", "-cs").lines())

        val waiting = told("08:35:30", journey = JOURNEY.shortChange())
        assertEquals("Tram 18\nMalostranská, platform B", waiting.lines())
        assertEquals(FollowSign.Waiting, waiting.sign)
    }

    @Test
    fun `the last walk names the place searched for, or just the destination`() {
        val english = told("08:50:00")
        assertEquals("Walk to Dejvická\nArrive 09:56", english.lines())
        assertEquals("09:56", english.chip)
        assertEquals("Pěšky: Dejvická\nV cíli v 9:56", told("08:50:00", "-cs").lines())
        assertEquals("Walk to your destination", told("08:50:00", destination = null).title)
        assertEquals("Pěšky do cíle", told("08:50:00", "-cs", destination = null).title)
    }

    @Test
    fun `at the end it says so`() {
        val english = told("08:56:00")
        assertEquals("You've arrived\nDejvická", english.lines())
        assertEquals(FollowSign.Arrived, english.sign)
        assertEquals("Jste v cíli\nDejvická", told("08:56:00", "-cs").lines())
        assertEquals("Lotyšská", told("09:30:00", destination = null).text)
    }

    @Test
    fun `a journey that starts at the stop says the ride and where it leaves from`() {
        val fromStop = JOURNEY.copy(legs = JOURNEY.legs.drop(1))
        val english = told("08:00:00", journey = fromStop)
        assertEquals("Tram 22\nNáměstí Míru, platform A", english.lines())
        assertEquals(FollowSign.Waiting, english.sign)
        assertEquals(
            "Tramvaj 22\nNáměstí Míru, nástupiště A",
            told("08:00:00", "-cs", fromStop).lines(),
        )
        assertEquals("in 15 min", english.about)
        assertEquals("09:15", told("07:10:00", journey = fromStop).about)
    }

    @Test
    fun `a delay is said in plain words, with the times expected now`() {
        val late = JOURNEY.delayed(index = 3, minutes = 4)
        assertEquals(
            "Tram 18\nMalostranská, platform B",
            told("08:34:10", journey = late).lines(),
        )
        assertEquals(
            "Lotyšská\nVýstup v 9:49",
            told("08:42:00", "-cs", late).lines(),
        )
        assertEquals("in 6 min, 4 min late", told("08:34:10", journey = late).about)
        assertEquals("za 3 zastávky, zpoždění 4 min", told("08:42:00", "-cs", late).about)
    }

    @Test
    fun `a change that can't be made takes the title, with what to do now under it`() {
        val late = JOURNEY.delayed(index = 1, minutes = 4)
        val english = told("08:20:00", journey = late)
        assertTrue(english.troubled)
        assertEquals("You’ll miss the change\nTram 18: 4 min short", english.lines())
        assertEquals("Přestup nestihnete\nTramvaj 18: chybí 4 min", told("08:20:00", "-cs", late).lines())
        assertFalse(told("08:20:00").troubled)
    }

    @Test
    fun `a change that's only tight is mentioned beside the rest`() {
        val late = JOURNEY.delayed(index = 1, minutes = 1)
        val told = told("08:20:00", journey = late)
        assertFalse(told.troubled)
        assertEquals(told("08:20:00").title, told.title)
        assertTrue(told.about.orEmpty().endsWith("tight change"))
        assertTrue(told("08:20:00", "-cs", late).about.orEmpty().endsWith("těsný přestup"))
    }

    @Test
    fun `a cancelled ride is said too`() {
        val cancelled =
            JOURNEY.copy(
                legs =
                    JOURNEY.legs.mapIndexed { at, leg ->
                        if (at ==
                            3
                        ) {
                            (leg as Leg.Transit).copy(cancelled = true)
                        } else {
                            leg
                        }
                    },
            )
        assertEquals("Malostranská, Get off 09:34", told("08:20:00", journey = cancelled).text)
        assertEquals("Tram 18 is cancelled", told("08:20:00", journey = cancelled).title)
        assertEquals("Tramvaj 18 nejede", told("08:20:00", "-cs", cancelled).title)
    }

    @Test
    fun `times that couldn't be brought up to date say since when, until the journey is over`() {
        assertNull(told("08:16:00").note)
        assertEquals("As of 09:12", told("08:16:00", asOf = "08:12:00").note)
        assertEquals("Stav z 9:12", told("08:16:00", "-cs", asOf = "08:12:00").note)
        assertNull(told("08:56:00", asOf = "08:12:00").note)
    }

    @Test
    fun `times are stale once two askings in a row went unanswered`() {
        val fetched = at("08:12:00")
        val every = Duration.ofMinutes(1)
        assertNull(staleSince(fetched, at("08:14:59"), every))
        assertEquals(fetched, staleSince(fetched, at("08:15:00"), every))
        assertNull(staleSince(fetched, at("08:22:00"), Duration.ofMinutes(5)))
        assertEquals(fetched, staleSince(fetched, at("08:23:00"), Duration.ofMinutes(5)))
    }

    @Test
    fun `a line without a kind of transport to name is told by its name alone`() {
        val words = words("", english)
        assertEquals(null, words.mode(Mode.Other))
        val odd =
            JOURNEY.copy(
                legs =
                    JOURNEY.legs.map {
                        if (it is Leg.Transit) it.copy(mode = Mode.Funicular, line = null, name = "LD") else it
                    },
            )
        assertEquals("LD at 09:15, platform A", told("08:00:00", journey = odd).next)
    }

    @Test
    fun `a train goes by its number, a suburban line by its line`() {
        fun asTrain(mode: Mode) =
            JOURNEY.copy(
                legs =
                    JOURNEY.legs.map {
                        if (it is Leg.Transit) {
                            it.copy(
                                mode = mode,
                                line = "RJ",
                                name = "RJ 384",
                            )
                        } else {
                            it
                        }
                    },
            )
        assertEquals(
            "Train RJ 384 at 09:15, platform A",
            told("08:00:00", journey = asTrain(Mode.LongDistanceRail)).next,
        )
        assertEquals(
            "Train RJ at 09:15, platform A",
            told("08:00:00", journey = asTrain(Mode.SuburbanRail)).next,
        )
    }

    /** The ride at [index] running [minutes] late from end to end. */
    private fun Itinerary.delayed(
        index: Int,
        minutes: Long,
    ): Itinerary {
        fun TimePoint.late() = TimePoint(scheduled, scheduled.plus(Duration.ofMinutes(minutes)), realtime = true)
        return copy(
            legs =
                legs.mapIndexed { at, leg ->
                    if (at != index || leg !is Leg.Transit) {
                        leg
                    } else {
                        leg.copy(
                            start = leg.start.late(),
                            end = leg.end.late(),
                            intermediateStops =
                                leg.intermediateStops.map {
                                    it.copy(
                                        arrival = it.arrival?.late(),
                                        departure = it.departure?.late(),
                                    )
                                },
                        )
                    }
                },
        )
    }

    /** The walk between the trams over a minute sooner, leaving a wait at the stop. */
    private fun Itinerary.shortChange(): Itinerary =
        copy(
            legs =
                legs.mapIndexed { at, leg ->
                    if (at == 2 && leg is Leg.Walk) {
                        leg.copy(end = TimePoint(leg.end.scheduled.minusSeconds(60)))
                    } else {
                        leg
                    }
                },
        )

    private fun words(
        folder: String,
        locale: Locale,
    ): FollowWords {
        val text = File("src/main/res/values$folder/strings_follow.xml").readText()
        val strings = STRING.findAll(text).associate { it.groupValues[1] to it.groupValues[2].replace("\\'", "'") }
        val stops = ITEM.findAll(text).associate { it.groupValues[1] to it.groupValues[2] }
        val modes =
            STRING
                .findAll(File("../../core/ui/src/main/res/values$folder/strings.xml").readText())
                .associate { it.groupValues[1] to it.groupValues[2] }
        return FollowWords(
            leave = strings.getValue("follow_leave"),
            rideAt = strings.getValue("follow_ride_at"),
            within = strings.getValue("follow_within"),
            platform = strings.getValue("follow_platform"),
            late = strings.getValue("follow_late"),
            walkTo = strings.getValue("follow_walk_to"),
            walkToEnd = strings.getValue("follow_walk_to_end"),
            arrive = strings.getValue("follow_arrive"),
            getOff = strings.getValue("follow_get_off"),
            arrived = strings.getValue("follow_arrived"),
            cancelled = strings.getValue("follow_cancelled"),
            missed = strings.getValue("follow_missed"),
            missedBy = strings.getValue("follow_missed_by"),
            tight = strings.getValue("follow_tight"),
            ride = strings.getValue("follow_ride"),
            then = strings.getValue("follow_then"),
            hours = strings.getValue("follow_hours"),
            minutes = strings.getValue("follow_minutes"),
            asOf = strings.getValue("follow_as_of"),
            // Android's own choice of plural, for the two languages here.
            inStops = { count ->
                val quantity =
                    when {
                        count == 1 -> "one"
                        locale.language == "cs" && count in 2..4 -> "few"
                        else -> "other"
                    }
                stops.getValue(quantity).format(locale, count)
            },
            mode = { mode ->
                when (mode) {
                    Mode.Tram -> modes.getValue("mode_tram")
                    Mode.Bus -> modes.getValue("mode_bus")
                    Mode.Subway -> modes.getValue("mode_subway")
                    Mode.Funicular, Mode.AerialLift, Mode.Other -> null
                    else -> modes.getValue("mode_train")
                }
            },
        )
    }

    private companion object {
        val STRING = Regex("""<string name="(\w+)">(.*?)</string>""")
        val ITEM = Regex("""<item quantity="(\w+)">(.*?)</item>""")

        /** The journey as MOTIS answered it (`plan-praha-two-trams.json`), mapped as the app maps it. */
        val JOURNEY: Itinerary =
            runBlocking {
                val recorded = File("src/test/resources/plan-praha-two-trams.json").readText()
                val engine =
                    MockEngine {
                        respond(
                            recorded,
                            HttpStatusCode.OK,
                            headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                        )
                    }
                val journeys =
                    JourneyRepository(
                        MotisApi(apiClient(engine, MotisJson, "test")) { "https://motis.test/" },
                        Dispatchers.Default,
                    )
                val from = Place("a", "A", null, PlaceKind.Stop, 50.0, 14.0)
                val to = Place("b", "B", null, PlaceKind.Stop, 50.1, 14.1)
                journeys
                    .search(JourneyQuery(from, to), SearchOptions())
                    .getOrThrow()
                    .itineraries
                    .single()
            }
    }
}
