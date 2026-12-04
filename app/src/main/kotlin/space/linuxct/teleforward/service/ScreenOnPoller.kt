package space.linuxct.teleforward.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import space.linuxct.teleforward.data.settings.SettingsRepository
import space.linuxct.teleforward.data.telegram.TelegramPoller
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Listens for Telegram button presses while the device screen is on and notification access is
 * connected. Telegram only accepts a callback answer for a few seconds, so an open poll lets a
 * press be answered immediately without running a separate foreground service.
 */
@Singleton
class ScreenOnPoller @Inject constructor(
    private val poller: TelegramPoller,
    private val settings: SettingsRepository,
) {

    private var receiver: BroadcastReceiver? = null
    private var loop: Job? = null

    /** Begin following the screen. Safe to call repeatedly; the listener service can rebind. */
    fun attach(context: Context, scope: CoroutineScope) {
        if (receiver != null) return
        val appContext = context.applicationContext
        val screenReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> start(scope)
                    Intent.ACTION_SCREEN_OFF -> stop()
                }
            }
        }
        // SCREEN_ON/OFF cannot be declared in the manifest; they must be registered at runtime.
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        // Explicitly NOT_EXPORTED. Screen on/off are protected system broadcasts, so Android 14+'s
        // mandatory-flag rule technically exempts them, but being explicit costs nothing and removes
        // any doubt as the target SDK moves.
        runCatching {
            ContextCompat.registerReceiver(
                appContext,
                screenReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        }
        receiver = screenReceiver

        // The screen is usually already on when the listener binds (the user just granted access, or
        // the app was updated), and waiting for the next unlock would leave a dead window.
        if (isScreenOn(appContext)) start(scope)
    }

    fun detach(context: Context) {
        stop()
        receiver?.let { runCatching { context.applicationContext.unregisterReceiver(it) } }
        receiver = null
    }

    private fun isScreenOn(context: Context): Boolean = runCatching {
        context.getSystemService(PowerManager::class.java)?.isInteractive == true
    }.getOrDefault(false)

    private fun start(scope: CoroutineScope) {
        if (loop?.isActive == true) return
        loop = scope.launch {
            settings.remoteActionsEnabled.collectLatest { enabled ->
                if (!enabled) return@collectLatest
                while (currentCoroutineContext().isActive) {
                    if (!poller.pollOnce()) delay(BACKOFF_MS)
                }
            }
        }
    }

    private fun stop() {
        loop?.cancel()
        loop = null
    }

    private companion object {
        const val BACKOFF_MS = 15_000L
    }
}
