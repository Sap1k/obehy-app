package cz.obehy.feature.onboarding

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.MailOutline
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Storage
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import cz.obehy.core.ui.ObehyLogo
import cz.obehy.core.ui.ObehyScreen
import cz.obehy.core.ui.ObehyTheme
import cz.obehy.core.ui.TitleBar
import cz.obehy.core.ui.components.LinkItem
import cz.obehy.core.ui.components.LinkList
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
    val privacy = stringResource(R.string.about_privacy_page)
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
        LinkList(
            listOf(
                LinkItem(stringResource(R.string.sources_title), Icons.Rounded.Storage, onClick = onSources),
                LinkItem(stringResource(R.string.about_contact), Icons.Rounded.MailOutline, external = true) {
                    uris.open(CONTACT)
                },
                LinkItem(stringResource(R.string.about_privacy), Icons.Rounded.Shield, external = true) {
                    uris.open(privacy)
                },
                LinkItem(stringResource(R.string.about_code), Icons.Rounded.Code, external = true) { uris.open(CODE) },
                LinkItem(stringResource(R.string.licences_title), Icons.Rounded.Description, onClick = onLicences),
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
    val motion = MaterialTheme.motionScheme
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
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                stringResource(R.string.about_version, version),
                Modifier.clickable(interactionSource = null, indication = null) { joking = !joking },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            AnimatedVisibility(
                joking,
                enter = expandVertically(motion.defaultSpatialSpec()) + fadeIn(motion.defaultEffectsSpec()),
                exit = shrinkVertically(motion.defaultSpatialSpec()) + fadeOut(motion.defaultEffectsSpec()),
            ) {
                Text(
                    stringResource(R.string.about_joke),
                    Modifier.padding(top = ObehyTheme.spacing.l).widthIn(max = ObehyTheme.sizes.paragraphWidth),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** The way to [AboutScreen] from Settings. */
@Composable
internal fun AboutRow(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) = LinkList(listOf(LinkItem(stringResource(R.string.about_title), Icons.Rounded.Info, onClick = onClick)), modifier)

/** Opens [url], if the phone has anything to open it with (a mail app may be missing). */
internal fun UriHandler.open(url: String) {
    try {
        openUri(url)
    } catch (_: IllegalArgumentException) {
        // Nothing on the phone can open it.
    }
}

private const val CONTACT = "mailto:admin@obehy.cz"
private const val CODE = "https://github.com/Sap1k/obehy-app"
