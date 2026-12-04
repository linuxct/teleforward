package space.linuxct.teleforward

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint
import space.linuxct.teleforward.data.settings.NotificationConsentRepository
import space.linuxct.teleforward.data.settings.SettingsRepository
import space.linuxct.teleforward.designsystem.TeleForwardTheme
import space.linuxct.teleforward.ui.navigation.AppNavHost
import space.linuxct.teleforward.ui.navigation.Routes
import space.linuxct.teleforward.util.NotificationAccess
import javax.inject.Inject

/**
 * Single-activity host. Renders the Compose UI under [TeleForwardTheme] and picks the start
 * destination from onboarding, disclosure consent, and system notification access.
 */
@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var settingsRepository: SettingsRepository
    @Inject lateinit var notificationConsent: NotificationConsentRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            TeleForwardTheme {
                val context = LocalContext.current
                // Gate the first render until both durable preferences are known.
                val onboardingComplete by settingsRepository.onboardingComplete
                    .collectAsStateWithLifecycle(initialValue = null)
                val consentAccepted by notificationConsent.accepted
                    .collectAsStateWithLifecycle(initialValue = null)

                val complete = onboardingComplete
                val accepted = consentAccepted
                if (complete != null && accepted != null) {
                    // Keep the graph stable while setup updates these preferences. Completion
                    // navigates explicitly; the key also separates restored setup and app stacks.
                    val start = remember {
                        when {
                            !complete -> Routes.ONBOARDING
                            !accepted || !NotificationAccess.isEnabled(context) -> Routes.NOTIFICATION_ACCESS
                            else -> Routes.APPS
                        }
                    }
                    key(start) { AppNavHost(startDestination = start) }
                }
            }
        }
    }
}
