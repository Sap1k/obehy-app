package cz.obehy.core.data

import cz.obehy.core.model.AppMode
import cz.obehy.core.network.ObehyJson
import cz.obehy.core.network.apiClient
import cz.obehy.core.network.obehy.ObehyApi
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Duration
import java.time.Instant

class AppNoticesTest {
    private val settings = SettingsRepository(MemoryPreferences())
    private val asked = mutableListOf<String>()
    private var answer = notice("map")
    private var status = HttpStatusCode.OK
    private var slowness = 0L
    private val at = Instant.parse("2027-03-01T08:00:00Z")

    private fun notice(id: String) =
        """{"notice":{"id":"$id","title":{"cs":"Čas přestoupit","en":"Time to change"},"text":{"cs":"$id","en":"$id"}}}"""

    /** A fresh start of the app; what was put off stays in the settings. */
    private fun TestScope.started(): AppNotices {
        val engine =
            MockEngine(
                MockEngineConfig().apply {
                    dispatcher = StandardTestDispatcher(testScheduler)
                    addHandler { request ->
                        asked += request.url.encodedPathAndQuery
                        delay(slowness)
                        respond(
                            answer,
                            status,
                            headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                        )
                    }
                },
            )
        return AppNotices(settings, ObehyApi(apiClient(engine, ObehyJson, "test")), build = 7)
    }

    private suspend fun onboarded(mode: AppMode = AppMode.Obehy) {
        settings.setMode(mode)
        settings.finishOnboarding()
    }

    @Test
    fun `a message put off comes back after three days, a new one at once`() =
        runTest {
            onboarded()
            started().run {
                check(at)
                assertEquals("map", notice.value?.id)
                putOff(at)
                assertNull(notice.value)
            }
            assertEquals(listOf("/api/v1/app/notice?build=7"), asked)

            assertNull(started().apply { check(at + Duration.ofDays(2)) }.notice.value)
            assertEquals(
                "map",
                started()
                    .apply { check(at + Duration.ofDays(4)) }
                    .notice.value
                    ?.id,
            )
            answer = notice("boards")
            assertEquals(
                "boards",
                started()
                    .apply { check(at + Duration.ofDays(1)) }
                    .notice.value
                    ?.id,
            )
        }

    @Test
    fun `asked again only after half a day in the same run`() =
        runTest {
            onboarded()
            answer = """{"notice":null}"""
            started().run {
                check(at)
                check(at + Duration.ofHours(11))
                assertEquals(1, asked.size)
                check(at + Duration.ofHours(13))
                assertEquals(2, asked.size)
                assertNull(notice.value)
            }
        }

    @Test
    fun `a failed or slow answer is no message until the app comes back`() =
        runTest {
            onboarded()
            started().run {
                status = HttpStatusCode.NotFound
                check(at)
                assertNull(notice.value)
                status = HttpStatusCode.OK
                slowness = 4_000
                check(at)
                assertNull(notice.value)
                slowness = 0
                check(at)
                assertEquals("map", notice.value?.id)
            }
        }

    @Test
    fun `nothing is asked without Oběhy or before the app is set up`() =
        runTest {
            settings.setMode(AppMode.Obehy)
            started().check(at)
            onboarded(AppMode.MotisOnly)
            started().check(at)
            assertEquals(emptyList<String>(), asked)
        }

    @Test
    fun `the new version is where this one came from`() {
        assertEquals("https://play.google.com/store/apps/details?id=cz.obehy.app", updatePage("com.android.vending"))
        assertEquals("https://github.com/Sap1k/obehy-app/releases/latest", updatePage(null))
    }
}
