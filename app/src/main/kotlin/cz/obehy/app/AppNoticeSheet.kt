package cz.obehy.app

import android.content.Context
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.TransferWithinAStation
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cz.obehy.core.data.AppNotice
import cz.obehy.core.data.AppNotices
import cz.obehy.core.data.updatePage
import cz.obehy.core.ui.ObehyTheme
import kotlinx.coroutines.launch

/** Oběhy's message for this build, over whatever is open. Putting it off is as easy as swiping it away. */
@Composable
fun AppNoticeSheet(
    notices: AppNotices,
    modifier: Modifier = Modifier,
) {
    val notice by notices.notice.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val uris = LocalUriHandler.current
    val context = LocalContext.current
    val shown = notice ?: return

    fun close(then: () -> Unit = {}) {
        scope.launch {
            sheet.hide()
            notices.putOff()
            then()
        }
    }
    ModalBottomSheet(
        onDismissRequest = { scope.launch { notices.putOff() } },
        modifier = modifier,
        sheetState = sheet,
    ) {
        Message(
            shown,
            onUpdate = {
                close {
                    try {
                        uris.openUri(updatePage(context.installer()))
                    } catch (_: IllegalArgumentException) {
                        // Nothing on the phone can open it.
                    }
                }
            },
            onLater = { close() },
        )
    }
}

@Composable
private fun Message(
    notice: AppNotice,
    onUpdate: () -> Unit,
    onLater: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = ObehyTheme.spacing.xl)
            .padding(bottom = ObehyTheme.spacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(ObehyTheme.spacing.l),
    ) {
        Box(
            Modifier
                .size(ObehyTheme.sizes.heroSymbol)
                .clip(MaterialShapes.Cookie9Sided.toShape())
                .background(MaterialTheme.colorScheme.primaryContainer),
            Alignment.Center,
        ) {
            Icon(
                Icons.Rounded.TransferWithinAStation,
                contentDescription = null,
                Modifier.size(ObehyTheme.sizes.illustration),
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }
        Text(notice.title, style = MaterialTheme.typography.headlineSmallEmphasized, textAlign = TextAlign.Center)
        Text(
            notice.text,
            Modifier.widthIn(max = ObehyTheme.sizes.paragraphWidth),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Column(
            Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(ObehyTheme.spacing.s),
        ) {
            val height = ButtonDefaults.MediumContainerHeight
            Button(
                onClick = onUpdate,
                shapes = ButtonDefaults.shapesFor(height),
                modifier = Modifier.fillMaxWidth().heightIn(min = height),
                contentPadding = ButtonDefaults.contentPaddingFor(height, hasStartIcon = true),
            ) {
                Icon(
                    Icons.Rounded.SystemUpdate,
                    contentDescription = null,
                    Modifier.size(ButtonDefaults.iconSizeFor(height)),
                )
                Spacer(Modifier.width(ButtonDefaults.iconSpacingFor(height)))
                Text(stringResource(R.string.notice_update), style = ButtonDefaults.textStyleFor(height))
            }
            TextButton(onClick = onLater, shapes = ButtonDefaults.shapes()) {
                Text(stringResource(R.string.notice_later))
            }
        }
    }
}

/** The package that put the app on the phone, where the phone says. */
private fun Context.installer(): String? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        packageManager.getInstallSourceInfo(packageName).installingPackageName
    } else {
        @Suppress("DEPRECATION")
        packageManager.getInstallerPackageName(packageName)
    }
