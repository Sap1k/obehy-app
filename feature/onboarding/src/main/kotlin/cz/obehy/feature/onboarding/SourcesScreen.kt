package cz.obehy.feature.onboarding

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import cz.obehy.core.ui.ObehyScreen
import cz.obehy.core.ui.ObehyTheme
import cz.obehy.core.ui.pressScale
import cz.obehy.core.ui.scaledBy
import kotlinx.serialization.Serializable

@Serializable
internal data object SourcesRoute

/** Someone whose data the app shows: by their [logo], or by name without one. */
private class Source(
    @param:StringRes val name: Int,
    val url: String,
    @param:DrawableRes val logo: Int? = null,
)

private val national =
    listOf(
        Source(R.string.source_md, "https://md.gov.cz/", R.drawable.source_md),
        Source(R.string.source_sz, "https://www.spravazeleznic.cz/", R.drawable.source_sz),
    )

private val regional =
    listOf(
        Source(R.string.source_pid, "https://pid.cz/o-systemu/opendata/", R.drawable.source_pid),
        Source(R.string.source_idsjmk, "https://www.idsjmk.cz/", R.drawable.source_idsjmk),
        Source(R.string.source_delfi, "https://www.delfi.de/", R.drawable.source_delfi),
    )

private val abroad =
    listOf(
        Source(R.string.source_transitous, "https://transitous.org/sources/", R.drawable.source_transitous),
    )

private val maps =
    listOf(
        Source(R.string.source_osm, "https://www.openstreetmap.org/copyright"),
        Source(R.string.source_openmaptiles, "https://www.openmaptiles.org/"),
        Source(R.string.source_openfreemap, "https://openfreemap.org/"),
    )

/** Whose data the app shows, and under what terms: the web's About, and what only the app uses. */
@Composable
internal fun SourcesScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ObehyScreen(title = stringResource(R.string.sources_title), modifier = modifier, onBack = onBack) {
        Section(R.string.sources_national) { Sources(national) }
        Section(R.string.sources_regional) {
            Sources(regional)
            LicenceNote()
        }
        Section(R.string.sources_abroad) { Sources(abroad) }
        Section(R.string.sources_maps) { Sources(maps) }
    }
}

/** The sources on one card, each a link to its own page. */
@Composable
private fun Sources(
    sources: List<Source>,
    modifier: Modifier = Modifier,
) {
    val uris = LocalUriHandler.current
    Surface(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = ObehyTheme.cardColor) {
        FlowRow(
            Modifier.padding(horizontal = ObehyTheme.spacing.s, vertical = ObehyTheme.spacing.m),
            horizontalArrangement = Arrangement.spacedBy(ObehyTheme.spacing.s),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            sources.forEach { SourceMark(it, onClick = { uris.open(it.url) }) }
        }
    }
}

/** A logo or a name, giving under the finger as the app's cards do. */
@Composable
private fun SourceMark(
    source: Source,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val name = stringResource(source.name)
    val press = remember { MutableInteractionSource() }
    Box(
        modifier
            .scaledBy(pressScale(press))
            .clip(MaterialTheme.shapes.medium)
            .clickable(press, LocalIndication.current, role = Role.Button, onClick = onClick)
            .minimumInteractiveComponentSize()
            .padding(horizontal = ObehyTheme.spacing.s, vertical = ObehyTheme.spacing.xs),
        contentAlignment = Alignment.Center,
    ) {
        if (source.logo == null) {
            Text(name, style = MaterialTheme.typography.titleMediumEmphasized)
        } else {
            Icon(painterResource(source.logo), contentDescription = name)
        }
    }
}

/** What CC BY asks for: the licence, and that the data was changed. */
@Composable
private fun LicenceNote(modifier: Modifier = Modifier) {
    val before = stringResource(R.string.sources_licence)
    val licence = stringResource(R.string.sources_cc_by)
    val link = SpanStyle(MaterialTheme.colorScheme.primary, textDecoration = TextDecoration.Underline)
    Text(
        buildAnnotatedString {
            append("$before ")
            withLink(LinkAnnotation.Url(CC_BY, TextLinkStyles(link))) { append(licence) }
        },
        modifier.padding(horizontal = ObehyTheme.spacing.s),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

private const val CC_BY = "https://creativecommons.org/licenses/by/4.0/"
