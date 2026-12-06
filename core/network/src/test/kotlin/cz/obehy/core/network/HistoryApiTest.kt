package cz.obehy.core.network

import cz.obehy.core.model.PastDelay
import cz.obehy.core.model.Punctuality
import cz.obehy.core.network.obehy.ObehyApi
import cz.obehy.core.network.obehy.toDomain
import io.ktor.client.request.HttpRequestData
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class HistoryApiTest {
    private val seen = mutableListOf<HttpRequestData>()
    private val train = "czptt:trip:Pa%3A0054%3AKT----19677A%3A00%3A2026:1"

    private fun obehy(file: String) = ObehyApi(mockClient(ObehyJson, seen) { json(fixture(file)) })

    @Test
    fun `a history is asked for by the trip and the stops ridden between`() =
        runTest {
            obehy("obehy/history-train.json").history(train, from = "czptt:stop:CZ:57076", to = "czptt:stop:CZ:33295")

            val url = seen.single().url
            assertTrue(url.encodedPath, url.encodedPath.endsWith("%253A2026:1/history"))
            assertEquals("czptt:stop:CZ:57076", url.parameters["from"])
            assertEquals("czptt:stop:CZ:33295", url.parameters["to"])
        }

    @Test
    fun `the whole trip is asked about without stops`() =
        runTest {
            obehy("obehy/history-train.json").history(train)

            assertTrue(
                seen
                    .single()
                    .url.parameters
                    .isEmpty(),
            )
        }

    @Test
    fun `a train's history is about the stretch ridden, in the API's minutes and bands`() =
        runTest {
            val history = obehy("obehy/history-train.json").history(train, from = "czptt:stop:CZ:57076").toDomain()

            assertEquals(LocalDate.parse("2026-11-23"), history.since)
            assertEquals(LocalDate.parse("2026-12-06"), history.until)
            // Boarded at the second stop: the one before it is no part of the stretch.
            assertEquals("Praha hlavní nádraží", history.fromName)
            assertEquals("Brno hlavní nádraží", history.toName)
            assertEquals(14, history.stops.size)

            val arriving = history.arriving!!
            assertEquals(13, arriving.runs)
            assertEquals(0.538, arriving.onTimeShare!!, 0.001)
            assertEquals(PastDelay(0, Punctuality.OnTime), arriving.typical)
            assertEquals(4, arriving.mostlyWithinMinutes)

            // Leaving Praha: 80 s late in the middle run is a minute as shown.
            val leaving = history.leaving!!
            assertEquals(PastDelay(1, Punctuality.OnTime), leaving.typical)
            assertEquals(0.846, leaving.onTimeShare!!, 0.001)
            assertEquals(4, leaving.worstMinutes)
            val svitavy = history.stops.first { it.name == "Svitavy" }
            assertEquals(PastDelay(4, Punctuality.Late), svitavy.typical)
            assertEquals(9, svitavy.worstMinutes)
        }

    @Test
    fun `a day nothing was measured on is left out, the rest come latest first`() =
        runTest {
            val history = obehy("obehy/history-train.json").history(train).toDomain()

            // Today's run hasn't happened yet.
            assertEquals(13, history.runs.size)
            assertEquals(LocalDate.parse("2026-12-05"), history.runs.first().date)
            assertEquals(LocalDate.parse("2026-11-23"), history.runs.last().date)
            val sunday = history.runs.first { it.date == LocalDate.parse("2026-11-29") }
            assertEquals(PastDelay(0, Punctuality.OnTime), sunday.start)
            assertEquals(PastDelay(8, Punctuality.Late), sunday.end)
            assertEquals(PastDelay(10, Punctuality.VeryLate), sunday.worst)
            assertEquals(PastDelay(-3, Punctuality.Early), history.runs.first().end)
            assertEquals(0, history.cancelled)
            assertFalse(history.isEmpty)
        }

    @Test
    fun `a train known only by its number has no vehicle to name`() =
        runTest {
            val history = obehy("obehy/history-train.json").history(train).toDomain()

            assertTrue(history.runs.all { it.vehicles.isEmpty() })
        }

    @Test
    fun `a tram's days name the cars that worked it, and say what was only inferred`() =
        runTest {
            val history = obehy("obehy/history-tram.json").history("jdf:trip:1").toDomain()

            assertEquals(listOf("8471"), history.runs.first().vehicles)
            assertTrue(
                history.runs
                    .first()
                    .end.estimated,
            )
            assertFalse(
                history.runs
                    .first()
                    .start.estimated,
            )
            assertEquals("Praha,Hlavní nádraží", history.fromName)
            assertEquals(5, history.arriving!!.runs)
            assertEquals(1, history.arriving!!.typical.minutes)
        }

    @Test
    fun `no recorded day is an empty history`() {
        val history =
            ObehyJson
                .decodeFromString<cz.obehy.core.network.obehy.ObehyTripHistory>(
                    """{"release_id":"r","generated_at":"2026-12-06T01:00:00+01:00","trip_id":"t",
                    "journey":{"namespace":"n","key":"k"},"since":"2026-11-23","until":"2026-12-06",
                    "days":[],"cancelled":0,"stops":[],"segment":null}""",
                ).toDomain()

        assertTrue(history.isEmpty)
        assertNull(history.arriving)
        assertNull(history.leaving)
    }
}
