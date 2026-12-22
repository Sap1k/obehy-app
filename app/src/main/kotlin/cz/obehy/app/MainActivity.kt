package cz.obehy.app

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import cz.obehy.core.data.AppNotices
import cz.obehy.core.model.ThemeMode
import cz.obehy.core.ui.ObehyTheme
import cz.obehy.feature.follow.JourneyFollower
import cz.obehy.feature.onboarding.LocalNetworkNotice
import cz.obehy.feature.onboarding.OnboardingScreen
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject lateinit var follower: JourneyFollower

    @Inject lateinit var notices: AppNotices

    /** Raised when the followed journey's notification is tapped, until the shell has opened the journey. */
    private var openFollowed by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Not again when the activity is rebuilt with the same intent (a rotation).
        if (savedInstanceState == null && JourneyFollower.opens(intent)) openFollowed = true
        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) { follower.keepShown() } }
        // Whoever comes from the followed journey's notification is on their way: not now.
        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.RESUMED) { if (!openFollowed) notices.check() } }
        setContent {
            val app: AppViewModel = hiltViewModel()
            val theme by app.theme.collectAsStateWithLifecycle()
            val dark =
                when (theme) {
                    ThemeMode.System -> isSystemInDarkTheme()
                    ThemeMode.Light -> false
                    ThemeMode.Dark -> true
                }
            // The status and navigation bar icons follow the app, not the phone.
            DisposableEffect(dark) {
                val bars = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
                enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
                onDispose {}
            }
            ObehyTheme(dark = dark) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    val state by app.state.collectAsStateWithLifecycle()
                    when (val s = state) {
                        AppState.Loading -> {
                            Box(Modifier.fillMaxSize())
                        }

                        // Onboarding finishes by saving the settings; the state then turns Ready by itself.
                        AppState.NeedsOnboarding -> {
                            OnboardingScreen()
                        }

                        is AppState.Ready -> {
                            ObehyShell(s.mode, s.liveMap, openFollowed, onFollowedOpen = { openFollowed = false })
                            LocalNetworkNotice()
                            AppNoticeSheet(notices)
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (JourneyFollower.opens(intent)) openFollowed = true
    }
}
