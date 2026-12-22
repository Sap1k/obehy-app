package cz.obehy.core.data

import cz.obehy.core.network.obehy.ObehyApi
import cz.obehy.core.network.obehy.of
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Duration
import java.time.Instant
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

/** Something Oběhy has to say to those with an old build, in the app's language. */
data class AppNotice(
    val id: String,
    val title: String,
    val text: String,
)

/**
 * Oběhy's message for this build, if it has one: which parts stopped working in it. Asked for as the
 * app comes to the front, in the modes that use Oběhy. It never stands in the way: no answer, or a
 * slow one that would come up under a finger, is no message until the next time.
 */
@Singleton
class AppNotices
    @Inject
    constructor(
        private val settings: SettingsRepository,
        private val obehy: ObehyApi,
        @param:Named("build") private val build: Int,
    ) {
        private val current = MutableStateFlow<AppNotice?>(null)
        private var answeredAt: Instant? = null

        /** What to tell the user now. */
        val notice: StateFlow<AppNotice?> = current.asStateFlow()

        suspend fun check(now: Instant = Instant.now()) {
            if (answeredAt?.let { now < it + ASK_AGAIN } == true) return
            if (!settings.current().run { isOnboarded && mode!!.usesObehy }) return
            val answer =
                try {
                    withTimeoutOrNull(PATIENCE.toMillis()) { obehy.notice(build) } ?: return
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    return
                }
            answeredAt = now
            current.value =
                answer.notice
                    ?.takeUnless { settings.isNoticePutOff(it.id, since = now - PUT_OFF) }
                    ?.let { AppNotice(it.id, it.title.of(appLanguage()), it.text.of(appLanguage())) }
        }

        /** The user has read it, and is updating or not: not again for a few days. */
        suspend fun putOff(now: Instant = Instant.now()) {
            val read = current.value ?: return
            current.value = null
            settings.putOffNotice(read.id, now)
        }

        private companion object {
            val PATIENCE: Duration = Duration.ofSeconds(3)
            val ASK_AGAIN: Duration = Duration.ofHours(12)
            val PUT_OFF: Duration = Duration.ofDays(3)
        }
    }

/** Where a new version is, for an app that [installer] (a package) put on the phone: Google Play, or our releases. */
fun updatePage(installer: String?): String =
    if (installer == "com.android.vending") {
        "https://play.google.com/store/apps/details?id=cz.obehy.app"
    } else {
        "https://github.com/Sap1k/obehy-app/releases/latest"
    }
