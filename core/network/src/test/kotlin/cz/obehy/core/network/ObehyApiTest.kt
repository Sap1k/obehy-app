package cz.obehy.core.network

import cz.obehy.core.network.obehy.ObehyApi
import cz.obehy.core.network.obehy.TripMatchRequest
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpMethod
import io.ktor.http.content.OutgoingContent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class ObehyApiTest {
    private val seen = mutableListOf<HttpRequestData>()

    private fun api(answer: String) = ObehyApi(mockClient(ObehyJson, seen) { json(answer) })

    @Test
    fun `a match posts the MOTIS ids verbatim in snake case`() =
        runTest {
            val tripId = "20261103_06:47_cz-CZPTT_czptt:trip:Pa%3A0054%3AKT----11435A%3A00%3A2026:1"
            val stopId = "cz-CZPTT_czptt:stop:CZ:53179:platform:2"
            api("""{"trip":null}""").match(TripMatchRequest(tripId, listOf(stopId), fromStopId = stopId))

            val request = seen.single()
            assertEquals(HttpMethod.Post, request.method)
            assertEquals("https://obehy.cz/api/v1/trips/match", request.url.toString())
            val body =
                Json
                    .parseToJsonElement(
                        (request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString(),
                    ).jsonObject
            // %3A stays as it is: decoding it would name another trip.
            assertEquals(tripId, body["trip_id"]!!.jsonPrimitive.content)
            assertEquals(
                stopId,
                body["stop_ids"]!!
                    .jsonArray
                    .single()
                    .jsonPrimitive.content,
            )
            assertEquals(stopId, body["from_stop_id"]!!.jsonPrimitive.content)
            assertFalse("to_stop_id" in body)
        }

    @Test
    fun `a matched trip comes whole, with its stops placed`() =
        runTest {
            val trip = fixture("obehy/trip-czptt.json")
            val found =
                api("""{"trip":$trip,"stop_sequences":[5,null,115],"board_sequence":5,"alight_sequence":115}""")
                    .match(TripMatchRequest("x", listOf("a", "b", "c")))

            assertEquals("2026-11-04", found.trip!!.serviceDate)
            assertEquals(listOf(5, null, 115), found.stopSequences)
            assertEquals(5 to 115, found.boardSequence to found.alightSequence)
        }

    @Test
    fun `a trip Oběhy has none of is no trip, whatever the reason`() =
        runTest {
            val found =
                api("""{"trip":null,"reason":"something_new","stop_sequences":[],"board_sequence":null}""")
                    .match(TripMatchRequest("x", emptyList()))

            assertNull(found.trip)
        }
}
