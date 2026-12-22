package cz.obehy.feature.onboarding

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.app.ActivityCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cz.obehy.core.data.OwnServerAccess
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

/** Asks for the local network, which Android 17 made a permission; only to be used where it's missing. */
internal class LocalNetworkAsk(
    /** Asks, if Android still lets the app. */
    val ask: () -> Unit,
    /** For a tap that asks for it: opens the app's settings once Android won't ask any more. */
    val grant: () -> Unit,
)

/** [onAnswer] is told of every answer, and of none coming because Android won't ask any more. */
@Composable
internal fun rememberLocalNetworkAsk(onAnswer: () -> Unit): LocalNetworkAsk {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val answered by rememberUpdatedState(onAnswer)
    var tapped by rememberSaveable { mutableStateOf(false) }
    var refusedBefore by rememberSaveable { mutableStateOf(false) }

    fun mayExplain() =
        activity != null &&
            ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.ACCESS_LOCAL_NETWORK)

    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            // Refused both before and after with nothing to explain: Android never showed its question.
            if (!granted && tapped && !refusedBefore && !mayExplain()) {
                context.startActivity(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", context.packageName, null),
                    ),
                )
            }
            answered()
        }

    fun launch(byTap: Boolean) {
        tapped = byTap
        refusedBefore = mayExplain()
        launcher.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
    }
    return LocalNetworkAsk(ask = { launch(byTap = false) }, grant = { launch(byTap = true) })
}

@HiltViewModel
class LocalNetworkViewModel
    @Inject
    constructor(
        private val access: OwnServerAccess,
    ) : ViewModel() {
        val isBlocked = access.isBlocked

        fun recheck() = access.recheck()

        fun dismiss() = access.dismiss()
    }

/** Says so when the user's own server is on the local network and the app isn't allowed there. */
@Composable
fun LocalNetworkNotice(viewModel: LocalNetworkViewModel = hiltViewModel()) {
    val isBlocked by viewModel.isBlocked.collectAsStateWithLifecycle()
    val network = rememberLocalNetworkAsk(onAnswer = viewModel::recheck)
    if (!isBlocked) return
    // Back from the settings, perhaps with it allowed.
    LifecycleResumeEffect(viewModel) {
        viewModel.recheck()
        onPauseOrDispose {}
    }
    AlertDialog(
        onDismissRequest = viewModel::dismiss,
        text = { Text(stringResource(R.string.server_blocked)) },
        confirmButton = {
            TextButton(onClick = network.grant, shapes = ButtonDefaults.shapes()) {
                Text(stringResource(R.string.server_allow))
            }
        },
        dismissButton = {
            TextButton(onClick = viewModel::dismiss, shapes = ButtonDefaults.shapes()) {
                Text(stringResource(R.string.server_not_now))
            }
        },
    )
}
