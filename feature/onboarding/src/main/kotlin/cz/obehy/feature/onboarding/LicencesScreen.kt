package cz.obehy.feature.onboarding

import android.content.Context
import androidx.annotation.RawRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import cz.obehy.core.ui.ObehyScreen
import cz.obehy.core.ui.ObehyTheme
import cz.obehy.core.ui.TitleBar
import cz.obehy.core.ui.components.LinkItem
import cz.obehy.core.ui.components.LinkList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

@Serializable
internal data object LicencesRoute

/** The text of the licence [author]'s work is under, the assets' [notice]. */
@Serializable
internal data class LicenceRoute(
    val author: String,
    val notice: String,
)

/** Other people's work the app is made of: the font, a logo, and the [libraries] the build lists. */
@Composable
internal fun LicencesScreen(
    @RawRes libraries: Int,
    onBack: () -> Unit,
    onLicence: (LicenceRoute) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val uris = LocalUriHandler.current
    val credits by produceState(emptyList<Credit>(), libraries) {
        value = withContext(Dispatchers.IO) { context.libraryList(libraries).credits() }
    }
    val font = stringResource(R.string.licences_font)
    val bundled =
        listOf(
            LinkItem(font, description = "The Manrope Project Authors", note = "OFL 1.1") {
                onLicence(LicenceRoute(font, "manrope"))
            },
            LinkItem(
                stringResource(R.string.licences_logo),
                description = stringResource(R.string.licences_logo_author),
                note = "CC BY-SA 4.0",
                external = true,
            ) { uris.open(CC_BY_SA) },
            LinkItem(
                "MapLibre Native",
                description = stringResource(R.string.licences_renderer),
                note = "BSD-2-Clause",
            ) { onLicence(LicenceRoute("MapLibre Native", "maplibre-native")) },
        )
    ObehyScreen(title = stringResource(R.string.licences_title), modifier = modifier, onBack = onBack) {
        Section(R.string.licences_bundled) { LinkList(bundled) }
        if (credits.isNotEmpty()) {
            Section(R.string.licences_libraries) {
                LinkList(
                    credits.map {
                        LinkItem(it.author, description = it.libraries.joinToString(), note = it.licence) {
                            onLicence(LicenceRoute(it.author, it.notice))
                        }
                    },
                )
            }
        }
    }
}

/** The text of one licence. */
@Composable
internal fun LicenceScreen(
    route: LicenceRoute,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val text by produceState(emptyList<String>(), route) {
        value =
            withContext(Dispatchers.IO) {
                paragraphs(context.assets.open("licences/${route.notice}.txt").use { it.reader().readText() })
            }
    }
    ObehyScreen(
        title = route.author,
        modifier = modifier,
        titleBar = TitleBar.Small,
        onBack = onBack,
        scrollable = false,
    ) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = ObehyTheme.spacing.l),
            verticalArrangement = Arrangement.spacedBy(ObehyTheme.spacing.m),
        ) {
            items(text) { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

private fun Context.libraryList(
    @RawRes libraries: Int,
) = libraryList(resources.openRawResource(libraries).use { it.reader().readText() })

private const val CC_BY_SA = "https://creativecommons.org/licenses/by-sa/4.0/"
