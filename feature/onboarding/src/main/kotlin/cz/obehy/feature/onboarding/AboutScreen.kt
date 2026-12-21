package cz.obehy.feature.onboarding

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.MailOutline
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import cz.obehy.core.ui.ObehyLogo
import cz.obehy.core.ui.ObehyScreen
import cz.obehy.core.ui.ObehyTheme
import cz.obehy.core.ui.TitleBar
import cz.obehy.core.ui.components.SegmentedRows
import kotlinx.serialization.Serializable

@Serializable
internal data object AboutRoute

/** What Oběhy is, where its data come from and who to write to. */
@Composable
internal fun AboutScreen(
    onBack: () -> Unit,
    onSources: () -> Unit,
    onLicences: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val uris = LocalUriHandler.current
    val version =
        remember(context) {
            context.packageManager
                .getPackageInfo(context.packageName, 0)
                .versionName
                .orEmpty()
        }
    ObehyScreen(
        title = stringResource(R.string.about_title),
        modifier = modifier,
        titleBar = TitleBar.Small,
        onBack = onBack,
    ) {
        Introduction(version)
        LinkRows(
            listOf(
                LinkItem(Icons.Rounded.Storage, R.string.sources_title, onClick = onSources),
                LinkItem(Icons.Rounded.MailOutline, R.string.about_contact, external = true) { uris.open(CONTACT) },
                LinkItem(Icons.Rounded.Code, R.string.about_code, external = true) { uris.open(CODE) },
                LinkItem(Icons.Rounded.Description, R.string.licences_title, onClick = onLicences),
            ),
        )
    }
}

/** The wordmark, what the app is and its version, centred; tapping the version has a word for the competition. */
@Composable
private fun Introduction(
    version: String,
    modifier: Modifier = Modifier,
) {
    var joking by rememberSaveable { mutableStateOf(false) }
    Column(
        modifier.fillMaxWidth().padding(vertical = ObehyTheme.spacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(ObehyTheme.spacing.l),
    ) {
        ObehyLogo(height = ObehyTheme.sizes.logoLarge)
        Text(
            stringResource(R.string.about_body),
            Modifier.widthIn(max = ObehyTheme.sizes.paragraphWidth),
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
        )
        Text(
            stringResource(R.string.about_version, version),
            Modifier.clickable(interactionSource = null, indication = null) { joking = !joking },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        AnimatedVisibility(joking) {
            Text(
                stringResource(R.string.about_joke),
                Modifier.widthIn(max = ObehyTheme.sizes.paragraphWidth),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** The way to [AboutScreen] from Settings. */
@Composable
internal fun AboutRow(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) = LinkRows(listOf(LinkItem(Icons.Rounded.Info, R.string.about_title, onClick = onClick)), modifier)

/** Opens [url], if the phone has anything to open it with (a mail app may be missing). */
internal fun UriHandler.open(url: String) {
    try {
        openUri(url)
    } catch (_: IllegalArgumentException) {
        // Nothing on the phone can open it.
    }
}

/** A row that leads to another screen, or out of the app when [external]. */
private class LinkItem(
    val icon: ImageVector,
    @param:StringRes val title: Int,
    val external: Boolean = false,
    val onClick: () -> Unit,
)

@Composable
private fun LinkRows(
    items: List<LinkItem>,
    modifier: Modifier = Modifier,
) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    SegmentedRows(items, modifier) { item ->
        Row(
            Modifier.fillMaxWidth().clickable(onClick = item.onClick).padding(ObehyTheme.spacing.l),
            horizontalArrangement = Arrangement.spacedBy(ObehyTheme.spacing.l),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(item.icon, contentDescription = null, tint = quiet)
            Text(stringResource(item.title), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Icon(
                if (item.external) Icons.AutoMirrored.Rounded.OpenInNew else Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = quiet,
            )
        }
    }
}

private const val CONTACT = "mailto:admin@obehy.cz"
private const val CODE = "https://github.com/Sap1k/obehy-app"
