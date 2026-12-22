package cz.obehy.core.network

import cz.obehy.core.network.obehy.ObehyApi
import cz.obehy.core.network.obehy.TripMatchRequest
import io.ktor.client.request.HttpRequestData
import io.ktor.http.content.OutgoingContent
import io.ktor.http.encodedPath
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.descriptors.PolymorphicKind
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.SerialKind
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.descriptors.elementDescriptors
import kotlinx.serialization.descriptors.elementNames
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNamingStrategy
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlinx.serialization.serializer
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.lang.reflect.Modifier
import java.lang.reflect.ParameterizedType
import java.lang.reflect.Type
import java.lang.reflect.WildcardType
import kotlin.coroutines.Continuation

/**
 * What this version needs of the Oběhy API, in `api-contract.json`: each request it makes, and what it
 * reads of the answers. The API's repository keeps the file of every released version and checks itself
 * against them. This test writes the file, and fails where that changed it, so that it's committed.
 */
@OptIn(ExperimentalSerializationApi::class)
class ApiContractTest {
    private val seen = mutableListOf<HttpRequestData>()
    private val api = ObehyApi(mockClient(ObehyJson, seen) { json("{}") })
    private val asked = mutableSetOf<String>()
    private val types = sortedMapOf<String, JsonObject>()

    /** Each function's answer, as its signature says. */
    private val answers: Map<String, SerialDescriptor> =
        ObehyApi::class.java.declaredMethods
            .filter {
                !it.isSynthetic && Modifier.isPublic(it.modifiers) &&
                    it.parameterTypes.lastOrNull() == Continuation::class.java
            }.associate {
                it.name to
                    ObehyJson.serializersModule.serializer(it.genericParameterTypes.last().answer()).descriptor
            }

    /** The `T` of a suspending function's `Continuation<? super T>`. */
    private fun Type.answer(): Type =
        (this as ParameterizedType).actualTypeArguments.single().let {
            (it as? WildcardType)?.lowerBounds?.single()
                ?: it
        }

    /** Every function, with all it can be asked and at the limits it's used up to. */
    private suspend fun requests(): JsonElement {
        val trip = "czptt:trip:Pa%3A0054"
        val date = "2026-12-22"
        val stop = "jdf:stop:1"
        val near = "50.08,14.42"
        val now = "2026-12-22T08:00:00+01:00"
        return buildJsonArray {
            suspend fun ask(
                function: String,
                request: suspend ObehyApi.() -> Unit,
            ) {
                seen.clear()
                // The answer is empty and may not decode; only the request counts here.
                runCatching { api.request() }
                asked += function
                add(recorded(seen.single(), answers.getValue(function)))
            }
            ask(
                "match",
            ) { match(TripMatchRequest("20261222_08:00_jdf_1", List(MANY_STOPS) { "stop" }, "stop", "stop")) }
            ask("live") { live(trip, date) }
            ask("trip") { trip(trip, date, listOf("shape", "run")) }
            // One cell of each size of the map's grid.
            listOf("14,50,15,51", "14.5,50,15,50.5", "14.25,50,14.5,50.25").forEach { ask("vehicles") { vehicles(it) } }
            ask("searchVehicles") { searchVehicles("22", near) }
            ask("vehicle") { vehicle("duk:1001") }
            ask("stops") { stops("14,50,14.7,50.7") }
            ask("searchStops") { searchStops("Praha", near) }
            ask("stopsNear") { stopsNear(near, NEAR_RADIUS, NEAR_LIMIT) }
            ask("departures") { departures(stop, ObehyApi.DEPARTURES_LIMIT_MAX, from = now, group = true) }
            ask("departures") { departures(stop, limit = 20, cursor = CURSOR) }
            ask("arrivals") { arrivals(stop, ObehyApi.DEPARTURES_LIMIT_MAX, from = now, group = true) }
            ask("composition") { composition(trip, date, from = "czptt:stop:1") }
            ask("history") { history(trip, from = "czptt:stop:1", to = "czptt:stop:2") }
            ask("notice") { notice(1) }
        }
    }

    private fun recorded(
        request: HttpRequestData,
        answer: SerialDescriptor,
    ) = buildJsonObject {
        put("method", request.method.value)
        put("path", request.url.encodedPath.removePrefix("/api/v1"))
        putJsonObject("query") { request.url.parameters.forEach { name, values -> put(name, values.single()) } }
        (request.body as? OutgoingContent.ByteArrayContent)?.let {
            put("body", Json.parseToJsonElement(it.bytes().decodeToString()))
        }
        put("answer", typeOf(answer))
    }

    /** `string`, `integer`, `number`, `boolean`, `{"list": …}`, `{"map": …}`, `{"enum": […]}` or `{"object": name}`. */
    private fun typeOf(type: SerialDescriptor): JsonElement {
        if (type.isInline) return typeOf(type.getElementDescriptor(0))
        return when (val kind = type.kind) {
            PrimitiveKind.STRING, PrimitiveKind.CHAR -> {
                JsonPrimitive("string")
            }

            PrimitiveKind.BOOLEAN -> {
                JsonPrimitive("boolean")
            }

            PrimitiveKind.FLOAT, PrimitiveKind.DOUBLE -> {
                JsonPrimitive("number")
            }

            is PrimitiveKind -> {
                JsonPrimitive("integer")
            }

            StructureKind.LIST -> {
                buildJsonObject { put("list", item(type.getElementDescriptor(0))) }
            }

            StructureKind.MAP -> {
                buildJsonObject { put("map", item(type.getElementDescriptor(1))) }
            }

            SerialKind.ENUM -> {
                buildJsonObject {
                    putJsonArray(
                        "enum",
                    ) { type.elementNames.forEach { add(JsonPrimitive(it)) } }
                }
            }

            StructureKind.CLASS -> {
                buildJsonObject { put("object", define(type)) }
            }

            is PolymorphicKind, SerialKind.CONTEXTUAL, StructureKind.OBJECT -> {
                error(
                    "Say how ${type.serialName} ($kind) is read",
                )
            }
        }
    }

    /** What a list or map holds, which may be null. */
    private fun item(type: SerialDescriptor) =
        buildJsonObject {
            put("type", typeOf(type))
            put("nullable", type.isNullable)
        }

    /** Adds the class to [types]: each field read, whether it may be missing, and whether it may be null. */
    private fun define(type: SerialDescriptor): String {
        val name = type.serialName.removeSuffix("?").substringAfterLast('.')
        if (name in types) return name
        types[name] = JsonObject(emptyMap())
        types[name] =
            buildJsonObject {
                type.elementDescriptors.forEachIndexed { i, field ->
                    putJsonObject(JsonNamingStrategy.SnakeCase.serialNameForJson(type, i, type.getElementName(i))) {
                        put("type", typeOf(field))
                        // Without `explicitNulls`, a missing field that may be null is null.
                        put("optional", type.isElementOptional(i) || field.isNullable)
                        put("nullable", field.isNullable)
                    }
                }
            }
        return name
    }

    /** The version as `app/build.gradle.kts` has it. */
    private fun version(name: String): String {
        val build = File("../../app/build.gradle.kts").readText()
        return Regex("""$name = "?([\w.]+)"?""").find(build)!!.groupValues[1]
    }

    @Test
    fun `the file of what this version needs of the API is up to date`() =
        runTest {
            val requests = requests()
            assertEquals("every function of ObehyApi has its request here", answers.keys, asked)
            val contract =
                buildJsonObject {
                    put("build", version("versionCode").toInt())
                    put("version", version("versionName"))
                    put("requests", requests)
                    put("types", JsonObject(types))
                }
            val file = File("api-contract.json")
            val before = if (file.exists()) file.readText().replace("\r\n", "\n") else ""
            val now = PRETTY.encodeToString(JsonElement.serializer(), contract) + "\n"
            if (now != before) file.writeText(now)
            assertEquals("api-contract.json was out of date and is now rewritten: commit it", before, now)
        }

    private companion object {
        /** More than any trip has, and what `DeparturesRepository` asks for around a place. */
        const val MANY_STOPS = 150
        const val NEAR_RADIUS = 1_500
        const val NEAR_LIMIT = 6

        /** A board's `next`, as the API gives it. */
        const val CURSOR =
            "eyJlIjoiMjAyNi0xMS0yMFQyMzowMTowMi4yNTQ0NTUrMDA6MDAiLCJzIjoiMjAyNi0xMS0yMFQyMzowMTowMCswMD" +
                "owMCIsInQiOiJvdmVybGF5OnBpZC1ndGZzOnRyaXA6Y2JiYjA3MDM1YzJmNTdhZmIwOGEiLCJkIjoiMjAyNi0xMS0y" +
                "MCIsImwiOiJqZGY6c3RvcDoyNDMyNSIsInEiOjE4fQ"

        val PRETTY =
            Json {
                prettyPrint = true
                prettyPrintIndent = "  "
            }
    }
}
