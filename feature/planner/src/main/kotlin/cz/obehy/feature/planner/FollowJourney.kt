package cz.obehy.feature.planner

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.NotificationsNone
import androidx.compose.material3.FilledIconToggleButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import cz.obehy.core.data.FollowedJourney
import cz.obehy.core.data.FollowedJourneyRepository
import cz.obehy.core.data.SettingsRepository
import cz.obehy.core.model.JourneyQuery
import cz.obehy.core.model.SavedJourney
import cz.obehy.core.model.focusAt
import cz.obehy.core.ui.components.rememberNow
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Which journey is followed by a notification as it goes: one at a time. */
@HiltViewModel
class FollowViewModel
    @Inject
    constructor(
        private val followed: FollowedJourneyRepository,
        private val settings: SettingsRepository,
    ) : ViewModel() {
        /** The key of the journey being followed, null when there's none. */
        val following: StateFlow<String?> =
            followed.followed.map { it?.key }.stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(STOP_AFTER_MS),
                null,
            )

        /** Follows the open journey, in place of any other. */
        fun follow(
            open: OpenJourney,
            query: JourneyQuery,
        ) {
            viewModelScope.launch {
                val server = settings.current().routingServer
                followed.follow(FollowedJourney(open.itinerary, query.from, query.to, open.fetchedAt, server))
            }
        }

        fun stop() {
            viewModelScope.launch { followed.stop() }
        }

        /** The open journey as it is now: if it's followed, its notification keeps up with it. */
        fun keep(open: OpenJourney) {
            viewModelScope.launch { followed.refreshed(open.itinerary, open.fetchedAt) }
        }

        /** A ride of the journey with the key [from] was swapped, which made it [open]: following goes with it. */
        fun move(
            from: String,
            open: OpenJourney,
        ) {
            viewModelScope.launch { followed.moved(from, open.itinerary, open.fetchedAt) }
        }

        /** The followed journey, to open like a saved one. */
        suspend fun journey(): SavedJourney? =
            followed.current()?.let { SavedJourney(it.itinerary, it.from, it.to, it.fetchedAt, it.fetchedAt) }

        private companion object {
            const val STOP_AFTER_MS = 5_000L
        }
    }

/** Following as the open journey's screen needs it. */
internal class JourneyFollow(
    /** Whether its notification is up; null when it can't be followed (it's a plan for later, or over). */
    val following: Boolean?,
    val onToggle: () -> Unit,
)

/**
 * Following for the [open] journey, wherever it's shown: whether it's followed and may be, what
 * its button does, and the followed journey kept the one on screen. Its notification takes the
 * times seen here, and when a ride is swapped (or the original brought back) it follows the journey
 * that makes, so it never tells of one the user no longer sees.
 */
@Composable
internal fun rememberJourneyFollow(
    follow: FollowViewModel,
    open: OpenJourney,
    query: JourneyQuery,
): JourneyFollow {
    val followedKey by follow.following.collectAsStateWithLifecycle()
    val key = open.itinerary.key
    // The same journey through its swaps has one morphKey; another journey opened starts over.
    var shown by remember(open.morphKey) { mutableStateOf(key) }
    LaunchedEffect(open.itinerary, open.fetchedAt) {
        if (shown != key) {
            follow.move(from = shown, open)
            shown = key
        }
        follow.keep(open)
    }
    // Until the move is written, the button stays lit rather than blinking off and on.
    val following = followedKey == key || (shown != key && followedKey == shown)
    val now by rememberNow(FOLLOWABLE_EVERY_MS)
    // Offered once the journey is what you're doing rather than a plan, as its notification would be.
    val followable = following || open.itinerary.legs.focusAt(now) != null
    val toggle = rememberFollowToggle(following, onFollow = { follow.follow(open, query) }, follow::stop)
    return JourneyFollow(following.takeIf { followable }, toggle)
}

private const val FOLLOWABLE_EVERY_MS = 10_000L

/**
 * What the follow button does: stops when [following], else starts with [onFollow], asking first
 * to show notifications where Android wants that asked (13+). Without them there's nowhere to show
 * the journey, and it says so.
 */
@Composable
internal fun rememberFollowToggle(
    following: Boolean,
    onFollow: () -> Unit,
    onStop: () -> Unit,
): () -> Unit {
    val context = LocalContext.current
    val start by rememberUpdatedState(onFollow)
    val stop by rememberUpdatedState(onStop)
    val isFollowing by rememberUpdatedState(following)
    val refused = { Toast.makeText(context, R.string.follow_denied, Toast.LENGTH_LONG).show() }
    val ask =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) start() else refused()
        }
    return {
        val permitted =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        when {
            isFollowing -> stop()
            !permitted -> ask.launch(Manifest.permission.POST_NOTIFICATIONS)
            !NotificationManagerCompat.from(context).areNotificationsEnabled() -> refused()
            else -> start()
        }
    }
}

/** Over a journey's map, beside saving it: follows it in a notification. Lime while it does. */
@Composable
internal fun FollowButton(
    following: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    FilledIconToggleButton(
        following,
        {
            haptics.performHapticFeedback(if (it) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)
            onClick()
        },
        shapes = IconButtonDefaults.toggleableShapes(),
        modifier = modifier,
        colors =
            IconButtonDefaults.filledIconToggleButtonColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                checkedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                checkedContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ),
    ) {
        Icon(
            if (following) Icons.Rounded.NotificationsActive else Icons.Rounded.NotificationsNone,
            contentDescription = stringResource(if (following) R.string.unfollow_journey else R.string.follow_journey),
        )
    }
}
